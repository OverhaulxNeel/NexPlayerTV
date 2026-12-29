package neel.nex.player;

import android.app.AlertDialog;
import android.content.DialogInterface;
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
abstract class TvAudioEngineChunk extends TvAudioStateChunk {
    protected void ensureEngine() {
        if (libVLC != null && player != null) return;
        libVLC = createLibVLC(forceSmb1);
        if (libVLC == null) return;
        player = new MediaPlayer(libVLC);
        player.setEventListener(eventListener);
    }

    /** Minimal LibVLC option set — the phone v2.2 audio player's
     *  known-good set (PlayerActivity's minimal set, no video /
     *  subtitle options: this player has no video surface and no
     *  subtitles). Audio output follows the same Settings choice
     *  as video. */
    protected ArrayList<String> buildOptions(boolean forceV1) {
        ArrayList<String> options = new ArrayList<>();
        options.add("--avcodec-hw=any");
        if ("opensles".equals(prefs.audioOut())) {
            options.add("--aout=opensles");
        } else {
            options.add("--aout=audiotrack");
        }
        options.add("--network-caching=5000");
        options.add("--file-caching=3000");
        options.add("--no-video-title-show");
        if (!smbUser.isEmpty()) {
            options.add("--smb-user=" + smbUser);
            options.add("--smb-pwd=" + smbPass);
        }
        if (forceV1) options.add("--smb-force-v1");
        // Same verbose file-logger set as the video player.
        if (prefs != null && prefs.verboseLogs()) {
            options.add("--verbose=-1");
            options.add("--file-logging");
            options.add("--logmode=text");
            options.add("--log-verbose=3");
            options.add("--logfile=" + new File(getCacheDir(), "vlc.log").getAbsolutePath());
        }
        if (smbDomain != null && !smbDomain.isEmpty()) {
            options.add("--smb-domain=" + smbDomain);
        }
        return options;
    }

    protected LibVLC createLibVLC(boolean forceV1) {
        libVlcError = null;
        try {
            return new LibVLC(this, buildOptions(forceV1));
        } catch (Exception e) {
            libVlcError = e.getMessage();
            return null;
        }
    }

    /** Rebuild the engine with the other SMB mode (EncounteredError
     *  retry) and restart the current track from its saved position. */
    protected void restartCurrentTrack() {
        if (player != null) {
            try { player.setEventListener(null); } catch (Exception ignored) {}
            try { player.stop(); } catch (Exception ignored) {}
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        if (libVLC != null) {
            try { libVLC.release(); } catch (Exception ignored) {}
            libVLC = null;
        }
        libVLC = createLibVLC(forceSmb1);
        if (libVLC == null) {
            showErrorDialog("Could not start VLC engine: "
                    + (libVlcError == null ? "unknown error" : libVlcError));
            return;
        }
        player = new MediaPlayer(libVLC);
        player.setEventListener(eventListener);
        stopped = false;
        playTrack(currentIndex);
    }

    protected void releasePlayer() {
        if (player != null) {
            try { player.setEventListener(null); } catch (Exception ignored) {}
            try { player.stop(); } catch (Exception ignored) {}
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        if (libVLC != null) {
            try { libVLC.release(); } catch (Exception ignored) {}
            libVLC = null;
        }
    }

    /** EndReached moves to the next queue track (VLC's audio player
     *  behaviour); the last track ends the session and the screen
     *  closes back to the folder. */
    protected final MediaPlayer.EventListener eventListener = new MediaPlayer.EventListener() {
        @Override public void onEvent(MediaPlayer.Event event) {
            switch (event.type) {
                case MediaPlayer.Event.Playing:
                    setPlayIcon(true);
                    seekedToResume = true;
                    break;
                case MediaPlayer.Event.Paused:
                    setPlayIcon(false);
                    break;
                case MediaPlayer.Event.Stopped:
                    setPlayIcon(false);
                    break;
                case MediaPlayer.Event.EndReached:
                    savePosition();
                    if (!playNext()) {
                        stopPlayback();
                        finish();
                    }
                    break;
                case MediaPlayer.Event.EncounteredError:
                    // Upward SMB1->SMB2/3 retry always; downward to SMB1
                    // only when Prefer SMB 1 is ON (no silent downgrade).
                    if (!smbRetryDone && playUri != null && playUri.startsWith("smb://")
                            && (forceSmb1 || (prefs != null && prefs.preferSmb1()))) {
                        smbRetryDone = true;
                        forceSmb1 = !forceSmb1;
                        seekedToResume = false;
                        restartCurrentTrack();
                    } else {
                        showErrorDialog(getString(R.string.audio_playback_error));
                    }
                    break;
            }
        }
    };

    // ------------------------------------------------------------ ui

    protected void syncMetadata() {
        String title = displayTitle();
        if (tvTitle != null) tvTitle.setText(title == null ? "" : title);
        if (tvArtist != null) {
            tvArtist.setText((metaArtist == null || metaArtist.trim().isEmpty())
                    ? getString(R.string.audio_unknown_artist) : metaArtist.trim());
        }
        if (tvAlbum != null) {
            tvAlbum.setText((metaAlbum == null || metaAlbum.trim().isEmpty())
                    ? getString(R.string.audio_unknown_album) : metaAlbum.trim());
        }
        if (cover != null) {
            if (metaArt != null) {
                cover.setImageBitmap(metaArt);
            } else {
                int accent = ThemeHelper.resolveColor(this, R.attr.nexBlue);
                Bitmap tile = AudioEmojiIcon.coverTileBitmap(this, accent);
                if (tile != null) cover.setImageBitmap(tile);
                else cover.setImageResource(R.drawable.ic_audio_emoji);
            }
        }
        renderBadges();
    }

    /** Balanced real-value quality badges, solid TV tiles. */
    protected void renderBadges() {
        if (badgeRow == null) return;
        badgeRow.removeAllViews();
        java.util.ArrayList<String> badges = TvAudioQuality.badges(this, metaQuality);
        float density = getResources().getDisplayMetrics().density;
        for (String label : badges) {
            TextView cell = new TextView(this);
            cell.setText(label);
            cell.setTextSize(15f);
            cell.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            cell.setGravity(android.view.Gravity.CENTER);
            cell.setTextColor(ThemeHelper.resolveColor(this, R.attr.nexText));
            cell.setBackgroundResource(R.drawable.tv_audio_badge_bg);
            cell.setPadding((int) (14 * density), (int) (8 * density),
                    (int) (14 * density), (int) (8 * density));
            cell.setMaxLines(1);
            cell.setEllipsize(android.text.TextUtils.TruncateAt.END);
            ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(badgeRow.getChildCount() == 0 ? 0 : (int) (8 * density));
            lp.bottomMargin = (int) (8 * density);
            cell.setLayoutParams(lp);
            badgeRow.addView(cell);
        }
        badgeRow.setVisibility(badges.isEmpty() ? View.GONE : View.VISIBLE);
    }

    protected void updateTrackIndex() {
        if (tvTrackIndex != null && queueUris != null && !queueUris.isEmpty()) {
            tvTrackIndex.setText(getString(R.string.audio_track_index,
                    currentIndex + 1, queueUris.size()));
        } else if (tvTrackIndex != null) {
            tvTrackIndex.setText("");
        }
    }

    protected void setPlayIcon(boolean playing) {
        // B12: keep screen on only while actually playing.
        try {
            if (playing) {
                getWindow().addFlags(android.view.WindowManager
                        .LayoutParams.FLAG_KEEP_SCREEN_ON);
            } else {
                getWindow().clearFlags(android.view.WindowManager
                        .LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
            android.view.View root = findViewById(R.id.audioRoot);
            if (root != null) root.setKeepScreenOn(playing);
        } catch (Exception ignored) {}
        if (btnPlayPause != null) {
            btnPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            btnPlayPause.setContentDescription(playing ? "Pause" : "Play");
        }
    }

    protected void showErrorDialog(String message) {
        if (isFinishing() || finishingFromError) return;
        finishingFromError = true;
        new AlertDialog.Builder(this)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        stopPlayback();
                        finish();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override public void onCancel(DialogInterface d) {
                        stopPlayback();
                        finish();
                    }
                })
                .show();
    }

    public boolean isPlaying() {
        try { return player != null && player.isPlaying(); } catch (Exception e) { return false; }
    }

    public long getTime() {
        try { return player == null ? 0 : player.getTime(); } catch (Exception e) { return 0; }
    }

    public long getLength() {
        try { return player == null ? 0 : player.getLength(); } catch (Exception e) { return 0; }
    }

    protected String displayTitle() {
        if (metaTitle != null && !metaTitle.trim().isEmpty()) return metaTitle.trim();
        if (queueTitles != null && currentIndex < queueTitles.size()) return queueTitles.get(currentIndex);
        return playUri == null ? "" : playUri;
    }

    protected void savePosition() {
        // 4.5.8: history toggle is card-visibility only; saving
        // always happens.
        if (player != null && historyKey != null) {
            try {
                history.savePosition(historyKey, player.getTime(), player.getLength());
            } catch (Exception ignored) {}
        }
    }


}
