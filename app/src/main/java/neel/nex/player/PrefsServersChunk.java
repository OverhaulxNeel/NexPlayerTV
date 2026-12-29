package neel.nex.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;


import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** NexPlayer settings + saved servers + pinned favourites (SharedPreferences). */
/** Chunk of Prefs — split for size only; behavior identical to the
 *  original single file. See Prefs for the assembled class. */
abstract class PrefsServersChunk extends PrefsFavoritesChunk {
    /** One lock for saved-login read-modify-writes across all
     *  Prefs instances (sign-in save vs forget purge racing). */
    private static final Object SERVERS_LOCK = new Object();

    /** True when two stored host spellings are one server
     *  (case/port/encoding/trailing-dot fold). Pure. Tested. */
    static boolean sameSavedHost(String a, String b) {
        String na = DataWipe.normalizeHost(a);
        return !na.isEmpty() && na.equals(DataWipe.normalizeHost(b));
    }
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract Set<String> cachedServers();
    protected abstract String preferredServer();
    protected abstract Set<String> readEncryptedLegacyServers();
    protected abstract void setCachedServers(Set<String> v);
    protected abstract void setPreferredServer(String v);
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void migrateServersOnce();
    protected PrefsServersChunk(Context ctx) { super(ctx); }
    public static final class SavedServer {
        public final String host, share, user, pass;
        public SavedServer(String host, String share, String user, String pass) {
            this.host = host == null ? "" : host;
            this.share = share == null ? "" : share;
            this.user = user == null ? "" : user;
            this.pass = pass == null ? "" : pass;
        }
    }

    /** Every saved login, one per host, passwords decrypted. */
    public List<SavedServer> savedServers() {
        List<SavedServer> parsed =
                PrefsMigrationChunk.parseServersJson(storedServersJson());
        // One row per server identity: legacy duplicates under
        // variant spellings (NAS / nas:445) collapse, latest wins.
        List<SavedServer> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = parsed.size() - 1; i >= 0; i--) {
            SavedServer s = parsed.get(i);
            String key = DataWipe.normalizeHost(s.host) + "\n" + s.user;
            if (!DataWipe.normalizeHost(s.host).isEmpty()
                    && !seen.add(key)) continue;
            out.add(0, new SavedServer(s.host, s.share, s.user,
                    SecretStore.reveal(s.pass)));
        }
        return out;
    }

    /** Hosts that have a saved login (names only). */
    public Set<String> savedHosts() {
        Set<String> out = new HashSet<>();
        java.util.Set<String> seen = new HashSet<>();
        for (SavedServer s : PrefsMigrationChunk.parseServersJson(storedServersJson())) {
            // Dedupe by identity, keep a spelling for display;
            // a later duplicate spelling replaces the earlier.
            String key = DataWipe.normalizeHost(s.host);
            if (s.host.isEmpty() || key.isEmpty()) continue;
            if (!seen.add(key)) {
                out.removeIf(h -> sameSavedHost(h, s.host));
            }
            out.add(s.host);
        }
        return out;
    }

    /** Hosts whose saved login has a user but no stored
     *  password — the session-only ("Remember" unticked)
     *  marker that survives process death. Their libVLC
     *  keystore copy must be purged at startup (H4), because
     *  the in-memory session password is gone by then. */
    public Set<String> sessionOnlyHosts() {
        Set<String> out = new HashSet<>();
        for (SavedServer s : PrefsMigrationChunk.parseServersJson(storedServersJson())) {
            if (s.user == null || s.user.isEmpty()) continue;
            String p = SecretStore.reveal(s.pass);
            if (p == null || p.isEmpty()) {
                String key = DataWipe.normalizeHost(s.host);
                if (!key.isEmpty()) out.add(key);
            }
        }
        return out;
    }

    /** Save (or replace) one server login, keyed by host — one entry
     *  per host, so a stale guest entry can never shadow real creds.
     *  Empty-user logins are NOT saved: guest is not a saved login. */
    public void saveServer(String host, String share, String user, String pass) {
        synchronized (SERVERS_LOCK) { saveServerLocked(host, share, user, pass); }
    }

    /** A25: sealed-store save off the main thread (parse + Keystore
     *  seal + write). Fire-and-forget; SERVERS_LOCK serialises it
     *  against forget/removal, and saveServer's own guards
     *  (guest/forgotten) still apply at execution time. */
    public void saveServerAsync(final String host, final String share,
                                final String user, final String pass) {
        new Thread(new Runnable() {
            @Override public void run() { saveServer(host, share, user, pass); }
        }, "nex-save-server").start();
    }

    private void saveServerLocked(String host, String share, String user, String pass) {
        if (host == null || host.isEmpty()) return;
        // Guest saves nothing — and must not delete a saved login
        // either (the old empty-user write dropped the host entry).
        // Empty user is never persisted; Forget is the removal path.
        if (user == null || user.isEmpty()) return;
        // A forgotten-but-unanswered host cannot be re-saved by a
        // stale/auto callback: that resurrected the forgotten
        // login. Explicit Connect/Guest/manual clears the marker
        // first (DataWipe.clearForgotten), so a user re-add saves.
        if (DataWipe.wasForgotten(host)) return;
        List<SavedServer> existing =
                PrefsMigrationChunk.parseServersJson(storedServersJson());
        boolean adding = user != null && !user.isEmpty();
        boolean newHost = true;
        for (SavedServer s : existing) {
            if (sameSavedHost(s.host, host)) { newHost = false; break; }
        }
        // Cap at 1,000 saved logins. Credentials are never pruned
        // to make room: adding a NEW host at the cap is refused
        // (this login is simply not saved; callers ignore the
        // result and the sign-in itself is unaffected), while
        // replacing an existing host or dropping one (guest)
        // always stays allowed.
        if (adding && !JsonBackupChunk.serverAddAllowed(
                existing.size(), newHost, JsonBackupChunk.MAX_ENTRIES)) {
            NexLog.note(TAG, "saved server limit reached; login not saved");
            return;
        }
        List<SavedServer> kept = new ArrayList<>();
        for (SavedServer s : existing) {
            // A30: identity is host+user — saving a different
            // user on the same host must not silently overwrite
            // the previous user's saved login.
            if (!(sameSavedHost(s.host, host)
                    && s.user.equals(user))) kept.add(s);
        }
        if (adding && SessionLogins.sessionOnly(host)) {
            // 6.0.0 port (phone 5.3): "Remember password" unticked:
            // keep host + user on disk, password only in memory.
            SessionLogins.put(host, user, pass);
            pass = "";
        }
        if (adding) {
            String sealed = SecretStore.seal(pass);
            if (sealed == null) {
                // Encryption failed: refuse to store plaintext.
                // Any existing login for this host is kept as-is.
                NexLog.note(TAG, "password encryption failed; login not saved");
                return;
            }
            kept.add(new SavedServer(host, share, user, sealed));
        }
        writeServers(kept);
        if (adding) {
            DataWipe.noteLoginSaved(host);
            // Deliberately NO network-identity recording here:
            // saving a login is not proof the user connected on
            // this network (automatic resume re-listings re-save
            // too). Identity is recorded only on proof of a
            // user-armed connect (SecUtil.recordIdentityIfArmed).
        }
    }


    /** 4.5.0: remove every saved login whose host matches (forget
     *  a server — case/port/encoding variants of one host, see
     *  DataWipe), including any copy still sitting in the legacy
     *  login stores, so a deferred migration can never bring a
     *  forgotten login back. Returns logins removed. */
    public int removeServersMatching(DataWipe.KeyMatcher hostMatcher) {
        synchronized (SERVERS_LOCK) { return removeServersMatchingLocked(hostMatcher); }
    }

    private int removeServersMatchingLocked(DataWipe.KeyMatcher hostMatcher) {
        if (hostMatcher == null) return 0;
        SessionLogins.forgetMatching(hostMatcher);
        List<SavedServer> kept = new ArrayList<>();
        int removed = 0;
        for (SavedServer sv : PrefsMigrationChunk.parseServersJson(storedServersJson())) {
            if (hostMatcher.matches(sv.host)) removed++;
            else kept.add(sv);
        }
        writeServers(kept);
        // Scrub the backup of matching hosts too (also hosts that
        // only exist there): a forgotten login must never
        // resurrect from the last-known-good copy.
        scrubServersBak(hostMatcher);
        removed += purgeLegacyServers(hostMatcher);
        return removed;
    }

    /** 4.5.0: scrub the pre-4.0 login stores of matching hosts.
     *  Normally empty (migrateServersOnce moved and deleted them);
     *  they only still exist when migration was deferred because
     *  the legacy file could not be read into the new store. */
    protected int purgeLegacyServers(DataWipe.KeyMatcher hostMatcher) {
        int removed = 0;
        // Pre-3.4 plain string set in the main prefs file.
        Set<String> plain = safeStringSet(sp, KEY_SERVERS, null);
        if (plain != null && !plain.isEmpty()) {
            Set<String> kept = new HashSet<>();
            for (String e : plain) {
                String host = e == null ? "" : e.split("\\|", 2)[0];
                if (hostMatcher.matches(host)) removed++;
                else kept.add(e);
            }
            if (kept.isEmpty()) sp.edit().remove(KEY_SERVERS).apply();
            else sp.edit().putStringSet(KEY_SERVERS, kept).apply();
        }
        java.io.File legacyFile = new java.io.File(
                appCtx.getApplicationInfo().dataDir,
                "shared_prefs/" + LEGACY_SECURE_NAME + ".xml");
        if (!legacyFile.exists()) return removed;
        // Released 3.4-3.5.5 format first (encrypted string set),
        // exactly as migrateServersOnce reads it.
        Set<String> encrypted = readEncryptedLegacyServers();
        if (encrypted != null && !encrypted.isEmpty()) {
            Set<String> kept = new HashSet<>();
            for (String e : encrypted) {
                String host = e == null ? "" : e.split("\\|", 2)[0];
                if (hostMatcher.matches(host)) removed++;
                else kept.add(e);
            }
            try {
                MasterKey key = new MasterKey.Builder(appCtx)
                        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build();
                SharedPreferences old = EncryptedSharedPreferences.create(
                        appCtx, LEGACY_SECURE_NAME, key,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
                if (kept.isEmpty()) {
                    old.edit().clear().commit();
                    legacyFile.delete();
                } else {
                    old.edit().putStringSet(KEY_SERVERS, kept).commit();
                }
            } catch (Exception e) {
                NexLog.note(TAG, "legacy login scrub failed: " + SecUtil.redactError(e));
            }
            return removed;
        }
        // Unreleased feature-branch format: plain JSON in that file.
        try {
            SharedPreferences plainOld = appCtx.getSharedPreferences(
                    LEGACY_SECURE_NAME, Context.MODE_PRIVATE);
            String oldJson = plainOld.getString(KEY_SERVERS_JSON, null);
            if (oldJson != null) {
                List<SavedServer> kept = new ArrayList<>();
                for (SavedServer sv : PrefsMigrationChunk.parseServersJson(oldJson)) {
                    if (hostMatcher.matches(sv.host)) removed++;
                    else kept.add(sv);
                }
                if (kept.isEmpty()) {
                    plainOld.edit().clear().commit();
                    legacyFile.delete();
                } else {
                    plainOld.edit().putString(KEY_SERVERS_JSON,
                            PrefsMigrationChunk.serversToJson(kept)).commit();
                }
            }
        } catch (Exception e) {
            NexLog.note(TAG, "legacy login scrub failed: " + SecUtil.redactError(e));
        }
        return removed;
    }

    /** 4.5.0: unpin every favourite whose URI matches (forget a
     *  server). Through favorites()/setFavorites(), so pin order
     *  of the rest and the legacy-set removal hold. */
    public int removeFavoritesMatching(DataWipe.KeyMatcher uriMatcher) {
        if (uriMatcher == null) return 0;
        List<String> kept = new ArrayList<>();
        int removed = 0;
        for (String e : favorites()) {
            if (uriMatcher.matches(favoriteUri(e))) removed++;
            else kept.add(e);
        }
        if (removed > 0) setFavorites(kept);
        // Scrub the favourites backup of matching URIs too (also
        // entries that only exist there).
        scrubFavoritesBak(uriMatcher);
        return removed;
    }

    /** 4.5.0: drop remembered-server entries ("name|address")
     *  matching on either part (forget a server — it must not
     *  reappear from the discovery cache). */
    public int removeCachedServersMatching(DataWipe.KeyMatcher hostMatcher) {
        if (hostMatcher == null) return 0;
        Set<String> kept = new HashSet<>();
        int removed = 0;
        for (String e : cachedServers()) {
            String[] parts = e.split("\\|", -1);
            boolean hit = parts.length >= 1 && hostMatcher.matches(parts[0])
                    || parts.length >= 2 && hostMatcher.matches(parts[1]);
            if (hit) removed++;
            else kept.add(e);
        }
        if (removed > 0) setCachedServers(kept);
        return removed;
    }

    /** 4.5.0: drop typed share names ("host|share") for matching
     *  hosts (forget a server). */
    public int removeSavedSharesMatching(DataWipe.KeyMatcher hostMatcher) {
        if (hostMatcher == null) return 0;
        Set<String> kept = new HashSet<>();
        int removed = 0;
        for (String e : safeStringSet(sp, KEY_SAVED_SHARES, new HashSet<>())) {
            String host = e == null ? "" : e.split("\\|", -1)[0];
            if (hostMatcher.matches(host)) removed++;
            else kept.add(e);
        }
        if (removed > 0) sp.edit().putStringSet(KEY_SAVED_SHARES, kept).apply();
        return removed;
    }

    /** 4.5.0: clear the preferred-server marker when it points at
     *  a matching host (forget a server). */
    public boolean clearPreferredServerIfMatching(DataWipe.KeyMatcher hostMatcher) {
        if (hostMatcher == null) return false;
        String preferred = preferredServer();
        if (!preferred.isEmpty() && hostMatcher.matches(preferred)) {
            setPreferredServer("");
            return true;
        }
        return false;
    }

    /** [user, pass] saved for a host, or null. Guest/empty-user entries
     *  never count as saved credentials — the user must be asked. */
    public String[] credsFor(String host) {
        if (host == null) return null;
        // Latest matching login wins: legacy duplicates under
        // variant spellings must not let a stale password shadow
        // the one saved most recently.
        java.util.List<SavedServer> parsed =
                PrefsMigrationChunk.parseServersJson(storedServersJson());
        for (int i = parsed.size() - 1; i >= 0; i--) {
            SavedServer s = parsed.get(i);
            if (sameSavedHost(s.host, host) && !s.user.isEmpty()) {
                String p = SecretStore.reveal(s.pass);
                // 6.0.0 port (phone 5.3): no saved password:
                // this session's, if any.
                if (p == null || p.isEmpty()) {
                    String sp = SessionLogins.passFor(host, s.user);
                    if (sp != null) p = sp;
                }
                return new String[]{s.user, p};
            }
        }
        return null;
    }

    /** Saved login for AUTOMATIC use (thumbnail/metadata,
     *  copy/delete saved fallback, probe): only on the recorded
     *  network recorded for THIS host (SecUtil.trustedForAutoAuth);
     *  elsewhere or unknown, null so the caller prompts/skips
     *  instead of sending the login to a same-IP stranger.
     *  Explicit user connects use credsFor() (known-different
     *  gated at the tap) and arm record-on-proof. */
    public String[] autoCredsFor(String host) {
        return SecUtil.trustedForAutoAuth(appCtx, host) ? credsFor(host) : null;
    }

    protected String storedServersJson() {
        migrateServersOnce();
        // A corrupt main, or an empty main with a non-empty
        // backup, falls back to the last-known-good backup,
        // restored as main. Deliberate clears scrub the backup
        // (see writeServers / removeServersMatching), so an empty
        // main with a non-empty backup means the main was lost.
        String raw = safeString(secure, KEY_SERVERS_JSON, "[]");
        String resolved = JsonBackupChunk.resolveArray(
                raw, safeString(secure, KEY_SERVERS_JSON_BAK, null), true);
        if (!resolved.equals(raw)) {
            secure.edit().putString(KEY_SERVERS_JSON, resolved).apply();
        }
        // Re-seal any legacy plaintext password on read, so it
        // does not sit unencrypted in the store indefinitely.
        java.util.List<SavedServer> parsed =
                PrefsMigrationChunk.parseServersJson(resolved);
        boolean dirty = false;
        java.util.List<SavedServer> resealed = new java.util.ArrayList<>();
        for (SavedServer s : parsed) {
            if (!s.pass.isEmpty() && !SecretStore.isSealed(s.pass)) {
                String sealed = SecretStore.seal(s.pass);
                if (sealed != null) {
                    resealed.add(new SavedServer(s.host, s.share, s.user, sealed));
                    dirty = true;
                    continue;
                }
            }
            resealed.add(s);
        }
        if (dirty) {
            resolved = PrefsMigrationChunk.serversToJson(resealed);
            secure.edit().putString(KEY_SERVERS_JSON, resolved).apply();
        }
        return resolved;
    }

    /** Scrub matching hosts from the servers backup. */
    protected void scrubServersBak(DataWipe.KeyMatcher hostMatcher) {
        if (hostMatcher == null) return;
        String bak = safeString(secure, KEY_SERVERS_JSON_BAK, null);
        if (bak == null) return;
        secure.edit().putString(KEY_SERVERS_JSON_BAK,
                JsonBackupChunk.scrubServerArray(bak, hostMatcher)).apply();
    }

    /** Entries already carry their stored (sealed) password. */
    protected void writeServers(List<SavedServer> stored) {
        SharedPreferences.Editor ed = secure.edit();
        // Back up the previous store BEFORE overwriting it, only
        // if it still parses as a JSON array — a corrupt main must
        // not overwrite a good backup. Hosts this write drops
        // (guest sign-in replacing a saved login, forget) are
        // scrubbed from that backup copy, and a deliberate empty
        // store empties the backup, so the empty-main fallback in
        // storedServersJson() can never resurrect a removed login.
        if (stored == null || stored.isEmpty()) {
            ed.putString(KEY_SERVERS_JSON_BAK, "[]");
        } else {
            String candidate = JsonBackupChunk.backupCandidateArray(
                    safeString(secure, KEY_SERVERS_JSON, null));
            if (candidate != null) {
                final java.util.Set<String> keptHosts =
                        new java.util.HashSet<>();
                for (SavedServer sv : stored) {
                    keptHosts.add(DataWipe.normalizeHost(sv.host));
                }
                candidate = JsonBackupChunk.scrubServerArray(candidate,
                        new DataWipe.KeyMatcher() {
                            @Override public boolean matches(String host) {
                                return !keptHosts.contains(
                                        DataWipe.normalizeHost(host));
                            }
                        });
                ed.putString(KEY_SERVERS_JSON_BAK, candidate);
            }
        }
        ed.putString(KEY_SERVERS_JSON,
                PrefsMigrationChunk.serversToJson(stored)).apply();
    }

    /** One-time move of every older login store into this one:
     *  - pre-3.4: "host|share|user|pass" string set in the plain,
     *    backed-up main prefs file;
     *  - 3.4-3.5.5 releases: the same string set inside the
     *    EncryptedSharedPreferences file LEGACY_SECURE_NAME;
     *  - unreleased feature-branch 3.4: this JSON format, already
     *    sealed, in a plain prefs file named LEGACY_SECURE_NAME.
     *  Entries are merged one per host (newest store wins). The old
     *  copies are removed only after the new store is on disk. */
}
