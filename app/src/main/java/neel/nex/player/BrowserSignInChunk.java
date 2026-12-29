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
/** Chunk of BrowserActivity — SMB sign-in, share listing, listing errors. Behaviour-identical split. */
abstract class BrowserSignInChunk extends BrowserLoadChunk {
    /** Ask for a server's username/password (one shared designed
     *  sign-in dialog, DialogInputs — D-pad sized/focusable on TV),
     *  then open its shares/folder with them. No share-name popup:
     *  login alone, VLC lists the root; a known share name still
     *  opens directly from the manual form. */
    protected void askCredentialsForServer(final String host) {
        sharesHost = host;
        DialogInputs.signInDialog(this, host, null, false,
                new DialogInputs.SignInCallback() {
                    @Override public void onConnect(String user, String pass,
                                                    boolean remember) {
                        // Answered: the forget marker never asks again.
                        DataWipe.clearForgotten(host);
                        // Explicit typed sign-in: arm record-on-proof;
                        // the listing it opens records on success.
                        SecUtil.armIdentityRecordExplicit(host);
                        smbUser = user;
                        smbPass = pass; // never trimmed (helper)
                        credGen = DataWipe.generation();
                        SessionLogins.setRemember(host, remember);
                        // No save here: a typed login is persisted
                        // only once a listing proves it (loadShares /
                        // BrowserLoad success). Saving pre-verification
                        // resurrected a "Saved login" marker for an
                        // unproven (or empty-password) login.
                        openAfterSignIn(host);
                    }
                    @Override public void onGuest() {
                        DataWipe.clearForgotten(host);
                        smbUser = "";
                        smbPass = "";
                        credGen = DataWipe.generation();
                        openAfterSignIn(host);
                    }
                });
    }

    /** After sign-in (or Guest): open the server's shares when we are
     *  at a server root, otherwise retry the current folder with the
     *  new login. v12: the manual CONNECT flow lands in load() on a
     *  server root and must reach loadShares(), not just sit on an
     *  empty browser. */
    protected void openAfterSignIn(String host) {
        // v15: the adapter still holds the onCreate credentials —
        // re-sync now, or thumbnails in the reloaded folder load as
        // guest and fail even though the user just signed in.
        syncAdapterCreds();
        // v2.5-phone: a batch COPY that waited on sign-in — retry
        // it now with the login just typed, on the side that needed
        // it (source or destination); a second failure reports
        // instead of asking again (allowSignInAsk=false). Only when
        // the flag says the pending items really came from the batch
        // copy flow.
        if (selection.pendingCopyItems != null && selection.pendingCopyBatchNeedsSignIn) {
            selection.pendingCopyBatchNeedsSignIn = false;
            if (FileCopier.SIDE_SOURCE.equals(selection.pendingCopySide)) {
                selection.pendingCopySrcUser = smbUser;
                selection.pendingCopySrcPass = smbPass;
            } else {
                selection.pendingCopyDestUser = smbUser;
                selection.pendingCopyDestPass = smbPass;
            }
            selection.copyItemsNow(false);
            return;
        }
        // v2.5-phone: a batch DELETE that waited on sign-in — retry
        // it now with the login just typed; a second failure reports
        // instead of asking again (allowSignInAsk=false). Only when
        // the flag says the pending items really came from the batch
        // delete flow.
        if (selection.pendingDeleteItems != null && selection.pendingDeleteBatchNeedsSignIn) {
            java.util.List<MediaItem> batch = selection.pendingDeleteItems;
            selection.pendingDeleteItems = null;
            selection.pendingDeleteBatchNeedsSignIn = false;
            selection.deleteItemsNow(batch, false);
            return;
        }
        // v2.4-phone: a copy that waited on sign-in — retry it now
        // with the login just typed, on the side that needed it
        // (source or destination); a second failure reports instead
        // of asking again (allowSignInAsk=false). Only when the
        // flag says the pending item really came from the copy flow.
        if (selection.pendingCopyItem != null && selection.pendingCopyNeedsSignIn) {
            MediaItem cp = selection.pendingCopyItem;
            selection.pendingCopyNeedsSignIn = false;
            if (FileCopier.SIDE_SOURCE.equals(selection.pendingCopySide)) {
                selection.pendingCopySrcUser = smbUser;
                selection.pendingCopySrcPass = smbPass;
            } else {
                selection.pendingCopyDestUser = smbUser;
                selection.pendingCopyDestPass = smbPass;
            }
            selection.copyFileNow(cp, false);
            return;
        }
        // v2.2-phone: a delete that waited on sign-in — retry it now
        // with the login just typed; a second failure reports instead
        // of asking again (allowSignInAsk=false). Only when the flag
        // says the pending item really came from the delete flow.
        if (selection.pendingDeleteItem != null && selection.pendingDeleteNeedsSignIn) {
            MediaItem del = selection.pendingDeleteItem;
            selection.pendingDeleteItem = null;
            selection.pendingDeleteNeedsSignIn = false;
            selection.deleteFileNow(del, false);
            return;
        }
        // v1.4: an APK was tapped with no login on file — the dialog
        // above just supplied one (or Guest). Carry on with the
        // install now, with the login just typed; the folder is
        // already showing, so no list reload is needed.
        if (pendingApkItem != null) {
            MediaItem apk = pendingApkItem;
            pendingApkItem = null;
            ApkInstaller.promptInstall(this, apk, smbUser, smbPass, smb);
            return;
        }
        if (!sharesHost.isEmpty() || SmbClient.isServerRoot(currentUri)) {
            showingShares = true;
            ((TextView) findViewById(R.id.tvTitle)).setText("Shares on " + host);
            loadShares(host);
        } else {
            load();
        }
    }

    protected void loadShares(final String host) {
        // Forgotten this session and not answered yet: ask NOW,
        // before any listing. Without this the Browser tap fell
        // into guest-first, the server root listed its shares
        // as guest (extra page), and only tapping a share hit
        // STATUS_ACCESS_DENIED and popped the sign-in.
        // Login/Guest/manual connect clears the marker
        // (DataWipe.clearForgotten), a saved login in smbUser
        // skips it, and credPromptShown stops a dismissed
        // dialog re-popping on resume.
        if ((smbUser == null || smbUser.isEmpty())
                && DataWipe.wasForgotten(host) && !credPromptShown) {
            credPromptShown = true;
            guestFirstAttempt = false;
            loading = false;
            askCredentialsForServer(host);
            return;
        }
        if (smbUser != null && !smbUser.isEmpty()) guestFirstAttempt = false;
        loading = true;
        final int gen = ++listingGen;
        final long fCredGen = DataWipe.generation();
        final String fUser = smbUser, fPass = smbPass;
        if (btnSignIn != null) btnSignIn.setVisibility(View.GONE);
        new Thread(new Runnable() {
            @Override public void run() {
                // v12 safety net: never let a listing failure crash the app.
                // (Non-final locals — see load() above for why.)
                List<String> shares;
                String err;
                String diag;
                try {
                    shares = smb.listShares(BrowserSignInChunk.this, host, fUser, fPass);
                    err = smb.lastError();
                    diag = smb.lastDiagnostics();
                } catch (Throwable t) {
                    shares = new ArrayList<>();
                    err = getString(R.string.browser_listing_failed);
                    diag = "unexpected error: " + SecUtil.redactError(t);
                }
                final List<String> fShares = shares;
                final String fErr = err;
                final String fDiag = diag;
                final List<MediaItem> items = new ArrayList<>();
                for (String s : fShares) {
                    if (!NetworkGuard.validShareName(s)) continue;
                    items.add(new MediaItem(s, "smb://" + host + "/"
                            + NetworkGuard.encodeSegment(s) + "/", true, true, 0));
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        // A newer listing started meanwhile — stale.
                        if (gen != listingGen) return;
                        // Forgotten while listing (another screen):
                        // never show or re-save the forgotten login.
                        if (DataWipe.hostPurgedAfter(host, fCredGen)) return;
                        loading = false;
                        adapter.setItems(items);
                        playback.updateLastPlayedChip(); // shares are folders — hides the chip
                        // v2.4-phone: in pick mode the shares list is
                        // not a folder — "Copy here" stays disabled.
                        if (pickMode) updateCopyHereButton();
                        emptyView.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                        if (items.isEmpty() || fUser == null || fUser.isEmpty()) {
                            // C9: empty or guest listing proves no
                            // login — the identity arm dies here
                            // instead of outliving it to a later
                            // automatic listing.
                            SecUtil.disarmIdentityRecord(host);
                        }
                        if (!items.isEmpty()) {
                            // v5: credentials proved good — save them now.
                            // (Guest success saves nothing — saveServer
                            // skips empty usernames.)
                            guestFirstAttempt = false;
                            if (!fUser.isEmpty()) {
                                new Prefs(BrowserSignInChunk.this)
                                        .saveServerAsync(host, "", fUser, fPass);
                                // Record-on-proof: a user-armed
                                // connect whose listing just
                                // succeeded WITH a login records
                                // this network as trusted. An
                                // automatic resume re-listing was
                                // never armed, so it records nothing.
                                SecUtil.recordIdentityIfArmed(
                                        BrowserSignInChunk.this, host);
                            }
                            if (smb.lastListTruncated()) {
                                android.widget.Toast.makeText(
                                        BrowserSignInChunk.this,
                                        getString(R.string.browser_list_truncated,
                                                VlcSmb.MAX_BROWSE_ENTRIES),
                                        android.widget.Toast.LENGTH_LONG).show();
                            }
                        }
                        if (items.isEmpty() && fErr != null && !fErr.isEmpty()) {
                            // Failed listing: the armed identity
                            // record dies with it.
                            SecUtil.disarmIdentityRecord(host);
                            // v13: SHORT error on screen; the full
                            // diagnostics wall lives behind Details.
                            showListingError(fErr, fDiag, false);
                            // v11 fix 1: same bridge flaw as setup —
                            // the old gate only prompted on "denied",
                            // but a guest attempt that got an empty
                            // list ends in "Connected … did not list
                            // any shares", so no dialog ever appeared.
                            // Now ANY failure where credentials were
                            // not yet tried offers sign-in, and the
                            // "Sign in" button stays visible for a
                            // retry after the dialog is dismissed.
                            boolean credsTried = smbUser != null && !smbUser.isEmpty();
                            boolean needsCreds = smb.lastNeedsCredentials()
                                    || guestFirstAttempt || !credsTried
                                    || fErr.toLowerCase().contains("denied");
                            if (btnSignIn != null) btnSignIn.setVisibility(View.VISIBLE); // any failed listing: Sign in is always offered (v11 fix 1)
                            if (needsCreds && !credPromptShown) {
                                credPromptShown = true;
                                if (guestFirstAttempt) {
                                    guestFirstAttempt = false;
                                } else if (smb.lastProvenAuthFailure()) {
                                    // v13: only a PROVEN credential
                                    // rejection wipes a saved login —
                                    // an "empty" listing or "share not
                                    // found" must never do it (the v12
                                    // recording showed the saved login
                                    // vanishing after a failed folder
                                    // open that was not an auth failure).
                                    // Credential-only removal (saved
                                    // login + libVLC keystore), NOT
                                    // the Forget total wipe — a
                                    // changed password must not
                                    // delete history/favourites.
                                    // Sequenced before the re-prompt
                                    // so it can never delete the
                                    // login about to be typed.
                                    smbUser = "";
                                    smbPass = "";
                                    if (adapter != null) adapter.setSmbCreds("", "");
                                    new Thread(new Runnable() {
                                        @Override public void run() {
                                            DataWipe.forgetCredentialsOnly(
                                                    BrowserSignInChunk.this, host);
                                            runOnUiThread(new Runnable() {
                                                @Override public void run() {
                                                    if (!isFinishing() && !isDestroyed()) {
                                                        askCredentialsForServer(host);
                                                    }
                                                }
                                            });
                                        }
                                    }).start();
                                    return;
                                }
                                askCredentialsForServer(host);
                            }
                            // No share-name popup: login alone, VLC
                            // handles the root listing. A server that
                            // enumerates nothing stays on this error
                            // + Sign in; a known share name still
                            // opens directly from the manual form.
                        } else {
                            emptyView.setText("Nothing here yet");
                        }
                    }
                });
            }
        }).start();
    }

    /** v13: show a SHORT error in the empty view; the full diagnostics
     *  wall is stored for the Details button — never dumped on screen
     *  (the user asked for simple, not huge long lines). Call on the
     *  UI thread. */
    protected void showListingError(String shortText, String details, boolean showSignInHint) {
        lastErrorDetails = SecUtil.redact(details);
        String text = shortText;
        if (showSignInHint) text += "\nTap SIGN IN to retry.";
        emptyView.setText(text);
        if (btnDetails != null) {
            btnDetails.setVisibility(
                    details != null && !details.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    /** Compare strings with digit runs compared numerically (E2 < E10). */
    protected static int naturalCompare(String a, String b) {
        return ItemSource.naturalCompare(a, b);
    }
}
