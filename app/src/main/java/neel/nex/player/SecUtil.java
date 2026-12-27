package neel.nex.player;

import android.content.ClipData;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.PersistableBundle;

import java.io.File;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** Shared security helpers (test-build audit fixes): redaction,
 *  display sanitising, update-APK verification, private diagnostics
 *  storage and sensitive clipboard clips. */
final class SecUtil {
    private SecUtil() {}

    // ------------------------------------------------------------ redaction
    private static final Pattern USERINFO =
            Pattern.compile("(?i)([a-z][a-z0-9+.-]*://)[^/@\\s\"']+@");
    // Whole userinfo percent-encoded: user%3Apass%40host (the
    // colon and @ themselves encoded, password may carry %XX).
    private static final Pattern ENCODED_USERINFO = Pattern.compile(
            "(?i)(?<![\\w@.%+-])[A-Za-z0-9._~%+\\-]+%3A"
                    + "[A-Za-z0-9._~%+!$&()*+,;=\\-]+%40"
                    + "(?=[A-Za-z0-9.\\-]+(?::\\d+)?(?:[/\\s\"']|$))");
    // Bare userinfo with no scheme, as libVLC prints it in demux
    // lines: location='user:pass%3Aword@host/share/file'. The
    // password may contain percent-escapes and extra colons.
    private static final Pattern BARE_USERINFO = Pattern.compile(
            "(?<![\\w@.\\-])[A-Za-z0-9._~%+\\-]+:[^\\s/'\"@]+@"
                    + "(?=[A-Za-z0-9.\\-]+(?::\\d+)?(?:[/\\s\"']|$))");
    // Bare username-only userinfo: user@host/share.
    private static final Pattern BARE_USER = Pattern.compile(
            "(?<![\\w@.\\-])[A-Za-z0-9._~%+\\-]+@"
                    + "(?=[A-Za-z0-9.\\-]+(?::\\d+)?/)");
    private static final Pattern PWD_OPT =
            Pattern.compile("(?i)(--?smb-(?:pwd|user|domain)=|password\\s*[:=]\\s*|pwd\\s*[:=]\\s*)"
                    + "(?:\"[^\"]*\"|'[^']*'|[^\\s\"',;]+)");
    private static final Pattern AUTH =
            Pattern.compile("(?i)(authorization\\s*:\\s*)[^\\s\"',;]+(\\s+[^\\s\"',;]+)?");

    /** Strip credentials from any text bound for a log, diagnostic,
     *  dialog or shared copy: URL userinfo in every form libVLC
     *  prints it (smb://user:pass@host, bare user:pass@host in
     *  demux location='...' lines, percent-encoded passwords and
     *  whole-userinfo encoding), --smb-pwd=/--smb-user= options,
     *  password= pairs and Authorization headers. Username and
     *  password both go; host and path stay useful. */
    static String redact(String s) {
        if (s == null) return "";
        String out = AUTH.matcher(s).replaceAll("$1[redacted]");
        out = PWD_OPT.matcher(out).replaceAll("$1[redacted]");
        out = ENCODED_USERINFO.matcher(out).replaceAll("[redacted]@");
        out = USERINFO.matcher(out).replaceAll("$1[redacted]@");
        out = BARE_USERINFO.matcher(out).replaceAll("[redacted]@");
        out = BARE_USER.matcher(out).replaceAll("[redacted]@");
        return out;
    }

    /** Exception text with credentials redacted. */
    static String redactError(Throwable e) {
        if (e == null) return "";
        String m = e.getMessage();
        return redact(e.getClass().getSimpleName() + (m == null ? "" : ": " + m));
    }

    // ------------------------------------------------------------ display
    /** True when the string carries a bidi/format control that can
     *  visually reorder a name (Trojan-Source style spoofing). */
    static boolean hasBidiControls(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 0x202A && c <= 0x202E) || (c >= 0x2066 && c <= 0x2069)
                    || c == 0x200E || c == 0x200F || c == 0x061C) return true;
        }
        return false;
    }

    /** Display-safe copy: bidi/format controls and C0 controls
     *  (except newline/tab) removed. Stored names are untouched. */
    static String sanitizeDisplay(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 0x202A && c <= 0x202E) || (c >= 0x2066 && c <= 0x2069)
                    || c == 0x200E || c == 0x200F || c == 0x061C
                    || c == 0xFEFF || c == 0x2060) continue;
            if (c < 0x20 && c != '\n' && c != '\t') continue;
            if (c == 0x7F) continue;
            b.append(c);
        }
        return b.toString();
    }

    // ------------------------------------------------- update APK check
    /** Null when the file is a genuine update for THIS app: its
     *  package equals the running app's package AND its signing
     *  certificate(s) match the installed app's. Otherwise a
     *  human-readable refusal reason. Filename/size never count. */
    static String verifyUpdateApk(Context ctx, File apk) {
        if (apk == null || !apk.isFile()) return "The downloaded file is missing.";
        try {
            PackageManager pm = ctx.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            PackageInfo archive = pm.getPackageArchiveInfo(
                    apk.getAbsolutePath(), flags);
            if (archive == null) return "That file is not a readable APK.";
            if (!ctx.getPackageName().equals(archive.packageName)) {
                return "That APK is for a different app ("
                        + archive.packageName + "), not "
                        + ctx.getPackageName() + ".";
            }
            PackageInfo installed = pm.getPackageInfo(ctx.getPackageName(), flags);
            Set<String> a = certHashes(archive);
            Set<String> b = certHashes(installed);
            if (a.isEmpty() || b.isEmpty() || !a.equals(b)) {
                return "That APK is signed with a different key than "
                        + "the installed app, so it will not be installed.";
            }
            return null;
        } catch (Exception e) {
            return "That APK could not be verified (" + redactError(e) + ").";
        }
    }

    private static Set<String> certHashes(PackageInfo info) {
        Set<String> out = new HashSet<>();
        try {
            Signature[] sigs = null;
            if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
                sigs = info.signingInfo.getApkContentsSigners();
            }
            if (sigs == null) sigs = info.signatures;
            if (sigs != null) {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                for (Signature s : sigs) {
                    if (s == null) continue;
                    byte[] d = md.digest(s.toByteArray());
                    StringBuilder sb = new StringBuilder();
                    for (byte x : d) sb.append(String.format("%02x", x));
                    out.add(sb.toString());
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    // ------------------------------------------------- private diagnostics
    /** Private (filesDir) diagnostics directory — never Downloads,
     *  never external storage. */
    static File diagnosticsDir(Context ctx) {
        File d = new File(ctx.getFilesDir(), "diagnostics");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    static File diagnosticsFile(Context ctx) {
        return new File(diagnosticsDir(ctx), "NexPlayer-apk-diagnostics.txt");
    }

    /** Delete diagnostics + shared-log copies everywhere they may
     *  live (private dir, cache shared-log, legacy external-files
     *  copy). Used by clear-cache and forget-wipe. */
    static long deleteDiagnostics(Context ctx) {
        long freed = 0;
        try {
            freed += deleteTree(new File(ctx.getFilesDir(), "diagnostics"));
            freed += deleteTree(new File(ctx.getCacheDir(), "shared-log"));
            File ext = ctx.getExternalFilesDir(
                    android.os.Environment.DIRECTORY_DOWNLOADS);
            if (ext != null) {
                File legacy = new File(ext, "NexPlayer-apk-diagnostics.txt");
                if (legacy.isFile()) {
                    long len = legacy.length();
                    if (legacy.delete()) freed += len;
                }
            }
        } catch (Exception ignored) {}
        return freed;
    }

    private static long deleteTree(File f) {
        if (f == null || !f.exists()) return 0;
        long freed = 0;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) freed += deleteTree(k);
        } else {
            freed = f.length();
        }
        if (!f.delete()) return f.isDirectory() ? freed : 0;
        return freed;
    }

    /** Delete the shared debug-log copy (verbose off / startup). */
    static void deleteSharedLog(Context ctx) {
        try { deleteTree(new File(ctx.getCacheDir(), "shared-log")); }
        catch (Exception ignored) {}
    }

    // ------------------------------------------------- clipboard
    /** Diagnostics clip marked sensitive on API 33+ so the system
     *  clipboard preview does not show it. Text is redacted by
     *  the caller / here as a belt-and-braces measure. */
    static ClipData sensitiveClip(String label, String text) {
        ClipData clip = ClipData.newPlainText(label, redact(text));
        if (Build.VERSION.SDK_INT >= 33) {
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
        }
        return clip;
    }

    /** Clear the clipboard only when its text identifiably
     *  belongs to a forgotten host (an smb:// URI for it, or a
     *  diagnostics dump naming it). Anything else is the user's. */
    static void clearClipboardIfRelated(Context app, java.util.Set<String> hosts) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    app.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            android.content.ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return;
            CharSequence text = clip.getItemAt(0).coerceToText(app);
            if (text == null) return;
            String s = text.toString();
            boolean related = false;
            for (String h : hosts) {
                if (s.toLowerCase(java.util.Locale.US).contains("smb://" + h)
                        || s.contains("Host: " + h)) { related = true; break; }
            }
            if (related) {
                if (android.os.Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip();
                else cm.setPrimaryClip(android.content.ClipData.newPlainText("", ""));
            }
        } catch (Exception ignored) {}
    }


    // ------------------------------------------------- home-network gate
    // Automatic use of a saved SMB login (thumbnail/metadata,
    // copy/delete/rename saved fallback, existence probe) only on
    // the network where the user last explicitly connected:
    // recorded default-gateway IP + MAC must both equal the
    // current ones. Unknown on either side = not trusted (the
    // caller prompts/skips; explicit user connect always works
    // and re-records). No SSID, no location permission: gateway
    // from the default route (Wi-Fi or Ethernet), MAC from ARP.
    private static final String HOME_PREFS = "nex_home_gate";

    /** Pure decision, unit-tested: trusted only when recorded and
     *  current gateway IP and MAC are all known and equal. */
    static boolean identityMatches(String recIp, String recMac,
                                   String curIp, String curMac) {
        String rMac = normalizeMac(recMac), cMac = normalizeMac(curMac);
        return recIp != null && !recIp.isEmpty() && recIp.equals(curIp)
                && rMac != null && rMac.equals(cMac);
    }

    /** Lowercase colon MAC, or null when unknown/invalid/zero. */
    static String normalizeMac(String mac) {
        if (mac == null) return null;
        String m = mac.trim().toLowerCase(java.util.Locale.US)
                .replace('-', ':');
        if (!m.matches("[0-9a-f]{2}(:[0-9a-f]{2}){5}")) return null;
        return "00:00:00:00:00:00".equals(m) ? null : m;
    }

    /** MAC for an IP from /proc/net/arp text, or null. Pure. */
    static String parseArpMac(String arpText, String ip) {
        if (arpText == null || ip == null) return null;
        for (String line : arpText.split("\n")) {
            String[] f = line.trim().split("\\s+");
            if (f.length >= 4 && ip.equals(f[0])) {
                String mac = normalizeMac(f[3]);
                if (mac != null) return mac;
            }
        }
        return null;
    }

    /** Current default-gateway IP (Ethernet or Wi-Fi), or null. */
    static String currentGatewayIp(Context ctx) {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) ctx
                            .getApplicationContext().getSystemService(
                                    Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                android.net.Network net = cm.getActiveNetwork();
                android.net.LinkProperties lp = net == null ? null
                        : cm.getLinkProperties(net);
                if (lp != null) {
                    for (android.net.RouteInfo r : lp.getRoutes()) {
                        if (r.isDefaultRoute() && r.getGateway() != null
                                && r.getGateway() instanceof java.net.Inet4Address) {
                            return r.getGateway().getHostAddress();
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        // Wi-Fi DHCP fallback (same source as SmbScanChunk).
        try {
            android.net.wifi.WifiManager wm =
                    (android.net.wifi.WifiManager) ctx
                            .getApplicationContext().getSystemService(
                                    Context.WIFI_SERVICE);
            if (wm != null) {
                android.net.DhcpInfo d = wm.getDhcpInfo();
                if (d != null && d.gateway != 0) {
                    int g = d.gateway;
                    return (g & 0xff) + "." + ((g >> 8) & 0xff) + "."
                            + ((g >> 16) & 0xff) + "." + ((g >> 24) & 0xff);
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String currentGatewayMac(String gatewayIp) {
        if (gatewayIp == null) return null;
        try {
            java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.FileReader("/proc/net/arp"));
            try {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
                return parseArpMac(sb.toString(), gatewayIp);
            } finally { br.close(); }
        } catch (Exception ignored) {
            return null; // MAC unavailable = unknown, never trusted
        }
    }

    /** True only on the recorded home network (see above). */
    static boolean trustedForAutoAuth(Context ctx) {
        if (ctx == null) return false;
        try {
            android.content.SharedPreferences sp = ctx
                    .getApplicationContext().getSharedPreferences(
                            HOME_PREFS, Context.MODE_PRIVATE);
            String curIp = currentGatewayIp(ctx);
            return identityMatches(sp.getString("gw_ip", null),
                    sp.getString("gw_mac", null),
                    curIp, currentGatewayMac(curIp));
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Record the current network identity. Call ONLY from an
     *  explicit user connect (sign-in Connect, manual CONNECT,
     *  saved-server/favourite tap) — never from a scan, probe,
     *  thumbnail or any automatic path, or the gate trusts
     *  whatever network the TV happens to be on. */
    static void recordHomeIdentity(Context ctx) {
        if (ctx == null) return;
        try {
            String ip = currentGatewayIp(ctx);
            if (ip == null) return;
            ctx.getApplicationContext().getSharedPreferences(
                    HOME_PREFS, Context.MODE_PRIVATE).edit()
                    .putString("gw_ip", ip)
                    .putString("gw_mac", currentGatewayMac(ip))
                    .apply();
        } catch (Exception ignored) {}
    }

    /** VAPT: screens and dialogs where a password or API key is typed.
     *  Touches are dropped while another app's window covers ours
     *  (tapjacking), and in release builds the window is kept out of
     *  screenshots, screen recording and the Recents thumbnail
     *  (FLAG_SECURE). Debug builds keep screenshots for testing. */
    static void guardSensitiveWindow(android.view.Window w) {
        if (w == null) return;
        try {
            w.getDecorView().setFilterTouchesWhenObscured(true);
            if (!BuildConfig.DEBUG) {
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            }
        } catch (Exception ignored) { }
    }
}
