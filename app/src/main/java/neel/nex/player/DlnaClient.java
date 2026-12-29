package neel.nex.player;

import android.content.Context;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaDiscoverer;
import org.videolan.libvlc.MediaList;
import org.videolan.libvlc.interfaces.IMedia;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** 6.0.0: built-in DLNA/UPnP client (TV has no modules). Adapted
 *  from the phone host's LanMedia (5.3, behind the DLNA module):
 *  discovery and folder listing go through libVLC's "upnp"
 *  discoverer and network parse, over libVLC's native sockets, so
 *  the cleartext-HTTP block is untouched and no Java code talks
 *  HTTP. Read-only: browse + play via the existing browser/player.
 *  Default OFF (Prefs.dlnaEnabled); nothing here runs until the
 *  user turns it on and opens the DLNA entry. One discoverer is
 *  kept warm while DLNA is in use (the phone lesson: a listing
 *  that had to start UPnP from scratch failed); stop() on toggle
 *  off releases it and the multicast lock. */
final class DlnaClient {
    static final String ROOT_URI = "nexplayer://dlna";
    private static final long LIST_TIMEOUT_MS = 15_000;
    private static final long DISCOVER_WAIT_MS = 5_000;
    private static final long PARSED_GRACE_MS = 500;
    /** Generous caps (phone LanMedia): a hostile/broken server
     *  streaming entries forever must not grow the list (and
     *  the UI) without bound. Far above any real count. */
    static final int MAX_LIST_ENTRIES = 5_000;
    static final int MAX_DISCOVERED_SERVERS = 512;
    private static final java.util.regex.Pattern OCTET =
            java.util.regex.Pattern.compile("\\d{1,3}");
    private static final String TAG = "NexDlna";
    private static final String[] VIDEO_EXT = {
            "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v", "3gp", "ts", "m2ts", "vob"};
    private static final String[] AUDIO_EXT = {
            "mp3", "flac", "wav", "ogg", "m4a", "aac", "opus", "wma"};
    private static final String[] IMAGE_EXT = {
            "jpg", "jpeg", "png", "gif", "bmp", "webp", "heic", "heif", "tif", "tiff"};

    private DlnaClient() {}

    // ---- pure rules (JVM-tested, from phone LanMedia) ----

    /** Kind of a UPnP entry: a directory is a folder; an .apk in
     *  the server-controlled title OR the URI path is "other"
     *  (dropped at listing — DLNA never feeds the install flow,
     *  whatever the other half claims); else the title's
     *  extension, then the URI path's, decides (images are
     *  "other"); with none, an Artist or Album meta means audio,
     *  anything else is video (the player plays audio-only too). */
    static String kindOf(boolean isDirectory, String title, String uri, String artist, String album) {
        if (isDirectory) return "folder";
        if ("apk".equals(ext(title)) || "apk".equals(ext(path(uri)))) return "other";
        String k = kindByExt(ext(title));
        if (k == null) k = kindByExt(ext(path(uri)));
        if (k != null) return k;
        if (!empty(artist) || !empty(album)) return "audio";
        return "video";
    }

    private static String kindByExt(String e) {
        if (e == null) return null;
        // H2: playlist/manifest types are never playable rows.
        if (NetworkGuard.isPlaylistName("x." + e)) return "other";
        for (String v : VIDEO_EXT) if (v.equals(e)) return "video";
        for (String a : AUDIO_EXT) if (a.equals(e)) return "audio";
        for (String i : IMAGE_EXT) if (i.equals(e)) return "other";
        return null;
    }

    private static String ext(String s) {
        if (s == null) return null;
        // Bidi/format controls and trailing dots/spaces must not
        // hide a real extension ("evil.apk\u202E", "evil.apk.").
        s = s.replaceAll("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]", "")
                .trim();
        while (s.endsWith(".") || s.endsWith(" ")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        int slash = s.lastIndexOf('/');
        String last = slash >= 0 ? s.substring(slash + 1) : s;
        int dot = last.lastIndexOf('.');
        if (dot < 0 || dot == last.length() - 1) return null;
        String e = last.substring(dot + 1).toLowerCase(Locale.ROOT);
        return e.length() <= 5 && e.matches("[a-z0-9]+") ? e : null;
    }

    private static String path(String uri) {
        if (uri == null) return null;
        int cut = uri.length();
        int q = uri.indexOf('?'); if (q >= 0) cut = Math.min(cut, q);
        int h = uri.indexOf('#'); if (h >= 0) cut = Math.min(cut, h);
        String s = uri.substring(0, cut);
        int scheme = s.indexOf("://");
        if (scheme < 0) return s;
        int slash = s.indexOf('/', scheme + 3);
        return slash < 0 ? "" : s.substring(slash);
    }

    /** The server's name as it gives it, without Windows' trailing ':'. */
    static String serverName(String title) {
        String t = title == null ? "" : title.trim();
        while (t.endsWith(":")) t = t.substring(0, t.length() - 1).trim();
        t = NetworkGuard.capDisplay(t, 128);
        return t.isEmpty() ? "Media server" : t;
    }

    /** upnp:// or http:// with a literal private / link-local
     *  address (10/8, 172.16/12, 192.168/16, 169.254/16,
     *  fe80::/10, fc00::/7); no login, no host names, no
     *  controls/spaces/backslashes (parser differential), a
     *  real port grammar, and no leading-zero octet spelling
     *  (octal ambiguity). Phone LanMedia.listable, verbatim. */
    static boolean listable(String uri) {
        if (uri == null || uri.length() > 4096) return false;
        for (int i = 0; i < uri.length(); i++) {
            char c = uri.charAt(i);
            if (c <= 0x20 || c == 0x7f || c == '\\') return false;
        }
        String rest;
        if (uri.startsWith("upnp://")) rest = uri.substring(7);
        else if (uri.startsWith("http://")) rest = uri.substring(7);
        else return false;
        int end = rest.length();
        for (char sep : new char[] {'/', '?', '#'}) {
            int i = rest.indexOf(sep);
            if (i >= 0 && i < end) end = i;
        }
        String auth = rest.substring(0, end);
        if (auth.isEmpty() || auth.indexOf('@') >= 0) return false;
        if (auth.startsWith("[")) {
            int close = auth.indexOf(']');
            if (close < 0) return false;
            String tail = auth.substring(close + 1);
            if (!tail.isEmpty()
                    && !(tail.startsWith(":") && validPort(tail.substring(1))))
                return false;
            return NetworkGuard.isPrivateIpv6(auth.substring(1, close));
        }
        int colon = auth.indexOf(':');
        String host = colon >= 0 ? auth.substring(0, colon) : auth;
        if (colon >= 0 && !validPort(auth.substring(colon + 1)))
            return false;
        return isPrivateV4(host);
    }

    /** Port grammar: digits only, 1-65535, no leading-zero
     *  ambiguity beyond a single zero (rejected: port 0). */
    static boolean validPort(String port) {
        if (port == null || port.isEmpty() || port.length() > 5)
            return false;
        for (int i = 0; i < port.length(); i++)
            if (!Character.isDigit(port.charAt(i))) return false;
        if (port.length() > 1 && port.charAt(0) == '0') return false;
        int v = Integer.parseInt(port);
        return v >= 1 && v <= 65535;
    }

    /** THE shared private-IPv4 check (DLNA listable + SMB host
     *  resolver + discovery): a literal dotted quad in 10/8,
     *  172.16/12, 192.168/16 or 169.254/16. A leading-zero
     *  octet ("010.0.0.1") is REJECTED, never decimal-parsed:
     *  some resolvers read it as octal, so a host that looks
     *  private here could reach a public address there. */
    static boolean isPrivateV4(String host) {
        if (host == null) return false;
        String[] p = host.split("\\.", -1);
        if (p.length != 4) return false;
        int[] o = new int[4];
        for (int i = 0; i < 4; i++) {
            if (!OCTET.matcher(p[i]).matches()) return false;
            if (p[i].length() > 1 && p[i].charAt(0) == '0') return false;
            o[i] = Integer.parseInt(p[i]);
            if (o[i] > 255) return false;
        }
        return o[0] == 10
                || (o[0] == 172 && o[1] >= 16 && o[1] <= 31)
                || (o[0] == 192 && o[1] == 168)
                || (o[0] == 169 && o[1] == 254);
    }

    /** True for a dotted-quad lookalike carrying a leading-zero
     *  octet — the spelling isPrivateV4 refuses and a typed host
     *  must be told about instead of silently reinterpreted. */
    static boolean hasLeadingZeroOctet(String host) {
        if (host == null) return false;
        String[] p = host.trim().split("\\.", -1);
        if (p.length != 4) return false;
        boolean leading = false;
        for (String octet : p) {
            if (!OCTET.matcher(octet).matches()) return false;
            if (octet.length() > 1 && octet.charAt(0) == '0') leading = true;
        }
        return leading;
    }

    /** A sub-entry a server may list into the browser/player:
     *  the same private-IP validation as a server root, no dot
     *  segment, never a playlist/manifest (it can name
     *  arbitrary hosts/schemes when followed natively) and
     *  never an .apk — by URI path or by title, including
     *  %-encoded / ';'-parameter / NUL evasions. Phone
     *  LanMedia.entryAllowed, verbatim. */
    static boolean entryAllowed(String title, String uri) {
        if (!listable(uri)) return false;
        if (NetworkGuard.hasDotSegment(uri)) return false;
        if (NetworkGuard.isPlaylistName(uri)
                || NetworkGuard.isPlaylistName(title)) return false;
        if (NetworkGuard.looksLikeApk(path(uri))
                || NetworkGuard.looksLikeApk(title)) return false;
        return true;
    }

    private static boolean empty(String s) { return s == null || s.trim().isEmpty(); }

    // ---- runtime (libVLC) ----

    private static LibVLC lib;
    private static MediaDiscoverer discoverer;
    private static MediaList servers;
    private static WifiManager.MulticastLock multicastLock;
    private static final Map<String, MediaItem> FOUND = new LinkedHashMap<>();

    private static synchronized LibVLC lib(Context c) {
        if (lib == null && c != null) {
            ArrayList<String> options = new ArrayList<>();
            options.add("--no-video-title-show");
            lib = new LibVLC(c.getApplicationContext(), options);
        }
        return lib;
    }

    private static synchronized void ensureDiscovery(Context c) {
        if (discoverer != null || lib(c) == null) return;
        try {
            WifiManager wifi = (WifiManager) c.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                multicastLock = wifi.createMulticastLock("nexplayer-dlna");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Throwable t) {
            NexLog.survived(TAG, "multicast lock failed", t);
        }
        try {
            discoverer = new MediaDiscoverer(lib, "upnp");
            servers = discoverer.getMediaList();
            servers.setEventListener(DlnaClient::onServerEvent, null);
            // C10: a failed start must not leave a dead non-null
            // discoverer registered forever — clear it so the
            // next open retries.
            if (!discoverer.start()) {
                try { servers.setEventListener(null, null); } catch (Throwable ignored) {}
                try { discoverer.release(); } catch (Throwable ignored) {}
                servers = null;
                discoverer = null;
            }
        } catch (Throwable t) {
            NexLog.survived(TAG, "dlna discovery failed", t);
        }
    }

    private static void onServerEvent(MediaList.Event ev) {
        if (ev == null || ev.media == null) return;
        MediaItem item = toServerItem(ev.media);
        if (item == null) return;
        synchronized (DlnaClient.class) {
            if (ev.type == MediaList.Event.ItemAdded) {
                if (FOUND.size() < MAX_DISCOVERED_SERVERS
                        || FOUND.containsKey(item.uri))
                    FOUND.put(item.uri, item);
            }
            else if (ev.type == MediaList.Event.ItemDeleted) FOUND.remove(item.uri);
        }
    }

    private static MediaItem toServerItem(IMedia m) {
        try {
            Uri u = m.getUri();
            if (u == null) return null;
            String uri = u.toString();
            if (!listable(uri)) return null;
            return new MediaItem(serverName(m.getMeta(IMedia.Meta.Title)),
                    uri, true, false, 0, "folder");
        } catch (Throwable t) {
            return null;
        }
    }

    /** Servers found so far. Blocks the calling (background) thread
     *  up to DISCOVER_WAIT_MS on first open so the list is not
     *  empty while UPnP answers; later opens return at once with
     *  what is known (the discoverer stays warm). */
    static List<MediaItem> discoverServers(Context c) {
        ensureDiscovery(c);
        long deadline = System.currentTimeMillis() + DISCOVER_WAIT_MS;
        while (System.currentTimeMillis() < deadline) {
            synchronized (DlnaClient.class) {
                if (!FOUND.isEmpty()) break;
            }
            try { Thread.sleep(250); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        // Brief settle so a second server answering right behind
        // the first is not missed on the first open.
        try { Thread.sleep(600); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (DlnaClient.class) {
            return new ArrayList<>(FOUND.values());
        }
    }

    /** Lists a UPnP folder. Blocking: call off the main thread.
     *  Empty list on failure (the browser shows its empty state). */
    /** C6/C22: last list was partial (watchdog) / concurrency cap. */
    static volatile boolean lastListTruncated = false;
    private static final java.util.concurrent.Semaphore LIST_PERMITS =
            new java.util.concurrent.Semaphore(4);

    static List<MediaItem> listFolder(Context c, String uri) {
        boolean acquired = false;
        try {
            acquired = LIST_PERMITS.tryAcquire(5, TimeUnit.SECONDS);
            if (!acquired) {
                lastListTruncated = true;
                return new ArrayList<>();
            }
            return listFolderInner(c, uri);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            lastListTruncated = true;
            return new ArrayList<>();
        } finally {
            if (acquired) LIST_PERMITS.release();
        }
    }

    private static List<MediaItem> listFolderInner(Context c, String uri) {
        lastListTruncated = false;
        if (!listable(uri)) return new ArrayList<>();
        ensureDiscovery(c);
        LibVLC l = lib(c);
        if (l == null) return new ArrayList<>();
        final List<MediaItem> out = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicBoolean parsed = new AtomicBoolean(false);
        final java.util.concurrent.atomic.AtomicLong lastItemAt =
                new java.util.concurrent.atomic.AtomicLong(0);
        final Handler main = new Handler(Looper.getMainLooper());
        Media media = null;
        MediaList subs = null;
        try {
            media = new Media(l, Uri.parse(uri));
            subs = media.subItems();
            subs.setEventListener(ev -> {
                if (ev == null) return;
                if (ev.type == MediaList.Event.ItemAdded && ev.media != null) {
                    lastItemAt.set(System.currentTimeMillis());
                    if (out.size() >= MAX_LIST_ENTRIES) {
                        lastListTruncated = true;
                        return;
                    }
                    MediaItem e = toEntry(ev.media);
                    if (e != null) out.add(e);
                } else if (ev.type == MediaList.Event.EndReached) {
                    done.countDown();
                }
            }, null);
            media.setEventListener(ev -> {
                if (ev != null && ev.type == IMedia.Event.ParsedChanged) {
                    parsed.set(true);
                    final long parsedAt = System.currentTimeMillis();
                    main.postDelayed(new Runnable() {
                        @Override public void run() {
                            long now = System.currentTimeMillis();
                            if (now - lastItemAt.get() < PARSED_GRACE_MS
                                    && now - parsedAt < 10_000) {
                                main.postDelayed(this, 400);
                                return;
                            }
                            done.countDown();
                        }
                    }, PARSED_GRACE_MS);
                }
            });
            if (!media.parseAsync(IMedia.Parse.ParseNetwork, (int) LIST_TIMEOUT_MS)) return new ArrayList<>();
            boolean finished = done.await(LIST_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!finished && out.isEmpty()) return new ArrayList<>();
            if (!finished) lastListTruncated = true; // C6 partial
            List<MediaItem> result = new ArrayList<>();
            for (MediaItem e : out) {
                if (e.isDirectory || e.isVideo() || e.isAudio()) result.add(e);
            }
            return result;
        } catch (Throwable e) {
            NexLog.survived(TAG, "dlna list failed", e);
            return new ArrayList<>();
        } finally {
            try { if (subs != null) subs.setEventListener(null, null); } catch (Throwable ignored) {}
            try { if (media != null) media.setEventListener(null); } catch (Throwable ignored) {}
            try { if (subs != null) subs.release(); } catch (Throwable ignored) {}
            try { if (media != null) media.release(); } catch (Throwable ignored) {}
        }
    }

    private static MediaItem toEntry(IMedia m) {
        try {
            Uri u = m.getUri();
            if (u == null) return null;
            String uri = u.toString();
            boolean dir = m.getType() == IMedia.Type.Directory;
            String title = m.getMeta(IMedia.Meta.Title);
            if (empty(title)) {
                String seg = u.getLastPathSegment();
                title = Uri.decode(seg == null ? uri : seg);
            }
            // Sub-entries get the same confinement as roots
            // (entryAllowed): a malicious LAN server must not
            // list public http/smb/file, playlist or .apk
            // entries into playback/install flows.
            if (!entryAllowed(title, uri)) return null;
            String kind = kindOf(dir, title, uri,
                    m.getMeta(IMedia.Meta.Artist), m.getMeta(IMedia.Meta.Album));
            if ("other".equals(kind)) return null;
            return new MediaItem(NetworkGuard.capDisplay(title.trim(), 512), uri, dir, false, 0, kind);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Toggle off: stop discovery, drop the multicast lock and the
     *  found list. The LibVLC instance is kept for a later re-enable
     *  (recreating it per toggle is the expensive part). */
    static synchronized void stop() {
        FOUND.clear();
        try {
            if (servers != null) { servers.setEventListener(null, null); servers.release(); }
            if (discoverer != null) { discoverer.stop(); discoverer.release(); }
        } catch (Throwable t) {
            NexLog.survived(TAG, "dlna stop failed", t);
        }
        servers = null;
        discoverer = null;
        try {
            if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
        } catch (Throwable ignored) {}
        multicastLock = null;
    }
}
