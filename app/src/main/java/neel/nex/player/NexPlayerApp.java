package neel.nex.player;

import android.app.Application;

import androidx.appcompat.app.AppCompatDelegate;

/** TV themes are White and Dimm only; night mode stays off. */
public class NexPlayerApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        // The verbose libVLC log can hold smb://user:password@
        // play URIs — never keep it once verbose logging is off.
        // Stale legacy shared-log copies never survive a restart
        // by more than an hour either.
        // H4: session-only logins died with the last process;
        // purge any libVLC keystore copy playback re-stored.
        try {
            java.util.Set<String> sessionHosts =
                    new Prefs(this).sessionOnlyHosts();
            if (!sessionHosts.isEmpty()) {
                final java.util.Set<String> hosts = sessionHosts;
                new Thread(() -> VlcSmb.forgetStoredCredential(
                        NexPlayerApp.this, hosts, false),
                        "nex-session-purge").start();
            }
        } catch (Exception ignored) {}
        try {
            if (!new Prefs(this).verboseLogs()) {
                Prefs.deleteVlcLog(this);
            } else {
                // D3/M9 cap: the log never grows past the cap
                // across restarts, and exists for Save even
                // before any playback this session.
                DebugLog.rotateAll(this);
                DebugLog.ensureSeed(this);
                java.io.File[] copies =
                        new java.io.File(getCacheDir(), "shared-log").listFiles();
                long cutoff = System.currentTimeMillis() - 60L * 60L * 1000L;
                if (copies != null) for (java.io.File c : copies) {
                    if (c.isFile() && c.lastModified() < cutoff) c.delete();
                }
            }
        } catch (Exception ignored) {}
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        prewarmLibVlcAsync();
    }

    private static final java.util.concurrent.atomic.AtomicBoolean PREWARMED =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile boolean realPlaybackStarting = false;
    /** B17: real playback wins; prewarm yields. */
    static void noteRealPlaybackStarting() { realPlaybackStarting = true; }

    /** Font/LibVLC prewarm (phone 7.0.0): first playback after
     *  install spent 18.7 s building the fontconfig database
     *  inside vout creation (ANR risk). TV has no shared
     *  LibVLC instance, so this creates a throwaway one off
     *  the main thread at app start and plays a tiny muted
     *  clip with no surface — the text renderer builds the
     *  cache here (same getDir("vlc") home the player uses),
     *  then everything is released. Skipped only when a
     *  fontconfig cache exists AND was prewarmed by this
     *  app version: after an engine-bump update the old
     *  cache is present but invalidated, and trusting mere
     *  presence put the 10-12 s rebuild on first real play
     *  (7.0.1 device report). Once per process, background
     *  priority (raised only for the once-per-version clip
     *  so a weak TV SoC cannot starve it), every failure
     *  swallowed. */
    private void prewarmLibVlcAsync() {
        if (!PREWARMED.compareAndSet(false, true)) return;
        final android.content.Context app = getApplicationContext();
        Thread t = new Thread(() -> {
            try {
                android.os.Process.setThreadPriority(
                        android.os.Process.THREAD_PRIORITY_BACKGROUND);
            } catch (Throwable ignored) {}
            org.videolan.libvlc.LibVLC lib = null;
            try {
                long g0 = android.os.SystemClock.elapsedRealtime();
                java.util.ArrayList<String> options =
                        new java.util.ArrayList<>();
                options.add("--no-video-title-show");
                lib = new org.videolan.libvlc.LibVLC(app, options);
                long getMs = android.os.SystemClock.elapsedRealtime() - g0;
                boolean cache = fontCachePresent(app);
                boolean stamped = fontStampCurrent(app);
                NexLog.note("vlc prewarm get " + getMs + "ms"
                        + " fontCache=" + cache
                        + " fontStamp=" + stamped);
                if (cache && stamped) return;
                try {
                    android.os.Process.setThreadPriority(
                            android.os.Process.THREAD_PRIORITY_DEFAULT);
                } catch (Throwable ignored) {}
                long t0 = android.os.SystemClock.elapsedRealtime();
                boolean ok = playTinyClip(app, lib) || fontCachePresent(app);
                long ms = android.os.SystemClock.elapsedRealtime() - t0;
                NexLog.note("font-db prewarm " + ms + "ms"
                        + (ms > 500 ? " (>500ms threshold)" : ""));
                if (ok && fontCachePresent(app)) writeFontStamp(app);
            } catch (Throwable ignored) {
                // Startup must never depend on prewarm.
            } finally {
                try { if (lib != null) lib.release(); }
                catch (Throwable ignored) {}
            }
        }, "nex-vlc-prewarm");
        t.setDaemon(true);
        t.start();
    }

    private static boolean fontCachePresent(android.content.Context app) {
        try {
            java.io.File home = app.getDir("vlc", MODE_PRIVATE);
            return dirHasFiles(new java.io.File(home, ".cache/fontconfig"))
                    || dirHasFiles(new java.io.File(home, ".fontconfig"));
        } catch (Throwable t) {
            return false;
        }
    }

    private static java.io.File fontStampFile(
            android.content.Context app) {
        return new java.io.File(app.getDir("vlc", MODE_PRIVATE),
                "font-prewarm-stamp");
    }

    private static String appVersion(android.content.Context app) {
        try {
            android.content.pm.PackageInfo pi = app
                    .getPackageManager()
                    .getPackageInfo(app.getPackageName(), 0);
            return pi.versionName + "/" + pi.versionCode;
        } catch (Throwable t) {
            return "unknown";
        }
    }

    private static boolean fontStampCurrent(
            android.content.Context app) {
        try {
            java.io.File f = fontStampFile(app);
            if (!f.isFile() || "unknown".equals(appVersion(app))) return false;
            byte[] b = new byte[(int) Math.min(f.length(), 128)];
            try (java.io.FileInputStream in =
                         new java.io.FileInputStream(f)) {
                int n = in.read(b);
                if (n <= 0) return false;
                return appVersion(app).equals(new String(b, 0, n,
                        java.nio.charset.StandardCharsets.UTF_8).trim());
            }
        } catch (Throwable t) {
            return false;
        }
    }

    private static void writeFontStamp(android.content.Context app) {
        if ("unknown".equals(appVersion(app))) return;
        try (java.io.FileOutputStream out =
                     new java.io.FileOutputStream(fontStampFile(app))) {
            out.write(appVersion(app).getBytes(
                    java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
    }

    private static boolean dirHasFiles(java.io.File dir) {
        java.io.File[] kids = dir.listFiles();
        if (kids == null) return false;
        for (java.io.File k : kids) {
            if (k.isFile() && k.length() > 0) return true;
            if (k.isDirectory() && dirHasFiles(k)) return true;
        }
        return false;
    }

    /** 64x64 black, 0.3 s, no audio track (1.5 KB MP4). */
    private static final String TINY_CLIP_B64 =
"AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAAMwbW9vdgAAAGxtdmhkAAAAAAAAAAAA"
                    + "AAAAAAAD6AAAASwAAQAAAQAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAA"
                    + "AABAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAAAlp0cmFrAAAAXHRraGQAAAADAAAA"
                    + "AAAAAAAAAAABAAAAAAAAASwAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAA"
                    + "AAAAAAAAAABAAAAAAEAAAABAAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAAEsAAAAAAABAAAA"
                    + "AAHSbWRpYQAAACBtZGhkAAAAAAAAAAAAAAAAAAAoAAAADABVxAAAAAAALWhkbHIAAAAAAAAAAHZp"
                    + "ZGUAAAAAAAAAAAAAAABWaWRlb0hhbmRsZXIAAAABfW1pbmYAAAAUdm1oZAAAAAEAAAAAAAAAAAAA"
                    + "ACRkaW5mAAAAHGRyZWYAAAAAAAAAAQAAAAx1cmwgAAAAAQAAAT1zdGJsAAAAuXN0c2QAAAAAAAAA"
                    + "AQAAAKlhdmMxAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAAEAAQABIAAAASAAAAAAAAAABFUxhdmM2"
                    + "My4yNC4xMDAgbGlieDI2NAAAAAAAAAAAAAAAGP//AAAAL2F2Y0MBQsAK/+EAF2dCwArZBCbARAAA"
                    + "AwAEAAADAFA8SJkgAQAFaMuDyyAAAAAQcGFzcAAAAAEAAAABAAAAFGJ0cnQAAAAAAABGUAAAAAAA"
                    + "AAAYc3R0cwAAAAAAAAABAAAAAwAABAAAAAAUc3RzcwAAAAAAAAABAAAAAQAAABxzdHNjAAAAAAAA"
                    + "AAEAAAABAAAAAwAAAAEAAAAgc3RzegAAAAAAAAAAAAAAAwAAAo8AAAAKAAAACgAAABRzdGNvAAAA"
                    + "AAAAAAEAAANgAAAAYnVkdGEAAABabWV0YQAAAAAAAAAhaGRscgAAAAAAAAAAbWRpcmFwcGwAAAAA"
                    + "AAAAAAAAAAAtaWxzdAAAACWpdG9vAAAAHWRhdGEAAAABAAAAAExhdmY2My4xNi4xMDAAAAAIZnJl"
                    + "ZQAAAqttZGF0AAACcQYF//9t3EXpvebZSLeWLNgg2SPu73gyNjQgLSBjb3JlIDE2NCByMzEwOCAz"
                    + "MWUxOWY5IC0gSC4yNjQvTVBFRy00IEFWQyBjb2RlYyAtIENvcHlsZWZ0IDIwMDMtMjAyMyAtIGh0"
                    + "dHA6Ly93d3cudmlkZW9sYW4ub3JnL3gyNjQuaHRtbCAtIG9wdGlvbnM6IGNhYmFjPTAgcmVmPTMg"
                    + "ZGVibG9jaz0xOjA6MCBhbmFseXNlPTB4MToweDExMSBtZT1oZXggc3VibWU9NyBwc3k9MSBwc3lf"
                    + "cmQ9MS4wMDowLjAwIG1peGVkX3JlZj0xIG1lX3JhbmdlPTE2IGNocm9tYV9tZT0xIHRyZWxsaXM9"
                    + "MSA4eDhkY3Q9MCBjcW09MCBkZWFkem9uZT0yMSwxMSBmYXN0X3Bza2lwPTEgY2hyb21hX3FwX29m"
                    + "ZnNldD0tMiB0aHJlYWRzPTIgbG9va2FoZWFkX3RocmVhZHM9MSBzbGljZWRfdGhyZWFkcz0wIG5y"
                    + "PTAgZGVjaW1hdGU9MSBpbnRlcmxhY2VkPTAgYmx1cmF5X2NvbXBhdD0wIGNvbnN0cmFpbmVkX2lu"
                    + "dHJhPTAgYmZyYW1lcz0wIHdlaWdodHA9MCBrZXlpbnQ9MjUwIGtleWludF9taW49MTAgc2NlbmVj"
                    + "dXQ9NDAgaW50cmFfcmVmcmVzaD0wIHJjX2xvb2thaGVhZD00MCByYz1jcmYgbWJ0cmVlPTEgY3Jm"
                    + "PTIzLjAgcWNvbXA9MC42MCBxcG1pbj0wIHFwbWF4PTY5IHFwc3RlcD00IGlwX3JhdGlvPTEuNDAg"
                    + "YXE9MToxLjAwAIAAAAAWZYiED/JigADD7JycnXXXXXXXXXXXXgAAAAZBmjgd4RgAAAAGQZpUBvhG";

    private static boolean playTinyClip(android.content.Context app,
                                     org.videolan.libvlc.LibVLC lib) {
        java.io.File tmp = null;
        org.videolan.libvlc.MediaPlayer player = null;
        org.videolan.libvlc.Media media = null;
        final boolean[] ended = {false};
        try {
            tmp = new java.io.File(app.getCacheDir(), "vlc-prewarm.mp4");
            try (java.io.FileOutputStream out =
                         new java.io.FileOutputStream(tmp)) {
                out.write(android.util.Base64.decode(
                        TINY_CLIP_B64, android.util.Base64.DEFAULT));
            }
            player = new org.videolan.libvlc.MediaPlayer(lib);
            media = new org.videolan.libvlc.Media(
                    lib, tmp.getAbsolutePath());
            media.addOption(":no-audio");
            media.addOption(":no-video-title-show");
            final java.util.concurrent.CountDownLatch done =
                    new java.util.concurrent.CountDownLatch(1);
            player.setEventListener(ev -> {
                if (ev == null) return;
                if (ev.type == org.videolan.libvlc.MediaPlayer.Event.EndReached) {
                    ended[0] = true;
                    done.countDown();
                } else if (ev.type == org.videolan.libvlc.MediaPlayer.Event.EncounteredError
                        || ev.type == org.videolan.libvlc.MediaPlayer.Event.Stopped) {
                    done.countDown();
                }
            });
            player.setMedia(media);
            player.play();
            long deadline = System.currentTimeMillis() + 40_000L;
            while (!realPlaybackStarting
                    && System.currentTimeMillis() < deadline) {
                if (done.await(100, java.util.concurrent.TimeUnit.MILLISECONDS)) break;
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (player != null) player.stop(); } catch (Throwable ignored) {}
            try { if (player != null) player.setEventListener(null); } catch (Throwable ignored) {}
            try { if (media != null) media.release(); } catch (Throwable ignored) {}
            try { if (player != null) player.release(); } catch (Throwable ignored) {}
            try { if (tmp != null) tmp.delete(); } catch (Throwable ignored) {}
        }
        return ended[0];
    }
}
