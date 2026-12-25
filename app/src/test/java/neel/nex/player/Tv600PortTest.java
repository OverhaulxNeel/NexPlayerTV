package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 6.0.0 guards: DLNA pure rules, email-username play URI,
 *  session-only logins, and source pins for the VAPT/update-link
 *  port so a later edit cannot silently undo them. */
public class Tv600PortTest {

    @Test public void dlnaKindRules() {
        assertEquals("folder", DlnaClient.kindOf(true, "Movies", "upnp://192.168.1.5/x", null, null));
        assertEquals("video", DlnaClient.kindOf(false, "Movie.mkv", "http://192.168.1.5/v", null, null));
        assertEquals("audio", DlnaClient.kindOf(false, "Song", "http://192.168.1.5/a.mp3", null, null));
        assertEquals("audio", DlnaClient.kindOf(false, "Song", "http://192.168.1.5/a", "Artist", null));
        assertEquals("video", DlnaClient.kindOf(false, "Episode 1", "http://192.168.1.5/v?id=3", null, null));
        assertEquals("other", DlnaClient.kindOf(false, "Cover.jpg", "http://192.168.1.5/c", null, null));
    }

    @Test public void dlnaListableOnlyPrivateLan() {
        assertTrue(DlnaClient.listable("upnp://192.168.1.5:8200/root"));
        assertTrue(DlnaClient.listable("http://10.0.0.2:32469/video"));
        assertTrue(DlnaClient.listable("http://172.16.0.9/x"));
        assertFalse(DlnaClient.listable("http://8.8.8.8/x"));
        assertFalse(DlnaClient.listable("http://user:pass@192.168.1.5/x"));
        assertFalse(DlnaClient.listable("http://nas.local/x"));
        assertFalse(DlnaClient.listable("smb://192.168.1.5/share"));
        assertFalse(DlnaClient.listable(null));
    }

    @Test public void dlnaServerNameTrimmed() {
        assertEquals("DESKTOP-PC", DlnaClient.serverName("DESKTOP-PC:"));
        assertEquals("Media server", DlnaClient.serverName("  "));
        assertEquals("Media server", DlnaClient.serverName(null));
    }

    @Test public void emailUsernameNotEmbeddedInPlayUri() {
        String uri = "smb://192.168.1.5/Movies/a.mkv";
        assertEquals(uri, SmbClient.playUri(uri, "user@example.com", "secret"));
        String embedded = SmbClient.playUri(uri, "neel", "secret");
        assertTrue(embedded.startsWith("smb://neel:secret@192.168.1.5/"));
    }

    @Test public void sessionOnlyLoginStaysInMemory() {
        SessionLogins.clearAll();
        SessionLogins.setRemember("192.168.1.5", false);
        assertTrue(SessionLogins.sessionOnly("192.168.1.5"));
        SessionLogins.put("192.168.1.5", "neel", "pw");
        assertEquals("pw", SessionLogins.passFor("192.168.1.5", "neel"));
        assertNull(SessionLogins.passFor("192.168.1.5", "other"));
        SessionLogins.setRemember("192.168.1.5", true);
        assertFalse(SessionLogins.sessionOnly("192.168.1.5"));
        assertNull(SessionLogins.passFor("192.168.1.5", "neel"));
        SessionLogins.clearAll();
    }

    @Test public void dlnaMediaItemKindOverride() {
        MediaItem v = new MediaItem("Episode 1", "http://192.168.1.5/v", false, false, 0, "video");
        assertTrue(v.isVideo());
        assertFalse(v.isAudio());
        MediaItem a = new MediaItem("Song", "http://192.168.1.5/a", false, false, 0, "audio");
        assertTrue(a.isAudio());
        assertFalse(a.isVideo());
    }

    private static String read(String rel) throws Exception {
        String[] candidates = {rel, "app/" + rel, "../app/" + rel};
        for (String c : candidates) {
            File f = new File(c);
            if (f.isFile()) {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            }
        }
        fail("cannot locate " + rel);
        return "";
    }

    @Test public void updateLinksUseOverhaulxNeel() throws Exception {
        String code = read("src/main/java/neel/nex/player/UpdateChecker.java");
        assertTrue(code.contains("api.github.com/repos/OverhaulxNeel/NexPlayerTV"));
        assertTrue(code.contains("github.com/OverhaulxNeel/NexPlayerTV"));
        assertFalse(code.contains("Blank" + "NameUser"));
    }

    @Test public void vaptAndVersionPins() throws Exception {
        String gradle = read("build.gradle");
        assertTrue(gradle.contains("versionCode 66"));
        assertTrue(gradle.contains("versionName '6.0.6'"));
        assertTrue(gradle.contains("minSdk 24"));
        assertTrue(gradle.contains("minifyEnabled true"));
        assertTrue(gradle.contains("shrinkResources true"));
        assertTrue(gradle.contains("debuggable false"));
        assertTrue(gradle.contains("enableV1Signing false"));
        String manifest = read("src/main/AndroidManifest.xml");
        assertTrue(manifest.contains("android:allowBackup=\"false\""));
        assertTrue(manifest.contains("android:usesCleartextTraffic=\"false\""));
        assertTrue(manifest.contains("@xml/network_security_config"));
    }

    @Test public void smb1DefaultOffMigrationPin() throws Exception {
        String prefs = read("src/main/java/neel/nex/player/Prefs.java");
        assertTrue(prefs.contains("migrateSmb1DefaultOffOnce"));
        assertTrue(prefs.contains("KEY_SMB1_DEFAULT_OFF_MIGRATED"));
        assertTrue(prefs.contains("dlnaEnabled()"));
    }
}
