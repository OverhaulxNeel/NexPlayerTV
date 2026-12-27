package neel.nex.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Negative cache for thumbnail loads: a failed frame load is
 *  not retried on every row bind until the TTL passes; a
 *  success clears the entry at once. */
public class ThumbnailFailCacheTest {
    @Test public void failureSuppressesUntilTtl() {
        String key = "smb://host/share/e01.mkv|user";
        ThumbnailLoader.noteLoadSuccess(key);
        assertFalse(ThumbnailLoader.recentlyFailed(key, 1_000_000L));
        ThumbnailLoader.noteLoadFailure(key, 1_000_000L);
        assertTrue(ThumbnailLoader.recentlyFailed(key, 1_000_001L));
        assertTrue(ThumbnailLoader.recentlyFailed(
                key, 1_000_000L + ThumbnailLoader.FAIL_TTL_MS - 1));
        assertFalse(ThumbnailLoader.recentlyFailed(
                key, 1_000_000L + ThumbnailLoader.FAIL_TTL_MS));
    }

    @Test public void successClearsFailure() {
        String key = "smb://host/share/e02.mkv|user";
        ThumbnailLoader.noteLoadFailure(key, 2_000_000L);
        ThumbnailLoader.noteLoadSuccess(key);
        assertFalse(ThumbnailLoader.recentlyFailed(key, 2_000_001L));
    }
}
