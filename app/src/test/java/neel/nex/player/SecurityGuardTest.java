package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Guard tests for the TV audit fixes H1/M1/M4 + redaction,
 *  bidi, hidden-path and JSON-cap lows. Source-grep style where
 *  the behaviour needs a device (manifest, update dialog). */
public class SecurityGuardTest {

    private static String read(String path) throws Exception {
        // Unit tests run with the module dir as working directory;
        // fall back to repo-root-relative.
        File f = new File(path);
        if (!f.isFile()) f = new File("app/" + path);
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }

    @Test public void h1NoArgClientDoesNotForceSmb1() throws Exception {
        String src = read("src/main/java/neel/nex/player/SmbClient.java");
        assertTrue(src.contains("public SmbClient() {"));
        assertFalse(src.contains("public SmbClient() {\n        this(true);"));
        // Playback only adds --smb-force-v1 behind the flag.
        String player = read("src/main/java/neel/nex/player/PlayerEngineChunk.java");
        assertTrue(player.contains("if (forceV1) options.add(\"--smb-force-v1\")"));
    }

    @Test public void m1UpdateVerifiesPackageAndSignature() throws Exception {
        String dialog = read("src/main/java/neel/nex/player/UpdateDialog.java");
        assertTrue(dialog.contains("verifiedFile()"));
        assertTrue(dialog.contains("SecUtil.verifyUpdateApk"));
        String sec = read("src/main/java/neel/nex/player/SecUtil.java");
        assertTrue(sec.contains("getPackageArchiveInfo"));
        assertTrue(sec.contains("ctx.getPackageName().equals(archive.packageName)"));
        assertTrue(sec.contains("certHashes"));
    }

    @Test public void m4EncodedTraversalCannotEscape() {
        assertFalse(FolderTree.isSafeName("%2e%2e"));
        assertFalse(FolderTree.isSafeName("a%2fb"));
        assertFalse(FolderTree.isSafeRel("Show/%2e%2e/x"));
        assertEquals("%2E%2E", FileOps.encodeSegment(".."));
        assertEquals("a%2520b", FileOps.encodeSegment("a%20b"));
        assertTrue(FileOps.isStrictlyInside(
                "smb://h/share/Movies/x.mkv", "smb://h/share"));
        assertFalse(FileOps.isStrictlyInside(
                "smb://h/share2/x.mkv", "smb://h/share"));
        assertFalse(FileOps.isStrictlyInside(
                "smb://h/share/../secret", "smb://h/share"));
        assertFalse(FileOps.isStrictlyInside(
                "smb://h/share/%2e%2e/secret", "smb://h/share"));
        String joined = FileCopier.joinName("smb://h/share/", "%2e%2e");
        assertFalse(FileOps.isStrictlyInside(joined, "smb://h/share")
                && joined.contains("/../"));
    }

    @Test public void redactionStripsCredentials() {
        String out = SecUtil.redact(
                "smb://fakeuser:fakesecret@nas/share --smb-pwd=fakehunter password: x");
        assertFalse(out.contains("fakeuser"));
        assertFalse(out.contains("fakesecret"));
        assertFalse(out.contains("fakehunter"));
        assertTrue(out.contains("smb://[redacted]@nas/share"));
    }

    @Test public void redactionStripsBareEncodedUserinfo() {
        // libVLC demux shape: no scheme, percent-encoded password
        // characters inside location='...'. Fake values only.
        String out = SecUtil.redact(
                "libvlc debug: creating demux: access='smb' demux='any' "
                        + "location='fakeuser:fake%3Apass%25word@192.0.2.10/share/Show.S01E01.mkv' "
                        + "file='(null)'");
        assertFalse(out.contains("fakeuser"));
        assertFalse(out.contains("fake%3Apass"));
        assertFalse(out.contains("pass%25word"));
        assertTrue(out.contains("location='[redacted]@192.0.2.10/share/Show.S01E01.mkv'"));
    }

    @Test public void redactionStripsEveryUserinfoForm() {
        String out = SecUtil.redact(
                "a fakeuser%3Afakepass%40nas.example/share "
                        + "b fakeuser@nas.example/share "
                        + "c --smb-user=fakeuser --smb-pwd='fake pass' "
                        + "d Authorization: Basic Zm9vOmJhcg== "
                        + "e smb://fakeuser:fake%40pass@nas.example:445/share");
        assertFalse(out.contains("fakeuser"));
        assertFalse(out.contains("fakepass"));
        assertFalse(out.contains("fake pass"));
        assertFalse(out.contains("Zm9vOmJhcg"));
        assertFalse(out.contains("fake%40pass"));
        assertTrue(out.contains("[redacted]@nas.example/share"));
        assertTrue(out.contains("[redacted]@nas.example:445/share"));
    }

    @Test public void bidiRejectedAndSanitized() {
        assertTrue(SecUtil.hasBidiControls("movie\u202Emkv.exe"));
        assertEquals("moviemkv.exe",
                SecUtil.sanitizeDisplay("movie\u202Emkv.exe"));
        assertTrue(FileOps.validateName("a\u2066b", true) != null);
    }

    @Test public void hiddenEncodedDotSegmentsDetected() {
        assertTrue(HiddenPaths.isHidden("smb://h/share/%2ehidden/x.mkv"));
        assertTrue(HiddenPaths.isHidden("smb://h/share/a%2f.hidden/x.mkv"));
        assertTrue(HiddenPaths.isHidden("/storage/.hidden/x.mkv"));
        assertFalse(HiddenPaths.isHidden("smb://h/share/Movies/x.mkv"));
    }

    @Test public void verboseLogNeedsFileLoggingSwitch() throws Exception {
        // --logfile alone never creates vlc.log; --file-logging is
        // the switch, and --verbose=-1 makes the higher-ranked
        // Android logcat logger refuse so the file logger is
        // selected (--log-verbose=3 sets its verbosity). Both
        // engines must pass the whole set, never --verbose=2.
        for (String path : new String[]{
                "src/main/java/neel/nex/player/PlayerEngineChunk.java",
                "src/tv/java/neel/nex/player/TvAudioEngineChunk.java"}) {
            String src = read(path);
            assertTrue(src.contains("options.add(\"--verbose=-1\")"));
            assertTrue(src.contains("options.add(\"--file-logging\")"));
            assertTrue(src.contains("options.add(\"--logmode=text\")"));
            assertTrue(src.contains("options.add(\"--log-verbose=3\")"));
            assertTrue(src.contains("\"--logfile=\""));
            assertFalse(src.contains("--verbose=2"));
        }
    }

    @Test public void advancedDialogTvFocusSegmentsNoPhoneRipple() throws Exception {
        String layout = read("src/main/res/layout/dialog_advanced.xml");
        assertFalse(layout.contains("ripple_r9"));
        assertFalse(layout.contains("ripple_r12"));
        assertTrue(layout.contains("@drawable/tv_action_row_bg"));
        assertTrue(layout.contains("52dp"));
        // M5 warning caption present and not a D-pad stop.
        assertTrue(layout.contains("@string/settings_custom_vlc_warning"));
        assertTrue(layout.contains("android:focusable=\"false\""));
    }

    @Test public void signingModeDefaultIsSmart() throws Exception {
        // Default mode is Smart Signing everywhere it is decided:
        // the pure logic, the Prefs default, the no-arg client.
        assertEquals(SmbSigning.SMART, SmbSigning.DEFAULT);
        assertEquals(SmbSigning.SMART, SmbSigning.normalize(null));
        assertEquals(SmbSigning.SMART, SmbSigning.normalize("bogus"));
        String prefs = read("src/main/java/neel/nex/player/PrefsSettingsChunk.java");
        assertTrue(prefs.contains("KEY_SMB_SIGNING, SmbSigning.DEFAULT"));
        String client = read("src/main/java/neel/nex/player/SmbClient.java");
        assertTrue(client.contains("this(false, SmbSigning.DEFAULT, null)"));
        // No hardcoded signing literal anywhere in the JCIFS setup:
        // the mode decides, via SmbSigning.
        assertFalse(client.contains(
                "\"jcifs.smb.client.signingPreferred\", \"true\""));
        assertFalse(client.contains(
                "\"jcifs.smb.client.signingPreferred\", \"false\""));
        assertTrue(client.contains("SmbSigning.jcifsSigned(this.signingMode)"));
        String uri = read("src/main/java/neel/nex/player/SmbUriChunk.java");
        assertTrue(uri.contains("SmbSigning.copySigned(SmbSigning.normalize(mode))"));
    }

    @Test public void signingModeMatrix() {
        // Off: unsigned everywhere. On: signed everywhere incl.
        // copy. Smart: signed browse/login, unsigned bulk copy.
        assertFalse(SmbSigning.jcifsSigned(SmbSigning.OFF));
        assertFalse(SmbSigning.copySigned(SmbSigning.OFF));
        assertTrue(SmbSigning.jcifsSigned(SmbSigning.ON));
        assertTrue(SmbSigning.copySigned(SmbSigning.ON));
        assertTrue(SmbSigning.jcifsSigned(SmbSigning.SMART));
        assertFalse(SmbSigning.copySigned(SmbSigning.SMART));
    }

    @Test public void signingPropertyMapsFullMinimalBaseWorker() throws Exception {
        // Off/On/Smart (+ unknown = Smart) x browse/copy decision
        // x full/minimal property set: signingPreferred and
        // ipcSigningEnforced always carry the same value. Base
        // contexts pass jcifsSigned(mode), copy workers pass
        // copySigned(mode) into these same two builders.
        String[] modes = {SmbSigning.OFF, SmbSigning.ON,
                SmbSigning.SMART, "bogus", null};
        for (String mode : modes) {
            boolean[] decisions = {SmbSigning.jcifsSigned(mode),
                    SmbSigning.copySigned(mode)};
            for (boolean signing : decisions) {
                java.util.Properties[] sets = {
                        SmbClient.defaultProperties(false, signing),
                        SmbClient.minimalProperties(false, signing)};
                for (java.util.Properties props : sets) {
                    assertEquals(String.valueOf(signing), props.getProperty(
                            "jcifs.smb.client.signingPreferred"));
                    assertEquals(String.valueOf(signing), props.getProperty(
                            "jcifs.smb.client.ipcSigningEnforced"));
                }
            }
        }
        // One shared builder: the two signing keys are set in
        // exactly one place, used by both property sets; base
        // and worker construction both go through full-then-
        // minimal, with no default-context fallback.
        String client = read("src/main/java/neel/nex/player/SmbClient.java");
        assertEquals(1, client.split("\"jcifs.smb.client.signingPreferred\"", -1).length - 1);
        assertEquals(1, client.split("\"jcifs.smb.client.ipcSigningEnforced\"", -1).length - 1);
        assertTrue(client.contains("applySigning(p, signing)"));
        assertTrue(client.contains("applySigning(minimal, signing)"));
        assertTrue(client.contains("defaultProperties(preferSmb1, signing)"));
        assertTrue(client.contains("minimalProperties(preferSmb1, signing)"));
        assertFalse(client.contains("import jcifs.context.SingletonContext"));
        String uri = read("src/main/java/neel/nex/player/SmbUriChunk.java");
        assertTrue(uri.contains(
                "SmbClient.defaultProperties(preferSmb1, signing)"));
        assertTrue(uri.contains(
                "SmbClient.minimalProperties(preferSmb1, signing)"));
        assertFalse(uri.contains("import jcifs.context.SingletonContext"));
    }

    @Test public void signingModeCapturedOncePerTransfer() throws Exception {
        // One persisted-mode read per transfer (in transferBytes);
        // parallel probe/workers and the sequential fallback all
        // receive that captured mode, so a Settings change applies
        // to the next transfer only. The capture logs mode +
        // browse/copy decisions, with no host/user/secret.
        String transfer = read(
                "src/main/java/neel/nex/player/FileCopierTransferChunk.java");
        assertEquals(1, transfer.split("copySigningMode\\(activity\\)", -1).length - 1);
        assertTrue(transfer.contains(
                "final String signingMode = copySigningMode(activity)"));
        assertTrue(transfer.contains("expected, signingMode)"));
        assertTrue(transfer.contains("progress,\n                        signingMode)"));
        assertTrue(transfer.contains("\"copy signing mode=\" + signingMode"));
        assertTrue(transfer.contains(
                "\" browseSigning=\" + SmbSigning.jcifsSigned(signingMode)"));
        assertTrue(transfer.contains(
                "\" copySigning=\" + SmbSigning.copySigned(signingMode)"));
        // Every SMBJ/JCIFS copy connection in the transfer uses
        // the captured mode, never a fresh read or a literal.
        assertFalse(transfer.contains("connectSmbjFor(src.uri, srcCreds, SmbSigning"));
        assertTrue(transfer.contains("newWorkerContext(signingMode)"));
    }

    @Test public void smbjSigningConfigsAndNegotiationFallback() throws Exception {
        String smbj = read("src/main/java/neel/nex/player/SmbjCopy.java");
        // Signed config: full dialect set + signing on.
        assertTrue(smbj.contains("SMB2Dialect.SMB_3_1_1"));
        assertTrue(smbj.contains("SMB2Dialect.SMB_3_0_2"));
        assertTrue(smbj.contains(".withSigningEnabled(true)"));
        // Unsigned fast path: SMB 2.1 only + signing off.
        assertTrue(smbj.contains("CONFIG_UNSIGNED"));
        assertTrue(smbj.contains(".withSigningEnabled(false)"));
        // Unsigned retry in Sign On only on negotiation failure,
        // and the log lines state mode + dialect + signing.
        // M6 fail-closed: Sign On never retries unsigned.
        assertTrue(smbj.contains("no unsigned downgrade"));
        assertFalse(smbj.contains("catch (NegotiationFailed"));
        assertTrue(smbj.contains("UNSIGNED-fallback"));
        assertTrue(smbj.contains("\"smbj connect mode=\""));
        assertTrue(smbj.contains("signing=\" + c.signingLabel()"));
    }

    @Test public void signingSelectorInAdvancedDialog() throws Exception {
        String layout = read("src/main/res/layout/dialog_advanced.xml");
        assertTrue(layout.contains("@+id/signOff"));
        assertTrue(layout.contains("@+id/signOn"));
        assertTrue(layout.contains("@+id/signSmart"));
        assertTrue(layout.contains("@+id/signNote"));
        // TV segmented look: seg_track track, tv_seg_bg segments
        // (focus/selected selector), no phone ripple foreground.
        assertTrue(layout.contains("@drawable/seg_track"));
        assertFalse(layout.contains("ripple_r9"));
        String strings = read("src/main/res/values/strings.xml");
        assertTrue(strings.contains(">Sign Off<"));
        assertTrue(strings.contains(">Sign On<"));
        assertTrue(strings.contains(">Smart Sign<"));
        assertFalse(strings.contains(">Smart Signing<"));
        // Labels auto-shrink instead of ellipsizing at large font scales.
        assertTrue(layout.contains("app:autoSizeTextType=\"uniform\""));
        assertTrue(layout.contains("app:autoSizeMinTextSize=\"10sp\""));
        String chunk = read(
                "src/main/java/neel/nex/player/SettingsAdvancedChunk.java");
        assertTrue(chunk.contains("prefs.setSmbSigningMode(value)"));
        assertTrue(chunk.contains("R.drawable.tv_seg_bg"));
    }

    @Test public void customOptionsWarningShown() throws Exception {
        String layout = read("src/main/res/layout/dialog_advanced.xml");
        assertTrue(layout.contains("@string/settings_custom_vlc_warning"));
        String strings = read("src/main/res/values/strings.xml");
        assertTrue(strings.contains("settings_custom_vlc_warning"));
        assertTrue(strings.contains("We are not responsible for your loss."));
    }

    @Test public void lockIconAutoHidesAndTapReshows() throws Exception {
        String dialogs = read(
                "src/main/java/neel/nex/player/PlayerLockChunk.java");
        assertTrue(dialogs.contains("showLockTemporarily()"));
        assertTrue(dialogs.contains("postDelayed(hideLockRunnable, 2500)"));
        assertTrue(dialogs.contains("removeCallbacks(hideLockRunnable)"));
        String state = read(
                "src/main/java/neel/nex/player/PlayerStateChunk.java");
        assertTrue(state.contains("hideLockRunnable"));
        String activity = read(
                "src/main/java/neel/nex/player/PlayerActivity.java");
        // Locked tap re-shows the icon temporarily, never controls.
        assertTrue(activity.contains("if (locked) showLockTemporarily();"));
        String ret = read(
                "src/main/java/neel/nex/player/PlayerReturnChunk.java");
        assertTrue(ret.contains("showLockTemporarily();"));
        // TV lock unlock: 3 fresh Right clicks within 5 s,
        // repeats ignored, unlocking press swallowed until UP,
        // locked keys consumed, hint under the icon. Holding
        // Right must never unlock or seek.
        assertTrue(dialogs.contains("onLockRightClick()"));
        assertTrue(dialogs.contains("lockRightClicks >= 3"));
        assertTrue(dialogs.contains("now - lockRightWindowStart > 5000"));
        assertTrue(dialogs.contains("swallowRightUntilUp = true"));
        assertTrue(dialogs.contains("resetLockClicks()"));
        assertFalse(dialogs.contains("startLockHold"));
        assertTrue(ret.contains("KEYCODE_DPAD_RIGHT"));
        assertTrue(ret.contains("event.getRepeatCount() == 0"));
        assertTrue(ret.contains("onLockRightClick();"));
        assertTrue(ret.contains("swallowRightUntilUp"));
        assertFalse(ret.contains("if (locked) unlock();"));
        String tvLayout = read("src/tv/res/layout/activity_player.xml");
        assertTrue(tvLayout.contains("@+id/tvLockHint"));
        assertTrue(tvLayout.contains("@string/player_press_right_unlock"));
        String strings = read("src/main/res/values/strings_player.xml");
        assertTrue(strings.contains("Press Right 3 times to unlock"));
    }

    @Test public void smb1RetryNeverDowngradesWhenToggleOff() throws Exception {
        // Downward SMB2/3 -> SMB1 retry gated on Prefer SMB 1;
        // upward SMB1 -> SMB2/3 retry (forceSmb1 true) always allowed.
        String gate = "(forceSmb1 || (prefs != null && prefs.preferSmb1()))";
        String video = read(
                "src/main/java/neel/nex/player/PlayerStartChunk.java");
        assertTrue(video.contains(gate));
        String audio = read("src/tv/java/neel/nex/player/TvAudioEngineChunk.java");
        assertTrue(audio.contains(gate));
    }

    @Test public void jsonSizeCap() {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < JsonBackupChunk.MAX_JSON_CHARS; i++) b.append('1');
        assertFalse(JsonBackupChunk.isJsonArray(b.toString()));
        assertTrue(JsonBackupChunk.isJsonArray("[1]"));
    }
}
