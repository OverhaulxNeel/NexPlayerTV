package neel.nex.player;

import android.util.Log;

import java.util.Properties;

import jcifs.CIFSContext;
import jcifs.config.PropertyConfiguration;
import jcifs.context.BaseContext;
import jcifs.smb.NtlmPasswordAuthenticator;
import jcifs.smb.SmbFile;

/**
 * SMB browsing: libVLC (VlcSmb) ONLY — v14 mirrors VLC Android's own
 * browsing path (MediaBrowser: ParseNetwork | DoInteract, sub-items
 * via MediaList events, credentials via the native login dialog).
 * The multi-engine chain of v1–v13 (JCIFS browsing, url+opts domain
 * loops, parallel probes, whole-chain deadlines) is DELETED: every
 * attempt in it returned "empty share list" because the parse
 * never used DoInteract, so the native login dialog was never
 * raised and the directory was never enumerated. JCIFS remains
 * ONLY for discovery (scan / NetBIOS names) and for opening single
 * files for thumbnails (openFile) — never for listing shares or
 * folders. Discovery (scanServers / scanServersQuick) is unchanged.
 *
 * v1 root causes (diagnosed from the code, 2026-12-06):
 *  1. Scan used ONLY NetBIOS browsing (SmbFile("smb://").listFiles()).
 *     Modern routers / Android networks do not answer NetBIOS browse
 *     requests, so the scan always returned empty even though the home router
 *     and a Windows PC are on the LAN. v2 scans the Wi-Fi subnet for port 445
 *     instead, plus mDNS (_smb._tcp) and NetBIOS as supplements, and
 *     always probes the known router the router's address first.
 *  2. Opening a server (smb://host/ with no share) called listFiles()
 *     on the server root. Its entries are SHARES (type TYPE_SHARE):
 *     isDirectory() is false for a share and length() throws, so the
 *     per-item catch silently skipped EVERY share and the folder showed
 *     "Nothing here yet". v2 treats shares as directories, never calls
 *     length() on them, and never silently drops an entry.
 *  3. Share listing in setup was tried with EMPTY credentials even
 *     though the router needs a fixed user/pass, and every failure was
 *     swallowed (empty list, no error). v2 asks for credentials first
 *     when none are saved, tries saved credentials, and records a
 *     human-readable lastError() instead of failing silently.
 */
/** Chunk of SmbClient — split for size only; behavior identical to the
 *  original single file. See SmbClient for the assembled class. */
abstract class SmbUriChunk extends SmbFilesChunk {
    protected SmbUriChunk(boolean preferSmb1, String signingMode,
                      android.content.Context appCtx) {
        super(preferSmb1, signingMode, appCtx);
    }
    public static String decodeSmbPath(String smbUri) {
        if (smbUri == null || !smbUri.startsWith("smb://")) return smbUri;
        int slash = smbUri.indexOf('/', "smb://".length());
        if (slash < 0) return smbUri; // no path at all (server root)
        String head = smbUri.substring(0, slash + 1); // "smb://host/"
        String path = smbUri.substring(slash + 1);
        if (path.indexOf('%') < 0) return smbUri; // fast path: nothing to do
        // M10: decode per segment; a segment that decodes to
        // "." or ".." stays encoded — decoding %2e%2e into a
        // real dot segment would let a listing climb out of
        // the share in copy/delete (JCIFS resolves it).
        String[] segs = path.split("/", -1);
        StringBuilder joined = new StringBuilder(path.length());
        for (int i = 0; i < segs.length; i++) {
            if (i > 0) joined.append('/');
            String decoded = NetworkGuard.decodeSegment(segs[i]);
            if (decoded.equals(".") || decoded.equals("..")
                    || decoded.indexOf('\\') >= 0) {
                joined.append(segs[i]);
            } else {
                joined.append(decodeSmbSegment(segs[i]));
            }
        }
        return head + joined;
    }

    /** One segment of decodeSmbPath (see there). */
    private static String decodeSmbSegment(String path) {
        if (path.indexOf('%') < 0) return path;
        try {
            byte[] bytes = path.getBytes("UTF-8");
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream(bytes.length);
            for (int i = 0; i < bytes.length; i++) {
                int b = bytes[i] & 0xff;
                if (b == '%' && i + 2 < bytes.length) {
                    int hi = Character.digit((char) bytes[i + 1], 16);
                    int lo = Character.digit((char) bytes[i + 2], 16);
                    int v = (hi << 4) | lo;
                    // v3.4: an encoded '/' or '\' stays encoded — SMB
                    // names can never contain either, so decoding one
                    // could only invent a path separator that is not
                    // in the real path.
                    if (hi >= 0 && lo >= 0 && v != '/' && v != '\\') {
                        out.write(v);
                        i += 2;
                        continue;
                    }
                }
                out.write(b);
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return path;
        }
    }

    /** v2.5.7 — one private JCIFS context for ONE parallel-copy
     *  worker (see FileCopier.tryParallelTransfer): the fix for the
     *  sustained ~10 MB/s ceiling.
     *
     *  WHY: jcifs-ng's transport pool hands EVERY caller on one
     *  CIFSContext the SAME SmbTransport for the same server
     *  (SmbTransportPoolImpl.getSmbTransport returns the existing
     *  connection unless nonPooled). So the 2.5.3 parallel engine's
     *  8 workers — all on the shared SingletonContext — funnelled
     *  through ONE TCP connection and ONE credit pool.
     *  SmbTransportImpl.sendrecv acquires SMB2 credits before
     *  sending; it asks the server for 512 (desiredCredits) but the
     *  server grants what it grants, and a small router SMB server
     *  grants very few (often 1). Each 64 KB of payload costs 1
     *  credit, and one request can never exceed 64 KB
     *  (maximumBufferSize = 0x10000, hardcoded in
     *  BaseConfiguration, no property raises it — the 2.5.1 lesson).
     *  So aggregate throughput was (granted credits) x 64 KB / RTT:
     *  ~1 credit x 64 KB / ~6.5 ms = ~10 MB/s sustained, exactly
     *  Neel's 9-12.5 MB/s, with 20 MB/s only as a transient peak
     *  when a couple more credits were briefly available. The 2.5.3
     *  comment's claim that parallel workers reach 40+ MB/s was
     *  wrong for exactly this reason: workers are not requests in
     *  flight when they all share one credit pool.
     *
     *  One context per worker = one transport pool per worker = one
     *  TCP connection, session and credit pool per worker, so 8
     *  workers genuinely put 8 requests in flight. The router and
     *  its USB disk demonstrably sustain 39 MB/s (other apps), so
     *  the ceiling was the single connection, not the hardware.
     *
     *  Built from the SAME SmbClient.defaultProperties() as the shared
     *  context — same minVersion for this client's "Prefer SMB 1"
     *  setting, same timeouts — so a worker never negotiates a
     *  different dialect than the browser (signing follows the
     *  copy decision for the mode — see SmbSigning).
     *  Same two attempts as the base context (full properties,
     *  then minimal properties, both via applySigning); no
     *  default-context fallback, so null is returned instead and
     *  the caller decides (FileCopier fails closed when the
     *  shared base signing differs from the copy decision).
     *  Must be called
     *  OFF the UI thread (context construction does a network
     *  lookup when laddr is unset) — the copy workers are
     *  background threads. The caller MUST close the context with
     *  closeWorkerContext() when the transfer ends (it holds an
     *  open TCP connection and session). Instance method since
     *  v3.4 (was static): the worker must use THIS client's
     *  preferSmb1 flag, not a fresh default. */
    public CIFSContext newWorkerContext() {
        return newWorkerContext(refreshSigningMode());
    }

    /** Worker context for one captured copy mode, so the JCIFS
     *  fallback of a copy uses the same mode its SMBJ attempt
     *  started under even if Settings changes mid-setup. Copy
     *  signing, not browse signing — Smart copies unsigned. */
    public CIFSContext newWorkerContext(String mode) {
        // Do not mutate the shared signingMode field: parallel
        // workers/browse refreshes race on it. Captured mode only.
        boolean signing = SmbSigning.copySigned(SmbSigning.normalize(mode));
        CIFSContext c = null;
        try {
            c = new BaseContext(new PropertyConfiguration(
                    SmbClient.defaultProperties(preferSmb1, signing)));
        } catch (Throwable th) {
            NexLog.note(TAG, "Worker context start failed (full properties): " + SecUtil.redactError(th));
        }
        if (c == null) {
            try {
                c = new BaseContext(new PropertyConfiguration(
                        SmbClient.minimalProperties(preferSmb1, signing)));
            } catch (Throwable th) {
                NexLog.note(TAG, "Worker context start failed (minimal properties): " + SecUtil.redactError(th));
            }
        }
        if (c != null) {
            try {
                if (c.getUrlHandler() == null) {
                    NexLog.note(TAG, "Worker context unusable: getUrlHandler() returned null");
                    c = null;
                }
            } catch (Throwable th) {
                NexLog.note(TAG, "Worker context unusable: " + SecUtil.redactError(th));
                c = null;
            }
        }
        return c;
    }

    /** Open an SmbFile on a worker context (same decode + same
     *  credential rule as openFile: credentials via the context,
     *  never from the URL). Null ctx means "use the shared
     *  context" — the per-worker fallback. */
    public SmbFile openFileInContext(String smbUri, String user, String pass,
                                     CIFSContext workerCtx) throws Exception {
        CIFSContext ctx = workerCtx;
        if (ctx == null) return openFile(smbUri, user, pass);
        if (user != null && !user.isEmpty()) {
            ctx = ctx.withCredentials(new NtlmPasswordAuthenticator(
                    "", user, pass == null ? "" : pass));
        }
        return new SmbFile(decodeSmbPath(stripCredentials(smbUri)), ctx);
    }

    /** Release a worker context from newWorkerContext() (closes its
     *  transport pool — the TCP connection and session). Best
     *  effort, never throws. Null-safe. */
    public static void closeWorkerContext(CIFSContext workerCtx) {
        if (workerCtx == null) return;
        try { workerCtx.close(); } catch (Exception ignored) {}
    }

    protected static String ensureTrailingSlash(String u) {
        return u.endsWith("/") ? u : u + "/";
    }

    /** Strip any userinfo (user:pass@) already embedded in an smb:// URI.
     *  Only an '@' before the first '/' is userinfo — an '@' later in
     *  the path is part of a filename. */
    public static String stripCredentials(String smbUri) {
        if (smbUri == null
                || !smbUri.regionMatches(true, 0, "smb://", 0, 6)) return smbUri;
        String rest = smbUri.substring("smb://".length());
        int at = userinfoAt(rest);
        return at >= 0 ? "smb://" + rest.substring(at + 1) : smbUri;
    }

    /** Build a playable smb:// URI.
     *
     * v9 AUTH — VLC's method, corrected: credentials ARE embedded in
     * the URL as userinfo, RFC 3986 percent-encoded (see
     * encodeUserinfo), AND passed as --smb-user/--smb-pwd options.
     * VLC's own access modules parse credentials from the URL
     * userinfo via vlc_UrlParse, which percent-decodes — and VLC
     * stores network servers as URIs WITH userinfo
     * (NetworkServerDialog.kt in the cloned vlc-android source).
     * The v5 claim that "libsmb2 doesn't percent-decode URL userinfo"
     * was WRONG — it was confounded by a mistyped password. The
     * router password contains ':' (encoded %3A), '%' (%25) and ')'
     * (%29); with proper encoding the password reaches the server
     * exactly as typed. Any userinfo already present is stripped
     * first, so this can never double-embed. The password is never
     * trimmed, split or altered — only percent-encoded.
     *
     * 6.0.0 port (phone 5.2.1): a username containing '@' (a Microsoft
     * account email, user@domain on a NAS) is NOT embedded. libsmb2
     * splits the decoded userinfo at the first '@' and takes the rest
     * as the server ("Invalid address ... Can not resolv"), so such
     * logins could never play. With no userinfo in the URI, VLC's
     * credential lookup falls back to --smb-user/--smb-pwd, which the
     * players always pass (and VlcSmb.parseTracks answers the login
     * dialog). Every other username keeps the v9 embedding unchanged. */
    public static String playUri(String smbUri, String user, String pass) {
        if (smbUri == null) return smbUri;
        String clean = stripCredentials(smbUri);
        if (user == null || user.isEmpty()) return clean;
        if (user.indexOf('@') >= 0) return clean;
        if (!clean.startsWith("smb://")) return clean;
        return "smb://" + encodeUserinfo(user) + ":" + encodeUserinfo(pass == null ? "" : pass)
                + "@" + clean.substring("smb://".length());
    }



    /** Per-media credential options for a BARE smb:// URI
     *  (libVLC 3.7.8, 26 Dec 2026): ":smb-user="/"smb-pwd=" are
     *  registered options in the shipped libvlc.so (verified by
     *  strings on the built APK) and vlc_credential_get reads
     *  them before raising the login dialog — the same option
     *  names CastVlcEngine already passes per-media. Browse and
     *  metadata parses use these instead of password-in-URI
     *  userinfo, which 3.7.8 logs as "Password in a URI is
     *  DEPRECATED" on every open (device log 26 Dec: twice per
     *  preparsed episode) and which also forced a guest
     *  STATUS_ACCESS_DENIED tree-connect before the dialog was
     *  answered. Values are raw, never URL-encoded (an option
     *  value is not a URI), so '@' usernames and ':'/'%'
     *  passwords need no special case here. Empty user (guest)
     *  yields no options. The native dialog remains the
     *  fallback in VlcSmb if an option is ever ignored, so this
     *  can only remove the denied probe, never the login path.
     *  Playback URIs still come from playUri above — that
     *  contract belongs to the player half. */
    public static java.util.List<String> smbCredentialOptions(String user, String pass) {
        java.util.List<String> out = new java.util.ArrayList<>(2);
        if (user == null || user.isEmpty()) return out;
        // An option value must stay one line: a login containing
        // a newline falls back to the dialog path (no options),
        // never a split/injected option string.
        if (user.indexOf('\n') >= 0 || user.indexOf('\r') >= 0
                || (pass != null && (pass.indexOf('\n') >= 0
                        || pass.indexOf('\r') >= 0))) return out;
        out.add(":smb-user=" + user);
        out.add(":smb-pwd=" + (pass == null ? "" : pass));
        return out;
    }



    /** Extract "host" from smb://host/share/... (also strips user:pass@ if present). */
    public static String hostOf(String smbUri) {
        try {
            String rest = smbUri.substring("smb://".length());
            int at = userinfoAt(rest);
            if (at >= 0) rest = rest.substring(at + 1);
            int slash = rest.indexOf('/');
            return slash >= 0 ? rest.substring(0, slash) : rest;
        } catch (Exception e) { return ""; }
    }
}
