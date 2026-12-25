package neel.nex.player;

import android.content.BroadcastReceiver;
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
/** Chunk of BrowserActivity — Browser state and cross-chunk declarations. Behaviour-identical split. */
abstract class BrowserStateChunk extends AppCompatActivity {
    // Cross-chunk declarations (implemented in later chunks).
    protected abstract void onUsbVolumesChanged();
    protected abstract void syncAdapterCreds();
    protected abstract void toggleViewMode();
    protected abstract void togglePin();
    protected abstract void updatePinButton();
    protected abstract void onItemLongClick(MediaItem item);
    protected abstract void showItemOptionsDialog(MediaItem item);
    protected abstract int resolveTvDrawable(String name, int fallbackRes);
    protected abstract void focusRowFor(MediaItem item);
    protected abstract void onPickItemClick(MediaItem item);
    protected abstract void pushPickNav();
    protected abstract void onPickBack();
    protected abstract void onPickConfirm();
    protected abstract boolean isPickFolder();
    protected abstract void updateCopyHereButton();
    protected abstract void updatePickTitle();
    protected abstract String pickFolderTitle();
    protected abstract void load();
    protected abstract void autoplayFirst(List<MediaItem> items);
    protected abstract void updateSortButtonLabel();
    protected abstract void bindSortButton();
    protected abstract void askShareNameForServer(String host);
    protected abstract void askCredentialsForServer(String host);
    protected abstract void openAfterSignIn(String host);
    protected abstract void loadShares(String host);
    protected abstract void showListingError(String shortText, String details, boolean showSignInHint);

    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_URI = "uri";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_SMB_USER = "smb_user";
    public static final String EXTRA_SMB_PASS = "smb_pass";
    public static final String EXTRA_AUTOPLAY = "autoplay";
    public static final String EXTRA_PLAY_URI = "play_uri";
    public static final String EXTRA_PICK_SUMMARY = "pick_summary";
    public static final String EXTRA_PICK_MOVE = "pick_move";
    /** v2.4-phone: launch this browser as a DESTINATION picker for
     *  a file copy (EXTRA_PICK_MODE=true). The picker navigates
     *  in-place (no new activities per folder), shows only folders,
     *  and returns the chosen folder via setResult — see
     *  EXTRA_DEST_* below. The caller starts it with
     *  startActivityForResult(REQ_PICK_DEST). */
    public static final String EXTRA_PICK_MODE = "pick_mode";
    /** v2.4-phone: pick-mode root — the picker opens on the
     *  three-way root (Internal storage / Local Network / USB
     *  storage) instead of a folder. Pass as EXTRA_URI. */
    public static final String PICK_ROOT_URI = "nexplayer://pick-root";
    /** v2.4-phone: result extras of a picked destination folder. */
    public static final String EXTRA_DEST_URI = "dest_uri";
    public static final String EXTRA_DEST_IS_SMB = "dest_is_smb";
    public static final String EXTRA_DEST_USER = "dest_user";
    public static final String EXTRA_DEST_PASS = "dest_pass";
    public static final String EXTRA_DEST_TITLE = "dest_title";
    /** v2.4-phone: request code for the destination picker. */
    static final int REQ_PICK_DEST = 2103;

    public static final int MODE_INTERNAL = 0;
    public static final int MODE_LOCAL = 1;
    public static final int MODE_SMB = 2;
    /** v3.0-tv: All Videos — ONE flat list of every video
     *  under internal storage, most recent first, with search.
     *  currentUri is the storage root (the containment check in
     *  FileDeleter and the pin button's entry both read it); the
     *  videos' own folders are used for subtitle memory and
     *  external subtitles instead (see onItemClick /
     *  collectSubtitles). */
    public static final int MODE_ALL_VIDEOS = 3;
    /** 6.0.0: DLNA media servers (built-in, default OFF in
     *  Settings). Root URI is DlnaClient.ROOT_URI (server list);
     *  folders are upnp:// / http:// URIs. Read-only. */
    public static final int MODE_DLNA = 4;

    int mode;
    String currentUri;
    boolean autoplayPending = false;
    String playUriPending = null;
    boolean pickMove = false;
    String pickSummary = null;
    long credGen = DataWipe.generation();
    int listingGen = 0;
    String shownListingKey = null;
    boolean resumedOnce = false;
    String smbUser = "", smbPass = "";
    /** v1.4: APK tapped while no login was on file for its server —
     *  the sign-in dialog is showing; when it closes, install this
     *  APK with the login just typed instead of reloading the list. */
    MediaItem pendingApkItem = null;
    /** v2.4-phone: pick mode — this activity IS the destination
     *  picker for a copy. Navigation is in-place (see pickStack),
     *  only folders are shown, and the "Copy here" button returns
     *  the current folder as the destination. */
    boolean pickMode = false;
    /** v2.4-phone: pick-mode root state — the three-way root
     *  (Internal / Local Network / USB) or the USB volume list.
     *  Both are shown by loadItems() instead of a real listing. */
    boolean pickRoot = false;
    boolean pickUsbList = false;
    /** v2.4-phone: in-place navigation stack for pick mode — one
     *  entry per folder level, so Back walks up instead of
     *  finishing the picker. */
    protected final java.util.ArrayList<PickNav> pickStack = new java.util.ArrayList<>();
    /** v2.4-phone: one pick-mode navigation level. */
    protected static final class PickNav {
        final int mode;
        final String uri;
        final boolean showingShares;
        final String sharesHost;
        final boolean pickRoot;
        final boolean pickUsbList;
        final String title;
        PickNav(int m, String u, boolean s, String h, boolean r, boolean ul, String t) {
            mode = m; uri = u; showingShares = s; sharesHost = h;
            pickRoot = r; pickUsbList = ul; title = t;
        }
    }
    MediaAdapter adapter;
    ThumbnailLoader thumbs;
    HistoryStore history;
    SmbClient smb; // H1: built in onCreate with Context
    protected ItemSource itemSource;
    SelectionManager selection; // package-visible: SearchFilter prunes through it
    SearchFilter searchFilter;
    ItemMenu itemMenu;
    PlaybackLauncher playback; // package-visible: SelectionManager + SearchFilter reach the return flag / chip through it
    RecyclerView listView;
    TextView emptyView;
    boolean showingShares = false;
    /** True while the current share listing is a guest-first attempt —
     *  an auth failure on it means "ask for credentials", not "give up". */
    boolean guestFirstAttempt = false;
    String sharesHost = "";
    /** Only auto-prompt for credentials once per server, so a wrong password cannot loop dialogs. */
    boolean credPromptShown = false;
    /** v2.5.4: same one-shot guard for the share-name dialog — a
     *  failed listing offers it once per attempt, never in a loop. */
    protected boolean sharePromptShown = false;
    /** v11: explicit "Sign in" action on the error screen (fix 1). */
    protected android.widget.Button btnSignIn;
    /** v13: "Details" button — shows the full diagnostics wall in a
     *  dialog (with Copy) instead of dumping it on screen. */
    protected android.widget.Button btnDetails;
    /** v13: full diagnostics text for the last failed listing, shown
     *  only behind the Details button — never on screen by default. */
    protected String lastErrorDetails;
    /** v11: true while a listing is running — progress posts go to the empty view only then. */
    boolean loading = false;
    /** v2.0: USB mount/unmount monitor — if the volume this folder
     *  lives on is unplugged, go back Home instead of showing a
     *  dead folder. Registered in onResume, unregistered in onPause. */
    protected BroadcastReceiver usbReceiver;

}
