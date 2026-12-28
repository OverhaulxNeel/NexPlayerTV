package neel.nex.player;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.PowerManager;
import android.widget.Toast;

import java.util.Collection;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** TV transfer bookkeeping without a background service.
 *  Copies stay foreground/dialog-driven on TV; this tracks
 *  in-flight URIs so rename/delete/move cannot race a transfer,
 *  plus the shared cancel flag used by the copy dialog.
 *
 *  7.0.1: hold the same locks the phone's TransferService holds
 *  while bytes move — a partial wake lock (CPU stays up for the
 *  16 copy workers) and a full low-latency Wi-Fi lock (radio
 *  stays out of power-save). Without them the TV build's Smart
 *  (unsigned, full-speed) uploads fluctuated 57-60 down to
 *  11 MB/s on the same phone where the phone build, holding
 *  both locks, stayed stable; signed uploads were slow enough
 *  to mask it. Locks are refcounted across overlapping copies
 *  and released when the last copy ends. */
final class TvTransferState {
    // D4: refcounted, normalized registry. Two transfers touching
    // the same URI each hold a count, so the first finisher cannot
    // drop the second one's protection; overlap means equal,
    // ancestor, or descendant, so rename/delete of a parent or
    // child mid-transfer is refused too.
    private static final java.util.Map<String, Integer> IN_FLIGHT =
            new java.util.HashMap<>();
    private static final AtomicBoolean CANCEL = new AtomicBoolean(false);
    private static final AtomicInteger ACTIVE = new AtomicInteger(0);
    private static volatile String currentFile;
    private static PowerManager.WakeLock wakeLock;
    private static WifiManager.WifiLock wifiLock;

    private TvTransferState() {}

    private static boolean overlapsLocked(String n) {
        for (String r : IN_FLIGHT.keySet()) {
            if (n.equals(r) || n.startsWith(r + "/") || r.startsWith(n + "/")) {
                return true;
            }
        }
        return false;
    }
    private static void registerLocked(String uri) {
        String n = FileOps.normalizeForCompare(uri);
        Integer c = IN_FLIGHT.get(n);
        IN_FLIGHT.put(n, c == null ? 1 : c + 1);
    }
    static void registerInFlight(Collection<String> uris) {
        if (uris == null) return;
        synchronized (IN_FLIGHT) {
            for (String u : uris) if (u != null) registerLocked(u);
        }
    }
    static void registerInFlight(String uri) {
        if (uri == null) return;
        synchronized (IN_FLIGHT) { registerLocked(uri); }
    }
    /** Atomically register only when nothing registered overlaps
     *  any of these URIs. False = another transfer already uses
     *  that source/destination; caller must refuse. Overlaps
     *  within the collection (folder + child in one batch) pass. */
    static boolean tryRegisterInFlight(Collection<String> uris) {
        if (uris == null || uris.isEmpty()) return true;
        synchronized (IN_FLIGHT) {
            for (String u : uris) {
                if (u != null && overlapsLocked(FileOps.normalizeForCompare(u))) {
                    return false;
                }
            }
            for (String u : uris) if (u != null) registerLocked(u);
            return true;
        }
    }
    static boolean tryRegisterInFlight(String uri) {
        if (uri == null) return true;
        return tryRegisterInFlight(java.util.Collections.singletonList(uri));
    }
    /** As above, but overlaps with exemptUris (the caller's own
     *  batch sources, already registered) do not count. */
    static boolean tryRegisterInFlight(String uri, Collection<String> exemptUris) {
        if (uri == null) return true;
        String n = FileOps.normalizeForCompare(uri);
        java.util.Set<String> exempt = new java.util.HashSet<>();
        if (exemptUris != null) for (String e : exemptUris)
            if (e != null) exempt.add(FileOps.normalizeForCompare(e));
        synchronized (IN_FLIGHT) {
            for (String r : IN_FLIGHT.keySet()) {
                if (exempt.contains(r)) continue;
                if (n.equals(r) || n.startsWith(r + "/")
                        || r.startsWith(n + "/")) return false;
            }
            registerLocked(uri);
            return true;
        }
    }
    static void unregisterInFlight(Collection<String> uris) {
        if (uris == null) return;
        synchronized (IN_FLIGHT) {
            for (String u : uris) if (u != null) unregisterLocked(u);
        }
    }
    static void unregisterInFlight(String uri) {
        if (uri == null) return;
        synchronized (IN_FLIGHT) { unregisterLocked(uri); }
    }
    private static void unregisterLocked(String uri) {
        String n = FileOps.normalizeForCompare(uri);
        Integer c = IN_FLIGHT.get(n);
        if (c == null) return;
        if (c <= 1) IN_FLIGHT.remove(n);
        else IN_FLIGHT.put(n, c - 1);
    }
    static boolean isInFlight(String uri) {
        if (uri == null) return false;
        synchronized (IN_FLIGHT) {
            return !IN_FLIGHT.isEmpty()
                    && overlapsLocked(FileOps.normalizeForCompare(uri));
        }
    }
    static void notifyResult(Context ctx, String title, String text) {
        if (ctx == null) return;
        String msg = text == null || text.isEmpty() ? title : text;
        if (msg != null && !msg.isEmpty()) {
            Toast.makeText(ctx.getApplicationContext(), msg, Toast.LENGTH_LONG).show();
        }
    }
    static void begin(Context ctx) {
        CANCEL.set(false);
        if (ctx != null && ACTIVE.incrementAndGet() == 1) {
            acquireLocks(ctx.getApplicationContext());
        }
    }
    static void end(Context ctx) {
        currentFile = null;
        if (ACTIVE.decrementAndGet() <= 0) {
            ACTIVE.set(0);
            releaseLocks();
        }
    }
    /** end() exactly once per copy, however many paths reach it. */
    static void endOnce(Context ctx, AtomicBoolean ended) {
        if (ended != null && !ended.compareAndSet(false, true)) return;
        end(ctx);
    }
    static void setCurrentFile(String name) { currentFile = name; }
    static void updateProgress(Context ctx, long done, long total) {}
    static boolean isCancelRequested() { return CANCEL.get(); }
    static void requestCancel() { CANCEL.set(true); }

    // Locks: CPU + Wi-Fi, held only while a transfer runs
    // (phone TransferService parity; never crash a copy over
    // a lock the platform refuses).
    private static synchronized void acquireLocks(Context app) {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager)
                        app.getSystemService(Context.POWER_SERVICE);
                wakeLock = pm.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK, "NexPlayer:transfer");
                wakeLock.setReferenceCounted(false);
            }
            // 4 h ceiling: a copy that somehow never calls end()
            // cannot hold the CPU forever.
            if (!wakeLock.isHeld()) wakeLock.acquire(4L * 60 * 60 * 1000);
        } catch (Exception ignored) {}
        try {
            if (wifiLock == null) {
                WifiManager wm = (WifiManager)
                        app.getSystemService(Context.WIFI_SERVICE);
                wifiLock = wm.createWifiLock(
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
                        "NexPlayer:transfer");
                wifiLock.setReferenceCounted(false);
            }
            if (!wifiLock.isHeld()) wifiLock.acquire();
        } catch (Exception ignored) {}
    }

    private static synchronized void releaseLocks() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {}
        try {
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        } catch (Exception ignored) {}
    }
}
