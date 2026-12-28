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
