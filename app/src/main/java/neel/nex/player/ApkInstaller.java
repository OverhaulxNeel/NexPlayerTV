package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.SocketTimeoutException;

import jcifs.smb.SmbFile;

/**
 * v1.2: install an APK found in an SMB folder — so updating the app
 * on the TV is just "drop the APK in the share, tap it".
 *
 * Flow, all user-initiated, nothing silent:
 *  1. Tap an .apk row -> confirm dialog (name + size). Never installs
 *     without the tap + the confirm.
 *  2. "Install unknown apps" check: if NexPlayer is not allowed yet,
 *     explain in plain words and offer the system Settings screen
 *     (ACTION_MANAGE_UNKNOWN_APP_SOURCES for this package). The user
 *     allows it there, comes back, taps the APK again.
 *  3. Storage permission (only where the download path needs one):
 *     on Android 8 and below, writing the public Downloads folder
 *     needs WRITE_EXTERNAL_STORAGE — it is asked for first, in plain
 *     words, and a denial just falls back to the app-private
 *     Downloads dir (no permission needed there). Android 10+
 *     needs no storage permission for its own Downloads file.
 *     MANAGE_EXTERNAL_STORAGE / all-files access is never requested
 *     for this — the download does not need it.
 *  4. Download: the APK is copied from the share to the TV's
 *     internal storage FIRST (never installed from the SMB stream):
 *     a staging file in the app-private Downloads dir, sanity-checked
 *     (non-empty + PackageManager can read it as an APK), then copied
 *     into the public Downloads folder (MediaStore, Android 10+),
 *     and the system installer opens that copy. If the public copy
 *     fails, the installer opens the staging file instead. A
 *     "Downloading…" dialog shows meanwhile; the UI thread is never
 *     blocked.
 *  5. The copy is handed to Android's own installer via ACTION_VIEW
 *     + application/vnd.android.package-archive (MediaStore content
 *     URI, or a FileProvider URI for the staging file). NexPlayer
 *     never installs anything itself.
 *  6. Any failure shows the REAL reason (sign-in rejected / file
 *     gone / permission denied / download interrupted / not a valid
 *     APK) as a short toast, and stays in the folder — no crash, no
 *     lost position.
 *
 * v1.4 root cause (the v1.3-on-Haier failure): browsing works while
 * the download fails because the two engines keep SEPARATE logins.
 * libVLC keeps a successful login in its own keystore (VlcSmb
 * postLogin store=true), so a folder browses fine while
 * BrowserActivity's smbUser/smbPass are still empty — and JCIFS
 * then downloads as guest, which the router refuses. The confirm
 * dialog showed "Size: Unknown" for the same reason (the JCIFS stat
 * failed too). Fix: resolve the login before ANY JCIFS call — passed
 * credentials first, then the saved login for this host in Prefs —
 * and if there is no login on file at all, BrowserActivity asks the
 * user to sign in BEFORE downloading (pendingApkItem), instead of
 * failing with a generic toast.
 *
 * v1.5: that v1.4 fix did NOT change the symptom on the Haier —
 * "Size: Unknown" and the same download failure, and Neel cannot
 * get logcat from the TV. So v1.5 is a DIAGNOSTIC build: it does
 * not guess again. When the stat or the download fails it shows
 * the real failure ON THE TV SCREEN (exception, host/share/path,
 * which login was used and where it came from, whether a saved
 * login exists, the JCIFS config, and the outcome of trying the
 * likely variants: host as listed, host by IP, guest), and writes
 * the same text to private diagnostics storage. A
 * variant that merely lists never installs anything — only a
 * fully downloaded, validated APK reaches the installer.
 */
public class ApkInstaller  extends ApkPromptChunk {
    @SuppressWarnings("deprecation") // getPackageArchiveInfo(String, int) still works on all API levels
    protected static void downloadAndInstall(final Activity activity, final MediaItem item,
                                           final String user, final String pass,
                                           final SmbClient smb, final boolean preferPublic) {
        // v2.0: a local file needs no login at all — it is copied
        // straight off the disk (see the copy thread below).
        final boolean localFile = isLocalFile(item);
        final Creds creds = localFile ? null : resolveCreds(activity, item.uri, user, pass);
        // v1.5: if a stat variant worked, download with that host +
        // login; otherwise the listed URI + resolved login.
        final String dlUri;
        final String dlUser;
        final String dlPass;
        if (localFile) {
            dlUri = item.uri;
            dlUser = "";
            dlPass = "";
            diag("Download: local file, no server login needed");
        } else if (workingVariantUri != null) {
            dlUri = workingVariantUri;
            dlUser = workingVariantUser;
            dlPass = workingVariantPass;
            diag("Download: using working variant " + workingVariantLabel
                    + " (host " + uriParts(dlUri)[0] + ")");
            // Copied to locals above: the static login is done.
            workingVariantUri = null;
            workingVariantUser = "";
            workingVariantPass = "";
            workingVariantLabel = "";
        } else if (creds != null) {
            dlUri = item.uri;
            dlUser = creds.user;
            dlPass = creds.pass;
            diag("Download: using listed URI, login " + creds.source);
        } else {
            dlUri = null;
            dlUser = "";
            dlPass = "";
        }
        if (!localFile && creds == null && dlUri == null) {
            // No login on file anywhere. BrowserActivity normally asks
            // to sign in before reaching here (pendingApkItem); this
            // is the safety net — a plain-words dialog, never a
            // generic "could not download" toast for a login problem.
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.apk_install_signin_title)
                    .setMessage(R.string.apk_install_signin_msg)
                    .setPositiveButton(android.R.string.ok, null)
                    .setOnDismissListener(d -> releaseInstall())
                    .show();
            return;
        }
        // M19/B-09: stated-size cap before a byte moves.
        if (!apkSizeAllowed(item.size)) {
            new AlertDialog.Builder(activity)
                    .setTitle("Install " + sanitizeForDisplay(item.name, 128) + "?")
                    .setMessage("This file is " + MediaItem.formatSize(item.size)
                            + " — larger than the " + MediaItem.formatSize(MAX_APK_BYTES)
                            + " limit for an APK download, so it will not be downloaded.")
                    .setPositiveButton(android.R.string.ok, null)
                    .setOnDismissListener(d -> releaseInstall())
                    .show();
            return;
        }
        final ProgressDialog progress = new ProgressDialog(activity);
        progress.setMessage(activity.getString(R.string.apk_install_downloading)
                + " " + sanitizeForDisplay(item.name, 128) + "…");
        progress.setIndeterminate(true);
        // Cancelable (M19): cancel flags the copy loop and closes
        // the source stream so a stuck SMB read also stops.
        final java.util.concurrent.atomic.AtomicBoolean cancelled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final InputStream[] streamRef = new InputStream[1];
        progress.setCancelable(true);
        progress.setOnCancelListener(d -> {
            cancelled.set(true);
            InputStream s = streamRef[0];
            if (s != null) { try { s.close(); } catch (Exception ignored) {} }
        });
        progress.show();
        new Thread(new Runnable() {
            @Override public void run() {
                String error = null;
                Uri installUri = null;
                File staging = null;
                String identity = null;
                try {
                    // v2.0: a local file is read straight off the
                    // disk; an SMB file comes through JCIFS as before.
                    final InputStream in;
                    if (localFile) {
                        in = new FileInputStream(new File(dlUri));
                    } else {
                        SmbFile src = smb.openFile(dlUri, dlUser, dlPass);
                        in = src.getInputStream();
                    }
                    streamRef[0] = in;
                    try {
                        File dir = stagingDir(activity);
                        if (dir == null) {
                            throw new java.io.IOException("no writable download folder");
                        }
                        diag("Staging folder: " + dir.getAbsolutePath());
                        if (!dir.mkdirs() && !dir.isDirectory()) {
                            throw new java.io.IOException("cannot create download folder");
                        }
                        // One stale file per name at most — clear old
                        // downloads so a failed run never leaves junk.
                        File[] old = dir.listFiles();
                        if (old != null) {
                            for (File o : old) { try { o.delete(); } catch (Exception ignored) {} }
                        }
                        if (!spaceOk(dir.getUsableSpace(), item.size,
                                preferPublic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)) {
                            throw new java.io.IOException("not enough free space");
                        }
                        String safe = item.name.replaceAll("[^A-Za-z0-9._-]", "_");
                        if (!safe.toLowerCase(java.util.Locale.US).endsWith(".apk")) {
                            safe += ".apk";
                        }
                        staging = new File(dir, safe);
                        FileOutputStream out = new FileOutputStream(staging);
                        try {
                            byte[] buf = new byte[DOWNLOAD_BUFFER_SIZE];
                            int n;
                            long got = 0;
                            while ((n = in.read(buf)) >= 0) {
                                if (cancelled.get())
                                    throw new java.io.IOException("download cancelled");
                                got += n;
                                if (got > MAX_APK_BYTES)
                                    throw new java.io.IOException("apk too large");
                                out.write(buf, 0, n);
                            }
                            if (cancelled.get())
                                throw new java.io.IOException("download cancelled");
                        } finally {
                            out.close();
                        }
                    } finally {
                        in.close();
                    }
                    if (staging.length() <= 0) {
                        throw new java.io.IOException("empty file");
                    }
                    int flags = Build.VERSION.SDK_INT >= 28
                            ? PackageManager.GET_SIGNING_CERTIFICATES
                            : PackageManager.GET_SIGNATURES;
                    PackageInfo info = activity.getPackageManager()
                            .getPackageArchiveInfo(staging.getAbsolutePath(), flags);
                    if (info == null) {
                        throw new java.io.IOException("not a valid APK");
                    }
                    // M19/B-09 parsed identity: filename is not
                    // identity. The confirm after download shows
                    // the real app/package/version/signer BEFORE
                    // the public copy is made or the installer
                    // opens. Staging file is a valid APK; v3.4:
                    // the installer ALWAYS opens the private
                    // staging copy (app cache, no other app can
                    // write it), never the public Downloads copy.
                    identity = identityText(activity, info, staging);
                    installUri = FileProvider.getUriForFile(activity,
                            PROVIDER_AUTHORITY, staging);
                    NexLog.note(TAG, "APK downloaded (private cache)");
                } catch (Exception e) {
                    NexLog.note(TAG, "APK download failed: " + errText(e));
                    // v1.5: the download failed — record it and show
                    // the diagnostics on the TV, not just a toast.
                    diag("Download: FAILED — " + errText(e));
                    diagStep = "download";
                    diagError = errText(e);
                    error = cancelled.get() ? "Download cancelled."
                            : classifyError(activity, e);
                    if (staging != null) { try { staging.delete(); } catch (Exception ignored) {} }
                    installUri = null;
                }
                final String fError = error;
                final Uri fUri = installUri;
                final File fStaging = staging;
                final String fIdentity = identity;
                final boolean fCancelled = cancelled.get();
                activity.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        try { progress.dismiss(); } catch (Exception ignored) {}
                        if (activity.isFinishing()) { releaseInstall(); return; }
                        if (fError != null) {
                            releaseInstall();
                            Toast.makeText(activity, fError, Toast.LENGTH_SHORT).show();
                            if (fCancelled) return; // no diag dialog for a user cancel
                            // v1.5: on-screen diagnostics — the TV
                            // tells Neel what failed, no logcat needed.
                            // (SMB only — a local file has no JCIFS
                            // diagnostics to show.)
                            if (!localFile) {
                                showDiagDialog(activity,
                                        buildDiagText(activity, item, diagStep, diagError), smb);
                            }
                            return;
                        }
                        // Parsed-identity confirm (M19/B-09): the
                        // user sees what this APK actually is
                        // before anything is published/installed.
                        final boolean[] installChosen = {false};
                        AlertDialog identityDialog =
                                new AlertDialog.Builder(activity)
                                .setTitle("Install this APK?")
                                .setOnDismissListener(d -> {
                                    releaseInstall();
                                    if (!installChosen[0]
                                            && fStaging != null) {
                                        try { fStaging.delete(); }
                                        catch (Exception ignored) {}
                                    }
                                })
                                .setMessage("File: "
                                        + sanitizeForDisplay(item.name, 128)
                                        + "\n" + fIdentity
                                        + "\n\nThis opens the Android installer. "
                                        + "NexPlayer will not install anything by itself.")
                                .setNegativeButton(android.R.string.cancel, (d, w) -> {
                                    if (fStaging != null) {
                                        try { fStaging.delete(); } catch (Exception ignored) {}
                                    }
                                })
                                .setPositiveButton(R.string.apk_install_install, (d, w) -> {
                                    installChosen[0] = true;
                                    // Public Downloads copy only now
                                    // (kept for the user; installer
                                    // still opens private staging).
                                    if (preferPublic
                                            && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                                            && fStaging != null) {
                                        new Thread(() -> {
                                            publishToDownloads(activity, fStaging);
                                            activity.runOnUiThread(
                                                    () -> launchInstaller(activity, fUri));
                                        }, "nex-apk-publish").start();
                                    } else {
                                        launchInstaller(activity, fUri);
                                    }
                                })
                                .create();
                        identityDialog.show();
                        // D-pad safe default: Cancel focused, not Install.
                        if (identityDialog.getButton(
                                android.content.DialogInterface.BUTTON_NEGATIVE) != null) {
                            identityDialog.getButton(
                                    android.content.DialogInterface.BUTTON_NEGATIVE)
                                    .requestFocus();
                        }
                    }
                });
            }
        }).start();
    }

    /** Staging dir. v3.4: the app's INTERNAL cache first — truly
     *  private on every Android version. (The external app dir used
     *  since v1.4 is writable by other apps with storage permission
     *  on Android 10 and older, so a staged APK could be swapped
     *  before install.) The external dir is only the fallback. Both
     *  are served to the installer by the FileProvider. */
    protected static File stagingDir(Activity activity) {
        try {
            File cache = activity.getCacheDir();
            if (cache != null) return new File(cache, "apk-install");
        } catch (Exception ignored) {}
        try {
            File ext = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (ext != null) return new File(ext, "apk-install");
        } catch (Exception ignored) {}
        return null;
    }

    /** Copy a validated APK into the public Downloads folder
     *  (MediaStore, Android 10+ — no storage permission needed for
     *  the app's own file). Returns the content URI, or null. */
    protected static Uri publishToDownloads(Activity activity, File apkFile) {
        Uri inserted = null;
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, apkFile.getName());
            values.put(MediaStore.MediaColumns.MIME_TYPE,
                    "application/vnd.android.package-archive");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS);
            // D15: pending until fully written — no partial APK
            // visible/installable in Downloads mid-copy.
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            ContentResolver resolver = activity.getContentResolver();
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            inserted = uri;
            if (uri == null) return null;
            OutputStream out = resolver.openOutputStream(uri);
            if (out == null) {
                try { resolver.delete(uri, null, null); } catch (Exception ignored) {}
                return null;
            }
            // try-with-resources: out closes even when opening
            // the input fails, and both close even if one
            // close() throws.
            try (OutputStream o = out;
                 FileInputStream in = new FileInputStream(apkFile)) {
                byte[] buf = new byte[DOWNLOAD_BUFFER_SIZE];
                int n;
                while ((n = in.read(buf)) >= 0) o.write(buf, 0, n);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
            return uri;
        } catch (Exception e) {
            NexLog.survived(TAG, "publish to Downloads failed", e);
            // D15: delete the partial row, never leave it behind.
            if (inserted != null) {
                try {
                    activity.getContentResolver().delete(inserted, null, null);
                } catch (Exception ignored) {}
            }
            return null;
        }
    }

    /** Parsed identity for the confirm dialog: app label, package,
     *  version, and signer status vs the installed app of the same
     *  package. Never throws — worst case it says less. */
    @SuppressWarnings("deprecation")
    protected static String identityText(Activity activity, PackageInfo info,
                                         File staging) {
        try {
            PackageManager pm = activity.getPackageManager();
            String label = info.packageName;
            if (info.applicationInfo != null) {
                info.applicationInfo.sourceDir = staging.getAbsolutePath();
                info.applicationInfo.publicSourceDir = staging.getAbsolutePath();
                CharSequence l = info.applicationInfo.loadLabel(pm);
                if (l != null && l.length() > 0) label = l.toString();
            }
            long vc = Build.VERSION.SDK_INT >= 28
                    ? info.getLongVersionCode() : info.versionCode;
            boolean samePkg = activity.getPackageName().equals(info.packageName);
            boolean installed = false, sameSigner = false;
            try {
                int flags = Build.VERSION.SDK_INT >= 28
                        ? PackageManager.GET_SIGNING_CERTIFICATES
                        : PackageManager.GET_SIGNATURES;
                PackageInfo cur = pm.getPackageInfo(info.packageName, flags);
                installed = true;
                java.util.Set<String> a = certHashes(info);
                java.util.Set<String> b = certHashes(cur);
                sameSigner = !a.isEmpty() && a.equals(b);
            } catch (PackageManager.NameNotFoundException notInstalled) {
                // New app: signerNote covers it.
            }
            return "App: " + sanitizeForDisplay(label, 64)
                    + "\nPackage: " + info.packageName
                    + "\nVersion: " + (info.versionName == null ? "?"
                            : sanitizeForDisplay(info.versionName, 32))
                    + " (" + vc + ")"
                    + "\nSigner: " + signerNote(samePkg, installed, sameSigner);
        } catch (Exception e) {
            return "Package: " + info.packageName;
        }
    }

    /** v1.4: the REAL reason, not "Could not download this file".
     *  Classified from the exception — never from a guess. */
    protected static String classifyError(Activity activity, Exception e) {
        String msg = e.getMessage() == null ? "" : e.getMessage();
        String low = msg.toLowerCase(java.util.Locale.US);
        String cls = e.getClass().getSimpleName();
        if ("not a valid APK".equals(e.getMessage())) {
            return activity.getString(R.string.apk_install_not_valid);
        }
        if ("download cancelled".equals(e.getMessage())) {
            return "Download cancelled.";
        }
        if ("apk too large".equals(e.getMessage())) {
            return "That file is larger than the "
                    + MediaItem.formatSize(MAX_APK_BYTES)
                    + " APK limit, so the download was stopped.";
        }
        if ("not enough free space".equals(e.getMessage())) {
            return "Not enough free space on this device to download that APK.";
        }
        if ("SmbAuthException".equals(cls)
                || low.contains("logon failure") || low.contains("logon_failure")
                || low.contains("access is denied") || low.contains("access denied")
                || low.contains("nt_status_logon_failure") || low.contains("0xc000006d")
                || low.contains("0xc000006a")) {
            return activity.getString(R.string.apk_install_auth_failed);
        }
        if (e instanceof FileNotFoundException
                || low.contains("object_name_not_found") || low.contains("0xc0000034")
                || low.contains("no such file") || low.contains("not found")) {
            return activity.getString(R.string.apk_install_not_found);
        }
        if (e instanceof SecurityException || low.contains("permission")) {
            return activity.getString(R.string.apk_install_no_permission);
        }
        if (e instanceof InterruptedIOException || e instanceof SocketTimeoutException
                || low.contains("timed out") || low.contains("interrupted")
                || low.contains("connection reset") || low.contains("broken pipe")) {
            return activity.getString(R.string.apk_install_interrupted);
        }
        return activity.getString(R.string.apk_install_download_failed);
    }

    /** Step 5: the system installer takes it from here. */
    protected static void launchInstaller(Activity activity, Uri apkUri) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(apkUri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, R.string.apk_install_no_installer,
                    Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            NexLog.survived(TAG, "launch installer failed", e);
            Toast.makeText(activity, R.string.apk_install_download_failed,
                    Toast.LENGTH_SHORT).show();
        }
    }
}
