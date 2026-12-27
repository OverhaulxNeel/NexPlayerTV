package neel.nex.player;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.PowerManager;
import android.widget.Toast;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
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
    private static final Set<String> IN_FLIGHT =
            Collections.synchronizedSet(new HashSet<>());
    private static final AtomicBoolean CANCEL = new AtomicBoolean(false);
    private static final AtomicInteger ACTIVE = new AtomicInteger(0);
    private static volatile String currentFile;
    private static PowerManager.WakeLock wakeLock;
    private static WifiManager.WifiLock wifiLock;

    private TvTransferState() {}

    static void registerInFlight(Collection<String> uris) {
        if (uris != null) IN_FLIGHT.addAll(uris);
    }
    static void registerInFlight(String uri) {
        if (uri != null) IN_FLIGHT.add(uri);
    }
    static void unregisterInFlight(Collection<String> uris) {
        if (uris != null) IN_FLIGHT.removeAll(uris);
    }
    static void unregisterInFlight(String uri) {
        if (uri != null) IN_FLIGHT.remove(uri);
    }
    static boolean isInFlight(String uri) {
        return uri != null && IN_FLIGHT.contains(uri);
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
    static void setCurrentFile(String name) { currentFile = name; }
    static String currentFile() { return currentFile; }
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
