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
    /** v2.5.4: share-name dialog — shown when a server answered but
     *  listed no shares and no share name is saved for it. The name
     *  the user types is saved (Prefs.setShareName) and the listing
     *  retries with it, so it is typed once, never guessed. Cancel
     *  leaves the error on screen; it never loops by itself. */
    protected void askShareNameForServer(final String host) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(48, 24, 48, 24);
        final EditText etShare = new EditText(this);
        etShare.setHint("Share name (e.g. Movies)");
        etShare.setSingleLine(true);
        etShare.setImeOptions(EditorInfo.IME_ACTION_DONE);
        String savedShare = new Prefs(this).shareFor(host);
        if (savedShare != null && !savedShare.isEmpty()) etShare.setText(savedShare);
        TextView hint = new TextView(this);
        hint.setText("This server does not list its shares. Type the share name to open it directly — it will be remembered for this server.");
        hint.setTextSize(13);
        layout.addView(etShare);
        layout.addView(hint);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Open a share on " + host)
                .setView(layout)
                .setPositiveButton("Open", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        String share = etShare.getText().toString().trim();
                        if (share.isEmpty()) return;
                        new Prefs(BrowserSignInChunk.this).setShareName(host, share);
                        loadShares(host);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
        etShare.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                            && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    android.widget.Button positive =
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                    if (positive != null) positive.performClick();
                    return true;
                }
                return false;
            }
        });
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.gravity = Gravity.TOP;
            lp.y = (int) (24 * getResources().getDisplayMetrics().density);
            win.setAttributes(lp);
        }
    }

    /** Ask for a server's username/password, then list its shares with them. */
    protected void askCredentialsForServer(final String host) {
        sharesHost = host;
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(48, 24, 48, 24);
        final EditText etUser = new EditText(this);
        etUser.setHint("Username");
        // v1-tv4 (TV keyboard, photo 8334): Enter must act as NEXT, not
        // a newline. The fields were multi-line by default, so the TV
        // on-screen keyboard's return key inserted a new line instead
        // of moving on. Username Enter -> Password field.
        etUser.setSingleLine(true);
        etUser.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        final EditText etPass = new EditText(this);
        etPass.setHint("Password");
        etPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        // Password Enter -> Connect (via the editor-action listener
        // below, which clicks the dialog's positive button).
        etPass.setSingleLine(true);
        etPass.setImeOptions(EditorInfo.IME_ACTION_DONE);
        // v2.3-tv focus audit: on TV the fields get the same rounded
        // field_bg (18dp box + 3dp blue ring on focus) as the SMB
        // setup form — the default underline was invisible from the
        // couch. The phone flavour keeps the default (field_bg does
        // not exist there, so the resolve falls back to 0 = unchanged).
        int fieldBg = resolveTvDrawable("field_bg", 0);
        if (fieldBg != 0) {
            etUser.setBackgroundResource(fieldBg);
            etPass.setBackgroundResource(fieldBg);
            int fp = (int) (16 * getResources().getDisplayMetrics().density);
            etUser.setPadding(fp, 0, fp, 0);
            etPass.setPadding(fp, 0, fp, 0);
        }
        // v9: "Show password" toggle + hint — the router password
        // contains : % ) characters that are easy to mistype blind, and
        // a single wrong character is an "Access denied" with no other
        // clue. The password is still read untrimmed (see below).
        final CheckBox cbShow = new CheckBox(this);
        cbShow.setText("Show password");
        cbShow.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                int sel = etPass.getSelectionEnd();
                etPass.setInputType(InputType.TYPE_CLASS_TEXT | (isChecked
                        ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                etPass.setSelection(Math.max(0, Math.min(sel, etPass.getText().length())));
            }
        });
        TextView hint = new TextView(this);
        // v1-tv4: generic wording — the old hint named "your router's
        // USB Sharing panel", which is specific to the author's router and
        // means nothing for any other server.
        hint.setText("Type it exactly — passwords are case-sensitive.");
        hint.setTextSize(13);
        // 6.0.0 port (phone 5.3): unticked = this session only.
        final CheckBox cbRemember = new CheckBox(this);
        cbRemember.setText(R.string.smb_remember_password);
        cbRemember.setChecked(!SessionLogins.sessionOnly(host));
        cbRemember.setFocusable(true);
        layout.addView(etUser);
        layout.addView(etPass);
        layout.addView(cbShow);
        layout.addView(cbRemember);
        layout.addView(hint);
        // v1-tv4: generic wording — "(your router has a fixed one)"
        // is specific to the author's router; other servers have no fixed
        // router username, so the dialog must not say that.
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Sign in to " + host)
                .setMessage("This server needs a username and password.")
                .setView(layout)
                .setPositiveButton("Connect", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        smbUser = etUser.getText().toString().trim();
                        smbPass = etPass.getText().toString(); // never trim a password
                        SessionLogins.setRemember(host, cbRemember.isChecked());
                        // v12: remember the login NOW (see SmbSetupActivity).
                        if (!smbUser.isEmpty()) {
                            new Prefs(BrowserSignInChunk.this).saveServer(host, "", smbUser, smbPass);
                        }
                        openAfterSignIn(host);
                    }
                })
                .setNegativeButton("Guest", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        smbUser = "";
                        smbPass = "";
                        openAfterSignIn(host);
                    }
                })
                .show();
        // v1-tv4: Password Enter -> Connect. The editor-action listener
        // clicks the dialog's positive button, running exactly the
        // same code as tapping CONNECT.
        etPass.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                            && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    android.widget.Button positive =
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                    if (positive != null) positive.performClick();
                    return true;
                }
                return false;
            }
        });
        // v1-tv4: keep the dialog usable with the keyboard open — the
        // on-screen keyboard used to COVER the GUEST/CONNECT buttons
        // (photo 8328). Anchor the dialog to the top of the screen and
        // let the window pan, so the buttons stay above the keyboard.
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.gravity = Gravity.TOP;
            lp.y = (int) (24 * getResources().getDisplayMetrics().density);
            win.setAttributes(lp);
        }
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
        loading = true;
        sharePromptShown = false;
        if (btnSignIn != null) btnSignIn.setVisibility(View.GONE);
        new Thread(new Runnable() {
            @Override public void run() {
                // v12 safety net: never let a listing failure crash the app.
                // (Non-final locals — see load() above for why.)
                List<String> shares;
                String err;
                String diag;
                try {
                    shares = smb.listShares(BrowserSignInChunk.this, host, smbUser, smbPass);
                    err = smb.lastError();
                    diag = smb.lastDiagnostics();
                } catch (Throwable t) {
                    shares = new ArrayList<>();
                    err = getString(R.string.browser_listing_failed);
                    diag = "unexpected error: " + String.valueOf(t.getMessage());
                }
                final List<String> fShares = shares;
                final String fErr = err;
                final String fDiag = diag;
                final List<MediaItem> items = new ArrayList<>();
                for (String s : fShares) {
                    items.add(new MediaItem(s, "smb://" + host + "/" + s + "/", true, true, 0));
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        loading = false;
                        adapter.setItems(items);
                        playback.updateLastPlayedChip(); // shares are folders — hides the chip
                        // v2.4-phone: in pick mode the shares list is
                        // not a folder — "Copy here" stays disabled.
                        if (pickMode) updateCopyHereButton();
                        emptyView.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                        if (!items.isEmpty()) {
                            // v5: credentials proved good — save them now.
                            // (Guest success saves nothing — saveServer
                            // skips empty usernames.)
                            guestFirstAttempt = false;
                            new Prefs(BrowserSignInChunk.this).saveServer(host, "", smbUser, smbPass);
                        }
                        if (items.isEmpty() && fErr != null && !fErr.isEmpty()) {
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
                                    new Prefs(BrowserSignInChunk.this).removeServer(host);
                                }
                                askCredentialsForServer(host);
                            }
                            // v2.5.4: the server answered but listed no
                            // shares and no share name is saved for it
                            // (needsCreds is false here — credentials
                            // WERE tried, so this is not a sign-in
                            // problem). Offer a share-name field once:
                            // the name is saved and the listing retries
                            // with it. Never guessed, never hardcoded.
                            if (!needsCreds && smb.lastNeedsShareName() && !sharePromptShown) {
                                sharePromptShown = true;
                                askShareNameForServer(host);
                            }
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
