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
public class BrowserActivity extends BrowserSignInChunk {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        smb = new SmbClient(this);
        ThemeHelper.apply(this);
        setContentView(R.layout.activity_browser);
        Intent intent = getIntent();
        mode = intent.getIntExtra(EXTRA_MODE, MODE_INTERNAL);
        autoplayPending = savedInstanceState == null
                && intent.getBooleanExtra(EXTRA_AUTOPLAY, false);
        playUriPending = savedInstanceState == null
                ? intent.getStringExtra(EXTRA_PLAY_URI) : null;
        pickMove = intent.getBooleanExtra(EXTRA_PICK_MOVE, false);
        pickSummary = intent.getStringExtra(EXTRA_PICK_SUMMARY);
        currentUri = intent.getStringExtra(EXTRA_URI);
        String title = intent.getStringExtra(EXTRA_TITLE);
        smbUser = intent.getStringExtra(EXTRA_SMB_USER);
        smbPass = intent.getStringExtra(EXTRA_SMB_PASS);
        if (smbUser == null) smbUser = "";
        if (smbPass == null) smbPass = "";

        ((TextView) findViewById(R.id.tvTitle)).setText(title == null ? "" : title);
        listView = findViewById(R.id.mediaList);
        emptyView = findViewById(R.id.emptyView);

        history = new HistoryStore(this);
        itemSource = new ItemSource(this);
        selection = new SelectionManager(this);
        searchFilter = new SearchFilter(this);
        restoreBrowserState(savedInstanceState); // D5
        playback = new PlaybackLauncher(this);
        thumbs = new ThumbnailLoader(this);
        adapter = new MediaAdapter(history, thumbs, new MediaAdapter.Listener() {
            @Override public void onClick(MediaItem item) { playback.onItemClick(item); }
            @Override public void onLongClick(MediaItem item) { onItemLongClick(item); }
            @Override public void onMore(MediaItem item) { itemMenu.show(item); }
            @Override public boolean hasMore(MediaItem item) { return itemMenu.hasMenu(item); }
        });
        itemMenu = new ItemMenu(this);
        adapter.setSmbCreds(smbUser, smbPass);
        listView.setLayoutManager(new LinearLayoutManager(this));
        listView.setAdapter(adapter);
        // v1-tv3 (TV only): the list must never animate its rows while
        // the user navigates — the DefaultItemAnimator's change
        // animations (rebinds from the async badge/resolution updates)
        // are what made rows ghost and overlap on TV. No animator, and
        // a fixed size so the list never re-measures mid-navigation.
        if (TvUtil.isTelevision(this)) {
            listView.setItemAnimator(null);
            listView.setHasFixedSize(true);
            // Scroll fluency: keep a screenful of rows cached
            // either side of the focus so D-pad travel never waits on
            // a fresh bind, and never draw the overscroll glow.
            listView.setItemViewCacheSize(12);
            listView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        }
        playback.bindLastPlayedChip(findViewById(R.id.lastPlayedChip));
        bindSortButton();
        searchFilter.bindChips();
        btnSignIn = findViewById(R.id.btnSignIn);
        if (btnSignIn != null) {
            // v1.0-tv6 (Bug 1): key icon + "SIGN IN" as one centred unit
            // (was drawableStart: icon pinned to the far left edge).
            TvUtil.setKeyIconText(btnSignIn);
            btnSignIn.setVisibility(View.GONE);
            btnSignIn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    // v15: sharesHost is empty when we are inside a
                    // folder (not at a server root) — fall back to the
                    // current folder's host, or the button does nothing.
                    String host = !sharesHost.isEmpty()
                            ? sharesHost : SmbClient.hostOf(currentUri);
                    if (host != null && !host.isEmpty()) askCredentialsForServer(host);
                }
            });
        }
        btnDetails = findViewById(R.id.btnDetails);
        if (btnDetails != null) {
            btnDetails.setVisibility(View.GONE);
            btnDetails.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (lastErrorDetails == null || lastErrorDetails.isEmpty()) return;
                    new AlertDialog.Builder(BrowserActivity.this)
                            .setTitle(R.string.browser_details_title)
                            .setMessage(lastErrorDetails)
                            .setPositiveButton(android.R.string.ok, null)
                            .setNeutralButton(R.string.browser_details_copy,
                                    new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int which) {
                                    ClipboardManager cm = (ClipboardManager)
                                            getSystemService(Context.CLIPBOARD_SERVICE);
                                    if (cm != null) cm.setPrimaryClip(
                                            SecUtil.sensitiveClip("NexPlayer diagnostics",
                                                    lastErrorDetails));
                                    Toast.makeText(BrowserActivity.this,
                                            R.string.browser_details_copied,
                                            Toast.LENGTH_SHORT).show();
                                }
                            })
                            .show();
                }
            });
        }
        // v11 fix 5c: live progress while a listing runs.
        smb.setProgressListener(new SmbClient.ProgressListener() {
            @Override public void onProgress(final String step) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (loading && emptyView != null) {
                            emptyView.setVisibility(View.VISIBLE);
                            emptyView.setText(step);
                        }
                    }
                });
            }
        });

        findViewById(R.id.btnBack).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // v2.5-phone: in selection mode Back leaves selection
                // first — it must never close the folder with items
                // still selected.
                if (selection.selectionMode) { selection.exitSelectionMode(); return; }
                // v2.4-phone: in pick mode Back walks UP one folder
                // level (or cancels at the root) instead of leaving.
                if (pickMode) { onPickBack(); return; }
                finish();
            }
        });
        findViewById(R.id.btnViewMode).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleViewMode(); }
        });
        findViewById(R.id.btnPin).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { togglePin(); }
        });
        // v3.0-tv: All Videos search. The pin button makes no
        // sense on a flat list (there is no folder to pin), so it
        // is hidden here and the search button takes its place in
        // the header. Tapping search reveals the field; typing
        // filters the list by filename live. TV: the button and
        // the field are the same 56dp ?attr/cardBg header tiles
        // as the other TV header buttons (see the tv layout),
        // and focusing the field opens the TV on-screen keyboard.
        if (mode == MODE_DLNA) {
            // 6.0.0: DLNA folders are not pinnable (server URIs are
            // session discoveries, not stable favourites).
            findViewById(R.id.btnPin).setVisibility(View.GONE);
        }
        if (mode == MODE_ALL_VIDEOS) {
            findViewById(R.id.btnPin).setVisibility(View.GONE);
            findViewById(R.id.btnSearch).setVisibility(View.VISIBLE);
            findViewById(R.id.btnSearch).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { searchFilter.toggleSearchRow(); }
            });
            final android.widget.EditText etSearch = findViewById(R.id.etSearch);
            etSearch.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
                @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
                @Override public void afterTextChanged(Editable s) {
                    searchFilter.setQuery(s == null ? "" : s.toString());
                }
            });
            etSearch.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                    if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                        searchFilter.hideKeyboard();
                        return true;
                    }
                    return false;
                }
            });
            findViewById(R.id.btnSearchClear).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { etSearch.setText(""); }
            });
        }
        // v2.5-phone: the multi-select bar — X leaves selection,
        // Select all toggles the whole folder, Delete / Copy act on
        // the whole selection. Hidden unless selection mode is on.
        findViewById(R.id.btnSelClose).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selection.exitSelectionMode(); }
        });
        findViewById(R.id.btnSelAll).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selection.toggleSelectAll(); }
        });
        findViewById(R.id.btnSelDelete).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selection.deleteSelection(); }
        });
        findViewById(R.id.btnSelCopy).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selection.copySelection(); }
        });
        // v3.3.1-tv: selection side panel — TV ONLY. These views
        // exist only in the tv browser layout; on the phone layout
        // findViewById returns null and this whole block is skipped,
        // so the phone is untouched. Same four actions as the top
        // bar's buttons (which never show on TV now — see
        // updateSelectionBar). D-pad Left anywhere on the panel
        // returns focus to the file list; D-pad Right from a list
        // row jumps onto the panel (list mode only — in grid mode
        // Right moves across columns, and the panel is reached from
        // the rightmost column by the default focus search).
        // Unhandled row keys bubble up to the RecyclerView, which is
        // why the Right jump lives on listView's key listener.
        if (findViewById(R.id.sidePanel) != null) {
            findViewById(R.id.sideSelClose).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selection.exitSelectionMode(); }
            });
            findViewById(R.id.sideSelAll).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selection.toggleSelectAll(); }
            });
            findViewById(R.id.sideSelDelete).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selection.deleteSelection(); }
            });
            findViewById(R.id.sideSelCopy).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selection.copySelection(); }
            });
            View sideMove = findViewById(R.id.sideSelMove);
            if (sideMove != null) sideMove.setOnClickListener(
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { selection.moveSelection(); }
                    });
            View sideWatched = findViewById(R.id.sideSelWatched);
            if (sideWatched != null) sideWatched.setOnClickListener(
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { selection.watchedSelection(); }
                    });
            findViewById(R.id.sidePanel).setOnKeyListener(new android.view.View.OnKeyListener() {
                @Override public boolean onKey(View v, int keyCode, android.view.KeyEvent e) {
                    if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT
                            && e.getAction() == android.view.KeyEvent.ACTION_DOWN
                            && listView != null) {
                        listView.requestFocus();
                        return true;
                    }
                    return false;
                }
            });
            listView.setOnKeyListener(new android.view.View.OnKeyListener() {
                @Override public boolean onKey(View v, int keyCode, android.view.KeyEvent e) {
                    if (!selection.selectionMode) return false;
                    if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                            && e.getAction() == android.view.KeyEvent.ACTION_DOWN
                            && adapter != null
                            && adapter.getMode() == MediaAdapter.MODE_LIST) {
                        android.view.View all = findViewById(R.id.sideSelAll);
                        if (all != null && all.getVisibility() == View.VISIBLE) {
                            all.requestFocus();
                            return true;
                        }
                    }
                    return false;
                }
            });
        }
        // v2.4-phone: pick mode — the destination picker for a copy.
        // No view-mode / pin / Last-played chip here (this is not a
        // media folder); the "Copy here" button returns the current
        // folder as the destination. The root shows the three
        // storages instead of a real listing.
        pickMode = intent.getBooleanExtra(EXTRA_PICK_MODE, false);
        if (pickMode) {
            if (savedInstanceState == null) {
                pickRoot = PICK_ROOT_URI.equals(currentUri);
            }
            findViewById(R.id.btnViewMode).setVisibility(View.GONE);
            findViewById(R.id.btnPin).setVisibility(View.GONE);
            View sortBtn = findViewById(R.id.btnSort);
            if (sortBtn != null) sortBtn.setVisibility(View.GONE);
            View chips = findViewById(R.id.filterChips);
            if (chips != null) chips.setVisibility(View.GONE);
            playback.hideLastPlayedChip();
            // v2.4-tv: on TV the button lives in the fixed pick bar
            // under the header (R.id.pickBar) — always visible in
            // the picker, never scrolled past. The phone layout has
            // no pick bar, so there the button itself is shown.
            android.view.View pickBar = findViewById(R.id.pickBar);
            android.widget.Button btnCopyHere = findViewById(R.id.btnCopyHere);
            if (pickBar != null) {
                pickBar.setVisibility(View.VISIBLE);
            } else if (btnCopyHere != null) {
                btnCopyHere.setVisibility(View.VISIBLE);
            }
            if (btnCopyHere != null) {
                btnCopyHere.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { onPickConfirm(); }
                });
            }
            if (pickRoot) {
                ((TextView) findViewById(R.id.tvTitle))
                        .setText(R.string.copy_pick_title);
            }
        }
        if (selection != null && selection.selectionMode && adapter != null) {
            adapter.setSelectedUris(selection.selectedUris);
            selection.updateSelectionBar();
        }
        updatePinButton();
        if (pickMode) updateCopyHereButton();
        load();
    }

}
