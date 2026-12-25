package neel.nex.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.ContextCompat;

/** 6.0.0: Google MediaSession now-playing for TV playback, so the
 *  phone / Google media controls (Google Home, cast-style remote
 *  controls, Bluetooth/headset keys routed to the TV) see what is
 *  playing and can drive it: play, pause, seek, next, stop.
 *  Framework MediaSession (API 21+), no new dependency. This class
 *  only publishes state and forwards commands to the player's
 *  existing controls via {@link Controls} — it never touches the
 *  libVLC engine directly. */
final class TvMediaSession {
    interface Controls {
        boolean isPlaying();
        long positionMs();
        long durationMs();
        void play();
        void pause();
        void seekTo(long ms);
        void next();
        void stop();
    }

    private final MediaSession session;
    private final Controls controls;
    private String title = "";
    private Bitmap artwork;
    private boolean released;

    TvMediaSession(Context ctx, final Controls controls) {
        this.controls = controls;
        session = new MediaSession(ctx, "NexPlayerTV");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { controls.play(); }
            @Override public void onPause() { controls.pause(); }
            @Override public void onSeekTo(long pos) { controls.seekTo(pos); }
            @Override public void onSkipToNext() { controls.next(); }
            @Override public void onStop() { controls.stop(); }
            @Override public void onFastForward() {
                controls.seekTo(controls.positionMs() + 10_000L);
            }
            @Override public void onRewind() {
                controls.seekTo(Math.max(0, controls.positionMs() - 10_000L));
            }
        }, new Handler(Looper.getMainLooper()));
        artwork = launcherArtwork(ctx);
        session.setActive(true);
    }

    /** App icon as artwork fallback (no per-file poster is loaded
     *  for SMB/DLNA playback); 256px, drawn once. */
    private static Bitmap launcherArtwork(Context ctx) {
        try {
            Drawable d = ContextCompat.getDrawable(ctx, R.mipmap.ic_launcher);
            if (d == null) return null;
            Bitmap b = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(b);
            d.setBounds(0, 0, 256, 256);
            d.draw(canvas);
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    void setTitle(String title) {
        this.title = title == null ? "" : title;
        publishMetadata();
        publishState();
    }

    private void publishMetadata() {
        if (released) return;
        try {
            MediaMetadata.Builder b = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, "NexPlayer")
                    .putLong(MediaMetadata.METADATA_KEY_DURATION,
                            Math.max(0, controls.durationMs()));
            if (artwork != null) {
                b.putBitmap(MediaMetadata.METADATA_KEY_ART, artwork);
                b.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artwork);
                b.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, artwork);
            }
            session.setMetadata(b.build());
        } catch (Throwable ignored) {}
    }

    /** Publish play/pause + position. Called from the player's
     *  existing 500 ms progress updater and on toggle/seek, so the
     *  remote position never drifts far from the real one. */
    void publishState() {
        if (released) return;
        try {
            long actions = PlaybackState.ACTION_PLAY
                    | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE
                    | PlaybackState.ACTION_SEEK_TO
                    | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_STOP
                    | PlaybackState.ACTION_FAST_FORWARD
                    | PlaybackState.ACTION_REWIND;
            int state = controls.isPlaying()
                    ? PlaybackState.STATE_PLAYING
                    : PlaybackState.STATE_PAUSED;
            float speed = controls.isPlaying() ? 1.0f : 0f;
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(state, Math.max(0, controls.positionMs()), speed)
                    .build());
        } catch (Throwable ignored) {}
    }

    /** Duration becomes known after libVLC parses: refresh metadata
     *  when it changes (the updater calls this; cheap check inside
     *  via the caller keeping the last value). */
    void refreshMetadata() {
        publishMetadata();
    }

    void release() {
        if (released) return;
        released = true;
        try {
            session.setPlaybackState(new PlaybackState.Builder()
                    .setState(PlaybackState.STATE_STOPPED, 0, 0f)
                    .build());
            session.setActive(false);
            session.release();
        } catch (Throwable ignored) {}
    }
}
