package neel.nex.player;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.text.Editable;
import android.os.Bundle;
import android.os.Environment;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.Toast;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Folder browser — internal storage, Local Network (SMB servers/shares) and
 * SMB shares. List + grid views, local thumbnails, next-episode
 * auto-highlight, pin-to-home favourites. v8: the blurred glimpse header
 * is DELETED (it was a 140dp band that showed a black cached frame —
 * "why does it exist?" — it served no purpose the list itself does not).
 */
/** Chunk of BrowserActivity — Browser lifecycle, permission and picker results, USB watch. Behaviour-identical split. */
abstract class BrowserLifecycleChunk extends BrowserStateChunk {
    /** v2.4-phone: system Back in pick mode — walk up one folder
     *  level, or cancel the picker at the root. Normal mode keeps
     *  the default (finish). v2.5-phone: in selection mode Back
     *  leaves selection first. */
    @Override public void onBackPressed() {
        if (selection.selectionMode) { selection.exitSelectionMode(); return; }
        if (pickMode) { onPickBack(); return; }
        super.onBackPressed();
    }

    /** v1.4: result of the storage-permission ask from the APK
     *  install flow (Android 8 and below only — Android 10+ needs no
     *  storage permission for its own Downloads file). Granted: the
     *  download continues into the public Downloads folder. Denied:
     *  the download still goes ahead into the app-private Downloads
     *  dir, which needs no permission at all. */
    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                                    int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        ApkInstaller.onStoragePermissionResult(this, requestCode, grantResults);
        // v2.2-phone: a local delete that waited on the storage
        // permission (Android 8 and below only — Android 10+ uses the
        // all-files settings screen, which has no result callback).
        // Granted: carry on with the delete. Denied: the file stays,
        // and the user can long-press again to be asked once more.
        if (requestCode == FileDeleter.REQ_DELETE_STORAGE && selection.pendingDeleteItem != null
                && !selection.pendingDeleteNeedsSignIn) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            final MediaItem item = selection.pendingDeleteItem;
            selection.pendingDeleteItem = null;
            selection.pendingDeleteNeedsSignIn = false;
            if (granted) {
                selection.deleteFileNow(item, false);
            }
        }
        // v2.5-phone: a batch DELETE that waited on the storage
        // permission (Android 8 and below only). Granted: carry on
        // with the batch. Denied: nothing is deleted.
        if (requestCode == FileDeleter.REQ_DELETE_STORAGE && selection.pendingDeleteItems != null
                && !selection.pendingDeleteBatchNeedsSignIn) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            final java.util.List<MediaItem> batch = selection.pendingDeleteItems;
            selection.pendingDeleteItems = null;
            selection.pendingDeleteBatchNeedsSignIn = false;
            if (granted) {
                selection.deleteItemsNow(batch, false);
            }
        }
        // v2.4-phone: a copy that waited on the storage permission
        // (Android 8 and below only — Android 10+ uses the
        // all-files settings screen, which has no result callback).
        // Granted: carry on with the copy. Denied: nothing is
        // copied, and the user can long-press Copy again.
        if (requestCode == FileCopier.REQ_COPY_STORAGE && selection.pendingCopyItem != null
                && !selection.pendingCopyNeedsSignIn) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            final MediaItem item = selection.pendingCopyItem;
            if (granted) {
                selection.copyFileNow(item, true);
            } else {
                selection.pendingCopyItem = null;
            }
        }
        // v2.5-phone: a batch COPY that waited on the storage
        // permission (Android 8 and below only). Granted: carry on
        // with the batch. Denied: nothing is copied.
        if (requestCode == FileCopier.REQ_COPY_STORAGE && selection.pendingCopyItems != null
                && selection.pendingCopyItem == null && !selection.pendingCopyBatchNeedsSignIn) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (granted) {
                selection.copyItemsNow(true);
            } else {
                selection.pendingCopyItems = null;
            }
        }
    }

    /** v2.4-phone: the destination picker answered. OK + a folder:
     *  run the copy into it. Cancelled (or no pending copy): forget
     *  the copy — nothing was copied, nothing is pending.
     *  v2.5-phone: one file still takes the v2.4 single-file path
     *  (same conflict dialog, same progress); anything else — one
     *  folder, or several items — takes the batch path. */
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_DEST) return;
        if (resultCode != Activity.RESULT_OK || data == null
                || selection.pendingCopyItems == null || selection.pendingCopyItems.isEmpty()) {
            selection.pendingCopyItems = null;
            selection.pendingCopyItem = null;
            return;
        }
        selection.pendingCopyDestUri = data.getStringExtra(EXTRA_DEST_URI);
        selection.pendingCopyDestIsSmb = data.getBooleanExtra(EXTRA_DEST_IS_SMB, false);
        selection.pendingCopyDestUser = data.getStringExtra(EXTRA_DEST_USER);
        selection.pendingCopyDestPass = data.getStringExtra(EXTRA_DEST_PASS);
        selection.pendingCopyDestTitle = data.getStringExtra(EXTRA_DEST_TITLE);
        if (selection.pendingCopyDestUser == null) selection.pendingCopyDestUser = "";
        if (selection.pendingCopyDestPass == null) selection.pendingCopyDestPass = "";
        if (selection.pendingCopyDestTitle == null || selection.pendingCopyDestTitle.isEmpty()) {
            selection.pendingCopyDestTitle = selection.pendingCopyDestUri;
        }
        if (selection.pendingCopyDestUri == null || selection.pendingCopyDestUri.isEmpty()) {
            selection.pendingCopyItems = null;
            selection.pendingCopyItem = null;
            return;
        }
        if (selection.pendingCopyItems.size() == 1 && !selection.pendingCopyItems.get(0).isDirectory) {
            selection.pendingCopyItem = selection.pendingCopyItems.get(0);
            selection.copyFileNow(selection.pendingCopyItem, true);
        } else {
            selection.pendingCopyItem = null;
            selection.copyItemsNow(true);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        // v15: the adapter's SMB credentials go stale after a sign-in
        // in this activity (askCredentialsForServer updates the
        // fields but the adapter kept the onCreate values — thumbnails
        // then loaded as guest and failed). Re-sync on every resume.
        // M12 resume gate: back in the foreground on a network
        // provably different from this host's trusted record —
        // the held login must not be re-sent automatically to a
        // same-address device here. Drop to guest-first; sign-in
        // is offered on failure, and answering it re-arms
        // record-on-proof. First resume is exempt: the user
        // just tapped this server on purpose. Unknown identity
        // never locks out (identityKnownDifferent).
        if (resumedOnce && mode == MODE_SMB
                && smbUser != null && !smbUser.isEmpty()
                && SecUtil.identityKnownDifferent(
                        this, SmbClient.hostOf(currentUri))) {
            SecUtil.disarmIdentityRecord(SmbClient.hostOf(currentUri));
            smbUser = "";
            smbPass = "";
            guestFirstAttempt = true;
            credPromptShown = false;
            shownListingKey = null;
        }
        syncAdapterCreds();
        updatePinButton();
        if (!resumedOnce) {
            resumedOnce = true;
        } else if (credGen != DataWipe.generation()) {
            credGen = DataWipe.generation();
            if (mode == MODE_SMB && new Prefs(this).credsFor(
                    SmbClient.hostOf(currentUri)) == null) {
                smbUser = "";
                smbPass = "";
                syncAdapterCreds();
            }
            // Forgotten while in the back stack: the reload below
            // must ask (loadShares wasForgotten gate), never
            // guest-first re-auth with the forgotten login.
            credPromptShown = false;
            guestFirstAttempt = false;
            shownListingKey = null;
            load();
        } else {
            // Refresh badges (watched/resume) after coming back from the player.
            load();
        }
        // v2.0: watch for the USB volume vanishing under this folder.
        usbReceiver = UsbStorageMonitor.register(this, new UsbStorageMonitor.Listener() {
            @Override public void onVolumesChanged(List<UsbStorageMonitor.UsbVolume> volumes) {
                onUsbVolumesChanged();
            }
        });
    }

    @Override protected void onPause() {
        super.onPause();
        UsbStorageMonitor.unregister(this, usbReceiver);
        usbReceiver = null;
    }

    /** v2.0: if this folder lives on a USB volume that was just
     *  unplugged, go back Home safely — no crash, no stuck screen.
     *  Internal storage (the primary shared storage dir) never
     *  triggers this, and SMB folders are untouched (mode check). */
    // ---- D5: recreation state (bounded, NO passwords) ----
    private static final int D5_MAX_ITEMS = 1000;
    private static final int D5_MAX_CHARS = 8192;

    private static String d5cap(String s) {
        return (s == null || s.length() <= D5_MAX_CHARS) ? s : null;
    }

    private static void d5PutItems(Bundle out, String prefix,
                                   List<MediaItem> items) {
        if (items == null) { out.putInt(prefix + "N", -1); return; }
        int n = Math.min(items.size(), D5_MAX_ITEMS);
        out.putInt(prefix + "N", n);
        for (int i = 0; i < n; i++) {
            MediaItem it = items.get(i);
            if (it == null) continue;
            out.putString(prefix + "Name" + i, d5cap(it.name));
            out.putString(prefix + "Uri" + i, d5cap(it.uri));
            out.putBoolean(prefix + "Dir" + i, it.isDirectory);
            out.putBoolean(prefix + "Smb" + i, it.isSmb);
            out.putLong(prefix + "Size" + i, it.size);
            out.putString(prefix + "Kind" + i, d5cap(it.kindOverride));
        }
    }

    private static List<MediaItem> d5GetItems(Bundle in, String prefix) {
        int n = in.getInt(prefix + "N", -1);
        if (n < 0) return null;
        List<MediaItem> out = new ArrayList<>();
        for (int i = 0; i < Math.min(n, D5_MAX_ITEMS); i++) {
            String uri = in.getString(prefix + "Uri" + i);
            if (uri == null) continue;
            out.add(new MediaItem(in.getString(prefix + "Name" + i), uri,
                    in.getBoolean(prefix + "Dir" + i),
                    in.getBoolean(prefix + "Smb" + i),
                    in.getLong(prefix + "Size" + i),
                    in.getString(prefix + "Kind" + i)));
        }
        return out;
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("d5_mode", mode);
        out.putString("d5_uri", d5cap(currentUri));
        TextView tv = findViewById(R.id.tvTitle);
        out.putString("d5_title", tv == null ? "" : tv.getText().toString());
        out.putBoolean("d5_shares", showingShares);
        out.putString("d5_sharesHost", d5cap(sharesHost));
        out.putBoolean("d5_pickRoot", pickRoot);
        out.putBoolean("d5_pickUsb", pickUsbList);
        out.putString("d5_smbUser", d5cap(smbUser));
        int n = Math.min(pickStack.size(), 64);
        out.putInt("d5_pickN", n);
        for (int i = 0; i < n; i++) {
            PickNav p = pickStack.get(i);
            out.putInt("d5_pk_mode" + i, p.mode);
            out.putString("d5_pk_uri" + i, d5cap(p.uri));
            out.putBoolean("d5_pk_shares" + i, p.showingShares);
            out.putString("d5_pk_host" + i, d5cap(p.sharesHost));
            out.putBoolean("d5_pk_root" + i, p.pickRoot);
            out.putBoolean("d5_pk_usb" + i, p.pickUsbList);
            out.putString("d5_pk_title" + i, d5cap(p.title));
        }
        if (selection != null) {
            out.putBoolean("d5_selMode", selection.selectionMode);
            ArrayList<String> sel = new ArrayList<>();
            for (String u : selection.selectedUris) {
                if (sel.size() >= D5_MAX_ITEMS) break;
                if (u != null && u.length() <= D5_MAX_CHARS) sel.add(u);
            }
            out.putStringArrayList("d5_sel", sel);
            d5PutItems(out, "d5_pcopy", selection.pendingCopyItems);
            d5PutItems(out, "d5_pcopy1", selection.pendingCopyItem == null
                    ? null : java.util.Collections.singletonList(
                            selection.pendingCopyItem));
            d5PutItems(out, "d5_pdel", selection.pendingDeleteItems);
            d5PutItems(out, "d5_pdel1", selection.pendingDeleteItem == null
                    ? null : java.util.Collections.singletonList(
                            selection.pendingDeleteItem));
            out.putBoolean("d5_pdelSignIn", selection.pendingDeleteNeedsSignIn);
            out.putBoolean("d5_pdelBatchSignIn",
                    selection.pendingDeleteBatchNeedsSignIn);
            out.putBoolean("d5_pcopySignIn", selection.pendingCopyNeedsSignIn);
            out.putBoolean("d5_pcopyBatchSignIn",
                    selection.pendingCopyBatchNeedsSignIn);
            out.putString("d5_pcopySide", selection.pendingCopySide);
            out.putString("d5_pcopySrcUser", selection.pendingCopySrcUser);
            out.putString("d5_pcopyDestUri", d5cap(selection.pendingCopyDestUri));
            out.putBoolean("d5_pcopyDestSmb", selection.pendingCopyDestIsSmb);
            out.putString("d5_pcopyDestUser", selection.pendingCopyDestUser);
            out.putString("d5_pcopyDestTitle",
                    d5cap(selection.pendingCopyDestTitle));
        }
        if (searchFilter != null) {
            out.putString("d5_query", d5cap(searchFilter.searchQuery));
            out.putInt("d5_filter", searchFilter.filter);
        }
    }

    protected void restoreBrowserState(Bundle in) {
        if (in == null || !in.containsKey("d5_mode")) return;
        mode = in.getInt("d5_mode", mode);
        String uri = in.getString("d5_uri");
        if (uri != null) currentUri = uri;
        showingShares = in.getBoolean("d5_shares", showingShares);
        String host = in.getString("d5_sharesHost");
        if (host != null) sharesHost = host;
        pickRoot = in.getBoolean("d5_pickRoot", pickRoot);
        pickUsbList = in.getBoolean("d5_pickUsb", pickUsbList);
        String user = in.getString("d5_smbUser");
        if (user != null && !user.isEmpty()) smbUser = user;
        smbPass = ""; // never saved; sign-in flows re-ask if needed
        String title = in.getString("d5_title");
        TextView tv = findViewById(R.id.tvTitle);
        if (tv != null && title != null && !title.isEmpty()) tv.setText(title);
        pickStack.clear();
        int n = Math.min(in.getInt("d5_pickN", 0), 64);
        for (int i = 0; i < n; i++) {
            pickStack.add(new PickNav(in.getInt("d5_pk_mode" + i, mode),
                    in.getString("d5_pk_uri" + i),
                    in.getBoolean("d5_pk_shares" + i),
                    in.getString("d5_pk_host" + i),
                    in.getBoolean("d5_pk_root" + i),
                    in.getBoolean("d5_pk_usb" + i),
                    in.getString("d5_pk_title" + i)));
        }
        if (selection != null) {
            ArrayList<String> sel = in.getStringArrayList("d5_sel");
            selection.selectedUris.clear();
            if (sel != null) selection.selectedUris.addAll(sel);
            selection.selectionMode = in.getBoolean("d5_selMode", false)
                    && !selection.selectedUris.isEmpty();
            selection.pendingCopyItems = d5GetItems(in, "d5_pcopy");
            List<MediaItem> oneCopy = d5GetItems(in, "d5_pcopy1");
            selection.pendingCopyItem = (oneCopy == null || oneCopy.isEmpty())
                    ? null : oneCopy.get(0);
            selection.pendingDeleteItems = d5GetItems(in, "d5_pdel");
            List<MediaItem> one = d5GetItems(in, "d5_pdel1");
            selection.pendingDeleteItem = (one == null || one.isEmpty())
                    ? null : one.get(0);
            selection.pendingDeleteNeedsSignIn =
                    in.getBoolean("d5_pdelSignIn", false);
            selection.pendingDeleteBatchNeedsSignIn =
                    in.getBoolean("d5_pdelBatchSignIn", false);
            selection.pendingCopyNeedsSignIn =
                    in.getBoolean("d5_pcopySignIn", false);
            selection.pendingCopyBatchNeedsSignIn =
                    in.getBoolean("d5_pcopyBatchSignIn", false);
            String side = in.getString("d5_pcopySide");
            selection.pendingCopySide = side == null ? "" : side;
            String srcUser = in.getString("d5_pcopySrcUser");
            selection.pendingCopySrcUser = srcUser == null ? "" : srcUser;
            selection.pendingCopySrcPass = "";
            selection.pendingCopyDestUri = in.getString("d5_pcopyDestUri");
            selection.pendingCopyDestIsSmb =
                    in.getBoolean("d5_pcopyDestSmb", false);
            String destUser = in.getString("d5_pcopyDestUser");
            selection.pendingCopyDestUser = destUser == null ? "" : destUser;
            selection.pendingCopyDestPass = "";
            String destTitle = in.getString("d5_pcopyDestTitle");
            selection.pendingCopyDestTitle = destTitle == null ? "" : destTitle;
        }
        if (searchFilter != null) {
            String q = in.getString("d5_query");
            searchFilter.searchQuery = q == null ? "" : q;
            searchFilter.filter = Math.max(0, Math.min(3,
                    in.getInt("d5_filter", 0)));
            android.widget.EditText et = findViewById(R.id.etSearch);
            if (et != null && q != null && !q.isEmpty()) et.setText(q);
        }
    }

    protected void onUsbVolumesChanged() {
        if (mode != MODE_INTERNAL || currentUri == null || isFinishing()) return;
        File cur = new File(currentUri);
        if (!cur.getAbsolutePath().startsWith("/storage/")) return;
        try {
            File primary = Environment.getExternalStorageDirectory();
            if (cur.getCanonicalPath().startsWith(primary.getCanonicalPath())) return;
        } catch (Exception ignored) {}
        if (!cur.exists()) {
            Toast.makeText(this, "USB storage removed", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    /** v15: push the activity's current SMB credentials into the
     *  adapter, so thumbnails load with the login the user just
     *  signed in with — not the empty values from onCreate. */
    protected void syncAdapterCreds() {
        if (adapter != null) adapter.setSmbCreds(smbUser, smbPass);
    }

}
