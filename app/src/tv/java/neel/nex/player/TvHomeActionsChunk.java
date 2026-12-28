package neel.nex.player;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Environment;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.leanback.app.BrowseSupportFragment;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.HeaderItem;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.OnItemViewClickedListener;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.Row;
import androidx.leanback.widget.RowPresenter;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * TV home — Leanback BrowseSupportFragment, D-pad only.
 *
 * Rows (TV layout kept; phone sections fitted as Leanback rows):
 *   Continue watching — in-progress videos, newest first.
 *   Favorite — pinned folders in pin order, a horizontally
 *     scrolling row (hidden when nothing is pinned — no
 *     placeholder). The heading is a plain label: Neel cut the
 *     phone's heading-click-opens-panel on TV, so it opens nothing.
 *   Browsing — Internal memory, Local Network, Add a new server,
 *     All Videos (moved here from the old Video row, 2.5.8), USB
 *   Browsing row's All Videos opens the real flat list, not the
 *     internal folder.
 *   Recently added — newest local videos.
 *   Other    — Settings, About (red dot when an update waits)
 * The old "Video" row is gone (its two cards moved out).
 * v1.0-tv5: Streams is GONE (the author, 7 Dec 2026 — "delete that totally,
 * it doesn't work, nor i need either"). StreamsActivity is deleted too,
 * so there is no orphaned route to it.
 *
 * Every card is reachable by D-pad (arrows + OK + Back); the focused card
 * always shows a blue ring (tv_card_bg). Click actions reuse the exact
 * same intents as HomeActivity — the browsing, SMB setup, player and
 * Settings screens are the shared ones, so nothing about SMB, favorites,
 * resume or badges is reimplemented here.
 * TV stays clean: no frost, no blur — the page is the flat nex_bg surface.
 */
/** Chunk of TvHomeFragment. Behaviour-identical split. */
abstract class TvHomeActionsChunk extends TvHomeRowsChunk {
    protected void refreshUsbCard() {
        if (!isAdded() || browseAdapter == null) return;
        List<UsbStorageMonitor.UsbVolume> vols =
                UsbStorageMonitor.listVolumes(requireContext());
        List<String> paths = new ArrayList<>();
        for (UsbStorageMonitor.UsbVolume v : vols) paths.add(v.path);
        boolean dlnaOn = prefs != null && prefs.dlnaEnabled();
        if (paths.equals(usbCardPaths) && dlnaOn == browseDlnaShown) return;
        usbCardPaths = paths;
        browseDlnaShown = dlnaOn;
        browseAdapter.clear();
        browseAdapter.add(new TvCard("Internal memory", "Videos on this TV",
                R.drawable.ic_folder, new Runnable() {
                    @Override public void run() { openInternal(); }
                }));
        browseAdapter.add(new TvCard("Local Network", "SMB servers on your network",
                R.drawable.ic_server, new Runnable() {
                    @Override public void run() { openLocal(); }
                }));
        if (dlnaOn) {
            // 6.0.0: DLNA entry, only while the Settings toggle is on.
            browseAdapter.add(new TvCard(getString(R.string.dlna_title),
                    getString(R.string.dlna_card_sub),
                    R.drawable.ic_server, new Runnable() {
                        @Override public void run() { openDlna(); }
                    }));
        }
        browseAdapter.add(new TvCard("Add a new server", "Set up SMB User Mode",
                R.drawable.ic_add, new Runnable() {
                    @Override public void run() {
                        startActivity(new Intent(requireContext(), SmbSetupActivity.class));
                    }
                }));
        browseAdapter.add(allVideosCard);
        for (final UsbStorageMonitor.UsbVolume v : vols) {
            browseAdapter.add(new TvCard("USB storage", v.label,
                    R.drawable.ic_usb, new Runnable() {
                        @Override public void run() { openUsb(v); }
                    }));
        }
    }

    /** v2.0: open a USB volume in the same folder browser as
     *  Internal memory (MODE_INTERNAL on a file path) — same
     *  listing, badges, resume, favourites and player. */
    protected void openUsb(UsbStorageMonitor.UsbVolume vol) {
        Intent i = new Intent(requireContext(), BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        i.putExtra(BrowserActivity.EXTRA_URI, vol.path);
        i.putExtra(BrowserActivity.EXTRA_TITLE, vol.label);
        startActivity(i);
    }

    /** v3.0-tv: All Videos is a REAL flat list now (phone 2.5.8) —
     *  every local video, newest first — not the internal folder.
     *  Same source as the home count (internal storage only, never
     *  SMB). Search is the magnifier in the browser header. */
    protected void openAllVideos() {
        Intent i = new Intent(requireContext(), BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_ALL_VIDEOS);
        i.putExtra(BrowserActivity.EXTRA_URI,
                Environment.getExternalStorageDirectory().getAbsolutePath());
        i.putExtra(BrowserActivity.EXTRA_TITLE, "All Videos");
        startActivity(i);
    }

    protected void openInternal() {
        Intent i = new Intent(requireContext(), BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        i.putExtra(BrowserActivity.EXTRA_URI,
                Environment.getExternalStorageDirectory().getAbsolutePath());
        i.putExtra(BrowserActivity.EXTRA_TITLE, "Internal memory");
        startActivity(i);
    }

    /** 6.0.0: DLNA server list in the shared browser (MODE_DLNA). */
    protected void openDlna() {
        Intent i = new Intent(requireContext(), BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_DLNA);
        i.putExtra(BrowserActivity.EXTRA_URI, DlnaClient.ROOT_URI);
        i.putExtra(BrowserActivity.EXTRA_TITLE, getString(R.string.dlna_title));
        startActivity(i);
    }

    protected void openLocal() {
        Intent i = new Intent(requireContext(), BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_LOCAL);
        i.putExtra(BrowserActivity.EXTRA_TITLE, "Local Network");
        startActivity(i);
    }

    /** v3.0-tv: rebuild the Favorite row from the pinned folders,
     *  in PIN order (phone 3.2: first pinned first, no sorting —
     *  the list IS the order). Only rebuilds when the list actually
     *  changed, so the D-pad focus is not disturbed by a no-op
     *  refresh on every resume (same pattern as refreshUsbCard).
     *  The row is added to the home only while something is pinned
     *  — empty means no row at all, no placeholder. Cards are icon
     *  + name only (phone 2.5.9: no "Folder" subtitle — the
     *  presenter hides the empty subtitle line, see
     *  TvCardPresenter). Cards keep their current look; the
     *  selector is the same 18dp ring as every other row. */
    protected void refreshFavoriteRow() {
        if (!isAdded() || rowsAdapter == null || favRowAdapter == null) return;
        List<String> entries = new ArrayList<>();
        for (String e : prefs.favorites()) {
            String uri = Prefs.favoriteUri(e);
            if (prefs.hiddenFoldersPrivate() && HiddenPaths.isHidden(uri)) continue;
            entries.add(e);
        }
        if (entries.equals(favRowEntries)) return;
        favRowEntries = new ArrayList<>(entries);
        favRowAdapter.clear();
        for (String e : entries) {
            final String entry = e;
            String label = Prefs.favoriteLabel(entry);
            favRowAdapter.add(new TvCard(MediaItem.shortName(label), "",
                    R.drawable.ic_folder, new Runnable() {
                        @Override public void run() { openFavorite(entry); }
                    }));
        }
        boolean hasRow = false;
        for (int i = 0; i < rowsAdapter.size(); i++) {
            if (rowsAdapter.get(i) == favRow) { hasRow = true; break; }
        }
        if (!entries.isEmpty() && !hasRow) {
            rowsAdapter.add(0, favRow);
        } else if (entries.isEmpty() && hasRow) {
            rowsAdapter.remove(favRow);
        }
    }

    /** v3.0-tv: the favourites chooser. No favourites -> hint toast;
     *  one -> open it; several -> pick from a list. (Same flow as
     *  HomeActivity.openFavoriteCard.)
     *  NOTE: after the 3.0 home rework nothing on home opens this
     *  popup any more — the old Favorite card is gone and the
     *  Favorite heading is a plain label (Neel's cut: the heading
     *  click = panel feature is NOT on TV). The popup code stays
     *  intact and working for any future caller; the horizontal row
     *  is the favourites UI on TV now (D-pad to a card, OK opens it).
     *  v1.8: the chooser is no longer the grey AlertDialog list — it is a
     *  custom Dialog that looks like the rest of NexPlayer (white tv_card,
     *  blue star title, tv_card_bg rows with the blue focus ring, blue
     *  primary CANCEL). Behaviour is identical: same list, tap opens,
     *  CANCEL / Back dismisses.
     *  v1.9: the v1.8 rows were a ListView and could never be reached by
     *  D-pad (only CANCEL was selectable) — the rows are now real
     *  focusable views with an explicit focus chain (see below). */
    protected void openFavoriteCard() {
        // v3.0-tv: favourites are an ordered list now (phone 3.2) —
        // pin order, first pinned first. prefs.favorites() returns a
        // fresh list each call, in that order; no sorting anywhere.
        final List<String> entries = prefs.favorites();
        if (entries.isEmpty()) {
            Toast.makeText(requireContext(),
                    "No favourites yet — press the star on a folder to pin it",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (entries.size() == 1) {
            openFavorite(entries.get(0));
            return;
        }
        final String[] names = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            names[i] = MediaItem.shortName(Prefs.favoriteLabel(entries.get(i)));
        }
        final Dialog dialog = new Dialog(requireContext());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_favorites);
        dialog.setCancelable(true);
        if (dialog.getWindow() != null) {
            // Transparent window so the dialog's own rounded white card
            // is the visible shape — no grey system frame behind it.
            dialog.getWindow().setBackgroundDrawable(
                    new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        // v1.9: rows are real focusable views in a LinearLayout, NOT a
        // ListView (v1.8 regression: ListView selection sets
        // state_selected, tv_card_bg only answers state_focused, and
        // focus never landed on a row — only CANCEL was reachable).
        // Explicit focus chain: row -> row -> CANCEL; first row takes
        // focus when the dialog opens; OK on a row opens it.
        LinearLayout list = dialog.findViewById(R.id.favList);
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        View firstRow = null;
        View prevRow = null;
        for (int i = 0; i < names.length; i++) {
            final int position = i;
            TextView row = (TextView) inflater.inflate(
                    R.layout.dialog_favorite_row, list, false);
            row.setText(names[i]);
            row.setId(View.generateViewId());
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dialog.dismiss();
                    openFavorite(entries.get(position));
                }
            });
            if (prevRow != null) {
                prevRow.setNextFocusDownId(row.getId());
                row.setNextFocusUpId(prevRow.getId());
            } else {
                firstRow = row;
            }
            list.addView(row);
            prevRow = row;
        }
        Button cancel = dialog.findViewById(R.id.favCancel);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        });
        if (prevRow != null) {
            prevRow.setNextFocusDownId(cancel.getId());
            cancel.setNextFocusUpId(prevRow.getId());
        }
        dialog.show();
        // v3.0-tv (phone 3.1 scroll fix, TV port): the list lives in
        // a ScrollView now (#favScroll), but the dialog window is
        // WRAP_CONTENT, so with many favourites it would still grow
        // past the screen and push CANCEL off the bottom (the phone
        // 3.0 bug: 12 rows filled the screen, CANCEL vanished, no
        // scroll). After the first layout, if the dialog is taller
        // than 80% of the screen, shrink ONLY the ScrollView to what
        // is left after the fixed header + CANCEL, so the list
        // scrolls inside it and CANCEL stays pinned at the bottom.
        // Short lists are untouched — the dialog stays wrap_content,
        // no empty space.
        final View scroll = dialog.findViewById(R.id.favScroll);
        if (scroll != null) {
            scroll.post(new Runnable() {
                @Override public void run() {
                    if (!dialog.isShowing() || dialog.getWindow() == null) return;
                    android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
                    requireActivity().getWindowManager().getDefaultDisplay().getMetrics(dm);
                    int maxH = (int) (dm.heightPixels * 0.8);
                    int dialogH = dialog.getWindow().getDecorView().getHeight();
                    if (dialogH > maxH) {
                        int chrome = dialogH - scroll.getHeight();
                        ViewGroup.LayoutParams lp = scroll.getLayoutParams();
                        lp.height = Math.max(0, maxH - chrome);
                        scroll.setLayoutParams(lp);
                    }
                }
            });
        }
        // D-pad lands on the first favourite straight away.
        if (firstRow != null) {
            final View row0 = firstRow;
            row0.post(new Runnable() {
                @Override public void run() { row0.requestFocus(); }
            });
        }
    }

    protected void openFavorite(String entry) {
        String label = Prefs.favoriteLabel(entry);
        String uri = Prefs.favoriteUri(entry);
        Intent i = new Intent(requireContext(), BrowserActivity.class);
        if (uri.startsWith("smb://")) {
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_SMB);
            // M12: known-different network = saved login not
            // attached to this tap; sign-in decides instead.
            boolean knownDifferent = SecUtil.identityKnownDifferent(
                    requireContext(), SmbClient.hostOf(uri));
            if (!knownDifferent) {
                SecUtil.armIdentityRecord(SmbClient.hostOf(uri));
            }
            String[] creds = knownDifferent ? null
                    : prefs.credsFor(SmbClient.hostOf(uri));
            if (creds != null) {
                i.putExtra(BrowserActivity.EXTRA_SMB_USER, creds[0]);
                i.putExtra(BrowserActivity.EXTRA_SMB_PASS, creds[1]);
            }
        } else {
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_INTERNAL);
        }
        i.putExtra(BrowserActivity.EXTRA_URI, uri);
        i.putExtra(BrowserActivity.EXTRA_TITLE, label);
        startActivity(i);
    }

    /** All Videos count + Recently added from the same index the
     *  flat list uses (privacy-aware), off the UI thread. */
    protected void countVideos() {
        new Thread(new Runnable() {
            @Override public void run() {
                List<MediaItem> all;
                try {
                    all = VideoIndex.allVideos(requireContext());
                } catch (Exception e) {
                    all = new ArrayList<>();
                }
                final List<MediaItem> fAll = all;
                if (!isAdded()) return;
                requireActivity().runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!isAdded()) return;
                        allVideosCard.subtitle = fAll.size() + " videos";
                        if (browseAdapter != null) {
                            browseAdapter.notifyItemRangeChanged(3, 1);
                        }
                        refreshRecentRow(fAll);
                        refreshUpdateBadge();
                    }
                });
            }
        }).start();
    }
}
