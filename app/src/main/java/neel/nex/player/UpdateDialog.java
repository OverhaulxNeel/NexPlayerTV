package neel.nex.player;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import java.io.File;

/** Update dialog: version, APK size, download progress bar, and
 *  Install now once the APK is in Downloads. The changelog lives
 *  behind its own button on a separate scrollable page, so the
 *  Download/Install, Release Page and Changelog buttons are
 *  reachable by D-pad immediately, with no log scrolling in the
 *  way. Back dismisses (no Cancel button, no cross); dismissing
 *  never cancels the download, and reopening shows current
 *  progress or Install now. Install asks for the unknown-apps
 *  permission first when it is missing. */
final class UpdateDialog {
    private final Activity activity;
    private final Prefs prefs;
    private AlertDialog dialog;
    private ProgressBar progress;
    private TextView status;
    private Button positive;
    private Button changelog;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean polling;

    private UpdateDialog(Activity activity) {
        this.activity = activity;
        this.prefs = new Prefs(activity);
    }

    static void show(Activity activity) {
        new UpdateDialog(activity).build();
    }

    private void build() {
        String tag = prefs.updateTag();
        String versionName = UpdateChecker.currentVersion(activity);
        float d = activity.getResources().getDisplayMetrics().density;
        int pad = Math.round(24 * d);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);

        StringBuilder sb = new StringBuilder();
        sb.append(activity.getString(R.string.about_update_available_msg,
                tag, versionName));
        String apkName = prefs.updateApkName();
        long apkSize = prefs.updateApkSize();
        if (!apkName.isEmpty() && apkSize > 0) {
            sb.append("\n").append(activity.getString(R.string.about_update_size,
                    ApkInstaller.sanitizeForDisplay(apkName, 128),
                    UpdateChecker.formatSize(apkSize)));
        } else if (!apkName.isEmpty()) {
            sb.append("\n").append(
                    ApkInstaller.sanitizeForDisplay(apkName, 128));
        }
        if (prefs.updateApkUrl().isEmpty()) {
            sb.append("\n\n").append(activity.getString(R.string.about_update_no_apk));
        }
        // Summary only — the changelog is on its own page (the
        // Changelog button), so nothing here scrolls and the
        // buttons below are the first D-pad stops.
        TextView text = new TextView(activity);
        text.setText(sb.toString());
        text.setTextSize(14f);
        text.setLineSpacing(0f, 1.25f);
        text.setTextColor(Themes.color(activity, R.attr.nexText));
        text.setPadding(pad, Math.round(8 * d), pad, Math.round(8 * d));
        root.addView(text);

        progress = new ProgressBar(activity, null,
                android.R.attr.progressBarStyleHorizontal);
        progress.setProgressDrawable(activity.getDrawable(R.drawable.progress_track));
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(6 * d));
        pp.leftMargin = pad;
        pp.rightMargin = pad;
        pp.topMargin = Math.round(10 * d);
        progress.setLayoutParams(pp);
        root.addView(progress);

        status = new TextView(activity);
        status.setTextSize(13f);
        status.setTextColor(Themes.color(activity, R.attr.nexText2));
        status.setPadding(pad, Math.round(6 * d), pad, Math.round(4 * d));
        status.setVisibility(View.GONE);
        root.addView(status);

        // No Cancel button and no cross: Back dismisses, and the
        // download keeps running. The negative slot carries the
        // Changelog button instead; its click is overridden below
        // so opening the changelog page does not dismiss this one.
        AlertDialog.Builder b = new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.about_update_available, tag))
                .setView(root)
                .setNegativeButton(R.string.about_update_changelog, null)
                .setNeutralButton(R.string.about_update_open_release,
                        (dlg, w) -> openReleasePage());
        if (!prefs.updateApkUrl().isEmpty() && !apkName.isEmpty()) {
            b.setPositiveButton(R.string.about_update_download, null);
        }
        dialog = b.create();
        dialog.setOnDismissListener(dlg -> stopPolling());
        dialog.show();
        positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) {
            positive.setOnClickListener(v -> onPositive());
        }
        changelog = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        if (changelog != null) {
            changelog.setOnClickListener(v -> showChangelog());
        }
        refreshState();
        // Land on the primary action; while a download is running
        // it is disabled, so land on Changelog instead of nowhere.
        if (positive != null && positive.isEnabled()) {
            positive.requestFocus();
        } else if (changelog != null) {
            changelog.requestFocus();
        }
    }

    /** Separate scrollable changelog page. Back dismisses only
     *  this page and returns to the update dialog underneath,
     *  with focus back on the Changelog button. The ScrollView
     *  itself takes focus so D-pad up/down scrolls the log. */
    private void showChangelog() {
        float d = activity.getResources().getDisplayMetrics().density;
        int pad = Math.round(24 * d);
        String log = UpdateChecker.cleanChangelog(prefs.updateChangelog());
        TextView text = new TextView(activity);
        text.setText(log.isEmpty()
                ? activity.getString(R.string.about_update_no_changelog) : log);
        text.setTextSize(14f);
        text.setLineSpacing(0f, 1.25f);
        text.setTextColor(Themes.color(activity, R.attr.nexText));
        text.setPadding(pad, Math.round(8 * d), pad, Math.round(16 * d));
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(text);
        scroll.setVerticalFadingEdgeEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setFocusable(true);
        int maxH = (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.65f);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, maxH));
        AlertDialog page = new AlertDialog.Builder(activity)
                .setTitle(activity.getString(
                        R.string.about_update_changelog_title, prefs.updateTag()))
                .setView(scroll)
                .create();
        page.setOnDismissListener(dlg -> {
            if (dialog != null && dialog.isShowing() && changelog != null) {
                changelog.requestFocus();
            }
        });
        page.show();
        scroll.requestFocus();
    }

    private void openReleasePage() {
        String url = prefs.updateReleaseUrl();
        if (!UpdateChecker.trustedReleaseUrl(url)) {
            url = UpdateChecker.RELEASES_PAGE;
        }
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(activity, R.string.about_update_failed_msg,
                    Toast.LENGTH_SHORT).show();
        }
    }

    private File downloadedFile() {
        String name = prefs.updateApkName();
        if (name.isEmpty()) return null;
        File f = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS),
                UpdateChecker.safeFileName(name));
        long size = prefs.updateApkSize();
        // DownloadManager creates a regular file; a symlink or an
        // over-cap file in its place is never installable.
        if (FileOps.isSymlink(f)) return null;
        if (f.length() > ApkInstaller.MAX_APK_BYTES) return null;
        return f.isFile() && (size <= 0 || f.length() == size) ? f : null;
    }

    /** M1: filename+size are never enough. The file is installable
     *  only when its package equals this app's package AND its
     *  signing certificate matches the installed app's. */
    private File verifiedFile() {
        File f = downloadedFile();
        if (f == null) return null;
        return refusalReason() == null ? f : null;
    }

    private String refusalReason() {
        File f = downloadedFile();
        if (f == null) return null;
        String refusal = SecUtil.verifyUpdateApk(activity, f);
        if (refusal != null) return refusal;
        // B-04: strictly newer versionCode only (SecUtil checks
        // package+signer; monotonicity is checked here so the
        // credential file stays untouched).
        try {
            android.content.pm.PackageInfo archive = activity
                    .getPackageManager().getPackageArchiveInfo(
                            f.getAbsolutePath(), 0);
            if (archive == null) return "That APK could not be verified.";
            long archiveCode = Build.VERSION.SDK_INT >= 28
                    ? archive.getLongVersionCode() : archive.versionCode;
            return UpdateChecker.versionRefusal(
                    archiveCode, BuildConfig.VERSION_CODE);
        } catch (Exception e) {
            return "That APK could not be verified.";
        }
    }

    /** Reflect download state: ready to install, downloading with
     *  progress, failed (retry), or ready to download. */
    private void refreshState() {
        if (positive == null) return;
        if (verifiedFile() != null) {
            showInstallReady();
            return;
        }
        String refusal = refusalReason();
        if (refusal != null) {
            showRefused(refusal);
            return;
        }
        long id = prefs.updateDownloadId();
        if (id >= 0 && pollDownload(id)) return;
        progress.setVisibility(View.GONE);
        status.setVisibility(View.GONE);
        positive.setText(R.string.about_update_download);
        positive.setEnabled(true);
    }

    private void showInstallReady() {
        stopPolling();
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(100);
        status.setVisibility(View.VISIBLE);
        status.setText(R.string.about_update_download_complete);
        positive.setText(R.string.about_update_install);
        positive.setEnabled(true);
    }

    /** A downloaded file that fails verification: honest refusal,
     *  Install is never offered; the button deletes the bad file
     *  and downloads again. */
    private void showRefused(String reason) {
        stopPolling();
        progress.setVisibility(View.GONE);
        status.setVisibility(View.VISIBLE);
        status.setText(reason);
        positive.setText(R.string.update_apk_delete_redownload);
        positive.setEnabled(true);
    }

    private void onPositive() {
        if (verifiedFile() != null) {
            install();
        } else if (downloadedFile() != null) {
            // Refused file: delete it, then download fresh.
            try { downloadedFile().delete(); } catch (Exception ignored) {}
            prefs.setUpdateDownloadId(-1);
            startDownload();
        } else {
            startDownload();
        }
    }

    private void startDownload() {
        String url = prefs.updateApkUrl();
        String name = prefs.updateApkName();
        if (url.isEmpty() || name.isEmpty()) return;
        // B-10 re-pin stored state: prefs could be old/tampered.
        if (!UpdateChecker.trustedApkUrl(url)
                || !ApkInstaller.apkSizeAllowed(prefs.updateApkSize())) {
            status.setVisibility(View.VISIBLE);
            status.setText(R.string.about_update_download_failed);
            return;
        }
        File downloads = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS);
        if (downloads != null && !ApkInstaller.spaceOk(
                downloads.getUsableSpace(), prefs.updateApkSize(), false)) {
            status.setVisibility(View.VISIBLE);
            status.setText("Not enough free space on this device "
                    + "to download the update.");
            return;
        }
        String fileName = UpdateChecker.safeFileName(name);
        try {
            DownloadManager dm = (DownloadManager)
                    activity.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) throw new IllegalStateException("no DownloadManager");
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setTitle(fileName);
            req.setDescription(activity.getString(R.string.about_updates));
            req.setMimeType("application/vnd.android.package-archive");
            req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, fileName);
            req.setAllowedOverMetered(true);
            req.setAllowedOverRoaming(true);
            long id = dm.enqueue(req);
            prefs.setUpdateDownloadId(id);
            progress.setVisibility(View.VISIBLE);
            progress.setProgress(0);
            status.setVisibility(View.VISIBLE);
            status.setText(activity.getString(
                    R.string.about_update_downloading, fileName));
            positive.setEnabled(false);
            startPolling();
        } catch (Exception e) {
            NexLog.survived("start update download", e);
            status.setVisibility(View.VISIBLE);
            status.setText(R.string.about_update_download_failed);
            positive.setText(R.string.about_update_download);
            positive.setEnabled(true);
        }
    }

    private void startPolling() {
        if (polling) return;
        polling = true;
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (!polling || dialog == null || !dialog.isShowing()) return;
                long id = prefs.updateDownloadId();
                if (id < 0 || !pollDownload(id)) {
                    polling = false;
                    return;
                }
                handler.postDelayed(this, 500);
            }
        }, 500);
    }

    private void stopPolling() {
        polling = false;
        handler.removeCallbacksAndMessages(null);
    }

    /** True while the download is still running (progress shown). */
    private boolean pollDownload(long id) {
        DownloadManager dm = (DownloadManager)
                activity.getSystemService(Context.DOWNLOAD_SERVICE);
        if (dm == null) return false;
        Cursor c = null;
        try {
            c = dm.query(new DownloadManager.Query().setFilterById(id));
            if (c == null || !c.moveToFirst()) return false;
            int st = c.getInt(c.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_STATUS));
            long done = c.getLong(c.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
            long total = c.getLong(c.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
            // M19 cap while downloading: stated size was checked,
            // but the server can send more than it stated.
            if (done > ApkInstaller.MAX_APK_BYTES
                    || total > ApkInstaller.MAX_APK_BYTES) {
                stopPolling();
                try { dm.remove(id); } catch (Exception ignored) {}
                prefs.setUpdateDownloadId(-1);
                progress.setVisibility(View.GONE);
                status.setVisibility(View.VISIBLE);
                status.setText("That update is larger than the "
                        + UpdateChecker.formatSize(ApkInstaller.MAX_APK_BYTES)
                        + " limit, so the download was stopped.");
                positive.setText(R.string.about_update_download);
                positive.setEnabled(true);
                return false;
            }
            if (st == DownloadManager.STATUS_SUCCESSFUL) {
                refreshState(); // verifies before Install is offered
                return false;
            }
            if (st == DownloadManager.STATUS_FAILED) {
                stopPolling();
                progress.setVisibility(View.GONE);
                status.setVisibility(View.VISIBLE);
                status.setText(R.string.about_update_download_failed);
                positive.setText(R.string.about_update_download);
                positive.setEnabled(true);
                return false;
            }
            progress.setVisibility(View.VISIBLE);
            status.setVisibility(View.VISIBLE);
            if (total > 0) {
                int pct = (int) Math.min(100, done * 100 / total);
                progress.setIndeterminate(false);
                progress.setProgress(pct);
                status.setText(activity.getString(
                        R.string.about_update_downloading_progress,
                        pct, UpdateChecker.formatSize(done),
                        UpdateChecker.formatSize(total)));
            } else {
                progress.setIndeterminate(true);
                status.setText(activity.getString(
                        R.string.about_update_downloading,
                        UpdateChecker.safeFileName(prefs.updateApkName())));
            }
            positive.setText(R.string.about_update_download);
            positive.setEnabled(false);
            startPolling();
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.close();
        }
    }

    private void install() {
        // Permission first: without it the installer cannot run.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(activity, R.string.about_update_install_permission,
                    Toast.LENGTH_LONG).show();
            askInstallPermission();
            return;
        }
        // Re-verify at install time (the file could have been
        // swapped since the dialog refreshed).
        if (verifiedFile() == null) {
            String reason = refusalReason();
            Toast.makeText(activity, reason == null
                    ? activity.getString(R.string.about_update_install_failed)
                    : reason, Toast.LENGTH_LONG).show();
            refreshState();
            return;
        }
        try {
            Uri uri = installUri();
            if (uri == null) throw new IllegalStateException("no downloaded APK");
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri,
                    "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            // ClipData carries the read grant into the installer
            // process on TV builds that ignore the flag alone.
            install.setClipData(ClipData.newRawUri("", uri));
            if (install.resolveActivity(activity.getPackageManager()) == null) {
                throw new IllegalStateException("no package installer");
            }
            activity.startActivity(install);
        } catch (Exception e) {
            NexLog.survived("install update", e);
            Toast.makeText(activity, R.string.about_update_install_failed,
                    Toast.LENGTH_LONG).show();
        }
    }

    /** URI for the downloaded update APK. FileProvider first —
     *  file_paths.xml carries a public Download/ root for exactly
     *  this file (4.6.0; without it getUriForFile threw and
     *  Install now always failed on TV). Any failure there falls
     *  back to DownloadManager's own URI instead of giving up. */
    private Uri installUri() {
        // M1 gate: no URI at all for an unverified file — the
        // DownloadManager fallback must not bypass verification.
        File f = verifiedFile();
        if (f == null) return null;
        try {
            return FileProvider.getUriForFile(activity,
                    ApkInstaller.PROVIDER_AUTHORITY, f);
        } catch (Exception e) {
            NexLog.survived("update FileProvider URI", e);
        }
        DownloadManager dm = (DownloadManager)
                activity.getSystemService(Context.DOWNLOAD_SERVICE);
        long id = prefs.updateDownloadId();
        if (dm != null && id >= 0) {
            try {
                return dm.getUriForDownloadedFile(id);
            } catch (Exception e) {
                NexLog.survived("update DownloadManager URI", e);
            }
        }
        return null;
    }

    /** Unknown-apps permission screen, with fallbacks: some TV
     *  Settings builds do not resolve the per-package action, so
     *  try it, then the app-details page, then security settings.
     *  Only the first intent that resolves is started. */
    private void askInstallPermission() {
        Uri pkg = Uri.parse("package:" + activity.getPackageName());
        Intent[] candidates = {
                new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkg),
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg),
                new Intent(Settings.ACTION_SECURITY_SETTINGS),
        };
        for (Intent ask : candidates) {
            try {
                if (ask.resolveActivity(activity.getPackageManager()) != null) {
                    activity.startActivity(ask);
                    return;
                }
            } catch (Exception e) {
                NexLog.survived("ask install permission", e);
            }
        }
        NexLog.note("ask install permission: no settings screen resolved");
    }
}
