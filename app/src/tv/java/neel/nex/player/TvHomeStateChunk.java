package neel.nex.player;

import android.content.BroadcastReceiver;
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
abstract class TvHomeStateChunk extends BrowseSupportFragment {
    // Cross-chunk declarations (implemented in later chunks).
    protected abstract void refreshUpdateBadge();
    protected abstract void setRowVisible(ListRow row, boolean visible, int preferredIndex);
    protected abstract void refreshContinueRow();
    protected abstract void refreshRecentRow(List<MediaItem> all);
    protected abstract String durationLabel(long ms);
    protected abstract void openAndPlay(String uri);
    protected abstract void refreshUsbCard();
    protected abstract void openUsb(UsbStorageMonitor.UsbVolume vol);
    protected abstract void openAllVideos();
    protected abstract void openInternal();
    protected abstract void openLocal();
    protected abstract void refreshFavoriteRow();
    protected abstract void openFavoriteCard();
    protected abstract void openFavorite(String entry);
    protected abstract void countVideos();


    // Leanback 1.0.0 API note (verified by decompiling the AAR):
    // there is NO setFocusZoomFactor() and NO FocusZoom constants
    // class in 1.0.0 — the zoom factor is constructor-only, and the
    // no-arg constructor passes 2 (MEDIUM). TvListRowPresenter passes
    // 0 = NONE (no scaling), which is what the rows use (tv3).
    protected Prefs prefs;
    protected ArrayObjectAdapter rowsAdapter;
    protected ArrayObjectAdapter favRowAdapter;
    protected ListRow favRow;
    /** v3.0-tv: the "label|uri" entries currently shown in the
     *  Favorite row, in pin order — the row is only rebuilt when
     *  this list actually changes (same pattern as the USB card),
     *  so Leanback keeps the D-pad focus where it was. */
    protected List<String> favRowEntries = new ArrayList<>();
    protected ArrayObjectAdapter browseAdapter;
    protected ArrayObjectAdapter continueRowAdapter;
    protected ListRow continueRow;
    protected List<String> continueKeys = new ArrayList<>();
    protected ArrayObjectAdapter recentRowAdapter;
    protected ListRow recentRow;
    protected List<String> recentKeys = new ArrayList<>();
    protected ArrayObjectAdapter otherAdapter;
    protected TvCard settingsCard;
    protected TvCard aboutCard;
    protected long seenCacheGeneration = -1;
    protected boolean updateCheckStarted = false;
    protected TvCard allVideosCard;
    /** v2.0: USB volumes currently shown as cards, by mount path —
     *  the Browsing row is only rebuilt when this set actually
     *  changes, so Leanback keeps the D-pad focus where it was. */
    protected List<String> usbCardPaths = new ArrayList<>();
    /** 6.0.0: whether the Browsing row currently carries the DLNA
     *  card — part of the rebuild key, so toggling DLNA in Settings
     *  rebuilds the row on return even when USB state is unchanged. */
    protected boolean browseDlnaShown = false;
    /** v2.0: USB mount/unmount monitor (VLC ExternalMonitor
     *  pattern: register on start, unregister on stop). */
    protected BroadcastReceiver usbReceiver;

}
