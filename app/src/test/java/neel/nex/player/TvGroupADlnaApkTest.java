package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Group A item 2 guards: DLNA evil.apk fails closed at both
 *  layers. Title is server-controlled and never decides
 *  installability; install needs an SMB/local URI path ending
 *  .apk. Legit DLNA video still plays, legit SMB/local APK
 *  still installs. */
public class TvGroupADlnaApkTest {

    @Test public void dlnaApkTitleOrUriIsOther() {
        // evil.apk title over a video URI, and the mirror image.
        assertEquals("other", DlnaClient.kindOf(false, "evil.apk",
                "http://192.168.1.5/video.mp4", null, null));
        assertEquals("other", DlnaClient.kindOf(false, "Movie.mp4",
                "http://192.168.1.5/evil.apk", null, null));
        assertEquals("other", DlnaClient.kindOf(false, "EVIL.APK",
                "http://192.168.1.5/v", null, null));
        // Query/fragment cannot launder the path extension.
        assertEquals("other", DlnaClient.kindOf(false, "Movie",
                "http://192.168.1.5/evil.apk?x=.mp4", null, null));
        assertEquals("other", DlnaClient.kindOf(false, "Movie",
                "http://192.168.1.5/evil.APK#frag", null, null));
        // Bidi/format controls and trailing dots hide nothing.
        assertEquals("other", DlnaClient.kindOf(false, "evil.apk\u202E",
                "http://192.168.1.5/video.mp4", null, null));
        assertEquals("other", DlnaClient.kindOf(false, "evil.apk.",
                "http://192.168.1.5/video.mp4", null, null));
        // Fragment-only .apk is not a path .apk: video still plays.
        assertEquals("video", DlnaClient.kindOf(false, "Movie",
                "http://192.168.1.5/video.mp4#.apk", null, null));
        assertEquals("video", DlnaClient.kindOf(false, "Movie.mkv",
                "http://192.168.1.5/v?id=3", null, null));
    }

    @Test public void dlnaItemNeverInstallable() {
        MediaItem evil = new MediaItem("evil.apk",
                "http://192.168.1.5/video.mp4", false, false, 0, "video");
        assertFalse(evil.isApk());
        assertFalse(evil.isInstallableApk());
        assertTrue(evil.isVideo());
        // Even with an .apk URI path, http/upnp never installs.
        assertFalse(new MediaItem("evil.apk",
                "http://192.168.1.5/evil.apk", false, false, 0, "video")
                .isInstallableApk());
        assertFalse(new MediaItem("evil.apk",
                "upnp://192.168.1.5/evil.apk", false, false, 0, null)
                .isInstallableApk());
        assertFalse(new MediaItem("evil.apk",
                "http://192.168.1.5/evil.apk", false, true, 0, null)
                .isInstallableApk());
    }

    @Test public void smbTitleSpoofNotInstallable() {
        // Server-controlled SMB title over a video URI.
        assertFalse(new MediaItem("evil.apk",
                "smb://192.168.1.5/Share/video.mp4", false, true, 0)
                .isInstallableApk());
        // Video title over an .apk URI: not an APK row either.
        assertFalse(new MediaItem("Movie.mp4",
                "smb://192.168.1.5/Share/evil.apk", false, true, 0)
                .isInstallableApk());
        // Query cannot turn a video path into an .apk path.
        assertFalse(new MediaItem("evil.apk",
                "smb://192.168.1.5/Share/video.mp4?x=.apk", false, true, 0)
                .isInstallableApk());
    }

    @Test public void legitSmbAndLocalApkInstallable() {
        assertTrue(new MediaItem("NexPlayer.apk",
                "smb://192.168.1.5/Share/NexPlayer.apk", false, true, 0)
                .isInstallableApk());
        assertTrue(new MediaItem("App.APK",
                "smb://NAS/Share/App.APK", false, true, 0)
                .isInstallableApk());
        assertTrue(new MediaItem("App.apk",
                "/storage/emulated/0/Download/App.apk", false, false, 0)
                .isInstallableApk());
        assertFalse(new MediaItem("App.apk",
                "/storage/emulated/0/Download/App.apk", true, false, 0)
                .isInstallableApk());
    }

    @Test public void dlnaEntryUriRulesHold() {
        assertTrue(DlnaClient.listable("http://192.168.1.5:8200/video.mp4"));
        assertFalse(DlnaClient.listable("http://8.8.8.8/video.mp4"));
        assertFalse(DlnaClient.listable("http://192.168.1.5@8.8.8.8/video.mp4"));
        assertFalse(DlnaClient.listable("http://user:pass@192.168.1.5/v"));
        assertFalse(DlnaClient.listable("http://nas.local/v"));
        assertFalse(DlnaClient.listable("https://192.168.1.5/v"));
        assertFalse(DlnaClient.listable("smb://192.168.1.5/share"));
        assertFalse(DlnaClient.listable("file:///sdcard/evil.apk"));
    }
}
