package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Item 4 guard: home-network gate for automatic credential use. */
public class HomeGateGuardTest {

    private static String read(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile()) f = new File("app/" + path);
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }

    private static String main(String name) throws Exception {
        return read("src/main/java/neel/nex/player/" + name);
    }

    @Test public void sameIpDifferentMacIsNotTrusted() {
        assertFalse(SecUtil.identityMatches(
                "192.0.2.1", "aa:bb:cc:dd:ee:01",
                "192.0.2.1", "aa:bb:cc:dd:ee:02"));
        assertTrue(SecUtil.identityMatches(
                "192.0.2.1", "AA-BB-CC-DD-EE-01",
                "192.0.2.1", "aa:bb:cc:dd:ee:01"));
    }

    @Test public void unknownIdentityIsNotTrusted() {
        assertFalse(SecUtil.identityMatches(null, null, "192.0.2.1", "aa:bb:cc:dd:ee:01"));
        assertFalse(SecUtil.identityMatches("192.0.2.1", null, "192.0.2.1", "aa:bb:cc:dd:ee:01"));
        assertFalse(SecUtil.identityMatches("192.0.2.1", "aa:bb:cc:dd:ee:01", "192.0.2.1", null));
        assertFalse(SecUtil.identityMatches("192.0.2.1", "aa:bb:cc:dd:ee:01", null, "aa:bb:cc:dd:ee:01"));
        assertFalse(SecUtil.identityMatches("192.0.2.1", "00:00:00:00:00:00",
                "192.0.2.1", "00:00:00:00:00:00"));
    }

    @Test public void arpMacParsing() {
        String arp = "IP address HW type Flags HW address Mask Device\n"
                + "192.0.2.1 0x1 0x2 aa:bb:cc:dd:ee:01 * eth0\n"
                + "192.0.2.9 0x1 0x0 00:00:00:00:00:00 * eth0\n";
        assertEquals("aa:bb:cc:dd:ee:01", SecUtil.parseArpMac(arp, "192.0.2.1"));
        assertNull(SecUtil.parseArpMac(arp, "192.0.2.9"));
        assertNull(SecUtil.parseArpMac(arp, "192.0.2.2"));
        assertNull(SecUtil.parseArpMac(null, "192.0.2.1"));
    }

    @Test public void autoSitesUseGatedCreds() throws Exception {
        assertTrue(main("PrefsServersChunk.java")
                .contains("SecUtil.trustedForAutoAuth(appCtx, host) ? credsFor(host) : null"));
        for (String f : new String[]{"FileOps.java", "FileCopier.java",
                "FileCopierBatchStartChunk.java", "FileDeletePromptChunk.java",
                "ApkDiagChunk.java"}) {
            assertTrue(f, main(f).contains("autoCredsFor("));
        }
        // Identity is recorded only at explicit connect sites,
        // never in scan/probe/thumbnail code.
        for (String f : new String[]{"SmbScanChunk.java",
                "ThumbnailLoader.java", "MediaAdapter.java"}) {
            assertFalse(f, main(f).contains("armIdentityRecord"));
        }
        assertTrue(main("BrowserSignInChunk.java").contains("armIdentityRecordExplicit"));
        assertTrue(main("BrowserSignInChunk.java").contains("recordIdentityIfArmed"));
        assertTrue(main("SmbSetupCredsChunk.java").contains("armIdentityRecord"));
        // No SSID/location permission for the gate.
        String manifest = read("src/main/AndroidManifest.xml");
        assertFalse(manifest.contains("ACCESS_FINE_LOCATION"));
        assertFalse(manifest.contains("ACCESS_COARSE_LOCATION"));
    }
}
