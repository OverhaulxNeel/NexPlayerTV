package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Guards for the tiny-rotated-corner / aspect-stall fixes:
 *  the deferred-start deadline, the in-app landscape fallback
 *  translation, and the deduped aspect apply. */
public class PlayerPlaybackGateTest {

    @Test public void onResumeReentryCannotFireSafetyNetEarly() {
        // onCreate arms the wait in portrait...
        long deadline = PlayerPlaybackGate.armDeadline(1_000L, 0L);
        assertEquals(3_000L, deadline);
        // ...onResume re-enters a few ms later: the deadline is
        // kept, not cancelled or restarted, and the safety net
        // is not due — only the remaining wait is re-posted.
        assertEquals(deadline,
                PlayerPlaybackGate.armDeadline(1_010L, deadline));
        assertFalse(PlayerPlaybackGate.safetyNetDue(1_010L, deadline));
        assertEquals(1_990L,
                PlayerPlaybackGate.remainingWaitMs(1_010L, deadline));
        // Repeated re-entries still cannot shorten the wait.
        assertFalse(PlayerPlaybackGate.safetyNetDue(2_999L, deadline));
        assertEquals(1L,
                PlayerPlaybackGate.remainingWaitMs(2_999L, deadline));
    }

    @Test public void safetyNetFiresAtDeadline() {
        long deadline = PlayerPlaybackGate.armDeadline(1_000L, 0L);
        assertTrue(PlayerPlaybackGate.safetyNetDue(3_000L, deadline));
        assertTrue(PlayerPlaybackGate.safetyNetDue(9_000L, deadline));
        assertEquals(0L,
                PlayerPlaybackGate.remainingWaitMs(9_000L, deadline));
    }

    @Test public void unarmedGateIsNotDue() {
        // After onPause disarms (deadline 0), a return must arm
        // a fresh wait rather than firing the safety net.
        assertFalse(PlayerPlaybackGate.safetyNetDue(50_000L, 0L));
        assertEquals(PlayerPlaybackGate.LANDSCAPE_WAIT_MS,
                PlayerPlaybackGate.remainingWaitMs(50_000L, 0L));
        assertEquals(52_000L,
                PlayerPlaybackGate.armDeadline(50_000L, 0L));
    }

    @Test public void fallbackTranslationCentresRotatedFrame() {
        // Portrait 1220x2712 (device log): root laid out
        // 2712x1220, rotated about its centre (1356, 610).
        // Window centre is (610, 1356), so the frame must move
        // (-746, +746) — without it, it sits right/up in a
        // corner over black padding.
        float[] t = PlayerPlaybackGate.fallbackTranslation(1220, 2712);
        assertEquals(-746f, t[0], 0.001f);
        assertEquals(746f, t[1], 0.001f);
        // Centre check: rotated centre + translation = window centre.
        assertEquals(1220 / 2f, 2712 / 2f + t[0], 0.001f);
        assertEquals(2712 / 2f, 1220 / 2f + t[1], 0.001f);
    }

    @Test public void fallbackTranslationNoopWhenNotPortrait() {
        float[] t = PlayerPlaybackGate.fallbackTranslation(2712, 1220);
        assertEquals(0f, t[0], 0.001f);
        assertEquals(0f, t[1], 0.001f);
        t = PlayerPlaybackGate.fallbackTranslation(0, 2712);
        assertEquals(0f, t[0], 0.001f);
        assertEquals(0f, t[1], 0.001f);
    }

    @Test public void portraitCoverLiftsOnlyAtSettledGeometry() {
        // Config says landscape but root still portrait-shaped
        // (rotation frame): cover stays, no layout flash.
        assertFalse(PlayerPlaybackGate.coverCanHide(true, true, false, 1220, 2712));
        // Root resized wider than tall: lift.
        assertTrue(PlayerPlaybackGate.coverCanHide(true, true, false, 2712, 1220));
        // Still portrait config, no fallback: cover stays.
        assertFalse(PlayerPlaybackGate.coverCanHide(true, false, false, 1220, 2712));
        // In-app fallback in force: lift even in portrait config.
        assertTrue(PlayerPlaybackGate.coverCanHide(true, false, true, 1220, 2712));
        // No landscape requirement: no cover.
        assertTrue(PlayerPlaybackGate.coverCanHide(false, false, false, 1220, 2712));
    }

    @Test public void nativeAspectOnlySentOnRealChange() {
        assertNull(PlayerPlaybackGate.nativeAspectRatio(
                AspectMath.MODE_FIT));
        assertNull(PlayerPlaybackGate.nativeAspectRatio(
                AspectMath.MODE_FILL));
        assertEquals("16:9", PlayerPlaybackGate.nativeAspectRatio(
                AspectMath.MODE_16_9));
        // Fresh player (cleared) in Fit/Fill: no native call —
        // the old code re-sent setAspectRatio(null) every apply.
        assertFalse(PlayerPlaybackGate.nativeAspectChangeNeeded(
                null, null));
        // Fit -> Fill: still cleared, still no call.
        assertFalse(PlayerPlaybackGate.nativeAspectChangeNeeded(
                null, PlayerPlaybackGate.nativeAspectRatio(
                        AspectMath.MODE_FILL)));
        // Into and out of 16:9: exactly one call each way.
        assertTrue(PlayerPlaybackGate.nativeAspectChangeNeeded(
                null, "16:9"));
        assertFalse(PlayerPlaybackGate.nativeAspectChangeNeeded(
                "16:9", "16:9"));
        assertTrue(PlayerPlaybackGate.nativeAspectChangeNeeded(
                "16:9", null));
    }

    @Test public void windowSizeSyncDedupedByPlayerAndSize() {
        // Patch 01: stale portrait size at attach, then the
        // settled landscape size must be sent...
        assertTrue(PlayerPlaybackGate.windowSyncNeeded(
                true, 1220, 2712, 2712, 1220));
        // ...but repeats at the same size are native no-ops
        // (layout/post/surface bursts must not stall playback).
        assertFalse(PlayerPlaybackGate.windowSyncNeeded(
                true, 2712, 1220, 2712, 1220));
        // New player at the same size: send again.
        assertTrue(PlayerPlaybackGate.windowSyncNeeded(
                false, 2712, 1220, 2712, 1220));
        // Zero/unknown size at attach: never send, wait for
        // the post-layout sync at the real size.
        assertFalse(PlayerPlaybackGate.windowSyncNeeded(
                false, 0, 0, 0, 0));
        assertTrue(PlayerPlaybackGate.windowSyncNeeded(
                true, 0, 0, 2712, 1220));
    }

    @Test public void aspectApplyDedupedByPlayerModeAndContainerSize() {
        // Same player, mode and settled size: repeat is a no-op
        // (surfaceChanged burst after VideoHelper's own resize).
        assertFalse(PlayerPlaybackGate.aspectApplyNeeded(
                true, 0, 0, 2712, 1220, 2712, 1220));
        // Mode cycle at the same size must apply.
        assertTrue(PlayerPlaybackGate.aspectApplyNeeded(
                true, 0, 1, 2712, 1220, 2712, 1220));
        // Container settled at a new size (rotation/fallback
        // finished): re-assert at the final size.
        assertTrue(PlayerPlaybackGate.aspectApplyNeeded(
                true, 0, 0, 1220, 2712, 2712, 1220));
        // New player (next episode / retry): always apply.
        assertTrue(PlayerPlaybackGate.aspectApplyNeeded(
                false, 0, 0, 2712, 1220, 2712, 1220));
        // Invalidated after re-attach (mode reset to -1).
        assertTrue(PlayerPlaybackGate.aspectApplyNeeded(
                true, -1, 0, 0, 0, 2712, 1220));
    }

    @Test public void aspectApplyCoalescesRapidTaps() {
        // First tap / long gap: apply immediately.
        assertEquals(0L, PlayerPlaybackGate.aspectApplyDelayMs(1_000L, 0L));
        assertEquals(0L, PlayerPlaybackGate.aspectApplyDelayMs(2_000L, 1_000L));
        // Rapid tap inside the min gap: trailing apply only.
        assertEquals(20L, PlayerPlaybackGate.aspectApplyDelayMs(1_100L, 1_000L));
        // Clock skew never extends the delay past the gap.
        assertEquals(PlayerPlaybackGate.ASPECT_APPLY_MIN_GAP_MS,
                PlayerPlaybackGate.aspectApplyDelayMs(900L, 1_000L));
    }

    @Test public void stalePortraitWindowSizeSkipped() {
        // Landscape required, fallback not applied, portrait
        // container = pre-rotation snapshot: skip the sync.
        assertTrue(PlayerPlaybackGate.windowSizeStalePortrait(
                true, false, 1220, 2712));
        // Settled landscape size: send.
        assertFalse(PlayerPlaybackGate.windowSizeStalePortrait(
                true, false, 2712, 1220));
        // Fallback in force (swapped layout): send.
        assertFalse(PlayerPlaybackGate.windowSizeStalePortrait(
                true, true, 1220, 2712));
        // Portrait/automatic orientation: portrait is correct.
        assertFalse(PlayerPlaybackGate.windowSizeStalePortrait(
                false, false, 1220, 2712));
        // Unknown size handled by windowSyncNeeded, not here.
        assertFalse(PlayerPlaybackGate.windowSizeStalePortrait(
                true, false, 0, 2712));
    }

    @Test public void aspectResizeDefersUntilSeekSettles() {
        assertEquals(0L, PlayerPlaybackGate.aspectSettleDelayMs(5_000L, 0L));
        assertEquals(1_500L, PlayerPlaybackGate.aspectSettleDelayMs(5_000L, 5_000L));
        assertEquals(500L, PlayerPlaybackGate.aspectSettleDelayMs(6_000L, 5_000L));
        assertEquals(0L, PlayerPlaybackGate.aspectSettleDelayMs(6_500L, 5_000L));
        assertEquals(0L, PlayerPlaybackGate.aspectSettleDelayMs(9_000L, 5_000L));
    }

    @Test public void refreshModeKeptWhenAlreadyMultiple() {
        assertTrue(PlayerPlaybackGate.refreshModeAlreadyGood(0.005));
        assertTrue(PlayerPlaybackGate.refreshModeAlreadyGood(0.019));
        assertFalse(PlayerPlaybackGate.refreshModeAlreadyGood(0.02));
        assertFalse(PlayerPlaybackGate.refreshModeAlreadyGood(0.25));
    }
}
