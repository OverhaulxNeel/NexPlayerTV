package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

/** Stale discovery: a completed subnet scan drops discovered
 *  servers it no longer finds; saved hosts always survive. */
public class StaleDiscoveryTest {

    private static String read(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile()) f = new File("app/" + path);
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }

    @Test public void staleDiscoveredDropsSavedSurvives() {
        List<SmbClient.SmbServer> live = Arrays.asList(
                new SmbClient.SmbServer("ROUTER", "192.168.1.1"));
        List<SmbClient.SmbServer> out = SmbClient.mergeLiveAndSaved(
                live, new HashSet<>(Arrays.asList("192.168.1.9")));
        // Live + saved only: the once-discovered phone server
        // (not live, not saved) is not resurrected.
        assertEquals(2, out.size());
        assertEquals("192.168.1.1", out.get(0).address);
        assertEquals("192.168.1.9", out.get(1).address);
    }

    @Test public void savedAlreadyLiveNotDuplicated() {
        List<SmbClient.SmbServer> live = Arrays.asList(
                new SmbClient.SmbServer("NAS", "192.168.1.9"));
        List<SmbClient.SmbServer> out = SmbClient.mergeLiveAndSaved(
                live, new HashSet<>(Arrays.asList("192.168.1.9", "nas", "")));
        // Dedupe is by address only: a saved name-host stays as
        // its own row (a live name is attacker-controlled and
        // must never suppress the saved row/login).
        assertEquals(2, out.size());
    }

    @Test public void scanCachesLiveOnlyWhenAuthoritative() throws Exception {
        String src = read(
                "src/main/java/neel/nex/player/SmbSetupListChunk.java");
        assertTrue(src.contains("authoritative = result.complete"));
        assertTrue(src.contains(
                "cacheServers(selfSmbSetupActivity(), live)"));
        assertTrue(src.contains("mergeLiveAndSaved(live, saved)"));
        // The old immortal merge must not come back on the
        // authoritative path: quick results merge only in the
        // no-subnet branch, after the authoritative check.
        int auth = src.indexOf("if (authoritative)");
        int quickMerge = src.indexOf("for (SmbClient.SmbServer q : quick)");
        assertTrue(auth >= 0 && quickMerge > auth);
        assertFalse(src.contains("cacheServers(selfSmbSetupActivity(), found);\n                }\n                runOnUiThread"));
    }

    @Test public void unsavedRowHasRemoveEscape() throws Exception {
        String setup = read(
                "src/main/java/neel/nex/player/SmbSetupListChunk.java");
        assertTrue(setup.contains("removeDiscoveredServer(server)"));
        assertTrue(setup.contains("R.string.smb_remove_discovered"));
        String scan = read(
                "src/main/java/neel/nex/player/SmbScanChunk.java");
        assertTrue(scan.contains("removeCachedServer"));
        assertTrue(scan.contains("removeCachedServersMatching"));
    }
}
