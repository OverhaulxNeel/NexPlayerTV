package neel.nex.player;
import static org.junit.Assert.*;
import org.junit.Test;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
public class Tv703Test {
    private static String read(String r) throws Exception {
        for (String c : new String[]{r, "app/" + r}) {
            File f = new File(c);
            if (f.isFile()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail(r); return "";
    }
    @Test public void dlnaEvilApkTitleRefused() {
        assertEquals("other", DlnaClient.kindOf(false, "evil.apk", "http://192.168.1.5/movie.mp4", null, null));
        assertEquals("other", DlnaClient.kindOf(false, "EVIL.APK", "http://192.168.1.5/movie.mp4", null, null));
        assertEquals("other", DlnaClient.kindOf(false, "Movie", "http://192.168.1.5/evil.apk?x=.mp4", null, null));
        assertFalse(DlnaClient.listable("http://8.8.8.8/movie.mp4"));
        assertEquals("video", DlnaClient.kindOf(false, "Movie.mkv", "http://192.168.1.5/movie.mkv", null, null));
        MediaItem dlna = new MediaItem("evil.apk", "http://192.168.1.5/movie.mp4", false, false, 0, "video");
        assertFalse(dlna.isApk());
        assertFalse(dlna.isInstallableApk());
        MediaItem smb = new MediaItem("app.apk", "smb://192.168.1.5/share/app.apk", false, true, 0);
        assertTrue(smb.isApk());
        assertTrue(smb.isInstallableApk());
    }
    @Test public void nameHostResolveAndGuestFirstPins() throws Exception {
        String start = read("src/main/java/neel/nex/player/PlayerStartChunk.java");
        assertTrue(start.contains("ensureForVlc"));
        assertTrue(start.contains("playableForVlc"));
        assertTrue(start.contains("smbCredentialOptions(smbUser, smbPass)"));
        String signIn = read("src/main/java/neel/nex/player/BrowserSignInChunk.java");
        assertTrue(signIn.contains("if (smbUser != null && !smbUser.isEmpty()) guestFirstAttempt = false;"));
    }
    @Test public void homeGatePins() throws Exception {
        String sec = read("src/main/java/neel/nex/player/SecUtil.java");
        assertTrue(sec.contains("trustedForAutoAuth"));
        assertTrue(sec.contains("recordIdentityIfArmed"));
        assertFalse(sec.contains("recordHomeIdentity"));
        String prefs = read("src/main/java/neel/nex/player/PrefsServersChunk.java");
        assertFalse(prefs.contains("recordNetworkIdentity"));
        String signIn = read("src/main/java/neel/nex/player/BrowserSignInChunk.java");
        assertFalse(signIn.contains("recordNetworkIdentity"));
        String setup = read("src/main/java/neel/nex/player/SmbSetupCredsChunk.java");
        assertTrue(setup.contains("armIdentityRecord"));
    }
}
