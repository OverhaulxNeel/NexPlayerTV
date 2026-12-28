package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

/** "label|uri" favourite entries: the URI is found even when the
 *  folder name itself contains '|'. */
public class FavoritesTest {

    @Test public void splitsPlainEntry() {
        assertEquals("Movies", Prefs.favoriteLabel("Movies|/storage/emulated/0/Movies"));
        assertEquals("/storage/emulated/0/Movies", Prefs.favoriteUri("Movies|/storage/emulated/0/Movies"));
    }

    @Test public void labelWithPipeLocal() {
        String e = "A|B|/storage/emulated/0/A|B";
        assertEquals("A|B", Prefs.favoriteLabel(e));
        assertEquals("/storage/emulated/0/A|B", Prefs.favoriteUri(e));
    }

    @Test public void labelWithPipeSmb() {
        String e = "Show | Season 1|smb://nas/share/Show | Season 1/";
        assertEquals("Show | Season 1", Prefs.favoriteLabel(e));
        assertEquals("smb://nas/share/Show | Season 1/", Prefs.favoriteUri(e));
    }

    @Test public void favoriteKeyFoldsSmbSpellingNotTitle() {
        // Same folder, two titles / host spellings: one key.
        assertEquals(
                Prefs.favoriteKey("Movies|smb://NAS/share/Movies/"),
                Prefs.favoriteKey("Films|smb://nas:445/share/movies/"));
        // Different folder or local case: different keys.
        assertFalse(Prefs.favoriteKey("A|smb://nas/share/A/")
                .equals(Prefs.favoriteKey("B|smb://nas/share/B/")));
        assertFalse(Prefs.favoriteKey("A|/storage/Movies")
                .equals(Prefs.favoriteKey("A|/storage/movies")));
    }

    @Test public void entryWithoutSeparatorIsAllUri() {
        assertEquals("weird", Prefs.favoriteUri("weird"));
        assertEquals("weird", Prefs.favoriteLabel("weird"));
    }
    @Test public void v2EncodingRoundTripsDelimiterInjection() {
        String evil = "Movies|smb://evil/share/|/etc";
        String e = Prefs.encodeFavorite(evil, "smb://nas/share/Movies/");
        assertEquals(evil, Prefs.favoriteLabel(e));
        assertEquals("smb://nas/share/Movies/", Prefs.favoriteUri(e));
        String local = Prefs.encodeFavorite("A|/evil", "/storage/A|/evil");
        assertEquals("A|/evil", Prefs.favoriteLabel(local));
        assertEquals("/storage/A|/evil", Prefs.favoriteUri(local));
    }

    @Test public void legacyInjectionMigratesToRealTarget() {
        // Label crafted with an injected URI; real target follows.
        String legacy = "Movies|smb://evil/share/|smb://nas/share/Movies/";
        assertEquals("smb://nas/share/Movies/", Prefs.favoriteUri(legacy));
        String norm = Prefs.normalizeFavoriteEntry(legacy);
        assertEquals("smb://nas/share/Movies/", Prefs.favoriteUri(norm));
        // Migration is idempotent.
        assertEquals(norm, Prefs.normalizeFavoriteEntry(norm));
        String legacyLocal = "Pics|/evil|/storage/Pics";
        assertEquals("/storage/Pics", Prefs.favoriteUri(legacyLocal));
    }
}
