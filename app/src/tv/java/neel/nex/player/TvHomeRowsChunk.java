package neel.nex.player;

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

import androidx.core.content.ContextCompat;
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
abstract class TvHomeRowsChunk extends TvHomeStateChunk {
    @Override public void onStart() {
        super.onStart();
        // v2.0: live USB card — plug a drive in and the card appears,
        // unplug it and the card goes away (VLC ExternalMonitor
        // lifecycle: register on start, unregister on stop).
        usbReceiver = UsbStorageMonitor.register(requireContext(),
                new UsbStorageMonitor.Listener() {
                    @Override public void onVolumesChanged(
                            List<UsbStorageMonitor.UsbVolume> volumes) {
                        refreshUsbCard();
                    }
                });
    }

    @Override public void onStop() {
        super.onStop();
        UsbStorageMonitor.unregister(requireContext(), usbReceiver);
        usbReceiver = null;
    }

    @Override public void onResume() {
        super.onResume();
        if (!updateCheckStarted) {
            updateCheckStarted = true;
            UpdateChecker.maybeDailyCheck(requireContext());
        }
        long gen = HomeActivity.cacheGeneration();
        if (gen != seenCacheGeneration) {
            seenCacheGeneration = gen;
            favRowEntries = new ArrayList<>();
            continueKeys = new ArrayList<>();
            recentKeys = new ArrayList<>();
        }
        refreshFavoriteRow();
        refreshContinueRow();
        refreshUsbCard();
        refreshUpdateBadge();
        countVideos();
    }

    protected void refreshUpdateBadge() {
        if (settingsCard == null || otherAdapter == null) return;
        boolean waiting = UpdateChecker.updateWaiting(requireContext());
        if (settingsCard.badge != waiting || aboutCard.badge != waiting) {
            settingsCard.badge = waiting;
            aboutCard.badge = waiting;
            otherAdapter.notifyItemRangeChanged(0, otherAdapter.size());
        }
    }

    protected void setRowVisible(ListRow row, boolean visible, int preferredIndex) {
        int at = -1;
        for (int i = 0; i < rowsAdapter.size(); i++) {
            if (rowsAdapter.get(i) == row) { at = i; break; }
        }
        if (visible && at < 0) {
            rowsAdapter.add(Math.min(preferredIndex, rowsAdapter.size()), row);
        } else if (!visible && at >= 0) {
            rowsAdapter.remove(row);
        }
    }

    protected void refreshContinueRow() {
        if (!isAdded() || rowsAdapter == null || continueRowAdapter == null) return;
        List<Object[]> candidates = prefs.historyEnabled()
                ? new HistoryStore(requireContext()).inProgressVideos()
                : new ArrayList<Object[]>();
        List<Object[]> shown = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        for (Object[] e : candidates) {
            if (shown.size() >= 12) break;
            String uri = (String) e[0];
            if (uri == null) continue;
            if (!uri.startsWith("smb://") && !new File(uri).isFile()) continue;
            shown.add(e);
            keys.add(uri + "|" + e[1] + "|" + e[2]);
        }
        if (!keys.equals(continueKeys)) {
            continueKeys = keys;
            continueRowAdapter.clear();
            for (Object[] e : shown) {
                final String uri = (String) e[0];
                long pos = (Long) e[1], dur = (Long) e[2];
                String name = new MediaItem(lastSegment(uri), uri, false,
                        uri.startsWith("smb://"), 0).displayName();
                long leftMin = dur > pos ? Math.max(1, (dur - pos) / 60000) : 1;
                continueRowAdapter.add(new TvCard(name,
                        getString(R.string.home_min_left, (int) leftMin),
                        R.drawable.ic_video, new Runnable() {
                            @Override public void run() { openAndPlay(uri); }
                        }));
            }
        }
        setRowVisible(continueRow, !shown.isEmpty(), 0);
    }

    protected void refreshRecentRow(List<MediaItem> all) {
        if (!isAdded() || rowsAdapter == null || recentRowAdapter == null) return;
        List<MediaItem> recent = new ArrayList<>();
        if (prefs.homeRecentEnabled()) {
            for (MediaItem it : all) {
                if (recent.size() >= 12) break;
                recent.add(it);
            }
        }
        List<String> keys = new ArrayList<>();
        for (MediaItem it : recent) keys.add(it.uri);
        if (!keys.equals(recentKeys)) {
            recentKeys = keys;
            recentRowAdapter.clear();
            HistoryStore history = new HistoryStore(requireContext());
            for (final MediaItem it : recent) {
                String sub = lastSegment(parentOf(it.uri));
                long dur = history.durationMs(it.uri);
                if (dur > 0) sub += " \u00B7 " + durationLabel(dur);
                recentRowAdapter.add(new TvCard(it.displayName(), sub,
                        R.drawable.ic_video, new Runnable() {
                            @Override public void run() { openAndPlay(it.uri); }
                        }));
            }
        }
        int otherAt = rowsAdapter.size();
        for (int i = 0; i < rowsAdapter.size(); i++) {
            Object row = rowsAdapter.get(i);
            if (row instanceof ListRow
                    && "Other".equals(((ListRow) row).getHeaderItem().getName())) {
                otherAt = i;
                break;
            }
        }
        setRowVisible(recentRow, !recent.isEmpty(), otherAt);
    }

    protected String durationLabel(long ms) {
        long min = Math.max(1, ms / 60000);
        if (min < 60) return getString(R.string.row_minutes, (int) min);
        return getString(R.string.row_hours_minutes,
                (int) (min / 60), (int) (min % 60));
    }

    protected static String parentOf(String uri) {
        boolean smb = uri.startsWith("smb://");
        String u = uri.endsWith("/") ? uri.substring(0, uri.length() - 1) : uri;
        int i = u.lastIndexOf('/');
        if (i <= 0) return u;
        return smb ? u.substring(0, i + 1) : u.substring(0, i);
    }

    protected static String lastSegment(String uri) {
        String u = uri.endsWith("/") ? uri.substring(0, uri.length() - 1) : uri;
        String seg = u.substring(u.lastIndexOf('/') + 1);
        if (uri.startsWith("smb://")) {
            try {
                seg = java.net.URLDecoder.decode(
                        seg.replace("+", "%2B"), "UTF-8");
            } catch (Exception ignored) {}
        }
        return seg;
    }

    protected void openAndPlay(String uri) {
        String folder = parentOf(uri);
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
        i.putExtra(BrowserActivity.EXTRA_URI, folder);
        i.putExtra(BrowserActivity.EXTRA_TITLE, lastSegment(folder));
        i.putExtra(BrowserActivity.EXTRA_PLAY_URI, uri);
        startActivity(i);
    }

    /** v2.0: rebuild the Browsing row with one "USB storage" card
     *  per mounted removable volume — and NO card at all when no
     *  USB/OTG volume is connected. Only rebuilds when the set of
     *  mount paths actually changed, so the D-pad focus is not
     *  disturbed by a no-op refresh on every resume.
     *  v3.0-tv: All Videos sits at index 3 in this rebuild too
     *  (after Add server, before the USB cards) — the rebuild must
     *  never drop it. */
}
