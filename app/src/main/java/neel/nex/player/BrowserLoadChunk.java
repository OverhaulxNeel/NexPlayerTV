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
/** Chunk of BrowserActivity — Folder listing, autoplay-first, sort. Behaviour-identical split. */
abstract class BrowserLoadChunk extends BrowserPickChunk {
    protected void load() {
        if (mode == MODE_LOCAL && showingShares && !pickRoot) {
            loadShares(sharesHost);
            return;
        }
        // Forgotten and unanswered: prompt before ANY listing or
        // guest probe (direct folder/favourite/history opens too,
        // not just the shares list). Dismissal sets credPromptShown,
        // so it never loops; the marker itself stays until the
        // user answers Connect/Guest/manual.
        if (mode == MODE_SMB && (smbUser == null || smbUser.isEmpty())
                && !credPromptShown
                && DataWipe.wasForgotten(SmbClient.hostOf(currentUri))) {
            credPromptShown = true;
            guestFirstAttempt = false;
            loading = false;
            askCredentialsForServer(SmbClient.hostOf(currentUri));
            return;
        }
        loading = true;
        final int gen = ++listingGen;
        final int fMode = mode;
        final String fUri = currentUri, fUser = smbUser, fPass = smbPass;
        final boolean fPick = pickMode, fPickRoot = pickRoot;
        final boolean fPickUsb = pickUsbList, fShares = showingShares;
        final long fCredGen = DataWipe.generation();
        final String fListingKey = fMode + "|" + fUri + "|" + fPick
                + "|" + fPickRoot + "|" + fPickUsb + "|" + fShares;
        if (pickMode && adapter != null) {
            adapter.setPickKind(pickUsbList ? "drive" : showingShares ? "share" : "");
        }
        if (btnSignIn != null) btnSignIn.setVisibility(View.GONE);
        new Thread(new Runnable() {
            @Override public void run() {
                // v12 safety net: never let a listing failure crash the app.
                // (Non-final locals: a blank final assigned in try
                // cannot also be assigned in catch — javac rejects
                // it as "might already have been assigned".)
                List<MediaItem> items;
                String err;
                String diag;
                try {
                    items = itemSource.loadItems(fMode, fUri, fUser, fPass, fPick, fPickRoot, fPickUsb, fShares);
                    err = smb.lastError();
                    diag = smb.lastDiagnostics();
                } catch (Throwable t) {
                    items = new ArrayList<>();
                    err = getString(R.string.browser_listing_failed);
                    diag = "unexpected error: " + SecUtil.redactError(t);
                }
                final List<MediaItem> fItems = items;
                final String fErr = err;
                final String fDiag = diag;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // 4.5.8: a superseded listing must not apply
                        // its results — above all it must not consume
                        // returningFromPlayerUri in maybeShowUpNext()
                        // while a newer listing (or playback) owns it.
                        if (gen != listingGen) return;
                        // Forgotten while listing (another screen):
                        // a stale success must not show, autoplay or
                        // re-save the forgotten login.
                        if (fMode == MODE_SMB && DataWipe.hostPurgedAfter(
                                SmbClient.hostOf(fUri), fCredGen)) return;
                        loading = false;
                        // Proven login: a successful SMB folder
                        // listing is where a typed login is saved
                        // (never pre-verification, never guest).
                        if (fMode == MODE_SMB && fUser != null
                                && !fUser.isEmpty()
                                && (fErr == null || fErr.isEmpty())) {
                            String host = SmbClient.hostOf(fUri);
                            String[] have = new Prefs(
                                    BrowserLoadChunk.this).credsFor(host);
                            if (have == null || !fUser.equals(have[0])
                                    || !(fPass == null ? "" : fPass)
                                            .equals(have[1])) {
                                new Prefs(BrowserLoadChunk.this)
                                        .saveServerAsync(host, "", fUser, fPass);
                            }
                            // Record-on-proof (folder listing):
                            // only a user-armed connect that just
                            // listed successfully WITH a login
                            // records the trusted network.
                            SecUtil.recordIdentityIfArmed(
                                    BrowserLoadChunk.this, host);
                            if (smb.lastListTruncated()) {
                                android.widget.Toast.makeText(
                                        BrowserLoadChunk.this,
                                        getString(R.string.browser_list_truncated,
                                                VlcSmb.MAX_BROWSE_ENTRIES),
                                        android.widget.Toast.LENGTH_LONG).show();
                            }
                        } else if (fMode == MODE_SMB) {
                            // C9: guest/empty/failed listing proves
                            // no login — disarm, never let the arm
                            // outlive it.
                            SecUtil.disarmIdentityRecord(
                                    SmbClient.hostOf(fUri));
                        }
                        // v3.0-tv: All Videos shows the live
                        // search filter, not the raw scan — the full
                        // list is kept for re-filtering on keystroke
                        // (applySearchFilter), and a reload must not
                        // wipe an active query.
                        // C14/C6: unreadable != empty; partial != complete.
                        if (fMode == MODE_INTERNAL
                                && !ItemSource.lastLocalError.isEmpty()) {
                            android.widget.Toast.makeText(
                                    BrowserLoadChunk.this,
                                    ItemSource.lastLocalError,
                                    android.widget.Toast.LENGTH_LONG).show();
                        } else if ((fMode == MODE_INTERNAL
                                        && ItemSource.lastLocalTruncated)
                                || (fMode == MODE_DLNA
                                        && DlnaClient.lastListTruncated)) {
                            android.widget.Toast.makeText(
                                    BrowserLoadChunk.this,
                                    getString(R.string.browser_list_partial),
                                    android.widget.Toast.LENGTH_LONG).show();
                        }
                        final List<MediaItem> shownItems =
                                searchFilter.shownItemsFor(fMode, fItems);
                        adapter.setItems(shownItems);
                        if (!fListingKey.equals(shownListingKey)) {
                            shownListingKey = fListingKey;
                            listView.scrollToPosition(0);
                            // No listing fade-in — the fresh
                            // listing appears instantly (whole-screen
                            // animation reverted; TV ghosting).
                        }
                        if (autoplayPending) {
                            autoplayPending = false;
                            autoplayFirst(shownItems);
                        }
                        if (playUriPending != null) {
                            String want = playUriPending;
                            playUriPending = null;
                            for (MediaItem it : shownItems) {
                                if (it.isDirectory || it.uri == null) continue;
                                String u = it.isSmb
                                        ? SmbClient.stripCredentials(it.uri) : it.uri;
                                if (want.equals(u)) { playback.onItemClick(it); break; }
                            }
                        }
                        // v2.5-phone: a reload drops selected URIs
                        // that are no longer in this folder, and
                        // leaves selection mode if nothing is left.
                        selection.pruneSelection();
                        emptyView.setVisibility(shownItems.isEmpty() ? View.VISIBLE : View.GONE);
                        if (shownItems.isEmpty()) {
                            // v15 fix 4: a guest folder browse that
                            // COMPLETES with zero items and NO error is
                            // not "empty" — the server lists its shares
                            // to guests but will not show a share's
                            // contents without a login. Dead-ending on
                            // "Nothing here yet" with no prompt is the
                            // bug the author hit in v14 (tap the USB share as guest ->
                            // empty, never asked, had to find the
                            // manual form himself). Treat it as "needs
                            // credentials": offer sign-in right here,
                            // once per visit.
                            boolean guestEmpty = mode == MODE_SMB
                                    && (smbUser == null || smbUser.isEmpty())
                                    && smb.lastNeedsCredentials();
                            if (fErr != null && !fErr.isEmpty()) {
                                // v13: SHORT error on screen; the full
                                // diagnostics wall lives behind Details.
                                showListingError(fErr, fDiag, mode == MODE_SMB);
                                // v11 fix 1: a failed SMB listing that needs
                                // credentials gets an explicit "Sign in"
                                // button (the diagnostics for a manual
                                // CONNECT live here, in this empty view —
                                // not on the setup screen, whose guest
                                // diagnostics are stale by then).
                                if (mode == MODE_SMB && btnSignIn != null) {
                                    btnSignIn.setVisibility(View.VISIBLE);
                                }
                                // v12: a server-root listing that failed for
                                // credentials must OFFER sign-in by itself —
                                // the manual CONNECT flow lands here. Once
                                // per visit, so it can never loop.
                                if (mode == MODE_SMB && !credPromptShown
                                        && (smb.lastNeedsCredentials()
                                                || fErr.toLowerCase().contains("denied"))) {
                                    credPromptShown = true;
                                    askCredentialsForServer(SmbClient.hostOf(currentUri));
                                }
                            } else if (guestEmpty) {
                                emptyView.setText("Sign in to see this folder — guests can list the server but not open its shares.");
                                if (btnSignIn != null) btnSignIn.setVisibility(View.VISIBLE);
                                if (btnDetails != null) btnDetails.setVisibility(View.GONE);
                                if (!credPromptShown) {
                                    credPromptShown = true;
                                    askCredentialsForServer(SmbClient.hostOf(currentUri));
                                }
                            } else {
                                // v3.0-tv: a search with no
                                // matches says so, instead of the
                                // generic "Nothing here yet".
                                if (mode == MODE_ALL_VIDEOS && searchFilter.searchQuery != null
                                        && !searchFilter.searchQuery.trim().isEmpty()) {
                                    emptyView.setText(getString(
                                            R.string.all_videos_no_match, searchFilter.searchQuery.trim()));
                                } else if (pickMode && isPickFolder()) {
                                    emptyView.setText(R.string.pick_no_subfolders);
                                } else if (mode == MODE_ALL_VIDEOS
                                        && searchFilter.filter != SearchFilter.FILTER_ALL) {
                                    emptyView.setText(R.string.search_no_filter_match);
                                } else if (mode == MODE_DLNA) {
                                    emptyView.setText(R.string.dlna_none);
                                } else {
                                    emptyView.setText(R.string.browser_nothing_here);
                                }
                            }
                        }
                        playback.updateLastPlayedChip();
                        // v2.4-phone: in pick mode the list change
                        // is also a folder change — refresh the
                        // "Copy here" button + destination title.
                        if (pickMode) updateCopyHereButton();
                        // v1.3: offer the next episode after
                        // coming back from the player — once per return.
                        playback.maybeShowUpNext();
                        // v1-tv3 (TV): after a (re)load the RecyclerView
                        // has no focused child — D-pad arrows do nothing
                        // and the user cannot tell where they are (the
                        // tv2 video opens on a list with NO focus
                        // indicator at all). Land focus on the Up-next
                        // visible row whenever nothing in
                        // this activity has focus — first open, and
                        // coming back from the player. Never yank focus
                        // away from a header button the user is using.
                        if (TvUtil.isTelevision(BrowserLoadChunk.this)
                                && getCurrentFocus() == null) {
                            int firstVisible = -1;
                            RecyclerView.LayoutManager lm0 = listView.getLayoutManager();
                            if (lm0 instanceof LinearLayoutManager) {
                                firstVisible = ((LinearLayoutManager) lm0)
                                        .findFirstVisibleItemPosition();
                            }
                            final int target = firstVisible >= 0 ? firstVisible : 0;
                            listView.post(new Runnable() {
                                @Override public void run() {
                                    if (getCurrentFocus() != null) return;
                                    androidx.recyclerview.widget.RecyclerView.LayoutManager lm =
                                            listView.getLayoutManager();
                                    View row = lm == null ? null
                                            : lm.findViewByPosition(target);
                                    if (row != null) row.requestFocus();
                                    else listView.requestFocus();
                                }
                            });
                        }
                    }
                });
            }
        }).start();
    }


    protected void autoplayFirst(List<MediaItem> items) {
        MediaItem target = null;
        MediaItem last = history.lastPlayed(items);
        if (last != null && !history.isWatched(last.uri)) target = last;
        if (target == null && adapter.getNextIndex() >= 0) {
            target = items.get(adapter.getNextIndex());
        }
        if (target == null) {
            for (MediaItem it : items) {
                if (it.isDirectory || !it.isVideo()) continue;
                if (target == null
                        || ItemSource.naturalCompare(it.name, target.name) < 0) {
                    target = it;
                }
            }
        }
        if (target == null) {
            Toast.makeText(this, R.string.menu_no_videos, Toast.LENGTH_SHORT).show();
            return;
        }
        playback.onItemClick(target);
    }

    protected void updateSortButtonLabel() {
        android.widget.Button btn = findViewById(R.id.btnSort);
        if (btn == null || btn.getVisibility() != View.VISIBLE) return;
        int order = ItemSource.clampSort(new Prefs(this).folderSort());
        btn.setText(ItemSource.SORT_LABELS[order]);
        btn.setContentDescription(getString(R.string.sort_title) + ": "
                + getString(ItemSource.SORT_LABELS[order]));
    }

    protected void bindSortButton() {
        final android.widget.Button btn = findViewById(R.id.btnSort);
        if (btn == null) return;
        if (mode != MODE_INTERNAL && mode != MODE_SMB) {
            btn.setVisibility(View.GONE);
            return;
        }
        final Prefs p = new Prefs(this);
        btn.setVisibility(View.VISIBLE);
        updateSortButtonLabel();
        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final int[] orders = mode == MODE_SMB
                        ? new int[]{ItemSource.SORT_NAME, ItemSource.SORT_NAME_DESC,
                            ItemSource.SORT_LARGEST}
                        : new int[]{ItemSource.SORT_NAME, ItemSource.SORT_NAME_DESC,
                            ItemSource.SORT_NEWEST, ItemSource.SORT_OLDEST,
                            ItemSource.SORT_LARGEST};
                String[] names = new String[orders.length];
                int checked = 0;
                for (int i = 0; i < orders.length; i++) {
                    names[i] = getString(ItemSource.SORT_LABELS[orders[i]]);
                    if (orders[i] == ItemSource.clampSort(p.folderSort())) checked = i;
                }
                new AlertDialog.Builder(BrowserLoadChunk.this)
                        .setTitle(R.string.sort_title)
                        .setSingleChoiceItems(names, checked,
                                new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                d.dismiss();
                                final int order = orders[which];
                                p.setFolderSort(order);
                                updateSortButtonLabel();
                                final List<MediaItem> items =
                                        new ArrayList<>(adapter.getItems());
                                final int gen = ++listingGen;
                                new Thread(new Runnable() {
                                    @Override public void run() {
                                        ItemSource.sortItems(items, order);
                                        runOnUiThread(new Runnable() {
                                            @Override public void run() {
                                                if (isFinishing() || isDestroyed()) return;
                                                if (gen != listingGen) return;
                                                adapter.setItems(items);
                                                listView.scrollToPosition(0);
                                            }
                                        });
                                    }
                                }).start();
                            }
                        })
                        .setNegativeButton(R.string.browser_cancel, null)
                        .show();
            }
        });
    }

    static String breadcrumbFor(String uri) {
        return breadcrumbFor(uri, "TV");
    }

    static String breadcrumbFor(String uri, String localLabel) {
        if (uri == null || uri.isEmpty() || uri.startsWith("nexplayer://")) return "";
        String path;
        boolean smb = uri.startsWith("smb://");
        if (smb) {
            path = uri.substring(6);
            int at = path.indexOf('@');
            int slash = path.indexOf('/');
            if (at >= 0 && (slash < 0 || at < slash)) path = path.substring(at + 1);
        } else {
            String root = StorageRoots.primaryStorageRoot(null);
            path = uri.startsWith(root) ? localLabel + uri.substring(root.length()) : uri;
        }
        StringBuilder out = new StringBuilder();
        for (String part : path.split("/")) {
            if (part.isEmpty()) continue;
            if (out.length() > 0) out.append(" \u203A ");
            if (smb) {
                try {
                    part = java.net.URLDecoder.decode(
                            part.replace("+", "%2B"), "UTF-8");
                } catch (Exception ignored) {}
            }
            out.append(part);
        }
        return out.toString();
    }

}
