package neel.nex.player;

import android.content.Context;
import android.content.SharedPreferences;


import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** NexPlayer settings + saved servers + pinned favourites (SharedPreferences). */
/** Chunk of Prefs — split for size only; behavior identical to the
 *  original single file. See Prefs for the assembled class. */
abstract class PrefsFavoritesChunk extends PrefsSettingsChunk {
    /** One lock for every favourites read-modify-write, across
     *  all Prefs instances/threads: pin/unpin/forget racing on
     *  the JSON store must not lose a pin or resurrect one.
     *  Reentrant, so the nested calls below are safe. Main and
     *  backup are written in the same editor apply. */
    private static final Object FAVORITES_LOCK = new Object();

    protected PrefsFavoritesChunk(Context ctx) { super(ctx); }

    /** Dedupe identity of a favourite: its URI, normalized for
     *  SMB (host case/port/encoding and path case fold — the
     *  same folder pinned under two titles is ONE favourite).
     *  Local paths keep exact case. Pure. Tested. */
    static String favoriteKey(String entry) {
        String uri = favoriteUri(entry);
        if (uri == null) return "";
        if (!uri.regionMatches(true, 0, "smb://", 0, 6)) return uri;
        // Fold the default SMB port: nas and nas:445 are one host.
        return FileOps.normalizeForCompare(uri)
                .replaceFirst("^smb://([^/:]+):445(?=/|$)", "smb://$1");
    }
    public List<String> favorites() {
        synchronized (FAVORITES_LOCK) { return favoritesLocked(); }
    }

    private List<String> favoritesLocked() {
        migrateFavoritesOnce();
        List<String> out = new ArrayList<>();
        // A corrupt main falls back to the last-known-good backup,
        // restored as main, instead of reading as no favourites.
        // An empty main is a deliberate unpin-all and does NOT
        // fall back. If neither parses, resolveArray gives "[]",
        // which is written back so the store is valid again.
        String raw = safeString(sp, KEY_FAVORITES_JSON, "[]");
        String resolved = JsonBackupChunk.resolveArray(
                raw, safeString(sp, KEY_FAVORITES_JSON_BAK, null), false);
        if (!resolved.equals(raw)) {
            sp.edit().putString(KEY_FAVORITES_JSON, resolved).apply();
        }
        try {
            JSONArray a = new JSONArray(resolved);
            java.util.Set<String> seen = new java.util.HashSet<>();
            boolean migrated = false;
            for (int i = 0; i < a.length(); i++) {
                String e = a.optString(i, null);
                if (e == null || e.isEmpty()) continue;
                // D10: legacy "label|uri" entries migrate to the
                // length-prefixed v2 form on first read.
                String norm = normalizeFavoriteEntry(e);
                if (!norm.equals(e)) migrated = true;
                if (seen.add(favoriteKey(norm))) out.add(norm);
            }
            if (migrated) {
                JSONArray na = new JSONArray();
                for (String e : out) na.put(e);
                // Keep the pre-migration array as backup:
                // legacy parse is best-effort, recovery copy
                // must exist before cementing v2 form.
                sp.edit()
                        .putString(KEY_FAVORITES_JSON_BAK, resolved)
                        .putString(KEY_FAVORITES_JSON, na.toString())
                        .apply();
            }
        } catch (JSONException ignored) {
            // resolveArray only returns a string that parses (or
            // "[]"), so this cannot be reached in practice.
        }
        return out;
    }

    /** Replace the whole ordered favourites list. Also drops
     *  the legacy set key, so the old unordered store can
     *  never come back as a second source of truth. */
    public void setFavorites(List<String> v) {
        synchronized (FAVORITES_LOCK) { setFavoritesLocked(v); }
    }

    private void setFavoritesLocked(List<String> v) {
        List<String> kept = new ArrayList<>();
        if (v != null) {
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (String e : v) {
                if (e == null || e.isEmpty()) continue;
                String norm = normalizeFavoriteEntry(e);
                if (seen.add(favoriteKey(norm))) kept.add(norm);
            }
        }
        // Cap at 1,000, pruning oldest first: pin order is age
        // order (first pinned = front), so the front goes first.
        kept = JsonBackupChunk.capFront(kept, JsonBackupChunk.MAX_ENTRIES);
        JSONArray a = new JSONArray();
        for (String e : kept) a.put(e);
        SharedPreferences.Editor ed = sp.edit();
        // Back up the previous store BEFORE overwriting it, only
        // if it still parses as a JSON array — a corrupt main must
        // not overwrite a good backup. The unpin/forget paths
        // scrub their entries from the backup afterwards, so a
        // later fallback cannot resurrect them.
        String candidate = JsonBackupChunk.backupCandidateArray(
                safeString(sp, KEY_FAVORITES_JSON, null));
        if (candidate != null) {
            ed.putString(KEY_FAVORITES_JSON_BAK, candidate);
        }
        ed.putString(KEY_FAVORITES_JSON, a.toString())
                .remove(KEY_FAVORITES).apply();
    }

    /** Scrub every backup entry pointing at a matching URI, so a
     *  forgotten/unpinned favourite cannot resurrect from the
     *  backup even if it only exists there. */
    protected void scrubFavoritesBak(final DataWipe.KeyMatcher uriMatcher) {
        synchronized (FAVORITES_LOCK) { scrubFavoritesBakLocked(uriMatcher); }
    }

    private void scrubFavoritesBakLocked(final DataWipe.KeyMatcher uriMatcher) {
        if (uriMatcher == null) return;
        String bak = safeString(sp, KEY_FAVORITES_JSON_BAK, null);
        if (bak == null) return;
        sp.edit().putString(KEY_FAVORITES_JSON_BAK,
                JsonBackupChunk.scrubStringArray(bak,
                        new DataWipe.KeyMatcher() {
                            @Override public boolean matches(String entry) {
                                return uriMatcher.matches(favoriteUri(entry));
                            }
                        })).apply();
    }

    /** Pin one entry — appended at the END, so it shows last.
     *  Already pinned: no-op, stays in its place. */
    public void addFavorite(String entry) {
        synchronized (FAVORITES_LOCK) { addFavoriteLocked(entry); }
    }

    private void addFavoriteLocked(String entry) {
        if (entry == null || entry.isEmpty()) return;
        List<String> favs = favorites();
        String key = favoriteKey(entry);
        for (String e : favs) if (favoriteKey(e).equals(key)) return;
        favs.add(entry);
        setFavorites(favs);
    }



    /** v3.4: a folder is pinned if ANY favourite points at its URI,
     *  whatever title it was pinned under. Matching on "title|uri"
     *  let the same folder be pinned twice when it was opened under
     *  a different title. */
    public boolean isFavoriteUri(String uri) {
        if (uri == null) return false;
        // C17: same normalized identity as dedupe (host case/port/
        // encoding fold), not exact-string.
        String key = favoriteKey(encodeFavorite("", uri));
        for (String e : favorites()) if (key.equals(favoriteKey(e))) return true;
        return false;
    }

    /** v3.4: unpin every favourite that points at this URI. */
    public void removeFavoriteUri(final String uri) {
        synchronized (FAVORITES_LOCK) { removeFavoriteUriLocked(uri); }
    }

    private void removeFavoriteUriLocked(final String uri) {
        if (uri == null) return;
        List<String> favs = favorites();
        boolean changed = false;
        String key = favoriteKey(encodeFavorite("", uri));
        for (java.util.Iterator<String> it = favs.iterator(); it.hasNext(); ) {
            if (key.equals(favoriteKey(it.next()))) { it.remove(); changed = true; }
        }
        if (changed) setFavorites(favs);
        // Scrub the backup too (also when the entry only exists
        // there): an unpinned favourite must not resurrect.
        scrubFavoritesBak(new DataWipe.KeyMatcher() {
            @Override public boolean matches(String k) {
                return favoriteKey(encodeFavorite("", uri))
                        .equals(favoriteKey(encodeFavorite("", k)));
            }
        });
    }

    // ---------------------------------------------------------------
    // D10 favourite encoding. Legacy entries are "label|uri": a
    // crafted folder name containing "|smb://evil/share/" or
    // "|/some/path" hijacked the parse, so the favourite pointed
    // at the injected target instead of the pinned item. New
    // entries are length-prefixed:
    //   "nexfav2:<labelLength>:<label><uri>"
    // The label may contain anything (pipes, fake URIs); the
    // length says exactly where it ends. Legacy entries are
    // migrated on read/write (normalizeFavoriteEntry) using the
    // best legacy parse below, then rewritten in v2 form, so the
    // ambiguous format exists only until the next favourites
    // access after update. Pure. Tested.
    // ---------------------------------------------------------------
    // Printable prefix: favourites persist inside
    // SharedPreferences XML, where U+0001 is not a valid
    // XML 1.0 character and could corrupt the whole prefs
    // file. Legacy \u0001v2: entries still decode below.
    private static final String FAVORITE_V2_PREFIX = "nexfav2:";
    private static final String FAVORITE_V2_LEGACY_PREFIX = "\u0001v2:";

    static String encodeFavorite(String label, String uri) {
        String l = label == null ? "" : label;
        String u = uri == null ? "" : uri;
        // v2 decode only accepts smb:// or absolute paths;
        // anything else stays in the legacy readable form
        // instead of becoming an unreadable entry.
        if (!u.startsWith("smb://") && !u.startsWith("/"))
            return l + "|" + u;
        return FAVORITE_V2_PREFIX + l.length() + ":" + l + u;
    }

    /** {label, uri} when entry is a well-formed v2 entry, else
     *  null. The URI must look like a favourite target (smb://
     *  or an absolute local path), so a legacy label that merely
     *  starts with the prefix cannot spoof the format. */
    private static String[] decodeFavoriteV2(String entry) {
        if (entry == null) return null;
        String prefix = entry.startsWith(FAVORITE_V2_PREFIX)
                ? FAVORITE_V2_PREFIX
                : entry.startsWith(FAVORITE_V2_LEGACY_PREFIX)
                        ? FAVORITE_V2_LEGACY_PREFIX : null;
        if (prefix == null) return null;
        int colon = entry.indexOf(':', prefix.length());
        if (colon < 0) return null;
        int len;
        try {
            len = Integer.parseInt(
                    entry.substring(prefix.length(), colon));
        } catch (NumberFormatException e) {
            return null;
        }
        int labelStart = colon + 1;
        if (len < 0 || labelStart + len > entry.length()) return null;
        String label = entry.substring(labelStart, labelStart + len);
        String uri = entry.substring(labelStart + len);
        if (!uri.startsWith("smb://") && !uri.startsWith("/")) return null;
        return new String[]{label, uri};
    }

    /** Any entry (v2 or legacy) rewritten in v2 form. A legacy
     *  entry with no separator is kept as-is (label == uri, the
     *  historical "weird" shape callers already handle). */
    static String normalizeFavoriteEntry(String entry) {
        if (entry == null || entry.isEmpty()) return entry;
        if (decodeFavoriteV2(entry) != null) return entry;
        int bar = favoriteSeparator(entry);
        if (bar < 0) return entry;
        return encodeFavorite(entry.substring(0, bar),
                entry.substring(bar + 1));
    }

    /** The URI part of a favourite entry. */
    static String favoriteUri(String entry) {
        String[] v2 = decodeFavoriteV2(entry);
        if (v2 != null) return v2[1];
        int bar = favoriteSeparator(entry);
        return bar < 0 ? entry : entry.substring(bar + 1);
    }

    /** The label part of a favourite entry. */
    static String favoriteLabel(String entry) {
        String[] v2 = decodeFavoriteV2(entry);
        if (v2 != null) return v2[0];
        int bar = favoriteSeparator(entry);
        return bar < 0 ? entry : entry.substring(0, bar);
    }

    /** Legacy "label|uri" separator, migration parse only. Every
     *  '|' that starts a plausible URI ("|smb://" or "|/") is a
     *  candidate. The real separator is the one whose label
     *  matches the URI's last path segment (a pinned folder's
     *  label is its name); failing that, the LAST candidate —
     *  an injected "|smb://evil/" inside the label always comes
     *  before the real separator, so last-candidate parsing
     *  recovers the pinned target, where the old first-candidate
     *  parse returned the injected one. */
    protected static int favoriteSeparator(String entry) {
        if (entry == null) return -1;
        int last = -1;
        for (int i = 0; i < entry.length(); i++) {
            if (entry.charAt(i) != '|') continue;
            String rest = entry.substring(i + 1);
            if (!rest.startsWith("smb://") && !rest.startsWith("/")) continue;
            last = i;
            // No early label-match return: an injected
            // "|smb://evil/share/" followed by the real URI
            // also "ends with the label" (the real target is
            // its tail), so first-match picks the injection.
            // Last candidate is the real separator.
        }
        if (last >= 0) return last;
        return entry.indexOf('|');
    }


    /** One-time migration from the old unordered string set
     *  (KEY_FAVORITES) to the ordered JSON array. Runs lazily
     *  on the first favorites() read after the update, and
     *  only when the new key does not exist yet:
     *  - old set empty/missing: nothing to carry over — the
     *    new store is written as "[]" so this never runs again.
     *  - old set non-empty: every entry is carried over, none
     *    lost, none duplicated (favorites() dedupes on read).
     *    The old set carries no order, so the migrated list is
     *    sorted alphabetically ONCE for a deterministic starting
     *    order — from then on, insertion order rules: newly
     *    pinned folders append at the end.
     *  The old key is removed, so it is never read again. */
    protected void migrateFavoritesOnce() {
        if (sp.contains(KEY_FAVORITES_JSON)) return;
        // Main missing but a backup exists: the main was lost after
        // the ordered store was already in use — restore the
        // backup instead of re-running the legacy migration.
        String bak = safeString(sp, KEY_FAVORITES_JSON_BAK, null);
        if (JsonBackupChunk.isJsonArray(bak)) {
            sp.edit().putString(KEY_FAVORITES_JSON, bak)
                    .remove(KEY_FAVORITES).apply();
            return;
        }
        Set<String> old = safeStringSet(sp, KEY_FAVORITES, null);
        if (old == null || old.isEmpty()) {
            sp.edit().putString(KEY_FAVORITES_JSON, "[]")
                    .remove(KEY_FAVORITES).apply();
            return;
        }
        List<String> ordered = new ArrayList<>(old);
        java.util.Collections.sort(ordered, String.CASE_INSENSITIVE_ORDER);
        setFavorites(ordered);
    }

    // ---- v3.4 saved server logins ----
    //
    // Stored in their OWN preferences file (LOGINS_NAME), which is
    // excluded from cloud backup and device transfer
    // (res/xml/backup_rules.xml, res/xml/data_extraction_rules.xml).
    // Format: a JSON array of {"host","share","user","pass"} objects,
    // so a '|' in any field round-trips intact (the old
    // "host|share|user|pass" string cut a password like "ab|cd" to
    // "ab"). The password is encrypted with a device-only Keystore
    // key (SecretStore).

    /** One saved login. pass is the plain password. */
}
