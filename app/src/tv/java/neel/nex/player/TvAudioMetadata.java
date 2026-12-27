package neel.nex.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.interfaces.IMedia;

import java.io.File;

/** TV audio metadata parse: title/artist/album/art plus quality
 *  values measured in the same pass, delivered as one result so
 *  the screen swaps every field in a single frame (atomic song
 *  switching, no mixed title/art/badge states). Parse runs on a
 *  background thread; SMB parses use ParseNetwork|FetchNetwork
 *  for the metadata/art pass only. */
final class TvAudioMetadata {
    static final class Result {
        String title;
        String artist;
        String album;
        Bitmap art;
        TvAudioQuality.Quality quality = new TvAudioQuality.Quality();
    }

    interface Callback { void onMetadata(int gen, Result result); }

    private TvAudioMetadata() {}

    static void parseAsync(final Context appContext, final LibVLC libVLC,
                           final String uri, final int gen,
                           final Handler handler, final Callback callback) {
        new Thread(new Runnable() {
            @Override public void run() {
                Result result = new Result();
                Media media = null;
                try {
                    if (libVLC != null && uri != null) {
                        media = new Media(libVLC, toUri(SmbHostResolver.ensureForVlc(uri)));
                        int flags = uri.startsWith("smb://")
                                ? (IMedia.Parse.ParseNetwork | IMedia.Parse.FetchNetwork)
                                : IMedia.Parse.FetchLocal;
                        media.parse(flags);
                        result.title = media.getMeta(IMedia.Meta.Title);
                        result.artist = media.getMeta(IMedia.Meta.Artist);
                        result.album = media.getMeta(IMedia.Meta.Album);
                        result.art = decodeArt(media.getMeta(IMedia.Meta.ArtworkURL));
                        TvAudioQuality.Quality fromVlc = new TvAudioQuality.Quality();
                        TvAudioQuality.fromVlcTracks(
                                TvAudioQuality.tracksOf(media), -1,
                                TvAudioQuality.extensionOf(uri), fromVlc);
                        TvAudioQuality.merge(result.quality, fromVlc);
                    }
                } catch (Exception ignored) {
                } finally {
                    if (media != null) {
                        try { media.release(); } catch (Exception ignored) {}
                    }
                }
                try {
                    TvAudioQuality.Quality local = new TvAudioQuality.Quality();
                    TvAudioQuality.probeLocal(appContext, uri, local);
                    TvAudioQuality.merge(result.quality, local);
                } catch (Exception ignored) {}
                final Result delivered = result;
                handler.post(new Runnable() {
                    @Override public void run() { callback.onMetadata(gen, delivered); }
                });
            }
        }, "tv-audio-metadata").start();
    }

    static Bitmap decodeArt(String artUrl) {
        if (artUrl == null || artUrl.isEmpty()) return null;
        try {
            String path = artUrl;
            if (path.startsWith("file://")) path = Uri.parse(path).getPath();
            if (path == null || path.startsWith("attachment://")) return null;
            File f = new File(path);
            if (!f.exists() || !f.isFile()) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Exception ignored) {
            return null;
        }
    }

    static Uri toUri(String uri) {
        if (uri == null) return Uri.EMPTY;
        if (uri.contains("://")) return Uri.parse(uri);
        return Uri.fromFile(new File(uri));
    }
}
