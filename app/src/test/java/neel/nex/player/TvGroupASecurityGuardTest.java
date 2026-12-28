package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Group A guard (phone 7.5.0 -> TV port, matrix batches 1/4/5):
 *  credential/dialog binding, remember/guest, DLNA confinement,
 *  SMB signing/discovery/URI grammar, identity trust, logs.
 *  Pure logic + source pins. C4/C7 must stay NOT applied. */
public class TvGroupASecurityGuardTest {

    private static String read(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile()) f = new File("app/" + path);
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }

    private static String main(String name) throws Exception {
        return read("src/main/java/neel/nex/player/" + name);
    }

    @Test public void smbHostAndShareGrammar() {
        assertTrue(NetworkGuard.validSmbHost("192.168.1.5"));
        assertTrue(NetworkGuard.validSmbHost("nas.local"));
        assertFalse(NetworkGuard.validSmbHost("192.168.001.5"));
        assertFalse(NetworkGuard.validSmbHost("user@192.168.1.5"));
        assertFalse(NetworkGuard.validSmbHost("192.168.1.5/share"));
        assertFalse(NetworkGuard.validSmbHost("192.168.1.5:445"));
        assertFalse(NetworkGuard.validSmbHost(" 192.168.1.5"));
        assertTrue(NetworkGuard.validShareName("My Movies"));
        assertFalse(NetworkGuard.validShareName(".."));
        assertFalse(NetworkGuard.validShareName("a/b"));
        assertFalse(NetworkGuard.validShareName("a\\b"));
        assertEquals("My%20Movies", NetworkGuard.encodeSegment("My Movies"));
        assertEquals("%2e%2e", NetworkGuard.encodeSegment(".."));
    }

    @Test public void dotSegmentsAndPlaylists() {
        assertTrue(NetworkGuard.hasDotSegment("smb://h/s/%2e%2e/x"));
        assertTrue(NetworkGuard.hasDotSegment("smb://h/s/../x"));
        assertFalse(NetworkGuard.hasDotSegment("smb://h/s/movie.mkv"));
        assertTrue(NetworkGuard.isPlaylistName("list.m3u8"));
        assertTrue(NetworkGuard.isPlaylistName("http://h/x.pls?y=1"));
        assertFalse(NetworkGuard.isPlaylistName("movie.mkv"));
    }

    @Test public void dialogBindingAndPendingWindow() {
        assertTrue(NetworkGuard.dialogHostMismatch(
                "Login", "smb://192.168.1.9/share", "192.168.1.5", null));
        assertFalse(NetworkGuard.dialogHostMismatch(
                "Login", "smb://192.168.1.5/share", "192.168.1.5", null));
        assertFalse(NetworkGuard.dialogHostMismatch(
                "Login", "enter password", "192.168.1.5", null));
        assertTrue(NetworkGuard.pendingLoginUsable(1000, 2000, 20000, 3, 3, false));
        assertFalse(NetworkGuard.pendingLoginUsable(1000, 99999, 20000, 3, 3, false));
        assertFalse(NetworkGuard.pendingLoginUsable(1000, 2000, 20000, 3, 4, false));
        assertFalse(NetworkGuard.pendingLoginUsable(1000, 2000, 20000, 3, 3, true));
    }

    @Test public void provenLogonFailureOnly() {
        assertTrue(NetworkGuard.isProvenLogonFailure("STATUS_LOGON_FAILURE"));
        assertTrue(NetworkGuard.isProvenLogonFailure("0xc000006d"));
        assertFalse(NetworkGuard.isProvenLogonFailure("connection reset"));
        assertFalse(NetworkGuard.isProvenLogonFailure(null));
    }

    @Test public void dlnaConfinement() {
        assertTrue(DlnaClient.listable("http://192.168.1.5:8200/root.xml"));
        assertFalse(DlnaClient.listable("http://8.8.8.8/movie.mp4"));
        assertFalse(DlnaClient.listable("http://192.168.001.5/movie.mp4"));
        assertFalse(DlnaClient.listable("http://192.168.1.5:99999/movie.mp4"));
        assertTrue(DlnaClient.entryAllowed("Movie", "http://192.168.1.5/movie.mkv"));
        assertFalse(DlnaClient.entryAllowed("Movie", "http://192.168.1.5/list.m3u"));
        assertFalse(DlnaClient.entryAllowed("evil.apk", "http://192.168.1.5/movie.mkv"));
        assertFalse(DlnaClient.entryAllowed("Movie", "http://192.168.1.5/%2e%2e/x.mkv"));
        assertTrue(DlnaClient.isPrivateV4("10.0.0.5"));
        assertFalse(DlnaClient.isPrivateV4("8.8.8.8"));
        assertTrue(DlnaClient.hasLeadingZeroOctet("192.168.001.5"));
    }

    @Test public void smbSubItemHostBinding() {
        assertTrue(VlcSmb.subItemAllowed(
                "smb://192.168.1.5/share/", "smb://192.168.1.5/share/movie.mkv"));
        assertFalse(VlcSmb.subItemAllowed(
                "smb://192.168.1.5/share/", "smb://192.168.1.9/share/movie.mkv"));
        assertFalse(VlcSmb.subItemAllowed(
                "smb://192.168.1.5/share/", "smb://192.168.1.5/other/movie.mkv"));
        assertFalse(VlcSmb.subItemAllowed(
                "smb://192.168.1.5/share/", "smb://user@192.168.1.5/share/movie.mkv"));
        assertFalse(VlcSmb.subItemAllowed(
                "smb://192.168.1.5/share/", "smb://192.168.1.5/share/%2e%2e/x"));
        assertFalse(VlcSmb.subItemAllowed(
                "smb://192.168.1.5/share/", "smb://192.168.1.5/share/a%2fb"));
        assertTrue(VlcSmb.subItemAllowed(
                "smb://192.168.1.5/", "smb://192.168.1.5/share/"));
    }

    @Test public void redactionCoversSecrets() {
        assertFalse(SecUtil.redact(":smb-pwd=hunter2").contains("hunter2"));
        assertFalse(SecUtil.redact("{\"password\":\"hunter2\"}").contains("hunter2"));
        assertFalse(SecUtil.redact("{\"token\":\"abc123\"}").contains("abc123"));
        assertFalse(SecUtil.redact("token=abc123").contains("abc123"));
        assertFalse(SecUtil.redact("api_key: abc123").contains("abc123"));
        assertFalse(SecUtil.redact("secret=abc123").contains("abc123"));
        assertFalse(SecUtil.redact("smb://user:pa@ss@192.168.1.5/s")
                .contains("pa@ss"));
        assertFalse(SecUtil.redact("password: my pass phrase")
                .contains("pass phrase"));
    }

    @Test public void credOptionStripsNewlines() {
        assertEquals("ab", PlayerEngineChunk.credOption("a\r\nb"));
        assertEquals("", PlayerEngineChunk.credOption(null));
    }

    @Test public void discoveryFreshness() {
        assertTrue(SmbHostResolver.isFresh(1000, 2000, 60000));
        assertFalse(SmbHostResolver.isFresh(1000, 999999, 60000));
        assertFalse(SmbScanChunk.cachedServersFresh(1000,
                1000 + 31L * 24 * 3600 * 1000));
    }

    @Test public void sourcePins() throws Exception {
        // H1/H4: pending-login binding + session-only purge.
        String browse = main("VlcSmbBrowseChunk.java");
        assertTrue(browse.contains("dialogHostMismatch"));
        assertTrue(browse.contains("pendingLoginUsable"));
        assertTrue(main("NexPlayerApp.java").contains("sessionOnlyHosts"));
        // M6: Sign-On fail-closed, proven-logon WORKGROUP retry.
        String smbj = main("SmbjCopy.java");
        assertTrue(smbj.contains("isProvenLogonFailure"));
        // M9/D13: log cap + tail export.
        assertTrue(main("DebugLog.java").contains("MAX_LOG_BYTES"));
        assertTrue(main("AboutActivity.java").contains("combinedText"));
        // D7: no raw Log outside NexLog in Group A files.
        for (String f : new String[]{"SecretStore.java", "DlnaClient.java",
                "SmbClient.java", "ApkInstaller.java"}) {
            assertFalse(f, main(f).contains("Log.w(")
                    || main(f).contains("Log.e("));
        }
        // Identity: per-host arm/record, old global gate gone.
        assertFalse(main("SecUtil.java").contains("recordHomeIdentity"));
        assertTrue(main("PrefsServersChunk.java")
                .contains("trustedForAutoAuth(appCtx, host)"));
    }

    @Test public void c4c7NotApplied() throws Exception {
        // C4: TV launcher activity stays exported.
        String manifest = read("src/main/AndroidManifest.xml");
        assertTrue(manifest.contains(
                "android:name=\".MainActivity\" android:exported=\"true\""));
        // C7: now-playing title stays (it is the feature).
        assertTrue(main("TvMediaSession.java")
                .contains("METADATA_KEY_TITLE"));
    }
}
