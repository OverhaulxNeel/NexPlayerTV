package neel.nex.player;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.appcompat.widget.PopupMenu;

import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;


/**
 * Video player powered by prebuilt libVLC (VLC 3.6.x).
 * Defaults from spec: Hardware Acceleration = Full, Audio Output =
 * AudioTrack since v7 (was OpenSL ES — see Prefs.audioOut).
 * Subtitles work exactly like VLC: embedded tracks + external .srt/.ass/.vtt
 * next to the video, passed in by BrowserActivity (EXTRA_SUBTITLES).
 *
 * v7 PLAYBACK-QUALITY FIXES (root causes, from the v6 test recording +
 * the libVLC 3.6.5 AAR, verified by decompiling it):
 *  1. REDUNDANT SUBTITLE SURFACE — v6 added its own full-screen
 *     translucent subtitle SurfaceView AND called
 *     getVLCVout().setSubtitlesView() on it. But MediaPlayer.attachViews
 *     takes a DisplayManager as its 2nd argument, not a subtitle view:
 *     VideoHelper (bytecode-verified) creates its OWN video AND subtitle
 *     SurfaceViews inside the VLCVideoLayout and calls
 *     IVLCVout.setVideoView + setSubtitlesView itself. Two full-screen
 *     translucent SurfaceViews forced SurfaceFlinger into GPU composition
 *     instead of the hardware overlay plane for the video -> dropped /
 *     stuck frames and a softer picture than stock VLC on the same file.
 *     FIX: the standalone subtitleView is DELETED (layout + code) and
 *     the setSubtitlesView call is gone; attachViews(..., true, false)
 *     lets VideoHelper own both surfaces inside VLCVideoLayout, exactly
 *     like stock VLC. (Bytecode check, VideoHelper.init: attachViews'
 *     3rd boolean (A) gates the subtitle-surface inflation; its 4th
 *     boolean (B) is NEGATED on the way into init, and init inflates a
 *     video SurfaceView when !B is true and a TextureView when !B is
 *     false — so B=false means SurfaceView (hardware overlay plane),
 *     B=true would mean TextureView (GPU composition). v6 already
 *     passed (true, false), i.e. SurfaceView + VideoHelper subtitle
 *     surface; the v6 bug was ONLY the extra standalone subtitleView
 *     and the setSubtitlesView call on top of it. A first v7 draft
 *     wrongly "fixed" this to (true, true) — TextureView — and was
 *     corrected back to (true, false) before delivery.) No other
 *     surface/view sits over the video.
 *  2. PLAY/PAUSE BACK TO BOTTOM CENTRE — small circle in the middle of
 *     the bottom icon row, like vlc_85. The centre placement was a
 *     workaround for the subtitle overlap; VideoHelper's own subtitle
 *     surface renders subtitles at the bottom of the video frame above
 *     the seek bar, as in VLC, so nothing collides any more.
 *  3. UI-THREAD BLOCK AT PLAYBACK START — v6's attachExternalSubtitles
 *     did a full SMB folder listing synchronously on the UI thread in
 *     onCreate before play() — seconds of network I/O blocking the main
 *     thread at the exact moment playback should start (the black 0:00
 *     screen in the v6 recording). FIX: BrowserActivity already lists
 *     the folder before opening the player, so it passes matching
 *     subtitle file URIs via EXTRA_SUBTITLES and the player attaches
 *     ONLY those as slaves before play. No extras -> no external
 *     subtitles (embedded tracks still work). PlayerActivity NEVER does
 *     a network folder listing any more.
 *  4. CACHING — was --network-caching=1500; router USB-disk SMB reads
 *     are bursty and 1500 ms underruns -> stalls/skips. Now
 *     --network-caching=5000 and --file-caching=3000. VlcSmb browsing
 *     is raised to 3000 ms too.
 *  5. AUDIO OUTPUT — was --aout=opensles (spec default), but stock VLC
 *     Android's default is AudioTrack and OpenSL ES is deprecated on
 *     modern Android; its clock jitter can make libVLC drop video
 *     frames to stay in sync. Prefs.audioOut() now defaults to
 *     "audiotrack" (fresh installs only; a saved choice is untouched),
 *     and Settings shows AudioTrack checked by default. OpenSL ES stays
 *     selectable. Deliberate deviation from spec point 7, recorded here.
 *  6. VIDEO STOPS ON INTERRUPT — onPause() pauses promptly and
 *     NOTHING auto-resumes it (4.1.2 Fix 4): backgroundPaused is set,
 *     the exact position is captured and the frozen frame is retained
 *     (PixelCopy overlay) so returning from Home/lock/recents shows
 *     the paused scene immediately, with a muted same-position
 *     preview redraw underneath. Playback restarts only when the
 *     user presses Play. (This supersedes the old autoPaused
 *     auto-resume.)
 *  7. TRACK-SWITCH WATCHDOG REMOVED — the v6 +150 ms seek nudge caused
 *     a visible frame skip. Only the transient-Paused auto-resume
 *     within the 300 ms switch window remains, and only when the user
 *     did not pause deliberately. No watchdog or seek runs during
 *     normal playback.
 *  8. KEPT: --avcodec-hw=any (Full acceleration), setVideoScale() only
 *     for aspect (never updateVideoSurfaces), 3 s auto-hide, tap to
 *     toggle, immersive fullscreen, no toasts.
 *  9. 4.1.3 START/RESUME JITTER — playback used to start the default
 *     track at 0:00, then switch tracks (unconditionally, even to
 *     the already-current track: decoder restart) and seek to the
 *     resume point on the first Playing event. Now :start-time and
 *     :audio-language/:sub-language media options preselect the
 *     resume point and preferred tracks before play; the post-start
 *     check switches only a track that is not already current
 *     (exact remembered name still wins), and a remembered audio
 *     pick starts muted until that check unmutes it, so no
 *     wrong-track blip is audible. See addTrackPreselectOptions
 *     for why exact-name preselection is not possible pre-play.
 *
 * v7 PLAYER UI — stock VLC faithfully (vlc_85.jpg), NexPlayer blue seek
 * bar instead of VLC orange: filename centred at top (2 lines); bottom
 * row [CC] [audio] [aspect + live Fit/Fill/16:9 label] ... centre small
 * play/pause circle ... [fullscreen-exit] [...] menu. "..." menu is a
 * dark scrollable popup with ONLY working entries (no dead Equalizer /
 * Play as audio / Pop-Up / Bookmarks / A-B repeat / chapter entries —
 * not feasible with the libVLC Java API, so they are omitted, not
 * faked). Audio & Subtitles is ONE panel with TWO COLUMNS, like VLC.
 * Double-tap seek shows "-10s (16:14)" / "+10s (16:34)" — target time
 * included. Video never moves, controls overlay with gradient scrims,
 * auto-hide after 3 s, tap to toggle, immersive fullscreen, no toasts.
 */
/** Chunk of PlayerActivity — split for size only; behavior identical to the
 *  original single file. See PlayerActivity for the assembled class. */
abstract class PlayerDialogsChunk extends PlayerControlsChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void pokeControls();
    protected abstract void showAudioSubtitlesPanel();
    protected abstract void showControls();
    protected void showCenterChip(String text, int iconRes, long millis) {
        if (tvCenterChip == null) return;
        tvCenterChip.animate().cancel();
        tvCenterChip.setAlpha(1f);
        tvCenterChip.setText(text);
        if (iconRes != 0) {
            tvCenterChip.setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0);
            tvCenterChip.setCompoundDrawablePadding(dpx(8));
        } else {
            tvCenterChip.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0);
        }
        tvCenterChip.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideChipRunnable);
        handler.postDelayed(hideChipRunnable, millis);
    }

    /** Re-assert the aspect layout + native scale shortly after an
     *  apply, once the layout pass and libVLC's surface callbacks
     *  (VideoHelper's layout-change listener -> updateVideoSurfaces /
     *  updateVideoDimensions, onNewVideoLayout) have run. Those
     *  callbacks can reset the native placement or the surface size;
     *  re-applying after them is what makes the mode stick. */
    protected final Runnable aspectReassertRunnable = new Runnable() {
        @Override public void run() {
            if (!backgrounded && !isFinishing() && !isDestroyed()) {
                applyAspectLayout(false);
            }
        }
    };

    protected void applyAspectLayout() { applyAspectLayout(true); }

    /** TV aspect apply: layout stays match_parent, user zoom is a
     *  uniform container transform (subtitles counter-scaled), and
     *  the native mode is applied LAST via applyAspectMode()
     *  (setVideoScale + setAspectRatio("16:9" in 16:9 mode, null
     *  otherwise — setVideoScale alone never reaches the native
     *  core mid-playback; see PlayerStateChunk). Re-asserted once
     *  after surface callbacks settle. Never setScale (custom-scale
     *  mode undoes the mode; guarded by PlayerHistoryKeyGuardTest).
     *  Fill = native SURFACE_FIT_SCREEN cover + AspectMath
     *  .fillZoom uniform top-up (CORE 4.6.1 mechanism: native
     *  cover alone is identity for matched aspect). */
    protected void applyAspectLayout(boolean scheduleReassert) {
        if (videoLayout == null || playerRoot == null) return;
        final int mode = aspectIndex;
        videoLayout.post(new Runnable() {
            @Override public void run() {
                int pw = playerRoot.getWidth();
                int ph = playerRoot.getHeight();
                if (pw <= 0 || ph <= 0) return;
                // 4.5.8: layout stays match_parent (the enlarged-
                // layout crop was clamped by the parent measure
                // spec and never grew the surface — device no-op).
                // Fill zoom is a uniform view transform on the
                // video container: no measure/layout pass and no
                // libVLC surface callback can undo it, the parent
                // clips the overflow (that clip IS the crop), and
                // controls are siblings, unaffected.
                android.view.ViewGroup.LayoutParams cur = videoLayout.getLayoutParams();
                if (cur == null || cur.width != android.view.ViewGroup.LayoutParams.MATCH_PARENT
                        || cur.height != android.view.ViewGroup.LayoutParams.MATCH_PARENT) {
                    android.widget.RelativeLayout.LayoutParams lp =
                            new android.widget.RelativeLayout.LayoutParams(
                                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                    android.view.ViewGroup.LayoutParams.MATCH_PARENT);
                    lp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_TOP);
                    lp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_BOTTOM);
                    lp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_START);
                    lp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_END);
                    videoLayout.setLayoutParams(lp);
                }
                if (playerRoot instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) playerRoot).setClipChildren(true);
                }
                // CORE (4.6.1 mechanism, never remove): native
                // SURFACE_FIT_SCREEN cover-crops mismatched
                // aspects, but is the IDENTITY for matched aspect
                // (16:9 on 16:9 TV) — Fill then visibly does
                // nothing, which is exactly how 5.0.0 broke when
                // the port dropped AspectMath.fillZoom. Uniform
                // top-up transform (min FULL_ZOOM total crop)
                // makes Fill visible for every aspect; uniform
                // scaleX==scaleY, so no sideways stretch. User
                // zoom keys multiply on top.
                float zoom = (mode == AspectMath.MODE_FILL
                        ? AspectMath.fillZoom(pw, ph,
                                currentVideoAspect()) : 1f)
                        * userZoom;
                videoLayout.setPivotX(videoLayout.getWidth() / 2f);
                videoLayout.setPivotY(videoLayout.getHeight() / 2f);
                videoLayout.setScaleX(zoom);
                videoLayout.setScaleY(zoom);
                videoLayout.setTranslationX(userPanX);
                videoLayout.setTranslationY(userPanY);
                counterScaleSubtitles(zoom);
                // Native placement LAST: setVideoScale +
                // setAspectRatio("16:9"/null) via applyAspectMode
                // (the one allowed place; never setScale).
                try {
                    if (player != null && mode == aspectIndex) applyAspectMode();
                } catch (Exception e) { NexLog.survived("aspect change", e); }
                if (scheduleReassert) {
                    handler.removeCallbacks(aspectReassertRunnable);
                    handler.postDelayed(aspectReassertRunnable, 150);
                }
            }
        });
    }

    /** Display aspect of the first video track, SAR included;
     *  0 when unknown (AspectMath falls back). */
    protected float currentVideoAspect() {
        try {
            org.videolan.libvlc.interfaces.IMedia media =
                    player != null ? player.getMedia() : null;
            if (media == null) return 0f;
            for (int i = 0; i < media.getTrackCount(); i++) {
                org.videolan.libvlc.interfaces.IMedia.Track t =
                        media.getTrack(i);
                if (t instanceof org.videolan.libvlc.interfaces
                        .IMedia.VideoTrack) {
                    org.videolan.libvlc.interfaces.IMedia.VideoTrack vt =
                            (org.videolan.libvlc.interfaces.IMedia
                                    .VideoTrack) t;
                    float aspect = AspectMath.displayAspect(
                            vt.width, vt.height, vt.sarNum, vt.sarDen);
                    if (aspect > 0f) return aspect;
                }
            }
            return 0f;
        } catch (Exception ignored) {
            return 0f;
        }
    }

    /** Counter-scale ONLY the subtitle surface by 1/zoom
     *  (centre pivot, inverse pan): subtitles stay screen-sized
     *  and anchored while Fill/zoom crops the picture — VLC's
     *  model, overlay anchored to the visible window. The
     *  subtitle surface is a GRANDCHILD inside VLCVideoLayout,
     *  so a direct-children scan was a silent no-op. DFS order:
     *  first SurfaceView = video, second = subtitles. NEVER
     *  counter-scale video — that cancels Fill/zoom itself. */
    protected void counterScaleSubtitles(float zoom) {
        try {
            android.view.SurfaceView subs = findSubtitleSurface(videoLayout);
            if (subs == null) return;
            if (subs.getWidth() <= 0 || subs.getHeight() <= 0) {
                // Not laid out yet; re-apply once layout lands.
                final float z = zoom;
                subs.post(() -> { if (subs.getWidth() > 0)
                    counterScaleSubtitles(z); });
                return;
            }
            float inv = zoom > 0f ? 1f / zoom : 1f;
            subs.setPivotX(subs.getWidth() / 2f);
            subs.setPivotY(subs.getHeight() / 2f);
            subs.setScaleX(inv);
            subs.setScaleY(inv);
            subs.setTranslationX(-userPanX * inv);
            subs.setTranslationY(-userPanY * inv);
        } catch (Exception e) { NexLog.survived("subtitle counter-scale", e); }
    }

/** User zoom (pinch on phone, zoom keys on TV): uniform
     *  transform on the video container on top of the native
     *  aspect mode. Uniform scaleX==scaleY, so no distortion;
     *  parent clips overflow (crop). Subtitles counter-scaled. */
    protected void applyUserZoom() {
        if (videoLayout == null) return;
        userZoom = Math.max(1f, Math.min(3f, userZoom));
        int w = videoLayout.getWidth(), h = videoLayout.getHeight();
        // Total transform = Fill top-up (CORE, see
        // applyAspectLayout) x user zoom, so zoom keys never
        // undo Fill.
        float z = (aspectIndex == AspectMath.MODE_FILL
                ? AspectMath.fillZoom(w, h, currentVideoAspect())
                : 1f) * userZoom;
        if (w > 0 && h > 0) {
            float maxX = w * (z - 1f) / 2f, maxY = h * (z - 1f) / 2f;
            userPanX = Math.max(-maxX, Math.min(maxX, userPanX));
            userPanY = Math.max(-maxY, Math.min(maxY, userPanY));
        }
        videoLayout.setPivotX(w / 2f);
        videoLayout.setPivotY(h / 2f);
        videoLayout.setScaleX(z);
        videoLayout.setScaleY(z);
        videoLayout.setTranslationX(userPanX);
        videoLayout.setTranslationY(userPanY);
        counterScaleSubtitles(z);
    }

    protected void resetUserZoom() {
        userZoom = 1f; userPanX = 0f; userPanY = 0f;
        applyUserZoom();
    }

    /** Step zoom for TV remote zoom/channel keys: 1.0-2.0. */
    protected void stepUserZoom(int dir) {
        float[] steps = {1f, 1.25f, 1.5f, 1.75f, 2f};
        int idx = 0;
        for (int i = 0; i < steps.length; i++)
            if (Math.abs(steps[i] - userZoom) < 0.01f) idx = i;
        idx = Math.max(0, Math.min(steps.length - 1, idx + dir));
        userZoom = steps[idx];
        if (userZoom <= 1f) { userPanX = 0f; userPanY = 0f; }
        applyUserZoom();
        showCenterChip("Zoom " + Math.round(userZoom * 100) + "%", 0, 1200);
    }

    /** Trailing coalesced aspect apply (see cycleAspect).
     *  TV form: reset zoom, then applyAspectLayout (Fill
     *  1.25x top-up transform + subtitle counter-scale +
     *  native mode last), then paused redraw. */
    private MediaPlayer pendingAspectPlayer = null;
    private final Runnable pendingAspectApply = new Runnable() {
        @Override public void run() {
            if (player == null || player != pendingAspectPlayer
                    || backgrounded
                    || isFinishing() || isDestroyed()) return;
            resetUserZoom();
            clearReturnFrame();
            handler.removeCallbacks(hideReturnFrameRunnable);
            applyAspectLayout();
            try {
                if (!player.isPlaying() && !seekPreview
                        && (backgroundPaused || userPaused
                                || pausedSeekTarget >= 0)) {
                    if (pausedSeekTarget < 0) {
                        long t = returnPositionMs >= 0
                                ? returnPositionMs : player.getTime();
                        if (t >= 0) pausedSeekTarget = clampPausedTarget(t);
                    }
                    if (pausedSeekTarget >= 0) {
                        safeSetTime(pausedSeekTarget);
                        refreshPausedFrame(false);
                    }
                }
            } catch (Exception ignored) {}
        }
    };

    /** Cycle Fit -> Fill -> 16:9. Label/chip instant; native
     *  apply coalesced (phone 7.0.0): setVideoScale resizes
     *  the surface (vout recreate = frozen frame), so rapid
     *  taps inside 120 ms collapse to ONE trailing apply of
     *  the final mode, and a resize defers until 1.5 s after
     *  the last seek (post-seek decoder catch-up wedge).
     *  Single tap with no recent seek applies at once.
     *  Playback is not paused/seeked/restarted by the cycle
     *  itself; paused redraw retained. */
    protected void cycleAspect() {
        if (player == null || backgrounded) return;
        aspectIndex = (aspectIndex + 1) % ASPECTS.length;
        if (tvAspectLabel != null) tvAspectLabel.setText(ASPECT_LABELS[aspectIndex]);
        showCenterChip(getString(R.string.player_aspect_chip,
                getString(ASPECT_LABELS[aspectIndex])), 0, 1200);
        pendingAspectPlayer = player;
        handler.removeCallbacks(pendingAspectApply);
        long nowMs = android.os.SystemClock.uptimeMillis();
        long delay = Math.max(
                PlayerPlaybackGate.aspectApplyDelayMs(
                        nowMs, aspectLastAppliedAtMs),
                PlayerPlaybackGate.aspectSettleDelayMs(
                        nowMs, lastSeekAtMs));
        if (delay <= 0) pendingAspectApply.run();
        else handler.postDelayed(pendingAspectApply, delay);
    }

    /** "..." menu — dark translucent popup like stock VLC, with ONLY
     *  working entries. Equalizer, Play as audio, Pop-Up player,
     *  Bookmarks, A-B repeat and Go to chapter are deliberately
     *  OMITTED: they are not feasible with the libVLC Java API, and a
     *  dead menu entry is worse than a missing one. */
    protected void showMoreMenu(View anchor) {
        PopupMenu menu = new PopupMenu(
                new ContextThemeWrapper(this, R.style.ThemeOverlay_NexPlayer_Popup), anchor);
        // 4.1: speed, aspect, lock, sleep timer and the track panel
        // are on screen now (tools row / top bar); the menu keeps the rest.
        menu.getMenu().add(0, 2, 0, R.string.player_jump_to_time);
        menu.getMenu().add(0, 8, 0, R.string.player_video_information);
        menu.getMenu().add(0, 9, 0, getString(R.string.player_repeat_mode,
                getString(repeatOne ? R.string.player_repeat_one : R.string.player_off)));
        menu.getMenu().add(0, 10, 0, R.string.player_close);
        menu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(MenuItem item) {
                switch (item.getItemId()) {
                    case 1: showSpeedDialog(); return true;
                    case 2: showJumpToTimeDialog(); return true;
                    case 3: showAudioSubtitlesPanel(); return true;
                    case 4: showAudioSubtitlesPanel(); return true;
                    case 5: cycleAspect(); return true;
                    case 6: lock(); return true;
                    case 7: showSleepTimerDialog(); return true;
                    case 8: showVideoInfoDialog(); return true;
                    case 9:
                        repeatOne = !repeatOne;
                        showCenterChip(getString(repeatOne ? R.string.player_repeat_one : R.string.player_repeat_off), 0, 1200);
                        return true;
                    case 10: finish(); return true;
                    default: return false;
                }
            }
        });
        menu.show();
    }

    /** 4.1: tools row shows the speed as the design does: "1.0×". */
    protected void updateSpeedLabel() {
        if (btnSpeed != null) {
            btnSpeed.setText(String.format(java.util.Locale.US, "%.2f", playbackRate)
                    .replaceAll("0$", "") + "\u00D7");
        }
    }

    protected static String rateLabel(float rate) {
        if (rate == (int) rate) return ((int) rate) + "x";
        return rate + "x";
    }

    /** Playback speed: 0.5x–2.0x via MediaPlayer.setRate (verified in
     *  the libVLC 3.6.5 AAR — it exists, so this entry is live). */
    protected void showSpeedDialog() {
        final float[] rates = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
        String[] names = new String[rates.length];
        int checked = 2;
        for (int i = 0; i < rates.length; i++) {
            names[i] = rateLabel(rates[i]);
            if (rates[i] == playbackRate) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.player_playback_speed)
                .setSingleChoiceItems(names, checked, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        playbackRate = rates[which];
                        try {
                            if (player != null) player.setRate(playbackRate);
                        } catch (Exception e) { NexLog.survived("set playback speed", e); }
                        updateSpeedLabel();
                        d.dismiss();
                        pokeControls();
                    }
                })
                .setNegativeButton(R.string.player_cancel, null)
                .show();
    }

    /** Jump to a time typed as mm:ss (or h:mm:ss). */
    protected void showJumpToTimeDialog() {
        final EditText input = new EditText(this);
        DialogInputs.style(input);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_DATETIME);
        input.setHint(R.string.player_time_hint);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        DialogInputs.padDialog(box);
        box.addView(input);
        new AlertDialog.Builder(this)
                .setTitle(R.string.player_jump_to_time_title)
                .setMessage(R.string.player_jump_to_time_message)
                .setView(box)
                .setPositiveButton(R.string.player_go, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        Long ms = parseTime(input.getText().toString().trim());
                        if (ms != null && player != null) {
                            boolean paused = !player.isPlaying() || seekPreview;
                            requestSeek(ms, paused);
                        }
                        pokeControls();
                    }
                })
                .setNegativeButton(R.string.player_cancel, null)
                .show();
    }

    /** Parse "mm:ss" or "h:mm:ss" into milliseconds, or null. */
    protected static Long parseTime(String s) {
        try {
            String[] p = s.split(":");
            if (p.length == 2) {
                return (Long.parseLong(p[0]) * 60 + Long.parseLong(p[1])) * 1000;
            }
            if (p.length == 3) {
                return (Long.parseLong(p[0]) * 3600 + Long.parseLong(p[1]) * 60
                        + Long.parseLong(p[2])) * 1000;
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** Sleep timer: stop playback after 15/30/60 minutes. */
    protected void showSleepTimerDialog() {
        final int[] minutes = {15, 30, 60};
        String[] names = {getString(R.string.player_minutes, 15),
                getString(R.string.player_minutes, 30),
                getString(R.string.player_minutes, 60),
                getString(R.string.player_off)};
        new AlertDialog.Builder(this)
                .setTitle(R.string.player_sleep_timer)
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (sleepRunnable != null) handler.removeCallbacks(sleepRunnable);
                        sleepRunnable = null;
                        sleepExpiredPending = false;
                        // 4.1: the tools row shows the timer while it's set.
                        if (btnSleep != null) btnSleep.setText(which < minutes.length ? getString(R.string.player_minutes_short, minutes[which]) : "");
                        if (which < minutes.length) {
                            final int mins = minutes[which];
                            sleepRunnable = new Runnable() {
                                @Override public void run() {
                                    sleepRunnable = null;
                                    if (seekPreview) cancelSeekPreview(true);
                                    if (player != null && player.isPlaying()
                                            && !seekPreview) {
                                        userPaused = true;
                                        // Firing while backgrounded must
                                        // not clear the return state.
                                        if (!backgrounded) {
                                            backgroundPaused = false;
                                            returnPositionMs = -1;
                                            clearReturnFrame();
                                        }
                                        try { player.pause(); } catch (Exception ignored) {}
                                        setKeepScreenOnForPlayback(false);
                                        abandonAudioFocus();
                                        savePosition();
                                    } else {
                                        // B13: expired paused/backgrounded
                                        // — next Play consumed once.
                                        sleepExpiredPending = true;
                                    }
                                    if (btnSleep != null) btnSleep.setText("");
                                    if (!backgrounded) showControls();
                                }
                            };
                            handler.postDelayed(sleepRunnable, mins * 60L * 1000L);
                            showCenterChip(getString(R.string.player_sleep_timer_chip, mins), 0, 1500);
                        }
                        pokeControls();
                    }
                })
                .setNegativeButton(R.string.player_cancel, null)
                .show();
    }

    /** Video information: filename, duration, current time, audio /
     *  subtitle track names. Resolution is NOT shown: MediaPlayer has
     *  no getVideoSize in the libVLC 3.6.5 AAR (verified with javap —
     *  only getVideoScale/getVideoTracks exist), so it is omitted
     *  rather than faked. */
    protected void showVideoInfoDialog() {
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.player_info_file, title == null ? "" : title)).append("\n");
        if (player != null) {
            long len = player.getLength();
            long t = player.getTime();
            sb.append(getString(R.string.player_info_duration, len > 0 ? PlayerReturnChunk.fmt(len) : "—")).append("\n");
            sb.append(getString(R.string.player_info_current_time, PlayerReturnChunk.fmt(t))).append("\n");
            sb.append(getString(R.string.player_info_audio_track,
                    trackName(player.getAudioTracks(), player.getAudioTrack()))).append("\n");
            sb.append(getString(R.string.player_info_subtitle_track,
                    trackName(player.getSpuTracks(), player.getSpuTrack())));
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.player_video_information)
                .setMessage(sb.toString())
                .setPositiveButton(R.string.player_ok, null)
                .show();
    }

    protected String trackName(MediaPlayer.TrackDescription[] tracks, int current) {
        if (current == -1) return getString(R.string.player_track_disabled);
        if (tracks != null) {
            for (MediaPlayer.TrackDescription t : tracks) {
                if (t != null && t.id == current) {
                    return (t.name == null || t.name.isEmpty()) ? "Track " + t.id : t.name;
                }
            }
        }
        return current >= 0 ? "Track " + current : "—";
    }

    /** Audio & Subtitles panel — ONE dialog, TWO COLUMNS, like stock
     *  VLC: "Audio" (Disable track + audio tracks with language,
     *  current checked) and "Subtitles" (Disable track + subtitle
     *  tracks, current checked). Tapping a radio option applies it
     *  immediately (setAudioTrack / setSpuTrack, id -1 = disable) and
     *  dismisses the panel. Triggered from the CC icon, the audio icon
     *  and the "..." menu alike. Replaces the old separate single-choice
     *  dialogs. */
}
