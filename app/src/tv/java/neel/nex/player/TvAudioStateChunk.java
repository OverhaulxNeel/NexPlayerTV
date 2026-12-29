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
/** Chunk of TvAudioPlayerActivity. Behaviour-identical split. */
abstract class TvAudioStateChunk extends AppCompatActivity {
    // Cross-chunk declarations (implemented in later chunks).
    protected abstract void applyQueueIntent(android.content.Intent intent);
    public abstract void playTrack(int index);
    protected abstract void applyMetadata(TvAudioMetadata.Result r);
    public abstract boolean playPrev();
    public abstract boolean playNext();
    public abstract void togglePlayPause();
    public abstract void stopPlayback();
    public abstract void seekTo(long ms);
    protected abstract void ensureEngine();
    protected abstract ArrayList<String> buildOptions(boolean forceV1);
    protected abstract LibVLC createLibVLC(boolean forceV1);
    protected abstract void restartCurrentTrack();
    protected abstract void releasePlayer();
    protected abstract void syncMetadata();
    protected abstract void renderBadges();
    protected abstract void updateTrackIndex();
    protected abstract void setPlayIcon(boolean playing);
    protected abstract void showErrorDialog(String message);
    public abstract boolean isPlaying();
    public abstract long getTime();
    public abstract long getLength();
    protected abstract String displayTitle();
    protected abstract void savePosition();

    public static final String EXTRA_URI = "uri";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_QUEUE_URIS = "queue_uris";
    public static final String EXTRA_QUEUE_TITLES = "queue_titles";
    public static final String EXTRA_FOLDER_URI = "folder_uri";
    public static final String EXTRA_SMB_USER = "smb_user";
    public static final String EXTRA_SMB_PASS = "smb_pass";
    public static final String EXTRA_SMB_FORCE_V1 = "smb_force_v1";
    public static final String EXTRA_SMB_DOMAIN = "smb_domain";

    protected final Handler handler = new Handler(Looper.getMainLooper());
    protected boolean userSeeking = false;
    protected boolean finishingFromError = false;
    protected boolean stopped = false;

    protected LibVLC libVLC;
    protected MediaPlayer player;
    protected Prefs prefs;
    protected HistoryStore history;

    protected String playUri;
    protected String folderUri;
    protected String smbUser = "";
    protected String smbPass = "";
    protected String smbDomain = "";
    protected boolean forceSmb1 = true;
    protected boolean smbRetryDone = false;
    protected String historyKey;
    protected String libVlcError;

    protected ArrayList<String> queueUris = new ArrayList<>();
    protected ArrayList<String> queueTitles = new ArrayList<>();
    protected int currentIndex = 0;

    // v2.5-tv: colours for text ON the queue cards. This activity
    // runs under Theme.NexPlayer.Player, whose nexText is WHITE
    // (text straight on the black screen) — but the queue rows are
    // LIGHT cards, so white-on-white made every non-playing title
    // invisible (only the blue playing row and the grey numbers
    // showed, Neel's photo). Resolved once from the app theme:
    // dark text in White and in Dimm. The playing row keeps
    // nexBlue from the activity theme (blue on white, mauve on
    // pink — visible on the card in both).
    protected int queueTitleColor;
    protected int queueIndexColor;

    // Current track metadata (from the background parse; filename
    // until the parse lands).
    protected String metaTitle;
    protected String metaArtist;
    protected String metaAlbum;
    protected Bitmap metaArt;
    protected TvAudioQuality.Quality metaQuality = new TvAudioQuality.Quality();
    protected int parseGen = 0;
    protected boolean metadataApplied = false;
    protected TvAudioSleep sleepTimer;

    protected boolean seekedToResume = false;
    // B3: audio focus honoured, duck restored, noisy pause.
    protected android.media.AudioManager audioManager = null;
    protected android.media.AudioFocusRequest audioFocusRequest = null;
    protected boolean audioFocusHeld = false;
    protected boolean audioDucked = false;
    protected boolean noisyRegistered = false;
    protected final android.media.AudioManager.OnAudioFocusChangeListener
            audioFocusListener = change -> {
                if (change == android.media.AudioManager.AUDIOFOCUS_GAIN) {
                    if (audioDucked) {
                        audioDucked = false;
                        if (player != null) {
                            try { player.setVolume(100); } catch (Exception ignored) {}
                        }
                    }
                } else if (change == android.media.AudioManager
                        .AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                    audioDucked = true;
                    if (player != null) {
                        try { player.setVolume(30); } catch (Exception ignored) {}
                    }
                } else if (change == android.media.AudioManager.AUDIOFOCUS_LOSS
                        || change == android.media.AudioManager
                                .AUDIOFOCUS_LOSS_TRANSIENT) {
                    if (change == android.media.AudioManager.AUDIOFOCUS_LOSS) {
                        audioFocusHeld = false;
                        audioFocusRequest = null;
                    }
                    audioDucked = false;
                    pauseForInterruption();
                }
            };
    protected final android.content.BroadcastReceiver noisyReceiver =
            new android.content.BroadcastReceiver() {
                @Override public void onReceive(android.content.Context c,
                                                android.content.Intent i) {
                    if (android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY
                            .equals(i.getAction())) pauseForInterruption();
                }
            };
    protected void pauseForInterruption() {
        try {
            if (player != null && player.isPlaying()) {
                savePosition();
                player.pause();
                setPlayIcon(false);
            }
        } catch (Exception ignored) {}
    }
    protected boolean requestAudioFocus() {
        try {
            if (audioManager == null) {
                audioManager = (android.media.AudioManager)
                        getSystemService(android.content.Context.AUDIO_SERVICE);
            }
            if (audioManager == null || audioFocusHeld) return true;
            int result;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.media.AudioFocusRequest req =
                        new android.media.AudioFocusRequest.Builder(
                                android.media.AudioManager.AUDIOFOCUS_GAIN)
                                .setAudioAttributes(
                                        new android.media.AudioAttributes.Builder()
                                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                                        .build())
                                .setOnAudioFocusChangeListener(audioFocusListener, handler)
                                .setWillPauseWhenDucked(false)
                                .build();
                result = audioManager.requestAudioFocus(req);
                if (result == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    audioFocusRequest = req;
                }
            } else {
                result = audioManager.requestAudioFocus(audioFocusListener,
                        android.media.AudioManager.STREAM_MUSIC,
                        android.media.AudioManager.AUDIOFOCUS_GAIN);
            }
            audioFocusHeld = result
                    == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            return audioFocusHeld;
        } catch (Exception ignored) { return true; }
    }
    protected void abandonAudioFocus() {
        try {
            if (audioManager != null && audioFocusHeld) {
                if (android.os.Build.VERSION.SDK_INT >= 26
                        && audioFocusRequest != null) {
                    audioManager.abandonAudioFocusRequest(audioFocusRequest);
                } else {
                    audioManager.abandonAudioFocus(audioFocusListener);
                }
            }
        } catch (Exception ignored) {}
        audioFocusHeld = false;
        audioFocusRequest = null;
        if (audioDucked) {
            audioDucked = false;
            if (player != null) {
                try { player.setVolume(100); } catch (Exception ignored) {}
            }
        }
    }

    protected ImageView cover;
    protected TextView tvTitle, tvArtist, tvAlbum, tvTimeCurrent, tvTimeTotal, tvTrackIndex;
    protected SeekBar seekBar;
    protected ImageButton btnPlayPause;
    protected RecyclerView queueList;
    protected TvAudioQueueAdapter queueAdapter;
    protected AudioBadgeFlowLayout badgeRow;
    protected TextView btnSleep;

    protected final Runnable updater = new Runnable() {
        @Override public void run() {
            if (player != null && !stopped) {
                long len = getLength();
                long t = getTime();
                if (len > 0 && !userSeeking) {
                    seekBar.setMax((int) len);
                    seekBar.setProgress((int) t);
                    tvTimeCurrent.setText(fmt(t));
                    tvTimeTotal.setText(fmt(len));
                }
                setPlayIcon(isPlaying());
            }
            if (sleepTimer != null) sleepTimer.updatePill();
            handler.postDelayed(this, 500);
        }
    };

    /** v2.5.3-tv: 30 s auto-save of the audio position — same
     *  reason as the video player (a crash/power cut mid-play
     *  used to lose everything since the last event save).
     *  Saves only while actually playing; removed in onDestroy.
     *  This activity is TV-only (src/tv), so no flavour gate. */
    protected static final long AUTO_SAVE_INTERVAL_MS = 30_000L;
    protected final Runnable autoSaveRunnable = new Runnable() {
        @Override public void run() {
            if (isPlaying()) savePosition();
            handler.postDelayed(this, AUTO_SAVE_INTERVAL_MS);
        }
    };


    protected static String fmt(long ms) {
        long s = ms / 1000;
        if (s >= 3600) return String.format("%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
        return String.format("%d:%02d", s / 60, s % 60);
    }
}
