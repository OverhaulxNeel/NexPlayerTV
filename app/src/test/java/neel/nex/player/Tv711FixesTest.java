package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.videolan.libvlc.MediaPlayer;

import java.util.Arrays;
import java.util.List;

/** 7.1.1 bug-hunt fixes: pure-logic guards. */
public class Tv711FixesTest {

    @Test public void searchTokensAnyOrderAndFolder() {
        List<MediaItem> src = Arrays.asList(
                new MediaItem("Bleach.S04E10.mkv",
                        "/storage/emulated/0/Anime/Bleach.S04E10.mkv",
                        false, false, 1),
                new MediaItem("Other.mkv",
                        "/storage/emulated/0/Movies/Other.mkv",
                        false, false, 1));
        assertEquals(1, SearchFilter.filterVideos(src, "s04 bleach").size());
        assertEquals(1, SearchFilter.filterVideos(src, "anime bleach").size());
        assertEquals(0, SearchFilter.filterVideos(src, "bleach movies").size());
    }

    @Test public void naturalCompareNullSafe() {
        assertTrue(ItemSource.naturalCompare(null, "a") < 0);
        assertEquals(0, ItemSource.naturalCompare(null, null));
    }

    private static MediaPlayer.TrackDescription td(int id, String name)
            throws Exception {
        java.lang.reflect.Constructor<MediaPlayer.TrackDescription> c =
                MediaPlayer.TrackDescription.class
                        .getDeclaredConstructor(int.class, String.class);
        c.setAccessible(true);
        return c.newInstance(id, name);
    }

    @Test public void duplicateTrackNameRefused() throws Exception {
        MediaPlayer.TrackDescription[] tracks = {
                td(1, "English"), td(2, "English"), td(3, "Korean")};
        assertEquals(-2, PlayerTrackMatchChunk.findTrackByName(tracks, "English"));
        assertEquals(3, PlayerTrackMatchChunk.findTrackByName(tracks, "Korean"));
    }

    @Test public void historyFutureTimestampNotImmortal() throws Exception {
        org.json.JSONObject e = new org.json.JSONObject();
        e.put("updated", System.currentTimeMillis() + 365L * 86_400_000L);
        assertEquals(0, HistoryStore.saneUpdated(e, System.currentTimeMillis()));
    }

    @Test public void thumbnailKeyStripsFileSchemeForMtime() {
        MediaItem a = new MediaItem("x.mkv", "file:///nonexistent/x.mkv",
                false, false, 5);
        String key = ThumbnailLoader.cacheKeyFor(a);
        assertTrue(key.endsWith("|5|0"));
    }

    @Test public void favoriteKeyFoldsHostAndPort() {
        String a = PrefsFavoritesChunk.favoriteKey(
                PrefsFavoritesChunk.encodeFavorite("t", "smb://NAS:445/share/"));
        String b = PrefsFavoritesChunk.favoriteKey(
                PrefsFavoritesChunk.encodeFavorite("u", "smb://nas/share/"));
        assertEquals(a, b);
    }

    @Test public void dlnaCapsBounded() {
        assertTrue(DlnaClient.MAX_DISCOVERED_SERVERS <= 512);
        assertFalse(DlnaClient.listable("http://8.8.8.8/x"));
    }
}
