package neel.nex.player;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;


import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** About screen — 4.1 redesign (docs/DESIGN_SPEC.md §4.19). The version
 *  is still set DYNAMICALLY at runtime (v11 fix 6) from
 *  BuildConfig.VERSION_NAME / VERSION_CODE, so About can never go stale.
 *  Rows: Check for updates (real check against the GitHub
 *  releases API), Open-source licenses, debug log (info), and
 *  Save debug log — a REDACTED copy of cache/vlc.log written to
 *  Downloads as NexPlayer-YYYYMMDD-HHmmss.log on explicit tap
 *  only. No share chooser on TV. */
public class AboutActivity extends ThemedActivity {

    private String versionName;
    private TextView updateValue;
    private boolean updateChecking = false;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);
        SecUtil.deleteSharedLog(this); // legacy shared copy, if any
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        String version = BuildConfig.VERSION_NAME;
        if (version == null || version.isEmpty()) {
            try {
                PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
                version = info.versionName;
            } catch (Exception ignored) {}
        }
        if (version == null || version.isEmpty()) {
            version = getString(R.string.about_version_unknown);
        }
        versionName = version;
        ((TextView) findViewById(R.id.tvVersion)).setText(
                getString(R.string.about_version, version, BuildConfig.VERSION_CODE));

        View updatesRow = row(R.id.rowUpdates, R.string.about_updates, "",
                v -> onUpdatesTap());
        updateValue = updatesRow.findViewById(R.id.rowValue);
        if (UpdateChecker.updateWaiting(this)) {
            updateValue.setText(getString(R.string.about_update_available,
                    new Prefs(this).updateTag()));
        }
        row(R.id.rowLicenses, R.string.about_licenses, "",
                v -> info(R.string.about_licenses, R.string.about_licenses_text));
        row(R.id.rowLog, R.string.about_log, logFile().exists() ? "vlc.log" : "",
                v -> info(R.string.about_log, logFile().exists()
                        ? R.string.about_log_warn : R.string.about_log_none));
        row(R.id.rowSaveLog, R.string.about_log_save, "Downloads",
                v -> saveLog());
    }

    private View row(int id, int label, String value, View.OnClickListener tap) {
        View row = findViewById(id);
        ((TextView) row.findViewById(R.id.rowLabel)).setText(label);
        ((TextView) row.findViewById(R.id.rowValue)).setText(value);
        row.setMinimumHeight(Math.round(64 * getResources().getDisplayMetrics().density));
        row.setFocusable(true);
        row.setBackgroundResource(R.drawable.tv_action_row_bg);
        row.setOnClickListener(tap);
        return row;
    }

    // ------------------------------------------------------------ updates

    private void onUpdatesTap() {
        if (UpdateChecker.updateWaiting(this)) {
            // An update is waiting — changelog, download progress
            // and Install now live in the dialog.
            UpdateDialog.show(this);
            return;
        }
        checkForUpdates();
    }

    /** Manual check: same GitHub latest-release logic as the daily
     *  check, with honest checking / up-to-date / failed states. */
    private void checkForUpdates() {
        if (updateChecking) return;
        updateChecking = true;
        if (updateValue != null) updateValue.setText(R.string.about_update_checking);
        new Thread(new Runnable() {
            @Override public void run() {
                final UpdateChecker.Result r = UpdateChecker.fetch(versionName);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        updateChecking = false;
                        if (isFinishing() || isDestroyed()) return;
                        Prefs prefs = new Prefs(AboutActivity.this);
                        if (!r.ok) {
                            if (updateValue != null) {
                                updateValue.setText(R.string.about_update_failed);
                            }
                            info(R.string.about_updates,
                                    R.string.about_update_failed_msg);
                            return;
                        }
                        prefs.setUpdateCheckDay(new java.text.SimpleDateFormat(
                                "yyyy-MM-dd", java.util.Locale.US)
                                .format(new java.util.Date()));
                        if (UpdateChecker.compareVersions(r.tag, versionName) > 0) {
                            prefs.saveUpdateAvailable(r.tag, r.releaseUrl,
                                    r.changelog, r.apkName, r.apkUrl, r.apkSize);
                            if (updateValue != null) {
                                updateValue.setText(getString(
                                        R.string.about_update_available, r.tag));
                            }
                            UpdateDialog.show(AboutActivity.this);
                        } else {
                            prefs.clearUpdateAvailable();
                            if (updateValue != null) {
                                updateValue.setText(getString(
                                        R.string.about_update_up_to_date, versionName));
                            }
                        }
                    }
                });
            }
        }).start();
    }

    private void info(int title, int text) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(text)
                .setPositiveButton(android.R.string.ok, null).show();
    }

    private File logFile() { return new File(getCacheDir(), "vlc.log"); }

    /** Redacted log text (M8): usernames/passwords scrubbed by
     *  SecUtil.redact; the raw cache/vlc.log never leaves the app. */
    private String redactedLogText() throws java.io.IOException {
        byte[] raw = new byte[(int) Math.min(logFile().length(),
                16L * 1024 * 1024)];
        try (InputStream in = new FileInputStream(logFile())) {
            int off = 0, n;
            while (off < raw.length
                    && (n = in.read(raw, off, raw.length - off)) > 0) {
                off += n;
            }
        }
        return SecUtil.redact(new String(raw,
                java.nio.charset.StandardCharsets.UTF_8));
    }

    /** Saved-log filename: NexPlayer-YYYYMMDD-HHmmss.log */
    static String savedLogName(java.util.Date when) {
        return "NexPlayer-" + new java.text.SimpleDateFormat(
                "yyyyMMdd-HHmmss", java.util.Locale.US).format(when)
                + ".log";
    }

    private static final int REQ_WRITE_DOWNLOADS = 4711;

    /** Save a REDACTED copy to public Downloads as
     *  NexPlayer-YYYYMMDD-HHmmss.log. */
    private void saveLog() {
        DebugLog.seed(this);
        if (!logFile().exists() || logFile().length() == 0) {
            info(R.string.about_log_save, R.string.about_log_none);
            return;
        }
        // Legacy Downloads (API <= 28) needs the storage permission
        // (already declared maxSdkVersion=28); MediaStore on
        // Android 10+ needs none for the app's own file.
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission
                        .WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                    Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQ_WRITE_DOWNLOADS);
            return;
        }
        doSaveLog();
    }

    @Override public void onRequestPermissionsResult(int requestCode,
            String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions,
                grantResults);
        if (requestCode == REQ_WRITE_DOWNLOADS
                && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            doSaveLog();
        } else if (requestCode == REQ_WRITE_DOWNLOADS) {
            Toast.makeText(this, R.string.about_log_save_failed,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void doSaveLog() {
        new Thread(() -> {
            String name = savedLogName(new java.util.Date());
            boolean ok = false;
            try {
                String text = "NexPlayer debug log\nSaved: "
                        + new java.text.SimpleDateFormat(
                                "yyyy-MM-dd HH:mm:ss",
                                java.util.Locale.US)
                                .format(new java.util.Date())
                        + "\n\n" + redactedLogText();
                byte[] bytes = text.getBytes(
                        java.nio.charset.StandardCharsets.UTF_8);
                ok = Build.VERSION.SDK_INT >= 29
                        ? saveViaMediaStore(name, bytes)
                        : saveLegacy(name, bytes);
            } catch (Exception e) {
                NexLog.survived("save debug log", e);
            }
            final boolean saved = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, saved
                        ? getString(R.string.about_log_saved, name)
                        : getString(R.string.about_log_save_failed),
                        Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    /** Android 10+: MediaStore Downloads collection, no permission. */
    private boolean saveViaMediaStore(String name, byte[] bytes) {
        ContentResolver resolver = getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = resolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) return false;
        try (OutputStream out = resolver.openOutputStream(uri)) {
            if (out == null) throw new java.io.IOException("no stream");
            out.write(bytes);
        } catch (Exception e) {
            try { resolver.delete(uri, null, null); }
            catch (Exception ignored) {}
            NexLog.survived("save debug log mediastore", e);
            return false;
        }
        values.clear();
        values.put(MediaStore.MediaColumns.IS_PENDING, 0);
        resolver.update(uri, values, null, null);
        return true;
    }

    /** API <= 28: public Downloads folder, permission checked. */
    @SuppressWarnings("deprecation")
    private boolean saveLegacy(String name, byte[] bytes) {
        try {
            File dir = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS);
            if (!dir.isDirectory() && !dir.mkdirs()) return false;
            try (OutputStream out =
                    new FileOutputStream(new File(dir, name))) {
                out.write(bytes);
            }
            return true;
        } catch (Exception e) {
            NexLog.survived("save debug log legacy", e);
            return false;
        }
    }
}

