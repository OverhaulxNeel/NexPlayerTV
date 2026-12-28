package neel.nex.player;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** v4.0-tv: the playback half of the old god BrowserActivity — tapping
 *  a row (open / play / install), the Last-played / Up-next chip,
 *  and the Up-next offer after the player closes. The activity
 *  owns the mode/URI/credentials and the sign-in dialogs; this
 *  class owns what a tap DOES and what the player-return state
 *  is. Moved verbatim from BrowserActivity — same behaviour, only
 *  the home changed. The Up-next offer still appears ONLY when
 *  the episode genuinely ended (HistoryStore.isWatched); an
 *  intentional Back mid-episode returns quietly. */
final class PlaybackLauncher {
    private final BrowserActivity activity;

    /** v1.3: URI of the video just opened in the player.
     *  When the user comes back to this folder, the next episode in
     *  this folder is offered once (see maybeShowUpNext). Cleared the
     *  first time the reloaded list is shown after the return — so the
     *  offer appears at most once per return, and never when a folder
     *  is simply opened. Set only for videos (never APKs/audio). */
    String returningFromPlayerUri = null;
    /** v1-tv3: the item the chip currently points at, if any. */
    private MediaItem lastPlayedItem;
    /** v1-tv3: the "Last played" chip (null only if the layout has
     *  no chip view — the phone layout has one since v2.1-phone). */
    View lastPlayedChip;
    static boolean playNextRequested = false;
    static String endedPrivateUri = null;
    private boolean fromStartOnce = false, autoplayOnce = false;

    void playFromStart(MediaItem item) {
        fromStartOnce = true;
        onItemClick(item);
        fromStartOnce = false;
    }

    void playAll(MediaItem folder) {
        autoplayOnce = true;
        onItemClick(folder);
        autoplayOnce = false;
    }

    PlaybackLauncher(BrowserActivity activity) {
        this.activity = activity;
    }

    /** Wire the Last-played chip: tapping it resumes that episode
     *  (same path as tapping its row). Called from onCreate. */
    void bindLastPlayedChip(View chip) {
        lastPlayedChip = chip;
        if (lastPlayedChip != null) {
            lastPlayedChip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (lastPlayedItem != null) onItemClick(lastPlayedItem);
                }
            });
        }
    }

    /** Hide the chip (pick mode is not a media folder). */
    void hideLastPlayedChip() {
        if (lastPlayedChip != null) lastPlayedChip.setVisibility(View.GONE);
    }

    void onItemClick(MediaItem item) {
        // v2.4-phone: inside the destination picker a tap navigates
        // in-place (no new activities) — files are not openable
        // here, only folders can be entered or picked.
        if (activity.pickMode) { activity.onPickItemClick(item); return; }
        // v2.5-phone: in selection mode a tap TOGGLES the row — it
        // never opens, plays, installs or navigates. Rows that
        // cannot be selected ignore the tap.
        if (activity.selection.selectionMode) {
            if (activity.selection.isSelectable(item)) activity.selection.toggleSelection(item);
            return;
        }
        if (activity.mode == BrowserActivity.MODE_LOCAL && activity.showingShares) {
            // Tapped a share -> open it as an SMB folder.
            Intent i = new Intent(activity, BrowserActivity.class);
            i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_SMB);
            i.putExtra(BrowserActivity.EXTRA_URI, item.uri);
            i.putExtra(BrowserActivity.EXTRA_TITLE, item.name);
            i.putExtra(BrowserActivity.EXTRA_SMB_USER, activity.smbUser);
            i.putExtra(BrowserActivity.EXTRA_SMB_PASS, activity.smbPass);
            activity.startActivity(i);
            return;
        }
        if (activity.mode == BrowserActivity.MODE_LOCAL && !activity.showingShares) {
            // Tapped a server -> show its shares in this list.
            // v3: if no credentials are saved for this server, ASK for
            // them first. v2 silently tried guest here, the router
            // rejected it, and the share list came back empty with no
            // explanation — that is the "user/pass doesn't work" path
            // when opening Local Network from Home.
            activity.sharesHost = SmbClient.hostOf(item.uri);
            String[] saved = new Prefs(activity).credsFor(activity.sharesHost);
            // M12: known-different network = no silent saved
            // login on tap; guest-first, then sign-in prompt.
            if (saved != null && SecUtil.identityKnownDifferent(
                    activity, activity.sharesHost)) saved = null;
            boolean haveSaved = saved != null;
            if (haveSaved) {
                SecUtil.armIdentityRecord(activity.sharesHost);
                activity.smbUser = saved[0]; activity.smbPass = saved[1];
            }
            if (!haveSaved) {
                // v8 guest-first (like VLC): no saved login does NOT mean
                // "ask immediately". Try GUEST in the background first —
                // if the server allows it, its shares appear with no
                // sign-in dialog at all. Only a guest auth failure brings
                // up the dialog (in loadShares()).
                activity.credPromptShown = false;
                activity.guestFirstAttempt = true;
                activity.smbUser = "";
                activity.smbPass = "";
                activity.showingShares = true;
                ((TextView) activity.findViewById(R.id.tvTitle)).setText("Shares on " + activity.sharesHost);
                activity.loadShares(activity.sharesHost);
                return;
            }
            activity.credPromptShown = false;
            activity.showingShares = true;
            ((TextView) activity.findViewById(R.id.tvTitle)).setText("Shares on " + activity.sharesHost);
            activity.loadShares(activity.sharesHost);
            return;
        }
        // H2 play/browse-time re-check: a DLNA row is only ever
        // opened when it still passes confinement (private-IP
        // http/upnp, no playlist, no .apk, no dot segment) —
        // listing-time filtering alone must not be the only gate.
        if (activity.mode == BrowserActivity.MODE_DLNA
                && !(item.isDirectory
                        ? DlnaClient.listable(item.uri)
                        : DlnaClient.entryAllowed(item.name, item.uri))) {
            NexLog.note("dlna entry refused at open: not confined");
            Toast.makeText(activity,
                    "This item can't be opened from here",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (item.isDirectory) {
            Intent i = new Intent(activity, BrowserActivity.class);
            i.putExtra(BrowserActivity.EXTRA_MODE, activity.mode);
            i.putExtra(BrowserActivity.EXTRA_URI, item.uri);
            i.putExtra(BrowserActivity.EXTRA_TITLE, item.name);
            i.putExtra(BrowserActivity.EXTRA_SMB_USER, activity.smbUser);
            i.putExtra(BrowserActivity.EXTRA_SMB_PASS, activity.smbPass);
            if (autoplayOnce) i.putExtra(BrowserActivity.EXTRA_AUTOPLAY, true);
            activity.startActivity(i);
            return;
        }
        if (item.isApk() || item.nameLower().endsWith(".apk")) {
            // Fail closed: an .apk-looking title whose URI is not
            // an SMB/local .apk path (DLNA/http spoof) is refused
            // here, never downloaded or handed to the installer.
            if (!item.isInstallableApk()) {
                NexLog.note("apk install refused: not an SMB/local .apk path");
                Toast.makeText(activity,
                        "This file can't be installed from here",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            // v1.2: an .apk row is NEVER played — it opens the
            // install flow (confirm dialog -> download -> system
            // installer).
            // v2.0: APKs now also appear in LOCAL folders (internal
            // storage and USB volumes) — for those there is no server
            // and no login at all, so the SMB credential dance below
            // is skipped entirely and ApkInstaller copies the local
            // file straight to Downloads instead of JCIFS.
            if (item.isSmb) {
                // v1.4: the login that makes BROWSING work is not always
                // in smbUser/smbPass — libVLC keeps a successful login in
                // its own keystore (VlcSmb postLogin store=true), so a
                // folder opened through it browses fine while these fields
                // are still empty, and the JCIFS download then fails as
                // guest ("Size: Unknown", then "Could not download").
                // Resolve the saved login for this host first; if there
                // is none on file at all, ASK to sign in BEFORE any
                // download is attempted — never fail with a generic toast.
                if (activity.smbUser == null || activity.smbUser.isEmpty()) {
                    String[] saved = new Prefs(activity).autoCredsFor(SmbClient.hostOf(item.uri));
                    if (saved != null) {
                        activity.smbUser = saved[0];
                        activity.smbPass = saved[1];
                        activity.syncAdapterCreds();
                    }
                }
                if (activity.smbUser == null || activity.smbUser.isEmpty()) {
                    activity.pendingApkItem = item;
                    activity.askCredentialsForServer(SmbClient.hostOf(item.uri));
                    return;
                }
            }
            ApkInstaller.promptInstall(activity, item, activity.smbUser, activity.smbPass, activity.smb);
            return;
        }
        if (item.isAudio()) {
            // v2.2-phone: audio opens the DEDICATED audio player, never
            // the video player (black screen + landscape shift). The
            // queue is this folder's audio files in folder order.
            // Audio never sets returningFromPlayerUri — it never gets
            // the Up-next offer (that is video-only, as before).
            // v2.3-tv: the audio screen is flavour-routed through
            // AudioRouter (one class per flavour source set, like
            // HomeRouter). TV opens TvAudioPlayerActivity, which owns
            // the libVLC engine itself — NO foreground service, NO
            // notification, NO MediaSession: a TV is not a portable
            // phone, background play is out. The audio page keeps the
            // screen on while open and stops on Back. The phone
            // flavour keeps the old behaviour (audio in the video
            // player) — this tree's phone flavour is not shipped.
            AudioRouter.openAudio(activity, item,
                    collectAudioUris(), collectAudioTitles(), activity.currentUri,
                    activity.smbUser, activity.smbPass, "smb1".equals(activity.smb.lastEngine()),
                    activity.smb.lastDomain());
            return;
        }
        if (item.isVideo()) {
            // v1.3: remember which video was opened, so the folder
            // can offer the NEXT episode when the player closes and
            // the user comes back here. Videos only — an APK never
            // reaches the player, and audio never gets the offer.
            returningFromPlayerUri = item.uri;
            String playUri = item.isSmb ? SmbClient.stripCredentials(item.uri) : item.uri;
            Intent i = new Intent(activity, PlayerActivity.class);
            i.putExtra(PlayerActivity.EXTRA_URI, playUri);
            i.putExtra(PlayerActivity.EXTRA_TITLE, item.name);
            // v7: the player used to do a full SMB folder listing on
            // the UI thread in onCreate to find external subtitles —
            // seconds of network I/O blocking the main thread at the
            // exact moment playback should start (black 0:00 screen).
            // This activity ALREADY listed this folder (adapter items),
            // so pass the matching subtitle files along and the player
            // attaches only those, with no network call of its own.
            i.putStringArrayListExtra(PlayerActivity.EXTRA_SUBTITLES, collectSubtitles(item));
            i.putExtra(PlayerActivity.EXTRA_SMB_USER, activity.smbUser);
            i.putExtra(PlayerActivity.EXTRA_SMB_PASS, activity.smbPass);
            // v8: playback must use the same engine that browsed
            // successfully — SMB1 (libdsm) if that is what listed the
            // folder, SMB2 (libsmb2) otherwise.
            i.putExtra(PlayerActivity.EXTRA_SMB_FORCE_V1, "smb1".equals(activity.smb.lastEngine()));
            // v9: playback must use the SMB domain that browsed
            // successfully (WORKGROUP / server hostname), if any.
            i.putExtra(PlayerActivity.EXTRA_SMB_DOMAIN, activity.smb.lastDomain());
            // v1.3: the folder this video was opened from —
            // the player keys its per-folder subtitle memory by it.
            // v2.5.8-phone: in All Videos mode currentUri is the
            // storage root, NOT the video's folder — the video's own
            // parent folder is the key, or every video would share
            // one folder's subtitle memory.
            String folderUri = activity.currentUri;
            if (activity.mode == BrowserActivity.MODE_ALL_VIDEOS && item.uri != null && !item.isSmb) {
                File parent = new File(item.uri).getParentFile();
                if (parent != null) folderUri = parent.getAbsolutePath();
            }
            i.putExtra(PlayerActivity.EXTRA_FOLDER_URI, folderUri);
            if (fromStartOnce) i.putExtra(PlayerActivity.EXTRA_FROM_START, true);
            MediaItem next = nextVideoAfter(activity.adapter.getItems(), item);
            if (next != null) i.putExtra(PlayerActivity.EXTRA_NEXT_TITLE, next.name);
            String res = activity.thumbs.resolutionFor(item.uri);
            if (res != null && !res.isEmpty()) {
                i.putExtra(PlayerActivity.EXTRA_SUB_LINE, res);
            }
            endedPrivateUri = null;
            playNextRequested = false;
            activity.startActivity(i);
            // Video launch only (phone 7.0.0): zero-duration
            // transition, no slide/fade over the player start.
            // Folder/share launches keep their transition.
            try { activity.overridePendingTransition(0, 0); }
            catch (Exception ignored) {}
        }
    }

    /** v2.2-phone: this folder's AUDIO files, in folder order — the
     *  audio player's queue. Same shape as collectSubtitles: the list
     *  this activity already has, no network call. URIs are play URIs
     *  (credentials in for SMB), titles are the raw filenames. */
    private ArrayList<String> collectAudioUris() {
        ArrayList<String> out = new ArrayList<>();
        try {
            for (MediaItem it : activity.adapter.getItems()) {
                if (it.isDirectory || !it.isAudio()) continue;
                out.add(it.isSmb ? SmbClient.stripCredentials(it.uri) : it.uri);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private ArrayList<String> collectAudioTitles() {
        ArrayList<String> out = new ArrayList<>();
        try {
            for (MediaItem it : activity.adapter.getItems()) {
                if (it.isDirectory || !it.isAudio()) continue;
                out.add(it.name);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** External subtitle files in the current folder whose name starts
     *  with the video's base name (e.g. "Monster E01.srt" for
     *  "Monster E01.mkv"). Uses the folder listing this activity
     *  already has — no network call. Returns URIs the player can
     *  attach as slaves (credentials stripped for SMB; the player
     *  passes them via --smb-user/--smb-pwd). */
    private ArrayList<String> collectSubtitles(MediaItem video) {
        ArrayList<String> out = new ArrayList<>();
        try {
            String base = video.name;
            int dot = base.lastIndexOf('.');
            if (dot > 0) base = base.substring(0, dot);
            for (MediaItem it : activity.adapter.getItems()) {
                if (it.isDirectory || !isSubtitle(it.name)) continue;
                if (!it.name.startsWith(base)) continue;
                out.add(it.isSmb ? SmbClient.stripCredentials(it.uri) : it.uri);
            }
            // v3.0-tv: All Videos mode has no folder listing in
            // the adapter (the list is flat, from many folders), so
            // the loop above finds nothing and external subtitles
            // would silently stop attaching. Scan the video's own
            // folder on disk instead — local videos only.
            if (activity.mode == BrowserActivity.MODE_ALL_VIDEOS && !video.isSmb && video.uri != null) {
                File parent = new File(video.uri).getParentFile();
                if (parent != null) {
                    File[] sibs = parent.listFiles();
                    if (sibs != null) {
                        for (File s : sibs) {
                            if (s.isDirectory() || !isSubtitle(s.getName())) continue;
                            if (!s.getName().startsWith(base)) continue;
                            String u = s.getAbsolutePath();
                            if (!out.contains(u)) out.add(u);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static boolean isSubtitle(String name) {
        String n = name.toLowerCase(java.util.Locale.US);
        return n.endsWith(".srt") || n.endsWith(".ass") || n.endsWith(".ssa") || n.endsWith(".vtt");
    }

    /** v1.3: the next VIDEO in this folder's existing order
     *  after the given item — same folder only, never another folder.
     *  Used by the Up-next prompt and the Up-next chip. Returns null
     *  when there is no next video (last episode, or one-video folder).
     *  Generic: derived from the actual folder contents at runtime —
     *  no folder name, episode number or count is assumed. */
    private static MediaItem nextVideoAfter(List<MediaItem> items, MediaItem item) {
        if (items == null || item == null) return null;
        int at = -1;
        for (int i = 0; i < items.size(); i++) {
            MediaItem it = items.get(i);
            if (!it.isDirectory && it.isVideo() && item.uri.equals(it.uri)) {
                at = i;
                break;
            }
        }
        if (at < 0) return null;
        for (int i = at + 1; i < items.size(); i++) {
            MediaItem it = items.get(i);
            if (!it.isDirectory && it.isVideo()) return it;
        }
        return null;
    }

    /** v1-tv3: show the "Last played" chip when this folder
     *  has a last-played episode, hide it otherwise. v1.3: when the
     *  last-played episode is WATCHED, the chip points at the NEXT
     *  episode instead and says "Up next" — tapping it plays that
     *  next episode. When the last episode was only stopped part-way
     *  (not watched), the chip keeps saying "Last played" and resumes
     *  it. When the watched episode is the last one in the folder
     *  there is no next episode, so the chip stays "Last played" on
     *  it. v2.1-phone: the chip view now exists in the phone layout
     *  too (44dp, 14sp), so this works on phone as well as TV. */
    void updateLastPlayedChip() {
        // v2.4-phone: the picker is not a media folder — never
        // show the Last-played chip there.
        if (activity.pickMode) {
            if (lastPlayedChip != null) lastPlayedChip.setVisibility(View.GONE);
            return;
        }
        if (lastPlayedChip == null) return;
        MediaItem last = activity.history.lastPlayed(activity.adapter.getItems());
        if (last == null) {
            lastPlayedItem = null;
            lastPlayedChip.setVisibility(View.GONE);
            return;
        }
        MediaItem target = last;
        boolean upNext = false;
        if (activity.history.isWatched(last.uri)) {
            MediaItem next = nextVideoAfter(activity.adapter.getItems(), last);
            if (next != null) {
                target = next;
                upNext = true;
            }
        }
        lastPlayedItem = target;
        TextView prefix = activity.findViewById(R.id.lastPlayedLabel);
        if (prefix != null) {
            prefix.setText(upNext ? R.string.up_next_title : R.string.chip_last_played);
        }
        lastPlayedChip.setContentDescription(upNext
                ? "Up next episode — tap to play"
                : "Last played episode — tap to resume");
        TextView label = activity.findViewById(R.id.lastPlayedText);
        if (label != null) label.setText(lastPlayedLabel(target));
        lastPlayedChip.setVisibility(View.VISIBLE);
    }

    /** Chip label: short name + the episode token, so the episode
     *  number is always visible ("Example Show S01E06"). shortName()
     *  alone drops the episode token; displayName() keeps the whole
     *  release string. Movies (no episode token) show just the short
     *  name. */
    private static String lastPlayedLabel(MediaItem item) {
        String shortName = MediaItem.shortName(item.name);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)\\bS\\d+E\\d+\\b|\\bE\\d+\\b")
                .matcher(item.displayName());
        if (m.find()) {
            String ep = m.group().toUpperCase(java.util.Locale.US);
            if (!shortName.toUpperCase(java.util.Locale.US).contains(ep)) {
                return shortName + " " + ep;
            }
        }
        return shortName;
    }

    /** v1.3: "Up next" offer after the player closes.
     *  Runs on the UI thread, once per return, after the folder list
     *  has reloaded (so the order is the folder's real order). The
     *  next episode is the next VIDEO in this folder's existing order
     *  after the one just played — same folder only, never another
     *  folder, and never an APK / audio / subfolder. No next video
     *  (last episode, or a one-video folder) -> no offer at all.
     *  The flag is cleared here whatever happens, so a second load
     *  (rotation, coming back from a subfolder) never re-shows it.
     *  v2.1-phone: the TV-only gate is gone — the phone shows the
     *  same offer (touch-friendly AlertDialog); the dialog's sizes
     *  are scaled down on phone in showUpNextDialog(). */
    void maybeShowUpNext() {
        String playedUri = returningFromPlayerUri;
        returningFromPlayerUri = null;
        boolean playNow = playNextRequested;
        playNextRequested = false;
        String endedPrivate = endedPrivateUri;
        endedPrivateUri = null;
        if (playedUri == null) return;
        List<MediaItem> items = activity.adapter.getItems();
        MediaItem played = null;
        for (MediaItem it : items) {
            if (!it.isDirectory && it.isVideo() && playedUri.equals(it.uri)) {
                played = it;
                break;
            }
        }
        if (played == null) return;
        // v2.5.3-tv: offer Up-next ONLY when the episode genuinely
        // ended — i.e. it counts as watched (position inside the
        // last 3 minutes, per HistoryStore). An intentional Back
        // mid-episode used to raise the prompt too; now it just
        // returns to the folder quietly (resume still works from
        // the saved position).
        // An intentional Back mid-episode used to raise the prompt
        // too; now it just returns to the folder quietly (resume
        // still works from the saved position). The Last-played/
        // Up-next chip is untouched — it still says "Up next" for
        // a watched episode and "Last played" for a part-way one.
        if (playNow) {
            MediaItem nextNow = nextVideoAfter(items, played);
            if (nextNow != null) onItemClick(nextNow);
            return;
        }
        boolean ended = activity.history.isWatched(playedUri)
                || (endedPrivate != null
                        && endedPrivate.equals(SmbClient.stripCredentials(playedUri)));
        if (!ended) return;
        MediaItem next = nextVideoAfter(items, played);
        if (next == null) return;
        showUpNextDialog(next);
    }

    /** v1.3: the "Up next" prompt itself. An offer, never
     *  auto-play: "Play next" opens the next episode in the player,
     *  "Stay here" (or Back) dismisses and leaves the user in the
     *  folder — never kicks them out to Home. Default focus is on
     *  "Play next"; Left/Right moves between the two choices.
     *  The buttons are real image assets, not XML shapes: "Play
     *  next" is the blue 18dp pill (btn_tv_primary), "Stay here"
     *  the white pill of the same shape/size family (btn_tv_white)
     *  — both with the tv5+ 3dp focus
     *  ring inside the same outline. The ring is swapped explicitly
     *  on focus change (tv6 lesson: the selector alone is not
     *  trusted to switch visibly at runtime), resolved by name so
     *  the phone flavor — where these TV-only drawables do not
     *  exist — still compiles (falls back to the shared assets).
     *  v2.1-phone: on the phone the same dialog is shown, with the
     *  sizes scaled down (title 18sp, buttons 16sp, 48dp tall) so
     *  it feels like a phone dialog, not a TV one. */
    private void showUpNextDialog(final MediaItem next) {
        final boolean tv = TvUtil.isTelevision(activity);
        final float d = activity.getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) ((tv ? 28 : 20) * d);
        root.setPadding(pad, (int) ((tv ? 24 : 16) * d), pad, (int) ((tv ? 20 : 16) * d));
        TextView title = new TextView(activity);
        title.setText(R.string.up_next_title);
        title.setTextSize(tv ? 22 : 18);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(ThemeHelper.resolveColor(activity, R.attr.nexText));
        root.addView(title);
        TextView ep = new TextView(activity);
        ep.setText(lastPlayedLabel(next));
        ep.setTextSize(tv ? 18 : 15);
        ep.setTextColor(ThemeHelper.resolveColor(activity, R.attr.nexText));
        LinearLayout.LayoutParams epLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        epLp.topMargin = (int) (10 * d);
        root.addView(ep, epLp);
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = (int) ((tv ? 24 : 16) * d);
        root.addView(row, rowLp);
        final Button btnPlay = new Button(activity);
        btnPlay.setText(R.string.up_next_play);
        btnPlay.setTextSize(tv ? 18 : 16);
        btnPlay.setTextColor(ThemeHelper.resolveColor(activity, R.attr.nexBtnPrimaryText));
        btnPlay.setMinHeight((int) ((tv ? 64 : 48) * d));
        btnPlay.setPadding((int) (28 * d), 0, (int) (28 * d), 0);
        wireUpNextButton(btnPlay, "btn_tv_primary_focused", "btn_tv_primary",
                R.drawable.btn_primary);
        final Button btnStay = new Button(activity);
        btnStay.setText(R.string.up_next_stay);
        btnStay.setTextSize(tv ? 18 : 16);
        btnStay.setTextColor(ThemeHelper.resolveColor(activity, R.attr.nexText));
        btnStay.setMinHeight((int) ((tv ? 64 : 48) * d));
        btnStay.setPadding((int) (28 * d), 0, (int) (28 * d), 0);
        wireUpNextButton(btnStay, "btn_tv_white_focused", "btn_tv_white",
                R.drawable.card_bg);
        // D-pad Left/Right between the two choices, deterministically
        // (geometric focus search alone is not trusted on TV).
        btnPlay.setId(View.generateViewId());
        btnStay.setId(View.generateViewId());
        btnPlay.setNextFocusRightId(btnStay.getId());
        btnStay.setNextFocusLeftId(btnPlay.getId());
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams stayLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        stayLp.leftMargin = (int) (12 * d);
        row.addView(btnPlay, playLp);
        row.addView(btnStay, stayLp);
        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(root)
                .setCancelable(true)
                .create();
        btnPlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                onItemClick(next);
            }
        });
        btnStay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
            }
        });
        // Back (or tapping outside) dismisses — the user stays in the
        // folder, exactly where they were. Nothing else to do.
        dialog.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { }
        });
        dialog.show();
        // Default focus on "Play next".
        btnPlay.post(new Runnable() {
            @Override public void run() { btnPlay.requestFocus(); }
        });
    }

    /** Wire a v1.3 Up-next button to its TV image assets with an
     *  explicit focus swap (see showUpNextDialog). If the TV-only
     *  assets are absent (phone flavor), fall back to the shared
     *  drawable, which is a selector and handles focus itself. */
    private void wireUpNextButton(final Button b, String focusedName,
                                  String unfocusedName, int fallbackRes) {
        final int focusedId = activity.resolveTvDrawable(focusedName, 0);
        final int unfocusedId = activity.resolveTvDrawable(unfocusedName, 0);
        if (focusedId == 0 || unfocusedId == 0) {
            b.setBackgroundResource(fallbackRes);
            return;
        }
        b.setBackgroundResource(unfocusedId);
        b.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                v.setBackgroundResource(hasFocus ? focusedId : unfocusedId);
            }
        });
    }
}
