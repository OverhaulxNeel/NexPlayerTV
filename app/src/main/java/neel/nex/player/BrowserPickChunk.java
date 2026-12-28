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
/** Chunk of BrowserActivity — Destination-picker navigation. Behaviour-identical split. */
abstract class BrowserPickChunk extends BrowserActionsChunk {
    /** v2.4-phone: tap in pick mode. Root markers navigate to a
     *  storage; a server shows its shares; a share opens as an SMB
     *  folder; a folder is entered; a file only gets a hint (pick
     *  a folder, not a file). */
    protected void onPickItemClick(MediaItem item) {
        if (item == null || item.uri == null) return;
        if ("nexplayer://root-internal".equals(item.uri)) {
            pushPickNav();
            pickRoot = false;
            pickUsbList = false;
            mode = MODE_INTERNAL;
            currentUri = Environment.getExternalStorageDirectory().getAbsolutePath();
            showingShares = false;
            sharesHost = "";
            load();
            return;
        }
        if ("nexplayer://root-local".equals(item.uri)) {
            pushPickNav();
            pickRoot = false;
            pickUsbList = false;
            mode = MODE_LOCAL;
            showingShares = false;
            sharesHost = "";
            load();
            return;
        }
        if ("nexplayer://root-usb".equals(item.uri)) {
            pushPickNav();
            pickRoot = false;
            pickUsbList = true;
            load();
            return;
        }
        if (pickUsbList && !item.isSmb) {
            // A USB volume from the volume list — enter it as a
            // local folder rooted at the mount path.
            pushPickNav();
            pickUsbList = false;
            mode = MODE_INTERNAL;
            currentUri = item.uri;
            showingShares = false;
            load();
            return;
        }
        if (mode == MODE_LOCAL && !showingShares) {
            // A server row — show its shares in place (same
            // guest-first flow as the normal browser).
            sharesHost = SmbClient.hostOf(item.uri);
            String[] saved = new Prefs(this).credsFor(sharesHost);
            // M12: known-different network = no silent saved
            // login on tap; guest-first, then sign-in prompt.
            if (saved != null && SecUtil.identityKnownDifferent(
                    this, sharesHost)) saved = null;
            boolean haveSaved = saved != null;
            if (haveSaved) {
                SecUtil.armIdentityRecord(sharesHost);
                smbUser = saved[0]; smbPass = saved[1]; guestFirstAttempt = false;
            }
            if (!haveSaved) {
                credPromptShown = false;
                guestFirstAttempt = true;
                smbUser = "";
                smbPass = "";
            }
            pushPickNav();
            showingShares = true;
            ((TextView) findViewById(R.id.tvTitle)).setText("Shares on " + sharesHost);
            loadShares(sharesHost);
            return;
        }
        if (mode == MODE_LOCAL && showingShares) {
            // A share — open it as an SMB folder, in place.
            pushPickNav();
            mode = MODE_SMB;
            currentUri = item.uri;
            showingShares = false;
            load();
            return;
        }
        if (item.isDirectory) {
            pushPickNav();
            currentUri = item.uri;
            load();
            return;
        }
        Toast.makeText(this, R.string.copy_choose_folder,
                Toast.LENGTH_SHORT).show();
    }

    /** v2.4-phone: remember the current pick level before moving
     *  deeper, so Back can restore it exactly. */
    protected void pushPickNav() {
        String title = "";
        try {
            title = ((TextView) findViewById(R.id.tvTitle)).getText().toString();
        } catch (Exception ignored) {}
        pickStack.add(new PickNav(mode, currentUri, showingShares,
                sharesHost, pickRoot, pickUsbList, title));
    }

    /** v2.4-phone: Back (header button or system Back) in pick
     *  mode — restore the previous level, or cancel the picker at
     *  the root. */
    protected void onPickBack() {
        if (pickStack.isEmpty()) {
            setResult(Activity.RESULT_CANCELED);
            finish();
            return;
        }
        PickNav prev = pickStack.remove(pickStack.size() - 1);
        mode = prev.mode;
        currentUri = prev.uri;
        showingShares = prev.showingShares;
        sharesHost = prev.sharesHost;
        pickRoot = prev.pickRoot;
        pickUsbList = prev.pickUsbList;
        if (prev.pickRoot) {
            ((TextView) findViewById(R.id.tvTitle))
                    .setText(R.string.copy_pick_title);
            load();
            return;
        }
        if (prev.showingShares) {
            ((TextView) findViewById(R.id.tvTitle))
                    .setText("Shares on " + prev.sharesHost);
            loadShares(prev.sharesHost);
            return;
        }
        updatePickTitle();
        load();
    }

    /** v2.4-phone: "Copy here" — return the current folder as the
     *  destination. Only a real folder counts: not the three-way
     *  root, not the USB volume list, not the server list, not
     *  the shares list. The login used to browse the destination
     *  goes back with it (the copy needs it for an SMB side). */
    protected void onPickConfirm() {
        if (!isPickFolder()) return;
        Intent data = new Intent();
        data.putExtra(EXTRA_DEST_URI, ensureTrailingSlash(currentUri));
        data.putExtra(EXTRA_DEST_IS_SMB, mode == MODE_SMB);
        data.putExtra(EXTRA_DEST_USER, smbUser);
        data.putExtra(EXTRA_DEST_PASS, smbPass);
        data.putExtra(EXTRA_DEST_TITLE, pickFolderTitle());
        setResult(Activity.RESULT_OK, data);
        finish();
    }

    /** v2.4-phone: is the current pick level a real folder that a
     *  file can be copied into? */
    protected boolean isPickFolder() {
        if (pickRoot || pickUsbList) return false;
        if (mode == MODE_LOCAL) return false; // server / shares list
        return currentUri != null && !currentUri.isEmpty();
    }

    /** v2.4-phone: enable the "Copy here" button only on a real
     *  folder, and show the destination path plainly in the
     *  title so there is no doubt where the file is going. */
    protected void updateCopyHereButton() {
        android.widget.Button btn = findViewById(R.id.btnCopyHere);
        if (btn == null) return;
        boolean ok = isPickFolder();
        btn.setEnabled(ok);
        btn.setAlpha(ok ? 1f : 0.4f);
        updatePickTitle();
    }

    /** v2.4-phone: the picker title IS the destination path
     *  ("Copy to: /Movies", "Copy to: smb://host/Media/Movies") —
     *  shown plainly before the user confirms. */
    protected void updatePickTitle() {
        if (!pickMode) return;
        TextView tv = findViewById(R.id.tvTitle);
        if (tv == null) return;
        if (pickRoot) {
            tv.setText(R.string.copy_pick_title);
            return;
        }
        if (pickUsbList) {
            tv.setText(R.string.browse_usb);
            return;
        }
        if (mode == MODE_LOCAL) {
            if (showingShares) {
                tv.setText("Shares on " + sharesHost);
            } else {
                tv.setText(R.string.copy_pick_title);
            }
            return;
        }
        String path = currentUri == null ? "" : currentUri;
        if (mode == MODE_SMB) path = SmbClient.stripCredentials(path);
        tv.setText(getString(R.string.copy_to_prefix, path));
    }

    /** v2.4-phone: friendly name of the folder being picked
     *  ("Movies", "Media", "Internal memory") — for the success
     *  toast ("Copied to Movies"). */
    protected String pickFolderTitle() {
        if (mode == MODE_SMB) {
            String u = SmbClient.stripCredentials(currentUri);
            if (u.endsWith("/")) u = u.substring(0, u.length() - 1);
            int slash = u.lastIndexOf('/');
            return slash >= 0 ? u.substring(slash + 1) : u;
        }
        try {
            File f = new File(currentUri);
            String name = f.getName();
            if (name == null || name.isEmpty()) {
                File primary = Environment.getExternalStorageDirectory();
                if (f.getCanonicalPath().equals(primary.getCanonicalPath())) {
                    return getString(R.string.home_internal);
                }
                return getString(R.string.browse_usb);
            }
            return name;
        } catch (Exception e) {
            return currentUri;
        }
    }

    protected static String ensureTrailingSlash(String u) {
        return u.endsWith("/") ? u : u + "/";
    }


}
