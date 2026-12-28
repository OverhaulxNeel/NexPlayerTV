package neel.nex.player;

import android.app.AlertDialog;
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
/** Chunk of BrowserActivity — Browser header actions, pin, long-press options, row focus. Behaviour-identical split. */
abstract class BrowserActionsChunk extends BrowserLifecycleChunk {
    protected void toggleViewMode() {
        if (adapter.getMode() == MediaAdapter.MODE_LIST) {
            adapter.setMode(MediaAdapter.MODE_GRID);
            listView.setLayoutManager(new GridLayoutManager(this, 2));
            ((android.widget.ImageButton) findViewById(R.id.btnViewMode)).setImageResource(R.drawable.ic_list);
        } else {
            adapter.setMode(MediaAdapter.MODE_LIST);
            listView.setLayoutManager(new LinearLayoutManager(this));
            ((android.widget.ImageButton) findViewById(R.id.btnViewMode)).setImageResource(R.drawable.ic_grid);
        }
    }

    protected void togglePin() {
        if (currentUri == null) return;
        Prefs prefs = new Prefs(this);
        String title = ((TextView) findViewById(R.id.tvTitle)).getText().toString();
        String entry = Prefs.encodeFavorite(title, currentUri);
        boolean added;
        // v3.0-tv: favourites are an ordered list now — pinning
        // APPENDS at the end (first pinned = first shown),
        // unpinning removes just that entry and keeps the
        // rest in place.
        if (prefs.isFavoriteUri(currentUri)) {
            prefs.removeFavoriteUri(currentUri);
            added = false;
        } else {
            prefs.addFavorite(entry);
            added = true;
        }
        updatePinButton();
        // v15: the star used to toggle SILENTLY — no animation, no
        // toast, and the icon never changed, so nobody could tell
        // whether the pin applied or reverted. Now: a pop animation
        // on the star + a toast, ONLY for favourite add/remove.
        // The pop scales the WHOLE tile (background included), so it
        // stays small (1.15, was 1.35): at 1.35 the 56dp TV tile
        // overflowed into its neighbours and read as square-clipped
        // against the header row. The TV header row also sets
        // clipChildren/clipToPadding=false so the overflow is never
        // cut at the padding edge.
        android.view.View star = findViewById(R.id.btnPin);
        if (star != null) {
            android.view.animation.ScaleAnimation pop = new android.view.animation.ScaleAnimation(
                    1f, 1.15f, 1f, 1.15f,
                    android.view.animation.Animation.RELATIVE_TO_SELF, 0.5f,
                    android.view.animation.Animation.RELATIVE_TO_SELF, 0.5f);
            pop.setDuration(140);
            pop.setRepeatMode(android.view.animation.Animation.REVERSE);
            pop.setRepeatCount(1);
            star.startAnimation(pop);
        }
        Toast.makeText(this,
                added ? "Added to favorites" : "Removed from favorites",
                Toast.LENGTH_SHORT).show();
    }

    /** v15: the star shows its state — filled blue when this folder
     *  is pinned, outline when it is not. (ic_star was always the
     *  filled blue star, so pinned and unpinned looked identical.) */
    protected void updatePinButton() {
        android.widget.ImageButton star = findViewById(R.id.btnPin);
        if (star == null || currentUri == null) return;
        boolean pinned = new Prefs(this).isFavoriteUri(currentUri);
        star.setImageResource(pinned ? R.drawable.ic_star : R.drawable.ic_star_outline);
        star.setContentDescription(pinned ? "Remove from favorites" : "Pin to home");
    }

    /** v2.5-phone: long-press NEVER favourites anything any more —
     *  it enters multi-select mode (or toggles, when already in
     *  it). The star (btnPin) is the ONLY way to favourite a
     *  folder, exactly as before. Server rows keep the saved-login
     *  menu below; share roots and the scan row are never selectable
     *  or deletable, so long-press does nothing on them. Inside the
     *  destination picker a long-press still does nothing. */
    protected void onItemLongClick(final MediaItem item) {
        // v2.4-phone: inside the destination picker a long-press
        // does nothing — the picker only picks folders.
        if (pickMode) return;
        // v12: long-press a server row in Local Network to forget its
        // saved login (or sign in as a different user).
        if (mode == MODE_LOCAL && !showingShares && item.uri != null
                && item.uri.startsWith("smb://") && SmbClient.isServerRoot(item.uri)) {
            final String host = SmbClient.hostOf(item.uri);
            String[] saved = new Prefs(this).credsFor(host);
            if (saved == null) { askCredentialsForServer(host); return; }
            new AlertDialog.Builder(this)
                    .setTitle(getString(R.string.v450_forget_title, host))
                    .setMessage(getString(R.string.v450_forget_msg, host))
                    .setPositiveButton(R.string.v450_forget_confirm, new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            forgetServer(host);
                        }
                    })
                    .setNegativeButton("Sign in as different user", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            askCredentialsForServer(host);
                        }
                    })
                    .setNeutralButton("Cancel", null)
                    .show();
            return;
        }
        // v2.5-phone: the server list, the shares list (share roots)
        // and the scan row are not selectable — long-press does
        // nothing on them. Only real folder contents can be selected.
        if (!selection.isSelectable(item)) return;
        // v2.3-tv: on TV a long OK press opens an options menu
        // (Select / Delete / Copy / Cancel) — a D-pad-first way to
        // reach Delete and Copy that can never fire by accident on a
        // normal OK press (OK still opens/plays). The phone flavour
        // keeps entering selection mode directly.
        if (TvUtil.isTelevision(this)) {
            showItemOptionsDialog(item);
            return;
        }
        selection.enterSelectionMode();
        selection.toggleSelection(item);
    }

    /** 4.5.0: forget a server completely (DataWipe.purgeHost).
     *  In-memory browsing state for the host is dropped first and
     *  the listing generation bumped, so a listing still in flight
     *  can neither show its old folders/files nor re-save its
     *  login on success; the saved login itself is gone from
     *  Prefs synchronously (forgetLoginNow), so the next tap asks
     *  instantly, once — no restart, no guest-first re-auth from
     *  the libVLC keystore. Then the total wipe runs off the UI
     *  thread and the server list reloads. */
    protected void forgetServer(final String host) {
        listingGen++;
        loading = false;
        shownListingKey = null;
        credPromptShown = false;
        guestFirstAttempt = false;
        lastErrorDetails = null;
        String normalized = DataWipe.normalizeHost(host);
        if (normalized.equals(DataWipe.normalizeHost(sharesHost))
                || normalized.equals(DataWipe.normalizeHost(currentUri))) {
            smbUser = "";
            smbPass = "";
            if (adapter != null) adapter.setSmbCreds("", "");
        }
        if (pendingApkItem != null
                && DataWipe.keyMatchesHosts(pendingApkItem.uri,
                        java.util.Collections.singleton(normalized))) {
            pendingApkItem = null;
        }
        if (playback != null && playback.returningFromPlayerUri != null
                && DataWipe.keyMatchesHosts(playback.returningFromPlayerUri,
                        java.util.Collections.singleton(normalized))) {
            playback.returningFromPlayerUri = null;
        }
        if (selection != null) selection.purgeHost(normalized);
        final java.util.Set<String> forgetAliases =
                DataWipe.forgetLoginNow(this, host, null);
        if (adapter != null) adapter.setItems(new ArrayList<MediaItem>());
        Toast.makeText(this, getString(R.string.v450_forgotten_toast, host),
                Toast.LENGTH_LONG).show();
        load();
        new Thread(new Runnable() {
            @Override public void run() {
                DataWipe.purgeHost(BrowserActionsChunk.this, host, forgetAliases);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        updatePinButton();
                    }
                });
            }
        }).start();
    }

    /** v2.3-tv: the long-press options menu (TV only). Built
     *  programmatically, like showUpNextDialog — no layout file is
     *  needed in both flavour source sets. Rows are real focusable
     *  views with the tv_card_bg blue ring (the v1.9 favourites
     *  lesson: a ListView's rows never show focus on TV), an
     *  explicit focus chain, and the first row focused on open.
     *  "Select" enters multi-select with this item checked and
     *  lands focus back on its row; "Delete" runs the single-item
     *  delete (confirm first, folders counted first); "Copy"
     *  opens the destination picker for this one item; "Cancel"
     *  (or Back) just closes the menu. */
    /** v2.4-tv: the long-press options menu, rebuilt as a proper
     *  layout (dialog_options.xml + dialog_option_row.xml). v2.3
     *  built the rows as programmatic TextViews with tv_card_bg as
     *  their background — but the tv_card nine-patch's native size
     *  is 392x252px (196x126dp), so its intrinsic minimum height
     *  forced every row to ~126dp tall with the text at the top and
     *  a huge empty blue rectangle on the focused row: the "totally
     *  awkward" panel in Neel's photo. The layout rows are a FIXED
     *  56dp with the text vertically centred (same as the v1.9
     *  Favorites rows Neel liked), so the nine-patch stretches to
     *  the row instead of the row stretching to the nine-patch.
     *  Same four actions in the same order, same focus chain
     *  (first row focused on open), same long-press trigger —
     *  only the look changed. */
    protected void showItemOptionsDialog(final MediaItem item) {
        android.view.LayoutInflater inflater = android.view.LayoutInflater.from(this);
        android.view.View root = inflater.inflate(R.layout.dialog_options, null);
        ((TextView) root.findViewById(R.id.optTitle)).setText(item.displayName());
        LinearLayout list = root.findViewById(R.id.optList);
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(root);
        dialog.setCancelable(true);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(
                            android.graphics.Color.TRANSPARENT));
            dialog.getWindow().setLayout(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        final int red = getResources().getColor(R.color.nex_red);
        String[] labels = {"Select", "Delete", "Copy", "Cancel"};
        View firstRow = null;
        View prevRow = null;
        for (int i = 0; i < labels.length; i++) {
            final int action = i;
            TextView row = (TextView) inflater.inflate(R.layout.dialog_option_row, list, false);
            row.setText(labels[i]);
            // Inflated rows have no id — the explicit focus chain
            // (row -> row) needs one per row, as before.
            row.setId(View.generateViewId());
            if (action == 1) row.setTextColor(red);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dialog.dismiss();
                    if (action == 0) {
                        selection.enterSelectionMode();
                        selection.toggleSelection(item);
                        // Land focus back on the row just selected,
                        // so D-pad Up/Down keeps toggling from there.
                        focusRowFor(item);
                    } else if (action == 1) {
                        selection.deleteFileNow(item, true);
                    } else if (action == 2) {
                        java.util.List<MediaItem> one =
                                new java.util.ArrayList<>();
                        one.add(item);
                        selection.startCopyFlow(one);
                    }
                }
            });
            list.addView(row);
            if (prevRow != null) {
                prevRow.setNextFocusDownId(row.getId());
                row.setNextFocusUpId(prevRow.getId());
            } else {
                firstRow = row;
            }
            prevRow = row;
        }
        dialog.show();
        if (firstRow != null) {
            final View row0 = firstRow;
            row0.post(new Runnable() {
                @Override public void run() { row0.requestFocus(); }
            });
        }
    }

    /** v2.3-tv: resolve a TV-only drawable by name, falling back to
     *  the shared drawable when the flavour does not have it (same
     *  trick as wireUpNextButton — the TV assets do not exist in the
     *  phone flavour, so a direct R.drawable reference would not
     *  compile there). */
    protected int resolveTvDrawable(String name, int fallbackRes) {
        // v2.4-tv: in Dimm, the _dimm variant wins (tv_card ->
        // tv_card_dimm, btn_tv_primary_focused ->
        // btn_tv_primary_focused_dimm, field_bg -> field_bg_dimm).
        // Falls back to the plain name when no variant exists.
        if (ThemeHelper.isDimm(this)) {
            int dimm = getResources().getIdentifier(
                    name + "_dimm", "drawable", getPackageName());
            if (dimm != 0) return dimm;
        }
        int id = getResources().getIdentifier(name, "drawable", getPackageName());
        return id != 0 ? id : fallbackRes;
    }

    /** v2.3-tv: put D-pad focus on the list row for an item (after
     *  entering selection mode from the options menu). No-op when
     *  the row is not on screen. */
    protected void focusRowFor(MediaItem item) {
        if (listView == null || adapter == null) return;
        int pos = -1;
        List<MediaItem> items = adapter.getItems();
        for (int i = 0; i < items.size(); i++) {
            if (item.uri != null && item.uri.equals(items.get(i).uri)) { pos = i; break; }
        }
        if (pos < 0) return;
        final int target = pos;
        listView.post(new Runnable() {
            @Override public void run() {
                androidx.recyclerview.widget.RecyclerView.LayoutManager lm =
                        listView.getLayoutManager();
                View row = lm == null ? null : lm.findViewByPosition(target);
                if (row != null) row.requestFocus();
            }
        });
    }


    // ---------------------------------------------------------------
    // v2.4-phone: DESTINATION PICKER (pick mode). One activity,
    // in-place navigation — every folder level pushes a PickNav and
    // reloads the same list, so Back walks up instead of leaving.
    // The picker reaches all three storages: Internal folders,
    // SMB servers/shares/folders (sign-in works here, same as the
    // normal browser), and attached OTG volumes. The "Copy here"
    // button returns the current folder as the destination.
    // ---------------------------------------------------------------

}
