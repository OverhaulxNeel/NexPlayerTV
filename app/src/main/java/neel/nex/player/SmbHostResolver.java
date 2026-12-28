package neel.nex.player;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/** 5.3: libVLC's SMB code (libsmb2 / libdsm) can't look up Windows
 *  computer names on Android ("Can not resolv into IPv4/v6"), so a
 *  server added by name never lists or plays. The host looks the name
 *  up itself (NetBIOS through jcifs, then DNS) and swaps it for the
 *  IPv4 address only where an smb:// address is handed to libVLC; what
 *  libVLC returns is swapped back, so history, saved logins and Forget
 *  stay keyed by the name. Only private LAN answers are used. */
final class SmbHostResolver {
    interface Lookup { String ipv4For(String name); }

    /** Set by SmbClient (jcifs NetBIOS + DNS); null = cache only. */
    static volatile Lookup lookup;

    private static final ConcurrentHashMap<String, String> CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> CACHE_AT = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> MISSES = new ConcurrentHashMap<>();
    /** A name->IP answer is only trusted briefly: DHCP can hand
     *  the address to a different device, and a stale answer
     *  would send the login there. Misses expire sooner so a
     *  server that comes up is found without an app restart. */
    static final long CACHE_TTL_MS = 5 * 60_000L;
    static final long MISS_TTL_MS = 60_000L;

    /** Pure TTL check. Tested. */
    static boolean isFresh(long atMs, long nowMs, long ttlMs) {
        return atMs > 0 && nowMs >= atMs && nowMs - atMs < ttlMs;
    }

    private static String freshIp(String key) {
        String ip = CACHE.get(key);
        if (ip == null) return null;
        Long at = CACHE_AT.get(key);
        if (at == null || !isFresh(at, System.currentTimeMillis(), CACHE_TTL_MS)) {
            CACHE.remove(key);
            CACHE_AT.remove(key);
            return null;
        }
        return ip;
    }

    // Hoisted: checked on every browse/parse host swap.
    private static final java.util.regex.Pattern IPV4 =
            java.util.regex.Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    private SmbHostResolver() {}

    static void remember(String name, String ip) {
        if (name == null || ip == null || !isPrivateV4(ip)) return;
        // Bounded like the other session caches.
        if (CACHE.size() > 512) { CACHE.clear(); CACHE_AT.clear(); }
        String key = name.toLowerCase(Locale.ROOT);
        CACHE.put(key, ip);
        CACHE_AT.put(key, System.currentTimeMillis());
        MISSES.remove(key);
    }

    static void clear() {
        CACHE.clear();
        CACHE_AT.clear();
        MISSES.clear();
    }

    /** Forget a server: drop every cached answer/miss naming it
     *  (by name key or by resolved address), so a forgotten
     *  server's name cannot keep resolving from cache. */
    static void purge(java.util.Set<String> normalizedHosts) {
        if (normalizedHosts == null || normalizedHosts.isEmpty()) return;
        for (java.util.Map.Entry<String, String> e : CACHE.entrySet()) {
            if (normalizedHosts.contains(DataWipe.normalizeHost(e.getKey()))
                    || normalizedHosts.contains(DataWipe.normalizeHost(e.getValue()))) {
                CACHE.remove(e.getKey());
                CACHE_AT.remove(e.getKey());
            }
        }
        for (String key : MISSES.keySet()) {
            if (normalizedHosts.contains(DataWipe.normalizeHost(key))) {
                MISSES.remove(key);
            }
        }
    }

    /** Fresh cached IP for a name, or null. Alias evidence for
     *  the browse sub-item validator: name and IP are the same
     *  server only when a lookup proved it recently. */
    static String cachedIp(String name) {
        if (name == null || name.isEmpty()) return null;
        return freshIp(name.toLowerCase(Locale.ROOT));
    }

    /** host or host:port or [v6]: an address, not a name. */
    static boolean isIpLiteral(String host) {
        if (host == null || host.isEmpty()) return false;
        if (host.startsWith("[")) return true;
        String h = host;
        int colon = h.indexOf(':');
        if (colon >= 0) h = h.substring(0, colon);
        return IPV4.matcher(h).matches();
    }

    static boolean isPrivateV4(String ip) {
        // One shared check with the DLNA gate (DlnaClient):
        // octets above 255 are not an address, and a
        // leading-zero octet is refused rather than
        // decimal-parsed (octal-reading resolver risk).
        return DlnaClient.isPrivateV4(ip);
    }

    /** Dotted-quad shape with every octet <= 255. */
    private static boolean validV4(String ip) {
        if (ip == null || !IPV4.matcher(ip).matches()) return false;
        for (String octet : ip.split("\\.")) {
            if (Integer.parseInt(octet) > 255) return false;
        }
        return true;
    }

    /** [start, end) of the host (without port) in an smb:// address, or null. */
    private static int[] hostSpan(String uri) {
        if (uri == null || !uri.regionMatches(true, 0, "smb://", 0, 6)) return null;
        int start = 6;
        int slash = uri.indexOf('/', start);
        int authEnd = slash < 0 ? uri.length() : slash;
        int at = uri.lastIndexOf('@', authEnd - 1);
        if (at >= start) start = at + 1;
        if (start < uri.length() && uri.charAt(start) == '[') return null; // IPv6 literal
        int end = start;
        while (end < authEnd && uri.charAt(end) != ':') end++;
        return end > start ? new int[]{start, end} : null;
    }

    /** The address with a known name swapped for its IP; else as given.
     *  No network: safe on the main thread. */
    static String toVlc(String uri) {
        int[] s = hostSpan(uri);
        if (s == null) return uri;
        String host = uri.substring(s[0], s[1]);
        if (isIpLiteral(host)) return uri;
        String ip = freshIp(host.toLowerCase(Locale.ROOT));
        return ip == null ? uri : uri.substring(0, s[0]) + ip + uri.substring(s[1]);
    }

    /** Like toVlc, but looks an unknown name up first (network: call
     *  off the main thread). A failed name is not asked again this
     *  session until a lookup succeeds. */
    static String ensureForVlc(String uri) {
        int[] s = hostSpan(uri);
        if (s == null) return uri;
        String host = uri.substring(s[0], s[1]);
        String key = host.toLowerCase(Locale.ROOT);
        Lookup l = lookup;
        Long missAt = MISSES.get(key);
        boolean missFresh = missAt != null
                && isFresh(missAt, System.currentTimeMillis(), MISS_TTL_MS);
        if (!isIpLiteral(host) && freshIp(key) == null && !missFresh && l != null) {
            String ip = null;
            try { ip = l.ipv4For(host); } catch (Throwable ignored) { /* stays a name */ }
            if (ip != null && isPrivateV4(ip)) remember(host, ip);
            else {
                if (MISSES.size() > 512) MISSES.clear();
                MISSES.put(key, System.currentTimeMillis());
            }
        }
        return toVlc(uri);
    }

    /** True when an smb:// name host is not cached yet, so playback
     *  must run ensureForVlc off the main thread before new Media.
     *  IP-literal and non-SMB URIs never need it. */
    static boolean needsNameResolution(String uri) {
        int[] s = hostSpan(uri);
        if (s == null) return false;
        String host = uri.substring(s[0], s[1]);
        return !isIpLiteral(host)
                && freshIp(host.toLowerCase(Locale.ROOT)) == null;
    }

    /** Address safe to hand libVLC for playback, or null to refuse
     *  visibly. A name host that did not resolve to a private /
     *  link-local IPv4 (unknown name, public answer, no lookup)
     *  must never reach libVLC raw: it cannot resolve names, and
     *  a public answer must not be followed. A dotted-quad host
     *  with an octet above 255 is not an address either. Literal
     *  IP hosts and non-SMB URIs pass through unchanged, and the
     *  persisted identity stays the name (see fromVlc). Port and
     *  userinfo are outside the host span and preserved here;
     *  the player strips userinfo before new Media. Cache only:
     *  safe on the main thread after ensureForVlc. */
    static String playableForVlc(String uri) {
        int[] s = hostSpan(uri);
        if (s == null) return uri;
        String host = uri.substring(s[0], s[1]);
        if (isIpLiteral(host)) {
            return IPV4.matcher(host).matches() && !validV4(host) ? null : uri;
        }
        String ip = freshIp(host.toLowerCase(Locale.ROOT));
        return ip == null ? null
                : uri.substring(0, s[0]) + ip + uri.substring(s[1]);
    }

    /** An address libVLC returned for a request made as {@code asked}:
     *  if that request's name was swapped for this IP, put the name back. */
    static String fromVlc(String returned, String asked) {
        int[] a = hostSpan(asked), r = hostSpan(returned);
        if (a == null || r == null) return returned;
        String name = asked.substring(a[0], a[1]);
        if (isIpLiteral(name)) return returned;
        // Label restore only (not a trust decision): even an
        // answer that just expired still names this browse.
        String ip = CACHE.get(name.toLowerCase(Locale.ROOT));
        String got = returned.substring(r[0], r[1]);
        if (ip == null || !ip.equals(got)) return returned;
        return returned.substring(0, r[0]) + name + returned.substring(r[1]);
    }
}
