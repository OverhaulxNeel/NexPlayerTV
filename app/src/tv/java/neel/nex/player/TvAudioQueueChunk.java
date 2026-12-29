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
abstract class TvAudioQueueChunk extends TvAudioEngineChunk {
    /** Name-host URI already sent through background resolution
     *  for this play attempt (no resolve loop on failure). */
    private String nameResolveAttemptedFor;
    protected void applyQueueIntent(android.content.Intent intent) {
        if (intent == null || !intent.hasExtra(EXTRA_URI)) {
            showErrorDialog(getString(R.string.audio_playback_error));
            return;
        }
        String uri = intent.getStringExtra(EXTRA_URI);
        String title = intent.getStringExtra(EXTRA_TITLE);
        folderUri = intent.getStringExtra(EXTRA_FOLDER_URI);
        smbUser = intent.getStringExtra(EXTRA_SMB_USER);
        smbPass = intent.getStringExtra(EXTRA_SMB_PASS);
        smbDomain = intent.getStringExtra(EXTRA_SMB_DOMAIN);
        if (smbUser == null) smbUser = "";
        if (smbPass == null) smbPass = "";
        if (smbDomain == null) smbDomain = "";
        if (folderUri == null) folderUri = "";
        if (intent.hasExtra(EXTRA_SMB_FORCE_V1)) {
            forceSmb1 = intent.getBooleanExtra(EXTRA_SMB_FORCE_V1, true);
        } else {
            forceSmb1 = prefs.preferSmb1();
        }
        ArrayList<String> uris = intent.getStringArrayListExtra(EXTRA_QUEUE_URIS);
        ArrayList<String> titles = intent.getStringArrayListExtra(EXTRA_QUEUE_TITLES);
        if (uris == null || uris.isEmpty()) {
            uris = new ArrayList<>();
            if (uri != null) uris.add(uri);
            titles = new ArrayList<>();
            if (title != null) titles.add(title);
        }
        queueUris = uris;
        queueTitles = titles == null ? new ArrayList<String>() : titles;
        int index = 0;
        if (uri != null) {
            for (int i = 0; i < queueUris.size(); i++) {
                if (SmbClient.stripCredentials(queueUris.get(i))
                        .equals(SmbClient.stripCredentials(uri))) {
                    index = i;
                    break;
                }
            }
        }
        if (queueAdapter != null) queueAdapter.setData(queueTitles, index);
        ensureEngine();
        if (libVLC == null) {
            showErrorDialog("Could not start VLC engine: "
                    + (libVlcError == null ? "unknown error" : libVlcError));
            return;
        }
        playTrack(index);
    }

    /** Play the queue track at index: new media on the same engine.
     *  Atomic switching: the previous title/artist/album/art/badges
     *  stay on screen until the new track metadata lands, then every
     *  field swaps in one frame. A timed fallback applies filename +
     *  placeholder + empty badges together if a parse stalls, so the
     *  screen never shows a mixed song. Resume position is supplied
     *  as a start-time media option before play, not a seek after
     *  the first audible frame. */
    public void playTrack(int index) {
        if (queueUris == null || index < 0 || index >= queueUris.size()) return;
        savePosition();
        currentIndex = index;
        playUri = queueUris.get(index);
        historyKey = SmbClient.stripCredentials(playUri);
        smbRetryDone = false;
        seekedToResume = false;
        final int gen = ++parseGen;
        metadataApplied = false;
        if (queueAdapter != null) queueAdapter.setCurrent(currentIndex);
        if (queueList != null) {
            queueList.post(new Runnable() {
                @Override public void run() {
                    queueList.scrollToPosition(currentIndex);
                }
            });
        }
        updateTrackIndex();
        if (player == null || libVLC == null) return;
        // Name-host SMB (cold cache): libVLC cannot resolve
        // computer names, so resolve in background BEFORE Media,
        // then re-enter — same as video (PlayerStartChunk). The
        // old cache-only toVlc handed libVLC a raw name.
        if (SmbHostResolver.needsNameResolution(playUri)
                && !playUri.equals(nameResolveAttemptedFor)) {
            nameResolveAttemptedFor = playUri;
            final String askedUri = playUri;
            final int askedIndex = index;
            Thread resolve = new Thread(() -> {
                if (SmbHostResolver.lookup == null) {
                    try { new SmbClient(getApplicationContext()); }
                    catch (Throwable ignored) { /* refused below */ }
                }
                SmbHostResolver.ensureForVlc(askedUri);
                handler.post(() -> {
                    if (stopped || isFinishing() || isDestroyed()) return;
                    if (askedIndex != currentIndex
                            || !askedUri.equals(playUri)) return;
                    playTrack(askedIndex);
                });
            }, "nex-audio-name-resolve");
            resolve.setDaemon(true);
            resolve.start();
            return;
        }
        String playable = SmbHostResolver.playableForVlc(playUri);
        if (playable == null) {
            showErrorDialog(getString(R.string.audio_playback_error));
            return;
        }
        try { player.stop(); } catch (Exception ignored) {}
        // Credentials ride the engine options; never in the URI.
        Media media = new Media(libVLC, TvAudioMetadata.toUri(
                SmbClient.stripCredentials(playable)));
        long resume = history.resumePosition(historyKey);
        if (resume > 0) {
            media.addOption(":start-time=" + (resume / 1000L));
            seekedToResume = true;
        }
        player.setMedia(media);
        media.release();
        if (!requestAudioFocus()) {
            setPlayIcon(false);
            return;
        }
        player.play();
        setPlayIcon(true);
        TvAudioMetadata.parseAsync(getApplicationContext(), libVLC, playUri, gen,
                handler, new TvAudioMetadata.Callback() {
                    @Override public void onMetadata(int g, TvAudioMetadata.Result r) {
                        if (g != parseGen || stopped) return;
                        applyMetadata(r);
                    }
                });
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (gen != parseGen || metadataApplied || stopped) return;
                TvAudioMetadata.Result fallback = new TvAudioMetadata.Result();
                applyMetadata(fallback);
            }
        }, 4000L);
    }

    /** One-frame swap of every displayed track field. */
    protected void applyMetadata(TvAudioMetadata.Result r) {
        metadataApplied = true;
        String queueTitle = (queueTitles != null && currentIndex < queueTitles.size())
                ? queueTitles.get(currentIndex) : playUri;
        metaTitle = (r.title != null && !r.title.trim().isEmpty())
                ? r.title.trim() : queueTitle;
        metaArtist = r.artist;
        metaAlbum = r.album;
        metaArt = r.art;
        metaQuality = r.quality == null ? new TvAudioQuality.Quality() : r.quality;
        syncMetadata();
    }

    public boolean playPrev() {
        if (currentIndex <= 0) return false;
        playTrack(currentIndex - 1);
        return true;
    }

    public boolean playNext() {
        if (queueUris == null || currentIndex + 1 >= queueUris.size()) return false;
        playTrack(currentIndex + 1);
        return true;
    }

    public void togglePlayPause() {
        if (player == null) return;
        try {
            if (player.isPlaying()) {
                player.pause();
                abandonAudioFocus();
            } else if (requestAudioFocus()) {
                player.play();
            }
        } catch (Exception ignored) {}
        setPlayIcon(isPlaying());
    }

    /** The full stop: playback ends, position saved, engine
     *  released. Back, Home, queue end and fatal errors all come
     *  through here, so nothing is ever left playing off-screen. */
    public void stopPlayback() {
        if (stopped) return;
        stopped = true;
        savePosition();
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) {}
        }
        abandonAudioFocus();
        setPlayIcon(false);
    }

    public void seekTo(long ms) {
        if (player == null) return;
        // B18: clamp both ends.
        long len = getLength();
        long t = Math.max(0, ms);
        if (len > 0) t = Math.min(t, Math.max(0, len - 500));
        try { player.setTime(t); } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------ engine

}
