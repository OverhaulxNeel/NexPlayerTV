package neel.nex.player;

import android.content.Context;
import android.net.Uri;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.interfaces.IMedia;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * SMB browsing through libVLC itself — v14: a faithful mirror of VLC
 * Android's own browsing path (org.videolan.libvlc.util.MediaBrowser
 * + NetworkProvider/BrowserProvider in the cloned vlc-android source,
 * commit b34e21f), NOT another home-grown SMB stack.
 *
 * The 13 versions before this one all did the same thing differently
 * from VLC, and every one of them failed the same way: the share or
 * folder listing came back EMPTY even with the correct password, and
 * the native login dialog was NEVER raised (v13's diagnostics never
 * once showed "[native login dialog shown]"). The differences, found
 * by reading VLC's real code, were:
 *
 *  1. PARSE FLAGS. VLC browses with
 *       media.parseAsync(ParseNetwork | DoInteract, 0)
 *     (MediaBrowser.browse(), libvlcjni). v1–v13 used
 *       media.parseAsync(FetchNetwork, timeout)
 *     FetchNetwork only fetches meta/art over the network — it does
 *     not enumerate a directory — and without DoInteract libvlc never
 *     raises the login dialog at all. That is why every v13 attempt
 *     returned "empty share list" in ~1 s regardless of credentials:
 *     the parse never listed anything and never asked for a login.
 *     The native modules prove the dialog is the credential path:
 *     modules/access/smb2.c vlc_smb2_open() first tries guest / URL
 *     userinfo / --smb-user/--smb-pwd with NO dialog, then loops
 *       while (STATUS_DENIED && vlc_credential_get(..., "smb-user",
 *             "smb-pwd", SMB_LOGIN_DIALOG_TITLE, ...) == 0)
 *     and modules/access/dsm/access.c does the same with
 *     SMB1_LOGIN_DIALOG_TITLE; both call vlc_credential_store() on
 *     success. No DoInteract, no dialog, no login, empty list.
 *
 *  2. EVENT-DRIVEN SUB-ITEMS. VLC calls media.subItems() BEFORE
 *     parseAsync, attaches a MediaList.EventListener to it BEFORE
 *     parsing, and collects items as ItemAdded events stream in;
 *     EndReached ends the browse (BrowserProvider.filesFlow collects
 *     onMediaAdded and closes on onBrowseEnd). v1–v13 polled
 *     media.isParsed() and then read subItems() once, breaking 1.5 s
 *     after the parse flag flipped — a poll that can return an empty
 *     list before the (never actually started) listing delivers.
 *     Here, completion is signalled by EndReached, with
 *     Media.Event.ParsedChanged + a 1.5 s grace as the fallback, and
 *     a 30 s watchdog as the backstop. A completed parse that yields
 *     zero items is a GENUINE empty result — never a failure, never
 *     a reason to run another engine. That distinction (completion
 *     signalled by the event, not by item count) is what v12/v13 got
 *     wrong when they treated "empty list" as "auth failed".
 *
 *  3. ONE INSTANCE, CALLBACKS ONCE. VLC keeps ONE LibVLC instance
 *     for the whole app (VLCInstance) and registers its dialog
 *     callbacks ONCE at startup
 *       Dialog.setCallbacks(VLCInstance.getInstance(...), DialogDelegate)
 *     (AppSetupDelegate.kt) — never per-browse, never cleared.
 *     v1–v13 churned a static instance per (user, pass, mode, domain)
 *     key, releasing it under in-flight parses (the v11 crash), and
 *     cleared the callbacks with setCallbacks(lib, null) in a finally
 *     block after every browse. Here there is exactly one browsing
 *     instance, created once, whose key is only (Prefer SMB 1,
 *     network caching); credentials are NEVER part of the key, so a
 *     login can never be destroyed by a later browse.
 *
 *  4. CREDENTIALS VIA PER-MEDIA OPTIONS, DIALOG AS FALLBACK
 *     (3.7.8, 26 Dec 2026; before: native dialog only). The
 *     browse URI stays bare, but a known login now also rides
 *     as ":smb-user="/"smb-pwd=" media options
 *     (SmbClient.smbCredentialOptions), which
 *     vlc_credential_get reads before the dialog — removing
 *     the guest STATUS_ACCESS_DENIED tree-connect that
 *     preceded every authenticated share open in the 26 Dec
 *     device log. If the options are ever ignored, the dialog
 *     path below answers exactly as before.
 *     VLC passes NO --smb-user/--smb-pwd/--smb-domain options at all
 *     (VLCOptions.kt: only --smb-force-v1 when Prefer SMB 1 is on).
 *     The access modules read credentials in this order
 *     (vlc_credential_init from the URL, then vlc_credential_get):
 *     URL userinfo, --smb-user/--smb-pwd fallback, keystore, then
 *     the native login dialog. This class browses BARE smb:// URIs
 *     (no userinfo, no smb options) and lets the native dialog do
 *     the login — answered programmatically with the credentials the
 *     user already typed in OUR sign-in dialog, via
 *     postLogin(user, pass, store=true), exactly as VLC's own
 *     VlcLoginDialog does from its OK button. The dialog is answered
 *     AT MOST ONCE per browse: after a denial the native code
 *     re-raises the dialog, and answering the same (wrong) password
 *     again would loop forever — the second display is dismissed so
 *     the parse fails fast with a real auth error instead.
 *
 *  5. KEYSTORE. VLC passes --keystore + --keystore-file (VLCOptions.kt)
 *     so vlc_credential_store() has somewhere to persist the login
 *     (and vlc_credential_get can find it on the next browse without
 *     asking again). v1–v13 never passed --keystore, so even a
 *     successful postLogin(store=true) had nowhere to store. This
 *     class passes VLC's exact keystore options, pointed at the app's
 *     private keystore dir.
 *
 *  What is DELIBERATELY not copied from VLC: MediaBrowser also adds
 *  ":ignore-filetypes=<long list>" to every browse, which hides
 *  subtitle files (.srt/.ass/.ssa/.vtt) from listings. Our player
 *  relies on seeing those files (BrowserActivity.collectSubtitles
 *  finds the episode's .srt in the folder listing and attaches it as
 *  a slave), so the ignore option is left out on purpose.
 *
 *  browse() returns null ONLY when the parse never completed (could
 *  not start / watchdog); a completed parse returns the items, even
 *  when the list is empty. Callers must not treat empty as failure.
 */
public class VlcSmb  extends VlcSmbBrowseChunk {
    /** Width and height of the first video track, or null. */
    public static int[] videoDimensions(Context ctx, String uri, String user, String pass) {
        Parsed p = parseTracks(ctx, uri, user, pass, 8000);
        if (p == null || p.timedOut) return null;
        for (IMedia.Track t : p.tracks) {
            if (t != null && t.type == IMedia.Track.Type.Video) {
                IMedia.VideoTrack vt = (IMedia.VideoTrack) t;
                if (vt.width > 0 && vt.height > 0) return new int[]{vt.width, vt.height};
            }
        }
        return null;
    }

    /** 5.2: result of {@link #parseTracks}. */
    public static final class Parsed {
        public final IMedia.Track[] tracks;
        public final long durationMs;
        public final boolean timedOut;
        Parsed(IMedia.Track[] tracks, long durationMs, boolean timedOut) {
            this.tracks = tracks; this.durationMs = durationMs; this.timedOut = timedOut;
        }
    }

    /** Parses a local path or smb:// URI (login added here, answered to
     *  libVLC's login dialog from user/pass) and returns its tracks and
     *  duration; timedOut when the parse did not finish in time; null
     *  when it could not start. Shared by videoDimensions (thumbnails,
     *  Details) and module file details. */
    public static Parsed parseTracks(Context ctx, String uri,
                                     String user, String pass, long timeoutMs) {
        // Same lock as browse() (VlcSmbBrowseChunk.class), NOT
        // VlcSmb.class: both set the shared pendingUser/
        // pendingPass/dialogAnswered statics the dialog callback
        // reads, so a parse and a browse running concurrently
        // could answer each other's login dialog with the wrong
        // credentials. They were synchronized on different
        // monitors before (browse on the chunk class, this on
        // the subclass) and could genuinely overlap — thumbnail
        // parses run on a pool while the user opens a folder.
        synchronized (VlcSmbBrowseChunk.class) {
            return parseTracksLocked(ctx, uri, user, pass, timeoutMs);
        }
    }

    private static Parsed parseTracksLocked(Context ctx, String uri,
                                            String user, String pass, long timeoutMs) {
        boolean smb = uri != null && uri.startsWith("smb://");
        // L14: only a local absolute path (no dot segment) or
        // an smb:// URI may be parsed here — never an arbitrary
        // scheme a caller hands in (http/file/playlist SSRF
        // through the metadata path).
        boolean local = uri != null && uri.startsWith("/")
                && !NetworkGuard.hasDotSegment(uri);
        if (!smb && !local) return null;
        if (smb && NetworkGuard.hasDotSegment(uri)) return null;
        final String askedHost = smb ? DataWipe.normalizeHost(uri) : "";
        // 5.3: a computer name becomes its IP for libVLC.
        if (smb) uri = SmbHostResolver.ensureForVlc(uri);
        armPendingLogin(smb ? user : "", smb ? pass : "",
                smb ? DataWipe.normalizeHost(uri) : "", askedHost);
        LibVLC lib = lib(ctx);
        if (lib == null) {
            clearPendingLogin();
            return null;
        }
        Media media = null;
        try {
            // 3.7.8: bare URI + per-media credential options,
            // never password-in-URI userinfo (playUri here made
            // libVLC log "Password in a URI is DEPRECATED" twice
            // per preparsed episode, 26 Dec device log, and put
            // the login in every native log line). The dialog
            // callback (pendingUser/pendingPass above) remains
            // the fallback if the options are ignored.
            if (smb) {
                media = new Media(lib, Uri.parse(SmbClient.stripCredentials(uri)));
                for (String opt : SmbClient.smbCredentialOptions(user, pass)) {
                    media.addOption(opt);
                }
            }
            else if (uri.startsWith("/")) media = new Media(lib, uri);
            else media = new Media(lib, Uri.parse(uri));
            final CountDownLatch parsed = new CountDownLatch(1);
            media.setEventListener(new IMedia.EventListener() {
                @Override public void onEvent(IMedia.Event event) {
                    if (event != null && event.type == IMedia.Event.ParsedChanged) {
                        parsed.countDown();
                    }
                }
            });
            int flags = smb ? IMedia.Parse.ParseNetwork | IMedia.Parse.DoInteract
                            : IMedia.Parse.ParseLocal | IMedia.Parse.ParseNetwork;
            // Bound the NATIVE parse by the same deadline the
            // caller already imposes (was 0 = preparsing ran on
            // past our timeout/release, holding the SMB session
            // while the next episode's parse queued behind it).
            int nativeTimeout = (int) Math.max(0, Math.min(timeoutMs, Integer.MAX_VALUE));
            boolean started = media.parseAsync(flags, nativeTimeout);
            if (!started) return null;
            boolean done = false;
            try {
                done = parsed.await(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {}
            if (!done) return new Parsed(new IMedia.Track[0], 0, true);
            int n = 0;
            try { n = media.getTrackCount(); } catch (Exception ignored) {}
            // L14: a hostile file must not mint unbounded tracks.
            if (n > 128) n = 128;
            if (n < 0) n = 0;
            java.util.List<IMedia.Track> list = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) {
                try {
                    IMedia.Track t = media.getTrack(i);
                    if (t != null) list.add(t);
                } catch (Exception ignored) {}
            }
            long dur = 0;
            try { dur = media.getDuration(); } catch (Exception ignored) {}
            return new Parsed(list.toArray(new IMedia.Track[0]), dur, false);
        } catch (Throwable t) {
            // Metadata preparsing is non-essential (badge/details):
            // a JNI/linkage Error here must degrade to "no
            // badge", never crash the browsing screen.
            return null;
        } finally {
            try { if (media != null) media.setEventListener(null); } catch (Exception ignored) {}
            try { if (media != null) media.release(); } catch (Exception ignored) {}
            String resolvedHost = pendingHost;
            clearPendingLogin();
            if (smb && sessionOnlyHost(askedHost, resolvedHost)) {
                java.util.Set<String> hosts = new java.util.HashSet<>();
                if (!askedHost.isEmpty()) hosts.add(askedHost);
                if (resolvedHost != null && !resolvedHost.isEmpty())
                    hosts.add(resolvedHost);
                forgetStoredCredential(ctx, hosts, false);
            }
        }
    }


    /** 4.5.0: delete libVLC's stored credential for these hosts
     *  (forget a server / proven auth failure, see DataWipe) from
     *  the keystore file buildBrowseOptions points libVLC at.
     *  The file is one entry per line,
     *  "{protocol:BASE64,user:BASE64,server:BASE64,…}:SECRET_BASE64"
     *  (modules/keystore/file.c) — file_crypt encrypts only the
     *  secret, the key values are plain base64, so this host's
     *  SMB lines can be dropped and every other line kept
     *  byte-identical, with no change to browsing/playback for
     *  any other host. The rewrite holds the same exclusive file
     *  lock libVLC itself takes (flock in file_open), so it can
     *  never interleave with a native store/find. Returns entries
     *  removed; 0 when no keystore file/entry exists. */
    public static int forgetStoredCredential(Context ctx,
                                             java.util.Set<String> normalizedHosts) {
        return forgetStoredCredential(ctx, normalizedHosts, true);
    }

    /** clearState=false for the session-only purge inside a
     *  browse/parse: the caller still needs lastError /
     *  lastNativeDiagnosis from the attempt just finished. */
    static int forgetStoredCredential(Context ctx,
                                      java.util.Set<String> normalizedHosts,
                                      boolean clearState) {
        if (ctx == null || normalizedHosts == null || normalizedHosts.isEmpty()) {
            return 0;
        }
        // A browse of this host still in flight must not answer
        // the native dialog with the forgotten login afterwards.
        synchronized (VlcSmbBrowseChunk.class) {
            if (normalizedHosts.contains(pendingHost)) {
                clearPendingLogin();
            }
        }
        if (clearState) {
            lastError = "";
            lastNativeDiagnosis = "";
            lastDialogError = "";
        }
        File file = new File(ctx.getApplicationContext()
                .getDir("keystore", Context.MODE_PRIVATE), "file");
        if (!file.isFile()) return 0;
        java.io.RandomAccessFile raf = null;
        java.nio.channels.FileLock lock = null;
        try {
            raf = new java.io.RandomAccessFile(file, "rw");
            lock = raf.getChannel().lock();
            long len = raf.length();
            if (len <= 0 || len > 1024 * 1024) return 0;
            byte[] raw = new byte[(int) len];
            raf.readFully(raw);
            String text = new String(raw, "UTF-8");
            StringBuilder kept = new StringBuilder(text.length());
            int removed = 0;
            int start = 0;
            while (start < text.length()) {
                int nl = text.indexOf('\n', start);
                int end = nl < 0 ? text.length() : nl + 1;
                String line = text.substring(start, end);
                if (DataWipe.keystoreLineMatches(line, normalizedHosts)) {
                    removed++;
                } else {
                    kept.append(line);
                }
                start = end;
            }
            if (removed == 0) return 0;
            byte[] out = kept.toString().getBytes("UTF-8");
            raf.seek(0);
            raf.write(out);
            raf.setLength(out.length);
            raf.getChannel().force(true);
            return removed;
        } catch (Exception e) {
            NexLog.survived("forget libVLC keystore credential", e);
            return 0;
        } finally {
            try { if (lock != null) lock.release(); } catch (Exception ignored) {}
            try { if (raf != null) raf.close(); } catch (Exception ignored) {}
        }
    }

    protected static String lastSegment(String uri) {
        try {
            String s = uri;
            while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
            int slash = s.lastIndexOf('/');
            String seg = slash >= 0 ? s.substring(slash + 1) : s;
            return Uri.decode(seg);
        } catch (Exception e) {
            return uri;
        }
    }

    protected static String hostOf(String uri) {
        try {
            String rest = uri.substring("smb://".length());
            // Only an '@' BEFORE the first '/' is userinfo.
            int slash0 = rest.indexOf('/');
            int at = rest.indexOf('@');
            if (at >= 0 && (slash0 < 0 || at < slash0)) rest = rest.substring(at + 1);
            int slash = rest.indexOf('/');
            return slash >= 0 ? rest.substring(0, slash) : rest;
        } catch (Exception e) {
            return uri;
        }
    }

    protected static String friendly(Exception e) {
        String m = e.getMessage();
        if (m == null) m = e.toString();
        String low = m.toLowerCase();
        if (low.contains("denied") || low.contains("logon") || low.contains("auth") || low.contains("STATUS_LOGON_FAILURE") || low.contains("access denied")) {
            return "Access denied — check the username and password for this server.";
        }
        if (low.contains("refused") || low.contains("timed out") || low.contains("timeout") || low.contains("unreachable") || low.contains("no route")) {
            return "Could not reach the server — check it is on and on the same Wi-Fi.";
        }
        return m.length() > 120 ? m.substring(0, 120) : m;
    }
}
