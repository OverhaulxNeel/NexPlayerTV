package neel.nex.player;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 4.5.0 — the one place that deletes stored data on purpose:
 *
 *  1. FORGET A SERVER = TOTAL WIPE. purgeHost() deletes EVERYTHING
 *     NexPlayer stored for that one SMB host — saved login (incl.
 *     legacy login stores), libVLC's own keystore credential, watch
 *     history/resume, per-file track memory, per-folder audio and
 *     subtitle memory, favourites, the remembered-server list, the
 *     typed share name, the preferred-server marker, thumbnail /
 *     resolution-badge / APK-icon caches on disk and in memory, the
 *     NetBIOS name cache, Home's SMB existence cache and any
 *     transient staging/log/diagnostic files that can hold that
 *     host's data. Other servers and local files are untouched.
 *     Reconnecting afterwards asks for user/password
 *     fresh and lists the server from scratch.
 *
 *  2. CLEAR CACHE / CLEAR HISTORY (Settings). clearCache() wipes
 *     the app-owned regenerable caches (disk + memory) and reports
 *     the real bytes freed; clearHistory() wipes watch history
 *     only. Neither touches logins, favourites, track memory or
 *     settings.
 *
 * Host identity: a host is matched in normalised form everywhere —
 * case, an explicit port, percent-encoding, a trailing dot and
 * IDN/punycode spelling all collapse to one identity, and the
 * remembered-server list's name|address pairs add the evidenced
 * hostname<->address alias for the same server. A hostname and an
 * address with no such recorded pairing are different identities
 * (there is no reliable way to prove they are one server).
 *
 * Disk caches: 4.5.0 names cache files "<hash>.<host-tag>.jpg|png"
 * so a host purge is exact; old unattributable dirs (thumbs_v9/v10,
 * apk_icons) are deleted whole on purge/clear. Regenerable cache.
 *
 * In-flight loads capture a generation counter bumped by every
 * purge/clear and refuse to re-cache invalidated results.
 *
 */
final class DataWipe {
    private DataWipe() {}

    /** Matches one stored key (URI, host field, …). Own interface:
     *  java.util.function needs API 24, minSdk is 23. */
    interface KeyMatcher { boolean matches(String key); }

    /** What a purge/clear actually removed — for honest UI feedback. */
    static final class Result {
        int logins, history, trackPrefs, folderAudio, folderSubs, favorites;
        int cachedServers, savedShares, keystoreEntries, files;
        long bytesFreed;
        boolean preferredCleared;
        final Set<String> aliases = new HashSet<>();
    }

    // ------------------------------------------------------ host identity

    /** Normalise a host as typed/stored ("NAS", "nas:445",
     *  "smb://user@NAS./share", "[fe80::1]:445", percent-encoded,
     *  IDN unicode) to one identity, or "" when there is none. */
    static String normalizeHost(String raw) {
        if (raw == null) return "";
        String h = raw.trim();
        if (h.isEmpty()) return "";
        int scheme = h.toLowerCase(Locale.US).indexOf("://");
        if (scheme >= 0) h = h.substring(scheme + 3);
        // Userinfo: only an '@' before the first '/' counts.
        int slash = h.indexOf('/');
        int at = h.indexOf('@');
        if (at >= 0 && (slash < 0 || at < slash)) h = h.substring(at + 1);
        slash = h.indexOf('/');
        if (slash >= 0) h = h.substring(0, slash);
        h = percentDecode(h).trim();
        if (h.startsWith("[")) {
            int close = h.indexOf(']');
            if (close > 0) h = h.substring(1, close);
        } else {
            int colon = h.indexOf(':');
            // host:port — but a bare IPv6 literal has several colons
            // and no port; only a single colon means a port.
            if (colon >= 0 && h.indexOf(':', colon + 1) < 0) {
                h = h.substring(0, colon);
            }
        }
        while (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        h = h.toLowerCase(Locale.US);
        // IDN unicode <-> punycode are the same host.
        try {
            boolean nonAscii = false;
            for (int i = 0; i < h.length(); i++) {
                if (h.charAt(i) > 127) { nonAscii = true; break; }
            }
            if (nonAscii) h = java.net.IDN.toASCII(h).toLowerCase(Locale.US);
        } catch (Exception ignored) {}
        return h;
    }

    /** Percent-decode %XX only ('+' is a literal plus in a host/URI,
     *  never a space — URLDecoder would corrupt it). */
    static String percentDecode(String s) {
        if (s == null || s.indexOf('%') < 0) return s == null ? "" : s;
        try {
            byte[] in = s.getBytes("UTF-8");
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream(in.length);
            for (int i = 0; i < in.length; i++) {
                int b = in[i] & 0xff;
                if (b == '%' && i + 2 < in.length) {
                    int hi = Character.digit((char) in[i + 1], 16);
                    int lo = Character.digit((char) in[i + 2], 16);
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

    /** Normalised host of an smb:// key/URI, or null when the key is
     *  not an SMB URI at all (local path, content://, …). */
    static String hostOfKey(String key) {
        if (key == null) return null;
        if (!key.regionMatches(true, 0, "smb://", 0, 6)) return null;
        String h = normalizeHost(key);
        return h.isEmpty() ? null : h;
    }

    static boolean keyMatchesHosts(String key, Set<String> normalizedHosts) {
        String h = hostOfKey(key);
        return h != null && normalizedHosts.contains(h);
    }

    /** Short stable tag naming which host a cache file belongs to.
     *  A hash, so no hostname ever appears in a filename. */
    static String hostTag(String normalizedHost) {
        return shortHash("smb:" + (normalizedHost == null ? "" : normalizedHost));
    }

    static String localTag() { return shortHash("local"); }

    /** Tag for a cache entry keyed by this URI/path. */
    static String tagForUri(String uri) {
        String h = hostOfKey(uri);
        return h == null ? localTag() : hostTag(h);
    }

    private static String shortHash(String s) {
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(s.hashCode());
        }
    }

    // ------------------------------------------------- in-flight guard

    private static final AtomicLong GENERATION = new AtomicLong(0);
    private static final ConcurrentHashMap<String, Long> HOST_PURGED_AT =
            new ConcurrentHashMap<>();
    private static volatile long clearAllAt = 0;
    // Forget/re-add race guard (nanoTime, process-local): the page
    // knows about a forget instantly now, so the user can re-add
    // the same server and save a NEW login while the background
    // total wipe is still queued. purgeHost must not delete that
    // new login when it finally runs.
    private static final ConcurrentHashMap<String, Long> FORGOT_AT =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> LOGIN_SAVED_AT =
            new ConcurrentHashMap<>();
    // Forget batches (one timestamp per forget, shared by the
    // host + name/IP aliases) the user has already answered —
    // by logging in again, choosing Guest, or connecting
    // manually. The instant-ask marker must fire exactly ONCE
    // after a forget: fixed4 keyed it per alias and only the
    // address a login was saved under cleared, so the server
    // NAME alias kept forcing the sign-in page on every tap
    // for the rest of the session, even with a saved login.
    // FORGOT_AT itself stays for purgeHost's re-add race guard.
    private static final java.util.Set<Long> FORGET_RESOLVED_AT =
            ConcurrentHashMap.newKeySet();

    static void markForgotten(Set<String> hosts) {
        long now = System.nanoTime();
        for (String h : hosts) FORGOT_AT.put(h, now);
    }

    static void noteLoginSaved(String rawHost) {
        String h = normalizeHost(rawHost);
        if (h.isEmpty()) return;
        LOGIN_SAVED_AT.put(h, System.nanoTime());
        // Deliberately no clearForgotten here: a save can come
        // from a stale/auto listing callback, which must never
        // answer a forget. Only the user's Connect/Guest/manual
        // answer clears the marker (clearForgotten call sites).
    }

    /** The user answered the post-forget sign-in (Connect,
     *  Guest, or a manual CONNECT): never ask again for this
     *  forget — normal saved/guest flow from here, as before.
     *  Clears the whole alias batch, whichever alias the
     *  answer was typed under. */
    static void clearForgotten(String rawHost) {
        Long forgot = FORGOT_AT.get(normalizeHost(rawHost));
        if (forgot == null) return;
        if (FORGET_RESOLVED_AT.size() > 512) FORGET_RESOLVED_AT.clear();
        FORGET_RESOLVED_AT.add(forgot);
    }


    static long generation() { return GENERATION.get(); }

    /** True when work captured at {@code capturedGen} for this URI
     *  was invalidated by a later host purge or cache clear and so
     *  must not write its result back into any cache. */
    static boolean isStale(String uri, long capturedGen) {
        if (clearAllAt > capturedGen) return true;
        String h = hostOfKey(uri);
        if (h == null) return false;
        Long at = HOST_PURGED_AT.get(h);
        return at != null && at > capturedGen;
    }

    /** True when this host was forgotten after {@code gen} — a
     *  back-stack screen holding its old login/listing must drop
     *  both instead of reloading with the forgotten credentials. */
    static boolean hostPurgedAfter(String rawHost, long gen) {
        Long at = HOST_PURGED_AT.get(normalizeHost(rawHost));
        return at != null && at > gen;
    }

    private static void bumpForHosts(Set<String> hosts) {
        long gen = GENERATION.incrementAndGet();
        for (String h : hosts) HOST_PURGED_AT.put(h, gen);
    }

    private static void bumpClearAll() {
        clearAllAt = GENERATION.incrementAndGet();
    }

    // ------------------------------------------------------- alias set

    /** The host plus its evidenced alias: remembered-server entries
     *  are "name|address" pairs recorded from real discovery, so a
     *  forget by address also covers data stored under the name
     *  (and the other way round). */
    private static Set<String> aliasesFor(Context ctx, String normalizedHost) {
        Set<String> out = new HashSet<>();
        out.add(normalizedHost);
        try {
            for (String e : new Prefs(ctx).cachedServers()) {
                String[] p = e.split("\\|", -1);
                if (p.length < 2) continue;
                String name = normalizeHost(p[0]);
                String addr = normalizeHost(p[1]);
                if (normalizedHost.equals(name) && !addr.isEmpty()) out.add(addr);
                if (normalizedHost.equals(addr) && !name.isEmpty()) out.add(name);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static KeyMatcher uriMatcher(final Set<String> hosts) {
        return new KeyMatcher() {
            @Override public boolean matches(String key) {
                return keyMatchesHosts(key, hosts);
            }
        };
    }

    private static KeyMatcher hostFieldMatcher(final Set<String> hosts) {
        return new KeyMatcher() {
            @Override public boolean matches(String key) {
                return hosts.contains(normalizeHost(key));
            }
        };
    }

    // ---------------------------------------------------- forget a host

    /** Forget, instant half: drop the saved login (incl. session
     *  login), cached-server entry, saved share and preferred marker
     *  and bump the purge generation SYNCHRONOUSLY, on the UI thread,
     *  before the background purgeHost() total wipe. Small prefs
     *  writes only (apply()), no file IO. Without this the add-server
     *  page still read the old login from Prefs until the wipe thread
     *  ran: a rescan re-added the row with its "Saved login" marker,
     *  refreshManualForm refilled the user + "password saved" hint,
     *  and a tap/manual CONNECT could silently reuse the forgotten
     *  password instead of asking. After this returns, credsFor()
     *  is null everywhere and wasForgotten() makes the next tap
     *  ask instantly, exactly once (see FORGET_RESOLVED_AT).
     *  purgeHost() still runs afterwards for history/caches/keystore
     *  and is idempotent over what this already removed. */
    /** Returns the alias set captured BEFORE the caches that
     *  evidence it are cleared — pass it to purgeHost(), whose
     *  own re-derivation would otherwise miss the name/IP alias
     *  and leave its history/favourites/identity behind. */
    static Set<String> forgetLoginNow(Context ctx, String rawHost, String rawAlias) {
        String host = normalizeHost(rawHost);
        if (host.isEmpty() || ctx == null) return new HashSet<>();
        Context app = ctx.getApplicationContext();
        Set<String> hosts = aliasesFor(app, host);
        String alias = normalizeHost(rawAlias);
        if (!alias.isEmpty()) hosts.add(alias);
        bumpForHosts(hosts);
        markForgotten(hosts);
        Prefs prefs = new Prefs(app);
        KeyMatcher hostM = hostFieldMatcher(hosts);
        prefs.removeServersMatching(hostM);
        prefs.removeCachedServersMatching(hostM);
        prefs.removeSavedSharesMatching(hostM);
        prefs.clearPreferredServerIfMatching(hostM);
        // Live forget (fixed4): libVLC's keystore copy must go NOW,
        // synchronously, with the alias set captured above — not in
        // the background purgeHost, which re-derives aliases from
        // the cache this method just cleared (name/IP alias loss)
        // and left a window where guest-first browse silently
        // re-authenticated from the keystore: no password asked
        // until an app restart. Small locked file rewrite.
        try { VlcSmb.forgetStoredCredential(app, hosts); }
        catch (Exception ignored) {}
        // Gate identity + resolver/name caches go NOW too, for
        // the whole alias set: the background purge re-derives
        // aliases from the cache cleared above and would miss
        // the alias's identity, letting auto-auth trust a
        // forgotten server again.
        for (String h : hosts) {
            prefs.setNetIdentityFor(h, "");
            SecUtil.disarmIdentityRecord(h);
        }
        SmbHostResolver.purge(hosts);
        SmbClient.purgeCachedNames(hosts);
        return hosts;
    }

    /** True when this host was forgotten this session and the
     *  user has not answered that forget yet (login, Guest or
     *  manual connect — under ANY alias of the server): the
     *  next tap asks for the password instantly, once — no
     *  guest-first shares page, no denied-share popup after. */
    static boolean wasForgotten(String rawHost) {
        String h = normalizeHost(rawHost);
        Long forgot = FORGOT_AT.get(h);
        if (forgot == null || FORGET_RESOLVED_AT.contains(forgot)) {
            return false;
        }
        return true;
    }

    /** TOTAL WIPE for one SMB host. See the class doc for the full
     *  list. Synchronous; call off the UI thread. */
    static Result purgeHost(Context ctx, String rawHost) {
        return purgeHost(ctx, rawHost, null);
    }

    static Result purgeHost(Context ctx, String rawHost,
                            Set<String> knownAliases) {
        Result r = new Result();
        String host = normalizeHost(rawHost);
        if (host.isEmpty() || ctx == null) return r;
        Context app = ctx.getApplicationContext();
        Set<String> hosts = aliasesFor(app, host);
        // Aliases captured by forgetLoginNow before it cleared
        // the evidence: union them in, or the alias's stored
        // data survives the wipe.
        if (knownAliases != null) {
            for (String h : knownAliases) {
                String nn = normalizeHost(h);
                if (!nn.isEmpty()) hosts.add(nn);
            }
        }
        r.aliases.addAll(hosts);
        // Invalidate in-flight cache loads first, so nothing that
        // is still loading can write this host's data back.
        bumpForHosts(hosts);

        Prefs prefs = new Prefs(app);
        KeyMatcher uriM = uriMatcher(hosts);
        // A login re-saved after the forget (instant re-add) is the
        // user's new login, not the forgotten one: keep it, its
        // cached-server entry and saved share. History/caches of
        // the old login are still wiped below.
        Set<String> loginHosts = new HashSet<>(hosts);
        for (String h : hosts) {
            Long forgot = FORGOT_AT.get(h);
            Long saved = LOGIN_SAVED_AT.get(h);
            if (forgot != null && saved != null && saved > forgot) {
                // Re-saved under one alias = re-saved for the
                // server: keep every alias's entry, or a login
                // stored under the name would be wiped by a
                // forget recorded under the address (and back).
                loginHosts.clear();
                break;
            }
        }
        KeyMatcher hostM = hostFieldMatcher(loginHosts);

        // Saved login (incl. legacy stores) + discovery/share memory.
        r.logins = prefs.removeServersMatching(hostM);
        r.cachedServers = prefs.removeCachedServersMatching(hostM);
        r.savedShares = prefs.removeSavedSharesMatching(hostM);
        r.preferredCleared = prefs.clearPreferredServerIfMatching(hostM);
        r.favorites = prefs.removeFavoritesMatching(uriM);

        // History / track memory — through each store's own save(),
        // with its backup scrubbed so a purged entry cannot come
        // back from the last-known-good copy.
        r.history = new HistoryStore(app).purgeMatching(uriM);
        r.trackPrefs = new TrackPrefs(app).purgeMatching(uriM);
        r.folderAudio = new FolderAudioPrefs(app).purgeMatching(uriM);
        r.folderSubs = new FolderSubtitlePrefs(app).purgeMatching(uriM);

        // libVLC's own stored credential for this host.
        r.keystoreEntries = VlcSmb.forgetStoredCredential(app, hosts);

        // Clipboard, only when it identifiably holds this host's
        // smb:// URI / diagnostics (anything else is the user's).
        SecUtil.clearClipboardIfRelated(app, hosts);
        for (String h : hosts) prefs.setNetIdentityFor(h, "");

        // Memory caches.
        ThumbnailLoader.purgeHosts(hosts);
        ApkIconLoader.purgeHosts(hosts);
        HomeActivity.purgeHosts(hosts);
        SmbClient.purgeCachedNames(hosts);
        SmbHostResolver.purge(hosts);
        ApkInstaller.purgeHostMemory(hosts);

        // Disk caches: exact host-tagged files, plus the transient
        // unattributable caches that can hold this host's data.
        purgeHostDisk(app, hosts, r);
        return r;
    }

    /** Credential-only removal for a PROVEN auth failure (the saved
     *  password was rejected): the saved login and libVLC's keystore
     *  copy go, so the next connect asks fresh instead of silently
     *  retrying a dead login — but history, favourites and track
     *  memory stay. A changed router password must not wipe the
     *  user's library data; only an explicit Forget does that. */
    static void forgetCredentialsOnly(Context ctx, String rawHost) {
        String host = normalizeHost(rawHost);
        if (host.isEmpty() || ctx == null) return;
        Context app = ctx.getApplicationContext();
        Set<String> hosts = aliasesFor(app, host);
        new Prefs(app).removeServersMatching(hostFieldMatcher(hosts));
        VlcSmb.forgetStoredCredential(app, hosts);
    }

    private static void purgeHostDisk(Context app, Set<String> hosts, Result r) {
        File cache = app.getCacheDir();
        if (cache != null) {
            // New host-tagged caches: exact files for this host.
            Set<String> tags = new HashSet<>();
            for (String h : hosts) tags.add(hostTag(h));
            deleteTagged(new File(cache, ThumbnailLoader.DISK_DIR), tags, r);
            deleteTagged(new File(cache, ApkIconLoader.DISK_DIR), tags, r);
            // Pre-4.5 hash-named caches cannot be attributed to a
            // host; they are regenerable, so they go whole rather
            // than leave this host's frames/icons behind.
            deleteTree(new File(cache, "thumbs_v10"), r);
            deleteTree(new File(cache, "thumbs_v9"), r);
            deleteTree(new File(cache, "apk_icons"), r);
            // Transient staging + logs: a staged APK copy, the
            // verbose libVLC log (can hold play URIs with the login
            // embedded) and its share copy. None is attributable
            // per-host; all are cache, deleted whole.
            deleteContents(new File(cache, "apk-install"), r);
            deleteFile(new File(cache, "vlc.log"), r);
            deleteContents(new File(cache, "shared-log"), r);
        }
        // External staging fallback + the APK diagnostics file
        // (holds host/share/path of the last APK attempt).
        try {
            File ext = app.getExternalFilesDir(
                    android.os.Environment.DIRECTORY_DOWNLOADS);
            if (ext != null) {
                deleteContents(new File(ext, "apk-install"), r);
                deleteFile(new File(ext, "NexPlayer-apk-diagnostics.txt"), r);
            }
        } catch (Exception ignored) {}
        deleteDownloadsDiagnostics(app);
        SecUtil.deleteDiagnostics(app);
    }

    /** The public-Downloads copy of the APK diagnostics file. It is
     *  app-generated and overwritten on every attempt; a total wipe
     *  removes it rather than leave the host's name/path behind.
     *  (A copy the user moved/renamed themselves is theirs.) */
    private static void deleteDownloadsDiagnostics(Context app) {
        if (android.os.Build.VERSION.SDK_INT
                < android.os.Build.VERSION_CODES.Q) return;
        android.database.Cursor c = null;
        try {
            android.content.ContentResolver resolver = app.getContentResolver();
            android.net.Uri collection =
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            c = resolver.query(collection,
                    new String[]{android.provider.MediaStore.MediaColumns._ID},
                    android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                    new String[]{"NexPlayer-apk-diagnostics.txt"}, null);
            if (c != null) {
                while (c.moveToNext()) {
                    resolver.delete(android.content.ContentUris
                            .withAppendedId(collection, c.getLong(0)), null, null);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
    }

    /** 4.5.2: hidden-folder privacy switched on — purge existing
     *  history and track/folder memory for hidden (dot) paths
     *  through each store's save(), backups scrubbed, so nothing
     *  hidden can resurface in a list or from a backup copy.
     *  Favourites data is kept (display filtering only). Returns
     *  total entries removed. Call off the UI thread. */
    static int purgeHiddenPrivate(Context ctx) {
        if (ctx == null) return 0;
        Context app = ctx.getApplicationContext();
        KeyMatcher hidden = new KeyMatcher() {
            @Override public boolean matches(String key) {
                return HiddenPaths.isHidden(key);
            }
        };
        int n = 0;
        n += new HistoryStore(app).purgeMatching(hidden);
        n += new TrackPrefs(app).purgeMatching(hidden);
        n += new FolderAudioPrefs(app).purgeMatching(hidden);
        n += new FolderSubtitlePrefs(app).purgeMatching(hidden);
        return n;
    }

    // ------------------------------------------------- clear cache/history

    /** Every app-owned regenerable cache location, for measuring
     *  and clearing. Never includes logins (app_keystore, prefs),
     *  favourites/history/track stores, or user files. */
    private static List<File> cacheLocations(Context app) {
        List<File> out = new ArrayList<>();
        File cache = app.getCacheDir();
        if (cache != null) out.add(cache);
        try {
            File extCache = app.getExternalCacheDir();
            if (extCache != null) out.add(extCache);
        } catch (Exception ignored) {}
        try {
            File ext = app.getExternalFilesDir(
                    android.os.Environment.DIRECTORY_DOWNLOADS);
            if (ext != null) out.add(new File(ext, "apk-install"));
        } catch (Exception ignored) {}
        // M7: private diagnostics are cache-class data — measured
        // and deleted by clear-cache like everything else here.
        // Saved Downloads logs / update APK are user files and
        // are deliberately NOT cache locations.
        out.add(new File(app.getFilesDir(), "diagnostics"));
        return out;
    }

    /** Real measured size of the app-owned caches, in bytes. */
    static long cacheSizeBytes(Context ctx) {
        if (ctx == null) return 0;
        long total = 0;
        for (File f : cacheLocations(ctx.getApplicationContext())) {
            total += treeSize(f);
        }
        return total;
    }

    /** Wipe disk + memory caches. Returns what was really freed.
     *  Logins, favourites, history, track memory and settings are
     *  not cache and are never touched here. */
    static Result clearCache(Context ctx) {
        Result r = new Result();
        if (ctx == null) return r;
        Context app = ctx.getApplicationContext();
        bumpClearAll();
        for (File f : cacheLocations(app)) deleteContents(f, r);
        // Legacy public-Downloads diagnostics copy (pre-M7) goes
        // too; user-saved Downloads logs/APK stay untouched.
        deleteDownloadsDiagnostics(app);
        ThumbnailLoader.clearMemoryCache();
        ApkIconLoader.clearMemoryCache();
        MediaAdapter.clearMemoryCaches();
        HomeActivity.clearMemoryCaches();
        SmbClient.clearCachedNames();
        return r;
    }

    /** Wipe watch history/resume only (backup scrubbed too, so it
     *  cannot resurrect). Returns the entries removed. */
    static int clearHistory(Context ctx) {
        if (ctx == null) return 0;
        return new HistoryStore(ctx.getApplicationContext()).clearAll();
    }

    static int historyCount(Context ctx) {
        if (ctx == null) return 0;
        return new HistoryStore(ctx.getApplicationContext()).count();
    }

    // -------------------------------------------------------- file utils

    static long treeSize(File f) {
        if (f == null || !f.exists()) return 0;
        // L28: never count through a symlink.
        if (FileOps.isSymlink(f)) return 0;
        if (f.isFile()) return f.length();
        long total = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) total += treeSize(k);
        return total;
    }

    private static void deleteFile(File f, Result r) {
        try {
            if (f != null && (f.isFile() || FileOps.isSymlink(f))) {
                long len = f.length();
                if (f.delete()) { r.files++; r.bytesFreed += len; }
            }
        } catch (Exception ignored) {}
    }

    /** Delete a directory and everything in it. */
    private static void deleteTree(File dir, Result r) {
        if (dir == null || !dir.exists()) return;
        // L28: unlink a symlinked dir, never empty its target.
        if (FileOps.isSymlink(dir)) { deleteFile(dir, r); return; }
        deleteContents(dir, r);
        try { dir.delete(); } catch (Exception ignored) {}
    }

    /** Delete everything inside a directory, keeping the directory. */
    private static void deleteContents(File dir, Result r) {
        if (dir == null || FileOps.isSymlink(dir) || !dir.isDirectory()) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (!FileOps.isSymlink(k) && k.isDirectory()) deleteTree(k, r);
            else deleteFile(k, r);
        }
    }

    /** Delete cache files carrying one of these host tags
     *  ("<hash>.<tag>.jpg", "<hash>.<tag>.jpg.res",
     *  "<hash>.<tag>.png"), plus unattributable temp files left by
     *  an interrupted load ("smbhead…", "apkicon…"). */
    private static void deleteTagged(File dir, Set<String> tags, Result r) {
        if (dir == null || FileOps.isSymlink(dir) || !dir.isDirectory()) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (!k.isFile() && !FileOps.isSymlink(k)) continue;
            String name = k.getName();
            boolean hit = name.startsWith("smbhead") || name.startsWith("apkicon");
            if (!hit) {
                for (String tag : tags) {
                    if (name.contains("." + tag + ".")) { hit = true; break; }
                }
            }
            if (hit) deleteFile(k, r);
        }
    }

    // ------------------------------------------- libVLC keystore lines

    /** True when one libVLC keystore-file line is an SMB credential
     *  for one of these hosts. Line format (modules/keystore/file.c):
     *  "{protocol:BASE64,user:BASE64,server:BASE64,…}:SECRET_BASE64"
     *  — only the secret is encrypted (file_crypt); the key values
     *  are plain base64, so the entry can be identified and dropped
     *  without touching any other line. Unparseable lines and
     *  non-SMB protocols never match. */
    static boolean keystoreLineMatches(String line, Set<String> normalizedHosts) {
        if (line == null) return false;
        String s = line.trim();
        if (!s.startsWith("{")) return false;
        int close = s.indexOf('}');
        if (close < 0) return false;
        String protocol = null, server = null;
        for (String part : s.substring(1, close).split(",", -1)) {
            int colon = part.indexOf(':');
            if (colon <= 0) continue;
            String key = part.substring(0, colon).trim();
            String value = decodeBase64(part.substring(colon + 1).trim());
            if (value == null) continue;
            if ("protocol".equals(key)) protocol = value;
            else if ("server".equals(key)) server = value;
        }
        if (server == null) return false;
        if (protocol != null
                && !protocol.toLowerCase(Locale.US).startsWith("smb")) {
            return false;
        }
        return normalizedHosts.contains(normalizeHost(server));
    }

    /** Minimal base64 decoder (android.util.Base64 would do, but
     *  this stays pure Java for unit tests; java.util.Base64 needs
     *  API 26). Null on any invalid input. */
    static String decodeBase64(String s) {
        if (s == null) return null;
        try {
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream(s.length() * 3 / 4);
            int acc = 0, bits = 0;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '=') break;
                int v;
                if (c >= 'A' && c <= 'Z') v = c - 'A';
                else if (c >= 'a' && c <= 'z') v = c - 'a' + 26;
                else if (c >= '0' && c <= '9') v = c - '0' + 52;
                else if (c == '+') v = 62;
                else if (c == '/') v = 63;
                else if (c == ' ' || c == '\t' || c == '\r' || c == '\n') continue;
                else return null;
                acc = (acc << 6) | v;
                bits += 6;
                if (bits >= 8) {
                    bits -= 8;
                    out.write((acc >> bits) & 0xff);
                }
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }
}
