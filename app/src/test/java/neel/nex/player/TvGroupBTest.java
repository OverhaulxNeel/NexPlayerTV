package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/** Group B port guards (phone 7.5.0 -> TV, applicability matrix
 *  batches 2/3/5): delete containment, temp-rename transfer,
 *  move manifest, refcounted registry, APK/update caps+identity,
 *  deferred audio name-host / back-stack / password-clear.
 *  C4/C7 warnings: launcher exported=true and TV now-playing
 *  title stay — phone fixes must NOT be applied there. */
public class TvGroupBTest {

    private static String read(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile()) f = new File("app/" + path);
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }

    private static MediaItem smb(String uri) {
        return new MediaItem("x", uri, true, true, 0);
    }

    // D1/L22 delete containment
    @Test public void deleteContainmentRefusesDotSegments() {
        assertFalse(FileDeleter.isInsideFolder(
                smb("smb://host/share/%2e%2e/other/"), "smb://host/share/"));
        assertFalse(FileDeleter.isInsideFolder(
                smb("smb://host/share/../other/"), "smb://host/share/"));
        assertFalse(FileDeleter.isInsideFolder(
                smb("smb://host/share2/x"), "smb://host/share/"));
        assertFalse(FileDeleter.isInsideFolder(
                smb("smb://host/share/"), "smb://host/share/"));
        assertTrue(FileDeleter.isInsideFolder(
                smb("smb://HOST/SHARE/a..b.mkv"), "smb://host/share/"));
        assertTrue(FileOps.hasDotSegment("smb://h/s/a%2fb"));
        assertFalse(FileOps.hasDotSegment("/storage/a%2e%2e.mkv"));
    }

    @Test public void reservedNamesAndByteLength() {
        assertTrue(FileOps.isReservedName("CON"));
        assertTrue(FileOps.isReservedName("aux.txt"));
        assertTrue(FileOps.isReservedName("COM1.mkv"));
        assertFalse(FileOps.isReservedName("console.mkv"));
        assertFalse(FileOps.isReservedName("COM10.mkv"));
        // Reserved only refused on SMB; local CON is legal.
        assertNull(FileOps.validateName("CON", false));
        assertNotNull(FileOps.validateName("CON", true));
    }

    // D12 saturating arithmetic + FolderTree caps
    @Test public void saturatingAddNeverWraps() {
        assertEquals(3, FolderTree.saturatingAdd(1, 2));
        assertEquals(Long.MAX_VALUE,
                FolderTree.saturatingAdd(Long.MAX_VALUE - 1, 100));
        assertEquals(Long.MAX_VALUE, FolderTree.saturatingAdd(5, -1));
        assertTrue(FolderTree.MAX_DEPTH > 0);
        assertTrue(FolderTree.MAX_ENTRIES > 0);
    }

    // D4 refcounted registry
    @Test public void registryRefcountAndOverlap() {
        String u = "/storage/Movies/a.mkv";
        TvTransferState.registerInFlight(u);
        TvTransferState.registerInFlight(u);
        TvTransferState.unregisterInFlight(u);
        assertTrue(TvTransferState.isInFlight(u));
        assertTrue(TvTransferState.isInFlight("/storage/Movies"));
        TvTransferState.unregisterInFlight(u);
        assertFalse(TvTransferState.isInFlight(u));
        assertTrue(TvTransferState.tryRegisterInFlight("/storage/Movies"));
        try {
            assertFalse(TvTransferState.tryRegisterInFlight(u));
            assertTrue(TvTransferState.tryRegisterInFlight(
                    "/storage/Other/b.mkv"));
            TvTransferState.unregisterInFlight("/storage/Other/b.mkv");
        } finally {
            TvTransferState.unregisterInFlight("/storage/Movies");
        }
    }

    // D2/D11 temp-rename transfer source guards
    @Test public void transferNeverTruncatesDestination() throws Exception {
        assertEquals("/storage/Movies/.nex-copy-u.tmp",
                FileCopier.tempSiblingUri("/storage/Movies/a.mkv", "u"));
        assertEquals("smb://nas/share/.nex-copy-u.tmp",
                FileCopier.tempSiblingUri("smb://nas/share/a.mkv", "u"));
        String t = read("src/main/java/neel/nex/player/FileCopierTransferChunk.java");
        assertTrue(t.contains("createTempSibling"));
        assertTrue(t.contains("verifyTransfer"));
        assertTrue(t.contains("renameTempToDest"));
        assertTrue(t.contains("NOFOLLOW_LINKS"));
        assertFalse(t.contains("void deletePartial"));
        assertFalse(t.contains("awaitTermination(Long.MAX_VALUE"));
        assertFalse(read("src/main/java/neel/nex/player/FileCopierBatchChunk.java")
                .contains("deletePartial"));
        assertFalse(read("src/main/java/neel/nex/player/FileCopierRunChunk.java")
                .contains("deletePartial"));
        String c = read("src/main/java/neel/nex/player/FileCopier.java");
        assertTrue(c.contains("recordMoveManifest"));
        assertTrue(c.contains("originalChanged(item, srcCreds, smb)"));
        assertTrue(read("src/main/java/neel/nex/player/SelectionTransferChunk.java")
                .contains("FileCopier.originalChanged"));
    }

    // M19/B-09/D14 APK caps + identity helpers
    @Test public void apkCapAndSpace() {
        assertEquals(500L * 1024 * 1024, ApkInstaller.MAX_APK_BYTES);
        assertTrue(ApkInstaller.apkSizeAllowed(ApkInstaller.MAX_APK_BYTES));
        assertTrue(ApkInstaller.apkSizeAllowed(0));
        assertFalse(ApkInstaller.apkSizeAllowed(ApkInstaller.MAX_APK_BYTES + 1));
        long mib = 1024L * 1024;
        assertTrue(ApkInstaller.spaceOk(0, 400 * mib, false));
        assertFalse(ApkInstaller.spaceOk(100 * mib, 400 * mib, false));
        assertFalse(ApkInstaller.spaceOk(500 * mib, 400 * mib, true));
        assertTrue(ApkInstaller.spaceOk(900 * mib, 400 * mib, true));
        assertTrue(ApkInstaller.signerNote(true, true, false)
                .contains("DIFFERENT"));
        assertEquals("ab", ApkInstaller.sanitizeForDisplay("a\u202Eb", 128));
    }

    // B-10/B-04 update trust + monotonicity
    @Test public void updateTrustAndVersion() {
        assertTrue(UpdateChecker.trustedApkUrl(
                "https://github.com/OverhaulxNeel/NexPlayerTV/releases/download/v1/a.apk"));
        assertFalse(UpdateChecker.trustedApkUrl(
                "https://github.com/OverhaulxNeel/NexPlayer/releases/download/v1/a.apk"));
        assertFalse(UpdateChecker.trustedApkUrl("https://evil.example/a.apk"));
        assertTrue(UpdateChecker.trustedReleaseUrl(
                "https://github.com/OverhaulxNeel/NexPlayerTV/releases/v1"));
        assertFalse(UpdateChecker.trustedReleaseUrl(
                "https://github.com/OverhaulxNeel/NexPlayer/releases/v1"));
        assertNull(UpdateChecker.versionRefusal(72, 71));
        assertNotNull(UpdateChecker.versionRefusal(71, 71));
        assertNotNull(UpdateChecker.versionRefusal(70, 71));
        assertEquals("NexPlayer.apk", UpdateChecker.safeFileName(".."));
        assertEquals("a_b.apk", UpdateChecker.safeFileName("a/b"));
    }

    // Deferred: audio name-host, back-stack, password clear;
    // keystore already session-only in TV tree.
    @Test public void deferredGuards() throws Exception {
        String audio = read("src/tv/java/neel/nex/player/TvAudioQueueChunk.java");
        assertTrue(audio.contains("needsNameResolution(playUri)"));
        assertTrue(audio.contains("ensureForVlc(askedUri)"));
        assertTrue(audio.contains("playableForVlc(playUri)"));
        assertFalse(audio.contains("SmbHostResolver.toVlc(playUri)"));
        String setup = read("src/main/java/neel/nex/player/SmbSetupCredsChunk.java");
        assertTrue(setup.contains("HomeRouter.homeIntent(this)"));
        assertFalse(setup.contains("new Intent(this, HomeActivity.class)"));
        String dlg = read("src/main/java/neel/nex/player/DialogInputs.java");
        assertTrue(dlg.contains("etPass.setSaveEnabled(false)"));
        assertTrue(dlg.contains("etPass.setText(\"\")"));
        String browse = read("src/main/java/neel/nex/player/VlcSmbBrowseChunk.java");
        assertFalse(browse.contains("postLogin(u, pass, true)"));
        assertTrue(browse.contains("dlg.postLogin(u, pass, store)"));
    }

    // C4/C7 do-not-apply warnings
    @Test public void c4c7NotApplied() throws Exception {
        String manifest = read("src/main/AndroidManifest.xml");
        assertTrue(manifest.contains(
                "<activity android:name=\".MainActivity\" android:exported=\"true\">"));
        assertFalse(manifest.contains("requestLegacyExternalStorage"));
        String tvManifest = read("src/tv/AndroidManifest.xml");
        assertTrue(tvManifest.contains("android:name=\".TvHomeActivity\""));
        assertTrue(tvManifest.contains("android:exported=\"true\""));
        // Provider authority is applicationId-derived (M18).
        assertTrue(manifest.contains("${applicationId}.fileprovider"));
    }

    @Test public void thumbnailNetworkTtl() {
        long now = 10L * 24 * 60 * 60_000L;
        assertTrue(ThumbnailLoader.diskCacheUsable(false, 0, now));
        assertTrue(ThumbnailLoader.diskCacheUsable(true, now - 1000, now));
        assertFalse(ThumbnailLoader.diskCacheUsable(true,
                now - ThumbnailLoader.NETWORK_FRAME_TTL_MS - 1, now));
        assertFalse(ThumbnailLoader.diskCacheUsable(true, 0, now));
    }

    @Test public void batchSourcesExemptFromDestRace() {
        TvTransferState.registerInFlight(Arrays.asList("/storage/In/a.mkv"));
        try {
            assertTrue(TvTransferState.tryRegisterInFlight(
                    "/storage/In/a.mkv",
                    Arrays.asList("/storage/In/a.mkv")));
            TvTransferState.unregisterInFlight("/storage/In/a.mkv");
            // Same URI without the exemption still blocks.
            assertFalse(TvTransferState.tryRegisterInFlight(
                    "/storage/In/a.mkv", Arrays.asList("/storage/Other")));
        } finally {
            TvTransferState.unregisterInFlight("/storage/In/a.mkv");
        }
    }
}
