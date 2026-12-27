package neel.nex.player;

/** Pure decision/geometry helpers for the player's start gate,
 *  in-app landscape fallback and aspect re-assert. Split out of
 *  the Player*Chunk classes so the race-prone arithmetic is
 *  unit-testable without Android (PlayerPlaybackGateTest).
 *  Ported from phone 7.0.0 (libVLC 3.7.8, device-proven);
 *  TV adaptation: no Cast, so coverCanHide has no cast input —
 *  TV is natively landscape and the cover/fallback paths here
 *  are the belt-and-braces for a window that starts portrait.
 *
 *  Why these exist (device bug, libVLC 3.7.8 test build): direct
 *  local/SMB playback showed a tiny rotated picture in a corner
 *  with black padding, and Fit/Fill/16:9 changes stalled. The
 *  decoder opened fine in the log (no vout lines at all) — the
 *  faults were in WHEN the surface attached and at what size:
 *   1. The deferred-start "already waited" boolean let the
 *      onCreate -> onResume re-entry cancel the 2 s landscape
 *      wait and fire the safety net instantly, in portrait.
 *   2. The in-app rotation fallback re-pivoted after rotating,
 *      which shifts the frame off-centre by (h-w)/2.
 *   3. Every applyAspectMode() re-sent setAspectRatio(null),
 *      a native vout reconfigure even when nothing changed. */
final class PlayerPlaybackGate {
    private PlayerPlaybackGate() {}

    /** How long the first start waits for the system rotation
     *  before the in-app fallback safety net may fire. */
    static final long LANDSCAPE_WAIT_MS = 2000L;

    /** Deadline for the safety net, armed once. Re-entries
     *  (onResume right after onCreate, onNewIntent) must keep
     *  the ORIGINAL deadline, never extend or cancel it. */
    static long armDeadline(long nowMs, long existingDeadlineMs) {
        return existingDeadlineMs > 0
                ? existingDeadlineMs
                : nowMs + LANDSCAPE_WAIT_MS;
    }

    /** Milliseconds still to wait at {@code nowMs}; 0 once the
     *  safety net is due. An unarmed gate (deadline 0) is due
     *  only after arming, so it reports the full wait. */
    static long remainingWaitMs(long nowMs, long deadlineMs) {
        if (deadlineMs <= 0) return LANDSCAPE_WAIT_MS;
        return Math.max(0L, deadlineMs - nowMs);
    }

    static boolean safetyNetDue(long nowMs, long deadlineMs) {
        return deadlineMs > 0 && nowMs >= deadlineMs;
    }

    /** Translation that centres the in-app landscape fallback.
     *
     *  Window is portrait w x h. The root is laid out swapped
     *  (h wide, w tall, anchored top-left, overflowing right)
     *  and rotated 90 degrees about its own centre (h/2, w/2).
     *  Rotation about the centre keeps the centre fixed, so the
     *  rotated frame is centred at (h/2, w/2) — off the window
     *  centre (w/2, h/2) by ((h-w)/2, -(h-w)/2): shifted right
     *  and up, half off-screen, which is exactly the "tiny
     *  rotated corner" the device showed. Translating by the
     *  opposite offset centres it. Pivot must stay at the
     *  swapped centre; re-pivoting after the rotation (the old
     *  double-pivot) moves the frame again. */
    static float[] fallbackTranslation(int windowW, int windowH) {
        if (windowW <= 0 || windowH <= windowW) return new float[]{0f, 0f};
        float half = (windowH - windowW) / 2f;
        return new float[]{-half, half};
    }

    /** Native aspect-ratio override for a mode: forced "16:9"
     *  in 16:9 mode, cleared (null) for Fit/Fill. */
    static String nativeAspectRatio(int aspectIndex) {
        return aspectIndex == AspectMath.MODE_16_9 ? "16:9" : null;
    }

    /** setAspectRatio() reconfigures the native vout even when
     *  handed the value it already has, so only send it on a
     *  real change. A fresh MediaPlayer starts cleared (null),
     *  hence Fit/Fill on a new player needs no call at all. */
    static boolean nativeAspectChangeNeeded(String lastSent, String desired) {
        return lastSent == null ? desired != null
                : !lastSent.equals(desired);
    }

    /** Aspect re-assert is needed only when the mode or the
     *  container (videoLayout) size changed since the last
     *  apply for this player. The video SURFACE size is not
     *  part of the key: VideoHelper resizes that surface as a
     *  result of setVideoScale, so keying on it would make
     *  every apply trigger one more redundant apply. */
    /** The black portrait cover may lift only once the frame
     *  the user would see is the settled one: no landscape
     *  requirement, the in-app fallback in force, or a
     *  landscape configuration whose root has actually resized
     *  wider than tall. Lifting it on the configuration change
     *  alone flashed the intermediate portrait-shaped layout
     *  for a frame. */
    static boolean coverCanHide(boolean landscapeRequired,
                                boolean configLandscape,
                                boolean fallbackApplied,
                                int rootW, int rootH) {
        if (!landscapeRequired || fallbackApplied) return true;
        return configLandscape && rootW > rootH;
    }

    /** IVLCVout.setWindowSize is a native vout call, so send
     *  it only when the player or the container size actually
     *  changed since the last sync (joint fix patch 01, merged
     *  with the deduped aspect apply). */
    static boolean windowSyncNeeded(boolean samePlayer,
                                    int lastW, int lastH,
                                    int w, int h) {
        return w > 0 && h > 0
                && (!samePlayer || lastW != w || lastH != h);
    }

    /** A portrait container size while landscape is required
     *  (and the in-app fallback is not in force) is the stale
     *  pre-rotation snapshot: onConfigurationChanged runs
     *  before re-layout, so syncing it sends the vout a
     *  portrait window for landscape video (resize/crop churn
     *  in the 13:58 log). Skip it; the layout-change listener
     *  + debounced re-assert send the settled size. In
     *  split-screen portrait the sync simply never sends and
     *  VideoHelper's own sizing stands. */
    static boolean windowSizeStalePortrait(boolean landscapeRequired,
                                           boolean fallbackApplied,
                                           int w, int h) {
        return landscapeRequired && !fallbackApplied && w > 0 && w < h;
    }

    /** Minimum gap between two native aspect applies.
     *  setVideoScale resizes the video SurfaceView, which
     *  forces a vout/EGL surface recreate (the frozen frame
     *  on Fit/Fill change; log: repeated EGL/NativeWindow
     *  errors around resizes). One tap must apply at once,
     *  but rapid Fit->Fill->16:9 tapping must not queue a
     *  surface recreate per tap: coalesce taps inside this
     *  window into ONE trailing apply of the final mode.
     *  Returns the delay before the trailing apply may run
     *  (0 = apply now). */
    static final long ASPECT_APPLY_MIN_GAP_MS = 120L;
    static long aspectApplyDelayMs(long nowMs,
                                   long lastApplyMs) {
        if (lastApplyMs <= 0) return 0L;
        long elapsed = nowMs - lastApplyMs;
        if (elapsed >= ASPECT_APPLY_MIN_GAP_MS) return 0L;
        return ASPECT_APPLY_MIN_GAP_MS - Math.max(0L, elapsed);
    }

    /** Post-seek settle window: a setVideoScale surface resize
     *  while the MediaCodec direct-rendering decoder is still
     *  catching up after a large seek wedged it on libVLC
     *  3.7.8 (26 Dec device log: Aspect Fill ~4 s after an
     *  8:20 scrub -> "Decoder stuck: invalidate all buffers",
     *  dequeue_in timeout, frame frozen while audio clock
     *  advanced). Defer the native resize until this long
     *  after the last issued seek; label/chip stay instant. */
    static final long ASPECT_SETTLE_AFTER_SEEK_MS = 1500L;
    static long aspectSettleDelayMs(long nowMs, long lastSeekMs) {
        if (lastSeekMs <= 0) return 0L;
        long elapsed = nowMs - lastSeekMs;
        if (elapsed >= ASPECT_SETTLE_AFTER_SEEK_MS) return 0L;
        return ASPECT_SETTLE_AFTER_SEEK_MS - Math.max(0L, elapsed);
    }

    /** Refresh-rate matching must not reconfigure the display
     *  when the current mode is already an integer multiple
     *  of the frame rate (e.g. 120 Hz for 23.976 fps): a
     *  gratuitous mode switch under direct rendering is
     *  surface churn for no judder gain. */
    static boolean refreshModeAlreadyGood(double currentErr) {
        return currentErr < 0.02;
    }

    static boolean aspectApplyNeeded(boolean samePlayer,
                                     int lastMode, int mode,
                                     int lastW, int lastH,
                                     int w, int h) {
        return !samePlayer || lastMode != mode
                || lastW != w || lastH != h;
    }
}
