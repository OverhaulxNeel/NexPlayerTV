package neel.nex.player;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Verbose/debug log file (phone 7.5.0 D3/D13 port, TV shape:
 * local playback only, no cast logs). Playback logs to
 * cache/vlc.log ONLY while verbose is on. Enabling verbose
 * seeds vlc.log at once (the file exists before any
 * playback), Save exports a redacted tail bundle, and
 * turning verbose off / starting with verbose off deletes
 * vlc.log + the shared copy (deleteAll). The file is
 * capped/rotated (rotateIfOversized) so it never grows
 * without bound. seed()/options()/file() keep the TV API
 * existing callers use.
 */
final class DebugLog {
    private DebugLog() {}

    static final String LOCAL = "vlc.log";
    // D13 export budget: tail of the file, bounded (was a
    // 16 MiB head read that omitted the newest failure).
    private static final int CAP_LOCAL = 1024 * 1024;
    /** On-disk cap (D3). Rotation keeps the newest half; the
     *  export cap stays the read bound even if the native
     *  logger outruns rotation. */
    static final long MAX_LOG_BYTES = 2L * 1024 * 1024;

    static File file(Context c) { return localFile(c); }

    static File localFile(Context ctx) {
        return new File(ctx.getCacheDir(), LOCAL);
    }

    /** Delete the verbose debug log + the shared copy (D3):
     *  verbose switched off, startup with verbose off.
     *  Best-effort. */
    static void deleteAll(Context ctx) {
        try {
            new File(ctx.getCacheDir(), LOCAL).delete();
        } catch (Exception ignored) {}
        SecUtil.deleteSharedLog(ctx);
    }

    /** Rotate the log down to its newest half when it passes
     *  MAX_LOG_BYTES (D3 cap). Called at startup (verbose on)
     *  and before seeding — points where no native logger is
     *  mid-write on the file. Best-effort, never throws. */
    static void rotateIfOversized(File f) {
        try {
            if (f == null || !f.isFile()
                    || f.length() <= MAX_LOG_BYTES) return;
            int keep = (int) (MAX_LOG_BYTES / 2);
            byte[] tail = new byte[keep];
            try (java.io.RandomAccessFile in =
                    new java.io.RandomAccessFile(f, "r")) {
                in.seek(f.length() - keep);
                in.readFully(tail);
            }
            // Start on a line boundary when one is in reach.
            int start = 0;
            while (start < keep && tail[start] != '\n') start++;
            if (start < keep) start++;
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(tail, start, keep - start);
            }
        } catch (Exception ignored) {
            // Logging hygiene must never break playback.
        }
    }

    /** Rotate the log file (startup, verbose on). */
    static void rotateAll(Context ctx) {
        try {
            rotateIfOversized(localFile(ctx));
        } catch (Exception ignored) {}
    }

    /** Create vlc.log with a header if missing/empty, so the
     *  log exists from the moment verbose is switched on —
     *  Save never dead-ends. Only while verbose is on. */
    static void seed(Context c) {
        try {
            if (!new Prefs(c).verboseLogs()) return;
            ensureSeed(c);
        } catch (Exception ignored) {}
    }

    static void ensureSeed(Context ctx) {
        try {
            File f = localFile(ctx);
            if (f.isFile() && f.length() > 0) return;
            File dir = f.getParentFile();
            if (dir != null && !dir.isDirectory()) dir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(seedText().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            NexLog.survived("seed vlc.log", e);
        }
    }

    static String seedText() {
        return "NexPlayer verbose log enabled "
                + new java.text.SimpleDateFormat(
                        "yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                        .format(new java.util.Date())
                + "\nPlay a video, then use About > Save debug log.\n";
    }

    /** True when Save has something real to export: verbose
     *  on (seed + any playback lines), or a log left from an
     *  earlier verbose session. */
    static boolean hasSaveable(Context ctx) {
        if (new Prefs(ctx).verboseLogs()) {
            ensureSeed(ctx);
            return true;
        }
        File f = localFile(ctx);
        return f.isFile() && f.length() > 0;
    }

    /** One redacted bundle for Save. */
    static String combinedText(Context ctx) {
        if (new Prefs(ctx).verboseLogs()) ensureSeed(ctx);
        StringBuilder sb = new StringBuilder();
        appendSection(sb, LOCAL, readTail(localFile(ctx), CAP_LOCAL));
        return SecUtil.redact(sb.toString());
    }

    /** Pure section join (tested): empty sections are
     *  omitted, never a bare header. */
    static void appendSection(StringBuilder sb, String name,
                              String text) {
        if (text == null || text.trim().isEmpty()) return;
        if (sb.length() > 0) sb.append('\n');
        sb.append("===== ").append(name).append(" =====\n");
        sb.append(text);
        if (!text.endsWith("\n")) sb.append('\n');
    }

    /** Tail of the log file, at most cap bytes (D13): the
     *  most recent failure is at the END. A truncated tail
     *  starts on a line boundary. Package-private for tests. */
    static String readTail(File f, int cap) {
        if (f == null || cap <= 0 || !f.isFile()
                || f.length() == 0) return "";
        try {
            long len = f.length();
            int want = (int) Math.min(len, cap);
            byte[] raw = new byte[want];
            int got = 0;
            try (java.io.RandomAccessFile in =
                    new java.io.RandomAccessFile(f, "r")) {
                in.seek(len - want);
                // Shrink race: native logger may truncate
                // between length() and read — keep what we
                // got instead of losing the whole section.
                while (got < want) {
                    int n = in.read(raw, got, want - got);
                    if (n < 0) break;
                    got += n;
                }
            }
            if (got == 0) return "";
            want = got;
            int start = 0;
            if (len > want) {
                // Drop the partial first line (and any
                // split UTF-8 sequence inside it).
                while (start < want && raw[start] != '\n')
                    start++;
                if (start < want) start++;
            }
            return new String(raw, start, want - start,
                    StandardCharsets.UTF_8);
        } catch (Exception e) {
            NexLog.survived("read debug log", e);
            return "";
        }
    }

    /** libVLC file-logging options, only while verbose is on
     *  (minimal-engine fallback path; the full option set in
     *  PlayerEngineChunk carries the same switches). */
    static java.util.ArrayList<String> options(Context c) {
        java.util.ArrayList<String> o = new java.util.ArrayList<>();
        if (new Prefs(c).verboseLogs()) {
            rotateIfOversized(file(c));
            seed(c);
            o.add("--verbose=-1");
            o.add("--file-logging");
            o.add("--logmode=text");
            o.add("--log-verbose=3");
            o.add("--logfile=" + file(c).getAbsolutePath());
        }
        return o;
    }
}
