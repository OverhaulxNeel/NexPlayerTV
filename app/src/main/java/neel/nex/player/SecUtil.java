package neel.nex.player;

import android.content.ClipData;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.RouteInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.PersistableBundle;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** Shared security helpers (test-build audit fixes): redaction,
 *  display sanitising, network identity for the credential
 *  auto-probe gate, update-APK verification, private diagnostics
 *  storage and sensitive clipboard clips. */
final class SecUtil {
    private SecUtil() {}

    // ------------------------------------------------------------ redaction
    // Greedy to the LAST '@' before the path: a password holding
    // a literal '@' (user:pa@ss@host) must not leave its tail
    // ("ss@host") behind as a fragment.
    private static final Pattern USERINFO =
            Pattern.compile("(?i)([a-z][a-z0-9+.-]*://)[^/\\s\"']+@");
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
            "(?<![\\w@.\\-])[A-Za-z0-9._~%+\\-]+:[^\\s/'\"]+@"
                    + "(?=[A-Za-z0-9.\\-]+(?::\\d+)?(?:[/\\s\"']|$))");
    // Bare username-only userinfo: user@host/share.
    private static final Pattern BARE_USER = Pattern.compile(
            "(?<![\\w@.\\-])[A-Za-z0-9._~%+\\-]+@"
                    + "(?=[A-Za-z0-9.\\-]+(?::\\d+)?/)");
    // Option forms: --smb-pwd=, -smb-user= and the per-media
    // :smb-pwd= / :smb-user= libVLC prints; password=/pwd: pairs.
    // A quoted value is consumed to its closing quote; an
    // unquoted one to end-of-line, because a password may itself
    // contain spaces ("password: my pass phrase") and stopping
    // at the first space would leak the rest. Over-redacting
    // the tail of a diagnostic line is the safe side.
    private static final Pattern PWD_OPT =
            Pattern.compile("(?i)([:\\-]{0,2}smb-(?:pwd|user|domain)=|password\\s*[:=]\\s*|pwd\\s*[:=]\\s*)"
                    + "(?:\"[^\"]*\"|'[^']*'"
                    // Unquoted: to end of line, but stop before a
                    // following option so its quoted value is
                    // matched (and redacted) as its own pair.
                    + "|(?:(?!\\s+(?:--?smb-|:smb-|password\\s*[:=]|pwd\\s*[:=]))"
                    + "[^\\r\\n\"'])*)");
    // JSON pairs: {"password":"..."} / {"smb-user": "..."} —
    // the quoted key defeats the plain password pattern above.
    private static final Pattern JSON_SECRET = Pattern.compile(
            "(?i)(\"(?:password|pwd|smb-pwd|smb-user|token|access[-_]?token"
                    + "|api[-_]?key|secret)\"\\s*:\\s*)"
                    + "(?:\"(?:[^\"\\\\]|\\\\.)*\"|[^,}\\s]+)");
    // D15: token/secret/api-key pairs (token=..., api_key: ...,
    // secret=...). Quoted to its quote, unquoted to end of line.
    private static final Pattern SECRET_OPT =
            Pattern.compile("(?i)((?:access[-_]?)?token\\s*[:=]\\s*"
                    + "|api[-_]?key\\s*[:=]\\s*|secret\\s*[:=]\\s*)"
                    + "(?:\"[^\"]*\"|'[^']*'|[^\\r\\n\"']*)");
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
        out = JSON_SECRET.matcher(out).replaceAll("$1\"[redacted]\"");
        out = PWD_OPT.matcher(out).replaceAll("$1[redacted]");
        out = SECRET_OPT.matcher(out).replaceAll("$1[redacted]");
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


    // ------------------------------------------------- network identity
    /** Current network identity "gatewayIp|gatewayMac", or null when
     *  it cannot be established. Gateway from the default route /
     *  DHCP info; MAC from /proc/net/arp. No location permission,
     *  no SSID. A null identity means "unknown network" — callers
     *  must not auto-send credentials. */
    static String currentNetworkIdentity(Context ctx) {
        return currentNetworkIdentity(ctx, false);
    }

    /** @param probeGateway when the ARP table has no gateway
     *  entry yet, touch the gateway once (TCP only, no login)
     *  so the kernel resolves its MAC, then re-read. Only the
     *  record path pays this; the auto-auth check never blocks
     *  on it. A still-unknown MAC means identity unknown —
     *  never a weaker IP-only identity, and never written over
     *  a good recorded one. */
    private static String currentNetworkIdentity(Context ctx,
                                                 boolean probeGateway) {
        try {
            String gw = defaultGateway(ctx);
            if (gw == null || gw.isEmpty() || "0.0.0.0".equals(gw)) return null;
            String mac = arpMacFor(gw);
            if ((mac == null || mac.isEmpty()
                    || "00:00:00:00:00:00".equals(mac)) && probeGateway) {
                tcpProbe(gw, 250);
                mac = arpMacFor(gw);
            }
            if (mac == null || mac.isEmpty()
                    || "00:00:00:00:00:00".equals(mac)) return null;
            return gw + "|" + mac.toLowerCase(java.util.Locale.US);
        } catch (Exception e) {
            return null;
        }
    }

    private static String defaultGateway(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= 23) {
                Network n = cm.getActiveNetwork();
                LinkProperties lp = n == null ? null : cm.getLinkProperties(n);
                if (lp != null) {
                    for (RouteInfo r : lp.getRoutes()) {
                        if (r.isDefaultRoute() && r.getGateway() != null) {
                            String g = r.getGateway().getHostAddress();
                            if (g != null && g.indexOf(':') < 0) return g;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wm != null && wm.getDhcpInfo() != null) {
                int g = wm.getDhcpInfo().gateway;
                if (g != 0) {
                    return (g & 0xff) + "." + ((g >> 8) & 0xff) + "."
                            + ((g >> 16) & 0xff) + "." + ((g >> 24) & 0xff);
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String arpMacFor(String ip) {
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader("/proc/net/arp"));
            String line;
            boolean first = true;
            while ((line = br.readLine()) != null) {
                if (first) { first = false; continue; }
                String[] p = line.trim().split("\\s+");
                // IP, HW type, Flags, HW address, Mask, Device
                if (p.length >= 4 && ip.equals(p[0])) return p[3];
            }
        } catch (Exception ignored) {
        } finally {
            if (br != null) try { br.close(); } catch (Exception ignored) {}
        }
        return null;
    }

    /** True only when this host was recorded (by a user-initiated
     *  connect) on the SAME network identity as now. Unknown saved
     *  or current identity = not trusted for automatic credential
     *  use; the user tapping the item is always allowed. */
    static boolean trustedForAutoAuth(Context ctx, String host) {
        try {
            String saved = new Prefs(ctx).netIdentityFor(host);
            if (saved == null || saved.isEmpty()) return false;
            String now = currentNetworkIdentity(ctx);
            return now != null && now.equals(saved);
        } catch (Exception e) {
            return false;
        }
    }

    /** True only when BOTH identities are known and differ:
     *  the phone is provably on a different network than the
     *  one this host was trusted on. Unknown either side is
     *  NOT different (a held login in an open folder must not
     *  be dropped just because the MAC is unreadable). */
    static boolean identityKnownDifferent(Context ctx, String host) {
        try {
            String saved = new Prefs(ctx).netIdentityFor(host);
            if (saved == null || saved.isEmpty()) return false;
            String now = currentNetworkIdentity(ctx);
            return now != null && !now.equals(saved);
        } catch (Exception e) {
            return false;
        }
    }

    /** Record the current network identity for a host. Call ONLY
     *  once a user-initiated connect has PROVEN itself (a share/
     *  folder listing succeeded with a login) — never on tap,
     *  never from an automatic probe or a resume re-listing: a
     *  hostile LAN tap or a failed connect must not poison or
     *  overwrite the trusted identity. Unknown identity now
     *  records nothing (the previous good one stands). */
    static void recordNetworkIdentity(Context ctx, String host) {
        recordNetworkIdentity(ctx, host, false);
    }

    /** A5(ii): an existing trusted identity is never silently
     *  overwritten by a saved-login tap that proved itself on
     *  another network (attacker server at the same address
     *  accepting the harvested login). Only an explicit typed
     *  sign-in (allowOverwrite) re-trusts a new network; a
     *  first record (none saved) always lands. */
    static void recordNetworkIdentity(Context ctx, String host,
                                      boolean allowOverwrite) {
        try {
            String now = currentNetworkIdentity(ctx, true);
            if (now == null || host == null || host.isEmpty()) return;
            Prefs prefs = new Prefs(ctx);
            String saved = prefs.netIdentityFor(host);
            if (!allowOverwrite && saved != null && !saved.isEmpty()
                    && !saved.equals(now)) return;
            prefs.setNetIdentityFor(host, now);
        } catch (Exception ignored) {}
    }

    // ---- record-on-proof arming ----
    // A user tap (server row, manual CONNECT, Continue/favourite
    // card, sign-in answer) ARMS a one-shot record for that host;
    // the proven-listing success path consumes it. A failed
    // listing disarms it, so a later automatic resume success
    // cannot record a network the user never chose. Process-
    // local on purpose: an arm must not survive a restart.
    private static final java.util.Map<String, Long> ARMED_IDENTITY =
            java.util.Collections.synchronizedMap(
                    new java.util.HashMap<String, Long>());
    /** Hosts whose arm came from an explicit typed sign-in —
     *  the only arm allowed to replace a trusted identity. */
    private static final java.util.Set<String> ARMED_EXPLICIT =
            java.util.Collections.synchronizedSet(
                    new java.util.HashSet<String>());
    /** An arm older than this is stale (the user may have moved
     *  networks since the tap) and records nothing. */
    static final long ARM_TTL_MS = 10 * 60_000L;

    static void armIdentityRecord(String host) {
        String h = DataWipe.normalizeHost(host);
        if (!h.isEmpty()) {
            ARMED_IDENTITY.put(h, System.currentTimeMillis());
            ARMED_EXPLICIT.remove(h);
        }
    }

    /** Arm from an explicit typed sign-in (user just entered
     *  the password for this host): may replace the trusted
     *  identity on proof — the legitimate network-move path. */
    static void armIdentityRecordExplicit(String host) {
        String h = DataWipe.normalizeHost(host);
        if (!h.isEmpty()) {
            ARMED_IDENTITY.put(h, System.currentTimeMillis());
            ARMED_EXPLICIT.add(h);
        }
    }

    /** Listing for this host just proved itself: record iff a
     *  user-initiated connect armed it recently. Always disarms. */
    static void recordIdentityIfArmed(Context ctx, String host) {
        String h = DataWipe.normalizeHost(host);
        if (h.isEmpty()) return;
        Long at = ARMED_IDENTITY.remove(h);
        boolean explicit = ARMED_EXPLICIT.remove(h);
        if (at != null && SmbHostResolver.isFresh(
                at, System.currentTimeMillis(), ARM_TTL_MS)) {
            recordNetworkIdentity(ctx, host, explicit);
        }
    }

    /** Listing failed (or was abandoned): the arm dies with it. */
    static void disarmIdentityRecord(String host) {
        String h = DataWipe.normalizeHost(host);
        if (!h.isEmpty()) {
            ARMED_IDENTITY.remove(h);
            ARMED_EXPLICIT.remove(h);
        }
    }

    /** TCP-only reachability probe (no credentials, no SMB
     *  negotiation): true when something accepts on host:445. */
    static boolean tcpProbe(String host, int timeoutMs) {
        Socket s = null;
        try {
            InetAddress addr = InetAddress.getByName(host);
            s = new Socket();
            s.connect(new InetSocketAddress(addr, 445), timeoutMs);
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (s != null) try { s.close(); } catch (Exception ignored) {}
        }
    }


    // Pure identity helpers (TV 7.0.3, kept): the per-host
    // record above stores "gatewayIp|gatewayMac"; these parse
    // and compare the halves.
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
