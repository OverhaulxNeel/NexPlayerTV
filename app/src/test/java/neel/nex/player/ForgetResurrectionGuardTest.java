package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;

/** Item 3 guard: forget cannot resurrect. Pure marker/session
 *  behaviour + source guards where a device would be needed. */
public class ForgetResurrectionGuardTest {

    private static String read(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile()) f = new File("app/" + path);
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }

    private static String main(String name) throws Exception {
        return read("src/main/java/neel/nex/player/" + name);
    }

    @Test public void saveDoesNotAnswerForget() {
        String host = "forget-guard-nas";
        DataWipe.markForgotten(Collections.singleton(host));
        assertTrue(DataWipe.wasForgotten(host));
        assertTrue(DataWipe.wasForgotten("FORGET-GUARD-NAS:445"));
        // A (stale/auto) save must not clear the marker.
        DataWipe.noteLoginSaved(host);
        assertTrue(DataWipe.wasForgotten(host));
        // Only the user's answer clears it, under any variant.
        DataWipe.clearForgotten("Forget-Guard-Nas.");
        assertFalse(DataWipe.wasForgotten(host));
    }

    @Test public void sessionLoginVariantsShareOneKey() {
        SessionLogins.setRemember("Session-NAS:445", false);
        assertTrue(SessionLogins.sessionOnly("session-nas"));
        SessionLogins.put("SESSION-NAS.", "fakeuser", "fakepass");
        assertEquals("fakepass",
                SessionLogins.passFor("session-nas:445", "fakeuser"));
        SessionLogins.forget("Session-Nas");
        assertFalse(SessionLogins.sessionOnly("session-nas"));
        assertNull(SessionLogins.passFor("session-nas", "fakeuser"));
    }

    @Test public void guestAndForgottenSavesAreRefused() throws Exception {
        String prefs = main("PrefsServersChunk.java");
        assertTrue(prefs.contains(
                "if (user == null || user.isEmpty()) return;"));
        assertTrue(prefs.contains("if (DataWipe.wasForgotten(host)) return;"));
    }

    @Test public void noPreVerificationSaveInDialogs() throws Exception {
        // The only saveServer in the browser flow is the proven
        // loadShares success; setup/manual/FileOps dialogs save none.
        String signIn = main("BrowserSignInChunk.java");
        assertTrue(signIn.contains(".saveServerAsync(host, \"\", fUser, fPass)"));
        assertFalse(signIn.contains("saveServer(host, \"\", smbUser"));
        assertFalse(main("SmbSetupCredsChunk.java").contains(".saveServer("));
        assertFalse(main("FileOps.java").contains(".saveServer("));
        // Proven folder listing saves; forgotten gate precedes listing.
        String load = main("BrowserLoadChunk.java");
        assertTrue(load.contains("DataWipe.wasForgotten(SmbClient.hostOf(currentUri))"));
        assertTrue(load.contains("hostPurgedAfter("));
        assertTrue(signIn.contains("hostPurgedAfter(host, fCredGen)"));
    }
}
