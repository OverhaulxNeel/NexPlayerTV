package neel.nex.player;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IMedia;

import java.io.File;
import java.util.ArrayList;

/**
 * v2.3-tv: the TV audio player — the phone line's audio screen
 * (AudioPlayerActivity v2.2 + AudioPlaybackService v2.3 engine
 * logic), rebuilt for TV with one deliberate difference:
 *
 *   BACKGROUND PLAY IS OUT. A TV is not a portable phone — Neel:
 *   "Audio Player will stay but background play won't, cuz it's TV
 *   not portable phone, background play isn't for TV, if the page
 *   is open, audio will play and tv won't go back to Sleep mode,
 *   and if click back, audio will stop and stay on the folder."
 *
 * So this activity owns the libVLC engine directly (v2.2-style) and
 * there is NO foreground service, NO notification, NO MediaSession
 * and NO wake lock anywhere in the TV build:
 *   - FLAG_KEEP_SCREEN_ON while the page is open: the TV must not
 *     go back to sleep mid-song.
 *   - Back STOPS the audio and returns to the folder it came from.
 *   - Leaving the page any other way (Home button, recents) pauses
 *     playback at once — nothing ever plays off-screen — and the
 *     page's own Play button resumes it if the user comes back.
 *   - Pausing is only ever done here, on this screen; there is
 *     nothing to resume from anywhere else.
 *
 * Everything else is the phone line's known-good behaviour:
 *   - Large album art parsed from the file's embedded art (VLC's
 *     media.parse() + ArtworkURL approach, downsampled to <=1024),
 *     clean placeholder when none; title / artist / album; seek bar
 *     with elapsed/total; prev / play-pause / next; track index;
 *     the folder queue (this folder's audio files, in folder order).
 *   - EndReached advances the queue; the last track ends the
 *     session and the screen closes back to the folder.
 *   - SMB retry once with the other SMB mode on EncounteredError.
 *   - Resume uses the same HistoryStore rules as video.
 *   - Audio never sets the Up-next return flag and never pollutes
 *     the Up-next chip (the browser never sets it for audio).
 *   - Audio output follows the same Settings choice as video.
 *
 * D-pad: every control is focusable with the blue focus ring —
 * Back, Prev, Play/Pause, Next, the seek bar (Left/Right seeks
 * when focused), and every queue row. Default focus is Play/Pause.
 * Landscape, like the video player.
 */
public class TvAudioPlayerActivity extends TvAudioQueueChunk {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ThemeHelper.apply(this);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        setContentView(R.layout.activity_tv_audio_player);
        // TV rule: while the audio page is open the TV must NOT go
        // back to sleep. The window flag (not a wake lock — a wake
        // lock would outlive the screen and is exactly the
        // background-play mechanism that is out for TV).
        // B12: keep-screen follows playing state (setPlayIcon),
        // not merely page-open.

        prefs = new Prefs(this);
        history = new HistoryStore(this);

        cover = findViewById(R.id.audioCover);
        tvTitle = findViewById(R.id.audioTitle);
        tvArtist = findViewById(R.id.audioArtist);
        tvAlbum = findViewById(R.id.audioAlbum);
        tvTimeCurrent = findViewById(R.id.audioTimeCurrent);
        tvTimeTotal = findViewById(R.id.audioTimeTotal);
        tvTrackIndex = findViewById(R.id.audioTrackIndex);
        seekBar = findViewById(R.id.audioSeekBar);
        btnPlayPause = findViewById(R.id.audioPlayPause);
        queueList = findViewById(R.id.audioQueue);
        badgeRow = findViewById(R.id.audioBadges);
        btnSleep = findViewById(R.id.audioSleep);
        // Rounded cover corners clipped cleanly: no square backing
        // peeking at the corners, placeholder or real art alike.
        final float coverRadius = 20f * getResources().getDisplayMetrics().density;
        cover.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), coverRadius);
            }
        });
        cover.setClipToOutline(true);
        sleepTimer = new TvAudioSleep(btnSleep, new TvAudioSleep.Callback() {
            @Override public void onSleepExpired() {
                // Clean stop with position saved, back to the folder.
                stopPlayback();
                finish();
            }
        });
        btnSleep.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sleepTimer.showDialog(TvAudioPlayerActivity.this); }
        });

        findViewById(R.id.audioBack).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // Same as system Back: stop and return to the folder.
                stopPlayback();
                finish();
            }
        });
        btnPlayPause.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { togglePlayPause(); }
        });
        findViewById(R.id.audioPrev).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { playPrev(); }
        });
        findViewById(R.id.audioNext).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { playNext(); }
        });
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {}
            @Override public void onStartTrackingTouch(SeekBar sb) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                seekTo(sb.getProgress());
            }
        });

        queueList.setLayoutManager(new LinearLayoutManager(this));

        // v2.5-tv: card-text colours for the queue rows (see the
        // field comment — the Player theme's nexText is white, the
        // rows are light cards). Resolved from the app theme, not
        // this activity's Player theme.
        Context cardCtx = new ContextThemeWrapper(this,
                ThemeHelper.isDimm(this) ? R.style.Theme_NexPlayer_Dimm
                                          : R.style.Theme_NexPlayer);
        queueTitleColor = ThemeHelper.resolveColor(cardCtx, R.attr.nexText);
        queueIndexColor = ThemeHelper.resolveColor(cardCtx, R.attr.nexTextSecondary);

        queueAdapter = new TvAudioQueueAdapter(
                new TvAudioQueueAdapter.Listener() {
                    @Override public void onQueueTrack(int position) {
                        if (position != currentIndex) playTrack(position);
                    }
                }, queueTitleColor, queueIndexColor);
        queueList.setAdapter(queueAdapter);
        // Scroll fluency: the queue must never animate rows
        // under D-pad travel (animator null), keep rows cached, no
        // overscroll glow; its height is fixed by layout weight.
        queueList.setItemAnimator(null);
        queueList.setItemViewCacheSize(8);
        queueList.setHasFixedSize(true);
        queueList.setOverScrollMode(View.OVER_SCROLL_NEVER);

        // Explicit D-pad focus chain (geometric search alone is not
        // trusted on TV): Back Down -> Prev; Prev/Play/Next Left/Right
        // between each other and Down -> seek bar; seek bar Down ->
        // queue; queue Up -> seek bar.
        findViewById(R.id.audioBack).setNextFocusDownId(R.id.audioPrev);
        findViewById(R.id.audioBack).setNextFocusRightId(R.id.audioSleep);
        btnSleep.setNextFocusLeftId(R.id.audioBack);
        btnSleep.setNextFocusDownId(R.id.audioNext);
        findViewById(R.id.audioPrev).setNextFocusUpId(R.id.audioBack);
        findViewById(R.id.audioPrev).setNextFocusRightId(R.id.audioPlayPause);
        findViewById(R.id.audioPlayPause).setNextFocusLeftId(R.id.audioPrev);
        findViewById(R.id.audioPlayPause).setNextFocusRightId(R.id.audioNext);
        findViewById(R.id.audioNext).setNextFocusLeftId(R.id.audioPlayPause);
        findViewById(R.id.audioNext).setNextFocusUpId(R.id.audioSleep);
        findViewById(R.id.audioPrev).setNextFocusDownId(R.id.audioSeekBar);
        findViewById(R.id.audioPlayPause).setNextFocusDownId(R.id.audioSeekBar);
        findViewById(R.id.audioNext).setNextFocusDownId(R.id.audioSeekBar);
        seekBar.setNextFocusUpId(R.id.audioPlayPause);
        seekBar.setNextFocusDownId(R.id.audioQueue);
        queueList.setNextFocusUpId(R.id.audioSeekBar);

        applyQueueIntent(getIntent());
        handler.post(updater);
        // v2.5.3-tv: 30 s history auto-save — see autoSaveRunnable.
        handler.postDelayed(autoSaveRunnable, AUTO_SAVE_INTERVAL_MS);
        // Default D-pad focus: Play/Pause — the control the user
        // most often wants first.
        btnPlayPause.post(new Runnable() {
            @Override public void run() { btnPlayPause.requestFocus(); }
        });
    }

    @Override public void onBackPressed() {
        // TV rule: Back STOPS the audio and returns to the folder.
        stopPlayback();
        super.onBackPressed();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!noisyRegistered) {
            try {
                androidx.core.content.ContextCompat.registerReceiver(this,
                        noisyReceiver, new android.content.IntentFilter(
                        android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                        androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
                noisyRegistered = true;
            } catch (Exception ignored) {}
        }
    }

    @Override protected void onPause() {
        if (noisyRegistered) {
            try { unregisterReceiver(noisyReceiver); } catch (Exception ignored) {}
            noisyRegistered = false;
        }
        super.onPause();
        // TV rule: leaving the page any other way (Home, recents)
        // must silence the audio at once — there is no background
        // audio on TV, so nothing may keep playing off-screen.
        // This is a PAUSE, not a stop: if the user comes back to
        // this still-open page, its own Play button resumes the
        // track. (An AlertDialog shown by this activity does not
        // pause it, so the error dialog below is unaffected.)
        if (player != null && isPlaying()) {
            savePosition();
            try { player.pause(); } catch (Exception ignored) {}
            setPlayIcon(false);
        }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(updater);
        handler.removeCallbacks(autoSaveRunnable);
        if (sleepTimer != null) sleepTimer.destroy();
        savePosition();
        if (history != null) history.flush();
        releasePlayer();
    }

    // ------------------------------------------------------------ queue

}
