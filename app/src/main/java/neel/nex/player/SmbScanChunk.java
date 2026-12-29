package neel.nex.player;

import android.content.Context;
import android.net.DhcpInfo;
import android.net.wifi.WifiManager;
import android.os.Looper;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jcifs.CIFSContext;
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
abstract class SmbScanChunk extends SmbStateChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void discoverMdns(Context ctx, final Map<String, SmbServer> found);
    protected abstract String resolveName(String ip);
    protected abstract String resolveNameToIp(String name);
    protected abstract CIFSContext refreshBaseContext();
    protected SmbScanChunk(boolean preferSmb1, String signingMode,
                      android.content.Context appCtx) {
        super(preferSmb1, signingMode, appCtx);
    }
    protected CIFSContext awaitContext() {
        CIFSContext c = baseCtx;
        if (c == null && contextReady.getCount() > 0) {
            if (Looper.myLooper() == Looper.getMainLooper()) return null;
            try {
                contextReady.await(CONTEXT_WAIT_MS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        // Still building after the bounded wait: stay bounded.
        // Refreshing would block on contextLock behind the stuck
        // initial build, turning a 10 s wait into a hang.
        if (baseCtx == null && contextReady.getCount() > 0) return null;
        // Next-connection semantics: if the signing mode changed
        // since this client was built, rebuild the base context
        // before handing it out (no-op when unchanged / no ctx).
        if (appCtx == null) return baseCtx;
        return refreshBaseContext();
    }

    protected CIFSContext ctxFor(String user, String pass) {
        return ctxForDomain("", user, pass);
    }

    protected CIFSContext ctxForDomain(String domain, String user, String pass) {
        // v1.7: waits (bounded, off the UI thread) for the background
        // construction — a caller must never get a half-started null.
        CIFSContext base = awaitContext();
        if (base == null) return null;
        if (user != null && !user.isEmpty()) {
            return base.withCredentials(new NtlmPasswordAuthenticator(domain == null ? "" : domain, user, pass == null ? "" : pass));
        }
        return base;
    }

    /** A host name the server itself emits, or null. Only printable ASCII
     *  letters/digits/space/dash/underscore/dot are allowed — anything else
     *  (control bytes, 0xFF, replacement chars) means the bytes were
     *  mis-parsed and the name must be discarded, never shown. */
    public static String sanitizeHostName(String raw) {
        if (raw == null) return null;
        // Reject outright if ANY byte is non-printable ASCII: a real
        // NetBIOS name is pure printable ASCII + space padding. Stripping
        // bad bytes would "clean" a misaligned window into a fake name
        // (e.g. "OUP" + suffix bytes -> "OUPLAP"); reject it instead.
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c < 0x20 || c > 0x7e) return null;
        }
        String t = raw.trim();
        // Collapse internal whitespace, drop trailing/leading dots.
        t = t.replaceAll("\s+", " ").trim();
        if (t.length() < 2 || t.length() > 15) return null;
        if (!t.matches("[A-Za-z0-9][A-Za-z0-9 ._-]*")) return null;
        // Must contain at least one letter — a name of only digits/punct is not a hostname.
        if (!t.matches(".*[A-Za-z].*")) return null;
        return t;
    }

    // ------------------------------------------------- URI userinfo (v9)

    /** RFC 3986 percent-encode for URI userinfo — VLC's credential
     *  path. Encodes every byte except unreserved A-Za-z0-9-._~ — in
     *  particular ':' -> %3A, '%' -> %25, ')' -> %29, '@' -> %40,
     *  '/' -> %2F, '?' -> %3F, '#' -> %23, '+' -> %2B, ' ' -> %20.
     *  NEVER use java.net.URLEncoder here: it is form-encoding
     *  (space -> '+'), which is wrong for URIs. The value is never
     *  trimmed, split or altered — only percent-encoded, byte by byte
     *  over UTF-8. The FIRST ':' separating user from pass is added by
     *  playUri itself, so a ':' inside the password is %3A and can
     *  never be mistaken for the separator. */
    public static String encodeUserinfo(String s) {
        if (s == null) return "";
        try {
            byte[] bytes = s.getBytes("UTF-8");
            StringBuilder out = new StringBuilder(bytes.length);
            for (byte b : bytes) {
                int v = b & 0xff;
                boolean unreserved = (v >= 'A' && v <= 'Z') || (v >= 'a' && v <= 'z')
                        || (v >= '0' && v <= '9') || v == '-' || v == '.' || v == '_' || v == '~';
                if (unreserved) {
                    out.append((char) v);
                } else {
                    out.append('%');
                    out.append("0123456789ABCDEF".charAt((v >> 4) & 0xf));
                    out.append("0123456789ABCDEF".charAt(v & 0xf));
                }
            }
            return out.toString();
        } catch (Exception e) {
            return s;
        }
    }

    /** Percent-decode a URI userinfo component: ONLY %XX sequences
     *  are decoded. URLDecoder.decode is WRONG here — it turns '+'
     *  into a space, which would corrupt a password containing '+'. */
    public static String decodeUserinfo(String s) {
        if (s == null) return "";
        try {
            byte[] bytes = s.getBytes("UTF-8");
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(bytes.length);
            for (int i = 0; i < bytes.length; i++) {
                int b = bytes[i] & 0xff;
                if (b == '%' && i + 2 < bytes.length) {
                    int hi = Character.digit((char) bytes[i + 1], 16);
                    int lo = Character.digit((char) bytes[i + 2], 16);
                    if (hi >= 0 && lo >= 0) {
                        out.write((hi << 4) | lo);
                        i += 2;
                        continue;
                    }
                }
                out.write(b);
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    /** Index of the userinfo '@' in the part after "smb://", or -1.
     *  Only an '@' BEFORE the first '/' is userinfo — an '@' later in
     *  the path is part of a filename and must never be treated as a
     *  credential separator (the old lastIndexOf('@') did exactly
     *  that to filenames containing '@'). */
    protected static int userinfoAt(String rest) {
        int slash = rest.indexOf('/');
        int at = rest.indexOf('@');
        if (at >= 0 && (slash < 0 || at < slash)) return at;
        return -1;
    }

    // ---------------------------------------------------------------- scan

    /** Discover SMB servers on the LAN (NetBIOS browse). May return empty on some networks. */
    public List<String> listServers() {
        List<String> out = new ArrayList<>();
        // v1.7: waits (bounded, off the UI thread) for the background
        // construction instead of returning empty while it starts.
        CIFSContext ctx = awaitContext();
        if (ctx == null) return out;
        try {
            SmbFile root = new SmbFile("smb://", ctx);
            SmbFile[] files = root.listFiles();
            if (files != null) {
                for (SmbFile f : files) {
                    if (out.size() >= 64) break; // hostile browse cap
                    String name = f.getName().replace("/", "");
                    if (!name.isEmpty()) out.add(name);
                }
            }
        } catch (Exception ignored) {
            // NetBIOS browsing is often blocked; manual entry still works.
        }
        return out;
    }

    /**
     * Real server discovery, the way stock VLC finds the home router/a Windows PC:
     *  - scan the phone's Wi-Fi subnet for port 445 (SMB), 48 threads;
     *  - the Wi-Fi gateway first (the gateway IS the router on any network);
     *  - mDNS _smb._tcp discovery as a supplement;
     *  - NetBIOS browse as a supplement (names only, resolved if possible).
     * Returns servers with a display name when one is known, else the IP.
     * v2.5.6: no fixed router address anywhere — the gateway comes from
     * this network's own DHCP info, and the sort is the shared
     * compareServers() (last-used first, then alphabetical).
     */
    /** One full scan and whether it PROVED absence: complete
     *  only when a subnet was swept, the sweep finished inside
     *  its bound, and the subnet did not change under it. Only
     *  a complete scan may prune discovered servers / overwrite
     *  the discovery cache; an incomplete one merges with what
     *  was already known instead. */
    public static final class ScanResult {
        public final List<SmbServer> servers;
        public final boolean complete;
        ScanResult(List<SmbServer> servers, boolean complete) {
            this.servers = servers;
            this.complete = complete;
        }
    }

    /** Pure completeness rule. Tested. */
    public static boolean scanComplete(String subnetBefore, String subnetAfter,
                                       boolean sweepFinished) {
        return sweepFinished && subnetBefore != null
                && subnetBefore.equals(subnetAfter);
    }

    public List<SmbServer> scanServers(Context ctx) {
        return scanServersResult(ctx).servers;
    }

    public ScanResult scanServersResult(Context ctx) {
        final Map<String, SmbServer> found = Collections.synchronizedMap(new HashMap<String, SmbServer>());
        String subnetBase = scanSubnetBase(ctx);
        final List<String> candidates = new ArrayList<>();
        // The gateway first — it is the router on whatever network this is.
        String gateway = gatewayIp(ctx);
        if (gateway != null) candidates.add(gateway);
        if (subnetBase != null) {
            for (int i = 1; i <= 254; i++) {
                String ip = subnetBase + i;
                if (!candidates.contains(ip)) candidates.add(ip);
            }
        }

        // 1) Port-445 sweep.
        // v1.0 FINAL: 16 probe threads, was 48. Each thread holds a
        // socket + a full thread stack; 48 of them at once is pure
        // overhead on a 2 GB TV for a 300 ms probe. Worst case is
        // unchanged in practice: 254 hosts x 300 ms / 16 threads is
        // ~4.8 s, inside the 12 s awaitTermination below (a host that
        // refuses answers in milliseconds, not 300 ms). Same hosts
        // probed, same timeout, same result — only the thread count.
        ExecutorService pool = Executors.newFixedThreadPool(16);
        for (final String ip : candidates) {
            pool.execute(new Runnable() {
                @Override public void run() {
                    if (isSmbPortOpen(ip, 300)) {
                        found.put(ip, new SmbServer(resolveName(ip), ip));
                    }
                }
            });
        }
        pool.shutdown();
        boolean sweepFinished = false;
        try {
            sweepFinished = pool.awaitTermination(12, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        // A sweep that timed out proves nothing about the hosts
        // it never reached: stop the stragglers and report
        // incomplete, so the caller merges instead of pruning.
        if (!sweepFinished) pool.shutdownNow();

        // 2) mDNS _smb._tcp (runs in parallel, ~4 s).
        try { discoverMdns(ctx, found); } catch (Exception e) { NexLog.survived("mDNS discovery", e); }

        // 3) NetBIOS browse supplement (names only, capped: a
        // hostile browse answer must not loop resolveNameToIp
        // unboundedly).
        int netbiosSeen = 0;
        for (String name : listServers()) {
            if (++netbiosSeen > 64) break;
            boolean known = false;
            java.util.List<SmbServer> snapshot;
            synchronized (found) { snapshot = new ArrayList<>(found.values()); }
            for (SmbServer s : snapshot) {
                if (s.name.equalsIgnoreCase(name)) { known = true; break; }
            }
            if (!known) {
                String ip = resolveNameToIp(name);
                // M7: only a private-LAN address may be listed
                // from discovery. A name that resolves public
                // is dropped; an unresolved plain NetBIOS name
                // stays a name row (never probed, no saved
                // login is keyed by it without a user tap).
                if (ip != null && DlnaClient.isPrivateV4(ip)) {
                    found.put(ip, new SmbServer(name, ip));
                } else if (ip == null && sanitizeHostName(name) != null) {
                    found.put(name, new SmbServer(name, name));
                }
            }
        }

        List<SmbServer> out;
        synchronized (found) { out = new ArrayList<>(found.values()); }
        final String preferred = new Prefs(ctx).preferredServer();
        Collections.sort(out, new Comparator<SmbServer>() {
            @Override public int compare(SmbServer a, SmbServer b) {
                return compareServers(a, b, preferred);
            }
        });
        // Subnet snapshot AFTER the sweep: a network change
        // mid-scan makes absence on the old subnet prove
        // nothing about the new one.
        boolean complete = scanComplete(subnetBase, scanSubnetBase(ctx),
                sweepFinished);
        return new ScanResult(out, complete);
    }

    /** ONE shared server sort, used by scanServers(), cacheServers()
     *  and scanServersQuick() — v2.5.6: the three copies each pinned a
     *  hardcoded router address to the top. Now: the last-used server
     *  first (remembered from real use in Prefs), then alphabetical
     *  by name. No address is written in code anywhere. */
    protected static int compareServers(SmbServer a, SmbServer b, String preferred) {
        if (preferred != null && !preferred.isEmpty()) {
            if (a.address.equals(preferred)) return -1;
            if (b.address.equals(preferred)) return 1;
        }
        return a.name.compareToIgnoreCase(b.name);
    }

    // ------------------------------------------- fast discovery (v10)
    //
    // The user's complaint about v9: "smb search is flawless [in VLC],
    // but this one scan's, and takes hell lotta time." He also asked
    // whether an SMB package is even in the app. YES — there are TWO
    // SMB stacks in the app (JCIFS-ng 2.1.10 + libVLC's built-in
    // libsmb2/libdsm); nothing is missing. The slowness is the scan
    // DESIGN: a full /24 port-445 sweep (254 hosts) + 4 s mDNS wait +
    // 800 ms settle + NetBIOS browse, every time, blocking the list
    // until it all finishes (~10–12 s). Stock VLC instead listens for
    // server announcements (mDNS/NetBIOS) and shows servers as they
    // arrive — known servers appear instantly. v10 copies that shape:
    //  (a) remembered servers are shown IMMEDIATELY (cached in Prefs);
    //  (b) known hosts (the Wi-Fi gateway + cached IPs) are
    //      fast-probed in parallel (<1 s);
    //  (c) the full sweep + mDNS run in the BACKGROUND and merge new
    //      servers in as they are found, instead of blocking the list.

    /** How long a remembered-server list stays instant-display
     *  fresh without a complete scan re-proving it. Saved logins
     *  are separate and never expire. */
    static final long CACHED_SERVERS_TTL_MS = 30L * 24 * 60 * 60_000L;

    /** Pure freshness rule. Tested. An unstamped cache (written
     *  before timestamps existed) counts as fresh once — the
     *  next complete scan stamps it; expiring it on update
     *  would blank phase-1 for every existing install. */
    public static boolean cachedServersFresh(long stampMs, long nowMs) {
        return stampMs <= 0
                || SmbHostResolver.isFresh(stampMs, nowMs, CACHED_SERVERS_TTL_MS);
    }

    /** Servers remembered from earlier scans ("name|ip" in Prefs). */
    public static List<SmbServer> cachedServers(Context ctx) {
        List<SmbServer> out = new ArrayList<>();
        try {
            Prefs prefs = new Prefs(ctx);
            if (!cachedServersFresh(prefs.cachedServersAt(),
                    System.currentTimeMillis())) {
                return out; // stale memory: rediscover, don't resurrect
            }
            for (String e : prefs.cachedServers()) {
                if (out.size() >= 32) break; // cache cap on read
                String[] p = e.split("\\|", -1);
                if (p.length < 2) continue;
                String addr = p[1].trim();
                // M7: validate on read — a poisoned/stale cache
                // entry must not point probes or a saved-login
                // tap at a public or URI-structured address.
                boolean okAddr = DlnaClient.isPrivateV4(addr)
                        || NetworkGuard.isPrivateIpv6(addr)
                        || (sanitizeHostName(addr) != null
                                && NetworkGuard.validHostname(addr));
                if (!okAddr) continue;
                String name = NetworkGuard.capDisplay(p[0], 64);
                if (name.isEmpty()) name = addr;
                boolean dup = false;
                for (SmbServer existing : out)
                    if (existing.address.equalsIgnoreCase(addr)) { dup = true; break; }
                if (!dup) out.add(new SmbServer(name, addr));
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** True when a full scan can sweep a subnet (Wi-Fi DHCP, or
     *  Ethernet default route on a /24). Only then can a scan be
     *  authoritative for discovered servers: without a subnet
     *  the sweep probes nothing, so absence proves nothing and
     *  nothing is pruned. */
    public static boolean hasScanSubnet(Context ctx) {
        return scanSubnetBase(ctx) != null;
    }

    /** Display list after a completed scan: live results plus every
     *  saved host (saved servers are never auto-deleted by a scan).
     *  Deduped by normalized ADDRESS only — a live row's name is
     *  attacker-controlled (any LAN device can call itself the
     *  saved server's name), so a name match must never suppress
     *  the saved row: on a name collision BOTH rows show, and the
     *  saved one keeps its saved login. Live rows are deduped by
     *  address too (first wins). Cached/quick results are NOT
     *  merged here — a discovered server the full scan no longer
     *  finds is stale and drops out instead of living forever. */
    public static List<SmbServer> mergeLiveAndSaved(
            List<SmbServer> live, Set<String> savedHosts) {
        List<SmbServer> out = new ArrayList<>();
        Set<String> seenAddresses = new HashSet<>();
        if (live != null) {
            for (SmbServer s : live) {
                if (s == null) continue;
                String addr = DataWipe.normalizeHost(s.address);
                if (!addr.isEmpty() && !seenAddresses.add(addr)) continue;
                out.add(s);
            }
        }
        if (savedHosts != null) {
            for (String host : savedHosts) {
                if (host == null || host.isEmpty()) continue;
                String addr = DataWipe.normalizeHost(host);
                if (!addr.isEmpty() && seenAddresses.contains(addr)) continue;
                if (!addr.isEmpty()) seenAddresses.add(addr);
                out.add(new SmbServer(host, host));
            }
        }
        return out;
    }

    /** Remember servers for instant display next time (max 10, last-used first). */
    public static void cacheServers(Context ctx, List<SmbServer> servers) {
        cacheServers(ctx, servers, true);
    }

    /** @param refreshStamp true only when a COMPLETE scan proved
     *  this list. An incomplete/no-subnet merge writes the list
     *  back without refreshing the stamp, so remembered servers
     *  still expire instead of being re-cached forever. */
    public static void cacheServers(Context ctx, List<SmbServer> servers,
                                    boolean refreshStamp) {
        try {
            Set<String> set = new HashSet<>();
            List<SmbServer> sorted = new ArrayList<>(servers);
            Prefs prefs = new Prefs(ctx);
            final String preferred = prefs.preferredServer();
            Collections.sort(sorted, new Comparator<SmbServer>() {
                @Override public int compare(SmbServer a, SmbServer b) {
                    return compareServers(a, b, preferred);
                }
            });
            for (SmbServer s : sorted) {
                if (set.size() >= 10) break;
                if (s == null || s.address == null) continue;
                String addr = s.address.trim();
                boolean okAddr = DlnaClient.isPrivateV4(addr)
                        || NetworkGuard.isPrivateIpv6(addr)
                        || (sanitizeHostName(addr) != null
                                && NetworkGuard.validHostname(addr));
                if (!okAddr) continue;
                // '|'/'\n' in a name would corrupt the cache
                // record format on the next read.
                String name = NetworkGuard.capDisplay(s.name, 64)
                        .replace('|', ' ');
                set.add((name.isEmpty() ? addr : name) + "|" + addr);
            }
            prefs.setCachedServers(set);
            if (refreshStamp) {
                prefs.setCachedServersAt(System.currentTimeMillis());
            }
        } catch (Exception ignored) {}
    }

    /** Remove one discovered (unsaved) server from the discovery
     *  cache — the manual escape for a stale row, including on a
     *  network where no subnet sweep can prune it. A later scan
     *  that finds it live will show it again; saved logins and
     *  all other stored data are untouched. */
    public static void removeCachedServer(Context ctx, SmbServer server) {
        if (server == null) return;
        final String addr = DataWipe.normalizeHost(server.address);
        final String name = DataWipe.normalizeHost(server.name);
        try {
            new Prefs(ctx).removeCachedServersMatching(
                    new DataWipe.KeyMatcher() {
                        @Override public boolean matches(String key) {
                            String k = DataWipe.normalizeHost(key);
                            // C20: address identity only; a name
                            // match alone could remove a distinct
                            // same-named server. Name counts only
                            // for unresolved rows (address == name).
                            return !k.isEmpty() && (k.equals(addr)
                                    || (addr.equals(name) && k.equals(name)));
                        }
                    });
        } catch (Exception ignored) {}
    }

    /** Phase 1 of discovery: cached servers + a fast parallel probe of
     *  the known hosts only (the Wi-Fi gateway first, then every
     *  cached IP). Target: under 1 second to show known servers. The
     *  full sweep (scanServers) still runs afterwards in the background
     *  and merges anything new. v2.5.6: the gateway comes from this
     *  network's DHCP info — no fixed address is probed. */
    public List<SmbServer> scanServersQuick(Context ctx) {
        final Map<String, SmbServer> found = Collections.synchronizedMap(new HashMap<String, SmbServer>());
        List<String> hosts = new ArrayList<>();
        String gateway = gatewayIp(ctx);
        if (gateway != null) hosts.add(gateway);
        for (SmbServer s : cachedServers(ctx)) {
            if (!hosts.contains(s.address)) hosts.add(s.address);
        }
        // No gateway and no cache (e.g. Ethernet first run):
        // newFixedThreadPool(0) throws and killed the scan
        // thread, leaving "Scanning…" forever.
        if (hosts.isEmpty()) return new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(hosts.size(), 8));
        for (final String ip : hosts) {
            pool.execute(new Runnable() {
                @Override public void run() {
                    if (isSmbPortOpen(ip, 300)) {
                        found.put(ip, new SmbServer(resolveName(ip), ip));
                    }
                }
            });
        }
        pool.shutdown();
        try {
            if (!pool.awaitTermination(2, TimeUnit.SECONDS)) pool.shutdownNow();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            pool.shutdownNow();
        }
        // Any cached server that did not answer the fast probe is still
        // shown (marked by its cached name) — it may just be asleep or
        // slow; the background full scan will confirm or drop it.
        for (SmbServer s : cachedServers(ctx)) {
            if (!found.containsKey(s.address)) found.put(s.address, s);
        }
        List<SmbServer> out;
        synchronized (found) { out = new ArrayList<>(found.values()); }
        final String preferred = new Prefs(ctx).preferredServer();
        Collections.sort(out, new Comparator<SmbServer>() {
            @Override public int compare(SmbServer a, SmbServer b) {
                return compareServers(a, b, preferred);
            }
        });
        return out;
    }

    protected static boolean isSmbPortOpen(String ip, int timeoutMs) {
        // M7: discovery probes private LAN addresses only —
        // never a public/CGNAT address from DHCP, cache or mDNS.
        if (!DlnaClient.isPrivateV4(ip)) return false;
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(ip, 445), timeoutMs);
            return true;
        } catch (Exception ignored) {
            return false;
        } finally {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    /** "the router's subnet " for the current Wi-Fi network, or null if unknown. */
    protected static String wifiSubnetBase(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return null;
            DhcpInfo d = wm.getDhcpInfo();
            if (d == null || d.ipAddress == 0) return null;
            int ip = d.ipAddress;
            String full = (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "."
                    + ((ip >> 16) & 0xff) + "." + ((ip >> 24) & 0xff);
            // M7: sweep only a private-LAN subnet. On a
            // public/CGNAT Wi-Fi address there is no LAN to
            // discover and a 254-host sweep would probe the
            // carrier/ISP network.
            if (!DlnaClient.isPrivateV4(full)) return null;
            // C4: honour the DHCP netmask. Wider than /24: a /24
            // sweep cannot prove absence, so no authoritative
            // subnet (discovery still runs via gateway/mDNS/
            // NetBIOS and merges, never prunes). Narrower than
            // /24: the /24 slice still contains the whole subnet,
            // so absence inside it is proven (extra probes are
            // private-LAN only and simply do not answer).
            if (d.netmask != 0) {
                int prefix = Integer.bitCount(d.netmask);
                if (prefix < 24) return null;
            }
            // /24 slice (the home default and almost every home router).
            return (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "." + ((ip >> 16) & 0xff) + ".";
        } catch (Exception ignored) {
            return null;
        }
    }

    /** The gateway for the current network — the router on
     *  whatever network this is, discovered from this network's
     *  own DHCP info (Wi-Fi) or Ethernet default route. */
    protected static String gatewayIp(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                DhcpInfo d = wm.getDhcpInfo();
                if (d != null && d.gateway != 0) {
                    int g = d.gateway;
                    String gw = (g & 0xff) + "." + ((g >> 8) & 0xff) + "."
                            + ((g >> 16) & 0xff) + "." + ((g >> 24) & 0xff);
                    // M7: a non-private gateway is not a LAN
                    // server candidate (carrier/CGNAT route).
                    if (DlnaClient.isPrivateV4(gw)) return gw;
                    return ethernetGateway(ctx);
                }
            }
        } catch (Exception ignored) {}
        return ethernetGateway(ctx);
    }

    /** Subnet base a full scan may sweep: Wi-Fi DHCP first, else
     *  an Ethernet default route. Ethernet used to have no sweep
     *  at all, so discovered servers there were never pruned and
     *  were re-cached forever. */
    protected static String scanSubnetBase(Context ctx) {
        String wifi = wifiSubnetBase(ctx);
        if (wifi != null) return wifi;
        String gw = ethernetGateway(ctx);
        if (gw == null) return null;
        int dot = gw.lastIndexOf('.');
        return dot > 0 ? gw.substring(0, dot + 1) : null;
    }

    /** Default-route gateway ONLY on an Ethernet transport with
     *  a private IPv4 /24 link address. The transport + prefix
     *  checks are the safety: on mobile data the default route
     *  is the carrier's, and sweeping/pruning against it would
     *  probe a network that is not the user's LAN; on a wider
     *  prefix a /24 sweep would miss hosts and prune wrongly. */
    private static String ethernetGateway(Context ctx) {
        try {
            if (android.os.Build.VERSION.SDK_INT < 23) return null;
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    ctx.getApplicationContext().getSystemService(
                            Context.CONNECTIVITY_SERVICE);
            if (cm == null) return null;
            android.net.Network n = cm.getActiveNetwork();
            if (n == null) return null;
            android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps == null || !caps.hasTransport(
                    android.net.NetworkCapabilities.TRANSPORT_ETHERNET)) {
                return null;
            }
            android.net.LinkProperties lp = cm.getLinkProperties(n);
            if (lp == null) return null;
            boolean prefix24 = false;
            for (android.net.LinkAddress la : lp.getLinkAddresses()) {
                java.net.InetAddress a = la.getAddress();
                if (a instanceof java.net.Inet4Address
                        && la.getPrefixLength() == 24
                        && DlnaClient.isPrivateV4(a.getHostAddress())) {
                    prefix24 = true;
                }
            }
            if (!prefix24) return null;
            for (android.net.RouteInfo r : lp.getRoutes()) {
                if (r.isDefaultRoute() && r.getGateway() != null) {
                    String g = r.getGateway().getHostAddress();
                    if (g != null && DlnaClient.isPrivateV4(g)) return g;
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** NBNS (NetBIOS name service) results, cached per IP.
     *  TTL-bound: a DHCP-reassigned address must not keep the
     *  previous device's name for the whole session. */
    protected static final Map<String, String> NAME_CACHE = Collections.synchronizedMap(new HashMap<String, String>());
    private static final Map<String, Long> NAME_CACHE_AT =
            Collections.synchronizedMap(new HashMap<String, Long>());
    static final long NAME_CACHE_TTL_MS = 10 * 60_000L;

    protected static String cachedName(String key) {
        String name = NAME_CACHE.get(key);
        if (name == null) return null;
        Long at = NAME_CACHE_AT.get(key);
        if (at == null || !SmbHostResolver.isFresh(
                at, System.currentTimeMillis(), NAME_CACHE_TTL_MS)) {
            NAME_CACHE.remove(key);
            NAME_CACHE_AT.remove(key);
            return null;
        }
        return name;
    }

    protected static void rememberName(String key, String name) {
        synchronized (NAME_CACHE) {
            // Bounded like the other session caches.
            if (NAME_CACHE.size() > 512) {
                NAME_CACHE.clear();
                NAME_CACHE_AT.clear();
            }
            NAME_CACHE.put(key, name);
            NAME_CACHE_AT.put(key, System.currentTimeMillis());
        }
    }

    /** 4.5.0: drop cached display names for these hosts (forget a
     *  server, see DataWipe) — by address key and by cached name,
     *  so the forgotten server is not even labelled from cache.
     *  Discovery itself is untouched; a fresh scan re-resolves. */
    public static void purgeCachedNames(java.util.Set<String> normalizedHosts) {
        if (normalizedHosts == null || normalizedHosts.isEmpty()) return;
        synchronized (NAME_CACHE) {
            java.util.Iterator<java.util.Map.Entry<String, String>> it =
                    NAME_CACHE.entrySet().iterator();
            while (it.hasNext()) {
                java.util.Map.Entry<String, String> e = it.next();
                if (normalizedHosts.contains(DataWipe.normalizeHost(e.getKey()))
                        || normalizedHosts.contains(DataWipe.normalizeHost(e.getValue()))) {
                    NAME_CACHE_AT.remove(e.getKey());
                    it.remove();
                }
            }
        }
    }

    /** 4.5.0: Settings > Clear cache — every cached display name. */
    public static void clearCachedNames() {
        NAME_CACHE.clear();
        NAME_CACHE_AT.clear();
    }

    /**
     * Best-effort display name for an IP — the name the server itself
     * emits. Order: NBNS node-status query (what Windows/Samba answer
     * with — this is how stock VLC shows a Windows PC / the home router), then reverse
     * DNS, then the IP itself. Never returns a bare IP when a name is
     * available. v2.5.6: the hardcoded "TR3000" label for one address
     * is gone — a name is only ever discovered, never invented.
     *
     * v3: v2's resolveName() only labelled the router's address as "Router" and
     * relied on JCIFS getByName(ip), which does a plain DNS lookup and
     * returns the IP itself on a home LAN — so the router's address09 showed
     * as a bare IP even though the a Windows PC emits its hostname.
     */
}
