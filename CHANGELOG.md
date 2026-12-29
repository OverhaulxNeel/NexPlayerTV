# NexPlayerTV Changelog

## 7.1.1 — 29 Dec 2026 (versionCode 73)

Hardening and correctness round across discovery/SMB, DLNA,
player, library/history/favourites and APK handling. UI,
D-pad selectors, fluidity and playback logic unchanged. [kept]

- Discovery/SMB: bounded scan/listing work, stricter server and
  share handling, sign-in bound to its server, and a clear
  notice when a server list may be incomplete. [fixed]
- DLNA/player: bounded discovered-server and entry caps, entries
  stay on private LAN addresses, duplicate track names are not
  auto-matched, and player state/track handling is guarded
  against stale or partial data. [fixed]
- Library/history/favourites: search matches tokens in any
  order, sorting is null-safe, future-dated history cannot become
  immortal, favourite keys fold host/port spelling, thumbnail
  keys are stable, and unreadable folders say so instead of
  showing empty. [fixed]
- USB: storage enumeration is gated to the Android version that
  supports it, so older versions use the existing fallback
  instead of crashing; OTG detection and UI unchanged. [fixed]
- APK/caps/security: install prompts and diagnostics are
  bounded and guarded, file operations keep their containment
  and size caps, and saved-login storage stays encrypted with
  no plain-text fallback. [fixed/kept]

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — VAPT security audit and hardening: security review, encrypted saved logins, traversal and credential-leak fixes, minified release hardening. [kept]

## 7.1.0 — 28 Dec 2026 (versionCode 72)

Security port round (Group A + B) from the phone audit fixes,
adapted for TV. UI, D-pad selectors, fluidity and playback logic
unchanged. [kept]

- Credentials: pending-login dialog bound to its server; session-only
  logins purged on close; saved login re-sent only on a proven logon
  failure; credential options strip newlines; logs redact secrets. [fixed]
- DLNA: entries confined to private LAN addresses; playlist and
  installable-file entries refused; dot-segment paths refused. [fixed]
- SMB: host/share grammar validated (an address-with-port can no
  longer masquerade as IPv6); sub-items bound to their server/share;
  Sign On fails closed with no unsigned downgrade; per-host network
  identity for saved logins. [fixed]
- Logs: capped, redacted tail export to Downloads; no raw logging
  outside the redacting logger in the ported files. [fixed]
- File operations: delete containment, reserved-name and length
  checks, saturating size arithmetic, folder-tree caps, refcounted
  in-flight registry, temp-rename transfers that never truncate the
  destination. [fixed]
- Favourites, update checks (trusted download source and version
  monotonicity), APK size/space caps, thumbnail cache expiry and
  deferred TV guards (audio name-host, back-stack, password clear). [fixed]
- Cleanup: dead code removed; launcher activity and now-playing
  title kept as designed. [removed/kept]

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — VAPT security audit and hardening: security review, encrypted saved logins, traversal and credential-leak fixes, minified release hardening. [kept]

## 7.0.4 — 28 Dec 2026 (versionCode 71)

- Stale discovered SMB servers no longer live forever: a completed
  network scan drops discovered servers it no longer finds (saved
  servers always stay), and long-pressing an unsaved discovered
  server now offers Remove. [fixed]

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — VAPT security audit and hardening: security review, encrypted saved logins, traversal and credential-leak fixes, minified release hardening. [kept]

## 7.0.3 — 28 Dec 2026 (versionCode 70)

- DLNA entry titled like an .apk can no longer reach the install flow (title + URI-path refusal, launcher source gate). [fixed]
- Server added by computer name resolves to its private IP before playback (cold-cache background resolve; name stays the saved identity). [fixed]
- Home-network identity recorded on user connect only; automatic resume refresh does not re-send a saved login on a proven different network (unknown identity never locks out). [fixed]
- Stale guest-first flag cleared for credentialed listings; prewarm stamp refuses unknown version. [fixed]
- Smart signing and Forget paths verified already correct; no change. [kept]

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — VAPT security audit and hardening: security review, encrypted saved logins, traversal and credential-leak fixes, minified release hardening. [kept]

## 7.0.2 — 27 Dec 2026 (versionCode 69)

- First play after an update no longer stalls 10-12 s rebuilding the font cache: prewarm is version-stamped and re-runs once per app version instead of trusting a stale cache's presence. [fixed]

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — VAPT security audit and hardening: security review, encrypted saved logins, traversal and credential-leak fixes, minified release hardening. [kept]

## 7.0.1 — 27 Dec 2026 (versionCode 68)

- Smart-sign uploads no longer fluctuate: copies now hold wake + Wi-Fi low-latency locks like the phone build (copy engine was already identical). [fixed]

## 7.0.0 — 27 Dec 2026 (versionCode 67)

- libVLC 3.6.5 → 3.7.8 (both ABIs), AGP 8.13.0 / compileSdk 36; targetSdk 34, minSdk 24 kept. [changed]
- Player: window-size sync, aspect dedupe/coalesce/post-seek defer, refresh-rate integer-multiple, duplicate resume seek removed, teardown/autosave off main, font prewarm, guarded native lifecycle. [fixed]
- SMB: login-alone root (no share page/popups/guest-first), D-pad sign-in dialog with Show/Hide, forget-live, bare URI + credential options, signing live switch + copy signing captured once + commit persist. [fixed]
- DLNA sub-entry private-IP validation + .apk refusal; sign-in dialog VAPT window guard. [fixed]
- Dead code removed: ShareListAdapter, SimpleListAdapter, share-page/guest-probe remnants, hardcoded server prefill. [removed]
- No modules, no icon picker on TV; DLNA/SMB1 off by default, media session and D-pad focus kept. [kept]

## 6.0.6 — 25 Dec 2026 (versionCode 66)

- Dead code removed: one unused class and 31 audited unused drawables. [removed]
- Live TV audio classes and all name-resolved drawables kept after audit. [kept]
- UI, playback and SMB engine logic unchanged. [kept]

## 6.0.5 — 25 Dec 2026 (versionCode 65)

- White inner rectangle inside home cards during focus change removed. [fixed]
- Nine-patch card/button selectors no longer crossfade (6.0.3 regression; 6.0.0 baseline restored). [removed]
- No other UI changes; playback/SMB engine logic unchanged. [kept]

## 6.0.4 — 25 Dec 2026 (versionCode 64)

- Airy spacing and floating focus lift removed; familiar 6.0.0 layout restored. [removed]
- Focus is clearer: accent stroke on rows, cards, options and header tiles. [improved]
- Selector crossfade and scroll caching kept for smoothness; no screen transitions. [kept]
- Star clipping, debug log, one-page About and selector roundness fixes kept. [kept]
- Title typography refined; layout and navigation unchanged. [improved]
- Playback/SMB engine logic unchanged. [kept]

## 6.0.3 — 25 Dec 2026 (versionCode 63)

- Whole-screen slide/fade transitions removed; screens open and close directly, with no ghosting. [removed]
- Favourite star shows filled when pinned and outline when not, on a clean header tile. [fixed]
- Focus crossfades on cards, buttons and fields. [improved]
- Focused cards lift slightly; rows and header tiles lift less. No scaling. [improved]
- More breathing room: grid gutters, header and chip gaps, settings spacing. [improved]
- Smoother list scrolling: cached rows, no overscroll glow, no row animator in the audio queue. [improved]
- Playback/SMB engine logic unchanged. [kept]

## 6.0.2 — 25 Dec 2026 (versionCode 62)

- Screen transitions are single opaque slide cover/reveal; no alpha ghosting, double titles or rows fading through. [fixed]
- Shorter 180–190ms motion, stationary underlying screen, focus unchanged. [improved]
- Playback/SMB engine logic unchanged. [kept]

## 6.0.1 — 25 Dec 2026 (versionCode 61)

- About page rebuilt one-page: identity left, options right, no page scroll, no cut edges. [modified]
- Selector corners 25% less round. [modified]
- Verbose debug log seeds on enable and survives minimal-engine fallback; Save works while enabled. [fixed]
- Same fade/slide motion on every themed screen and dialog. [enhanced]
- Playback/SMB engine logic unchanged. [kept]

## 6.0.0 — 25 Dec 2026 (versionCode 60)

APK: `nexplayer-tv-v6.0.0-release.apk` — 47,980,255 bytes,
SHA-256 `3ce1f1bad92ead8b7ba8a14883aa09084042ac0768a0486a53bc2b51cad652f9`.

### Added
- DLNA media servers built in, off by default.
- DLNA card in Browsing only while switched on.
- DLNA browsing read-only, play in the player.
- Google now-playing with title, artwork and state.
- Media controls: play, pause, seek, next, stop.
- Remember password box in SMB sign-in.
- Unticked password kept only until app closes.
- Gentle fade and slide polish across screens.

### Fixed
- SMB email usernames browse and play.
- Update checks point at OverhaulxNeel account.

### Modified
- Prefer SMB 1 off by default, flips once.
- Minimum Android raised to 7 (API 24).
- Release build shrunk, obfuscated, logs stripped.
- Backup off, HTTPS only, v2+v3 signing.
- Playback and SMB engine logic unchanged.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — phone VAPT, DLNA, sign-in and SMB work [kept].
- TV port, MediaSession, polish and release [modified/fixed].

## 5.0.4 — 15 Dec 2026 (versionCode 52)

APK: `nexplayer-tv-v5.0.4-release.apk` — 51,874,554 bytes,
SHA-256 `eae257febeebddc642ea68321557f8294b05ce60dc05e4760ff92b2495711f0d`.

### Fixed
- Intermittent no sound at playback start.
- Startup volume capture no longer stores a transient 0.
- Volume re-asserted to full on playback start, unless audio is set to none.

### Modified
- Guard test added pinning startup volume never captures zero.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 phone interface and earlier core work [kept].
- TV port, fixes and polish on that base [modified/fixed].

## 5.0.3 — 13 Dec 2026 (versionCode 51)

APK: `nexplayer-tv-v5.0.3-release.apk` — 51,874,387 bytes,
SHA-256 `a3ce741ed704694c295ac82dd813d9ade75ebadd41b3946d6123921efe936736`.

### Fixed
- Paused seek forward/backward no longer kills audio.
- Rapid paused seeks keep sound after Play.
- Resume re-asserts volume and audio track.

### Modified
- OpenSL ES is now the default audio output.
- Saved audio output choice is still respected.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 phone interface and earlier core work [kept].
- TV port, fixes and polish on that base [modified/fixed].

## 5.0.2 — 13 Dec 2026 (versionCode 50)

APK: `nexplayer-tv-v5.0.2-release.apk` — 51,874,248 bytes,
SHA-256 `2478e00a1e556e8ad39d8d6ad522c8010fd468aa3ac56d93b53260fb3fa30757`.

### Fixed
- Subtitles stay inside the screen during Fill.
- Subtitles stay screen-sized while zooming.
- Skip Forward/Back options selectable again.
- Hardware acceleration options selectable again.
- Subtitle size options selectable again.
- Selected skip step persists after reopening.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 phone interface and earlier core work [kept].
- TV port, fixes and polish on that base [modified/fixed].

## 5.0.1 — 13 Dec 2026 (versionCode 49)

APK: `nexplayer-tv-v5.0.1-release.apk` — 51,874,638 bytes,
SHA-256 `4c7f17c0ce7d7559dc5e5fe15bd288a8f28a66a633785bc185f32dbba3d0ff31`.

### Added
- SMB signing selector: Sign Off, Sign On, Smart Sign.
- Smart Sign default, D-pad segments in Advanced.
- Lock auto-hide, three Right clicks unlock.
- Save debug log to Downloads, dated file name.
- Custom SMB options warning shown before use.
- Update APK package and signer verification.

### Fixed
- SMB1 toggle truth for browse, playback and copy.
- Playback error never retries SMB1 when toggle off.
- Add new server opens normally, no smooth close.
- Fit, Fill and 16:9 restored, VLC system.
- Fill zoom visible on matched 16:9 content.
- Copy path traversal and containment blocked.
- Diagnostics private and redacted, no credentials.
- Debug log redacts every credential form.
- SecretStore has no plain-text fallback.
- Backup excludes logins, keystore, prefs, diagnostics.
- Hidden-folder privacy and JSON caps hardened.
- NetBIOS, bidi names and clipboard hardened.

### Modified
- Update install re-verifies the APK at tap.
- Signing policy applied per operation type.
- Lock hint shows click progress, repeats ignored.

### Removed
- Hold-Right unlock removed, held repeats never seek.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 phone interface and earlier core work [kept].
- TV port, security set, fixes and polish [modified/fixed].

## 4.6.1 — 12 Dec 2026 (versionCode 47)

APK: `nexplayer-4.6.1-tv-release.apk` — 51,857,720 bytes,
SHA-256 `e6d3374a7f852c95fc8448e6bd235c777338356422d77ffa12f55786081cf701`.

### Removed
- What's new page removed from the About section.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 phone interface and earlier core work [kept].
- TV port, fixes and polish on that base [modified/fixed].

## 4.6.0 — 12 Dec 2026 (versionCode 46)

APK: `nexplayer-4.6.0-tv-release.apk` — 51,859,061 bytes,
SHA-256 `c1f66a8edd9be77813f7aedc85f768abe0a56ece078e3c09fe86debc55c145f2`.

### Fixed
- Update Install now works from Downloads on TV.
- Install fallback and permission-screen fallbacks added.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 phone interface and earlier core work [kept].
- TV port, fixes and polish on that base [modified/fixed].

## 4.5.9 — 12 Dec 2026 (versionCode 45)

APK: `nexplayer-4.5.9-tv-release.apk` — 51,858,467 bytes,
SHA-256 `bc77d6f8042941ced8f862cec8492fa562588199413141ccf8d0a89d86b7c720`.

### Added
- New interface ported for TV: White and Dimm coral pink themes.
- Continue watching, Recently added, favourites row, side panel.
- Folder sort, filters, Play all, Play from start.
- Audio quality badges, sleep timer, Stop, real APK icons.
- Keep hidden folders private, forget-login total wipe.
- Update check with Changelog button and Release Page.

### Fixed
- Resume, up next, finish rule and track memory restored.
- History toggle hides the card, saving continues.
- Fill zoom covers the screen like VLC.
- Subtle darker selector everywhere, no ghost rows.
- Audio/Subtitles panel rows all visible, minimal style.
- Security: no plain-text passwords, no cleartext traffic.
- Code split into small chunks, dead code removed.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 phone interface and earlier core work [kept].
- TV port, fixes and polish on that base [modified/fixed].
- [VideoLAN](https://www.videolan.org/) — libVLC playback engine.

TV changes from v1.7 to v3.3.3. TV only — the phone flavor stays at 2.1
(versionCode 10) throughout; the real phone line lives in phone-final/
and is untouched by TV work. The v1.0 release has its own changelog,
and the v1.1–v1.6 builds (the APK-install diagnosis journey) are left
out here.

**Latest build — v4.0.2** (versionCode 40): the v4.0.2 TV build, the
phone 4.0.3 FolderAudioPrefs fix ported to TV, release-signed with the same
key as v1.0, so it installs over v1.0 as an update.

- File: `nexplayer-4.0.2-tv-release.apk` — 51,478,183 bytes (49.1 MB)
- SHA-256: `3a34be35ef9d6a3d8450f358f018614c4669c9f0148afaf3e63f636714380be6`
- Package: `neel.nex.player` · minSdk 23 · targetSdk 34
- Source on `main` is now v4.0.2 (versionCode 40). A 4.0.2 release is
  not published yet — latest published release is v4.0.1.

Install note: installs over v1.0–v3.5.5 (same key, higher versionCode).
If a debug build is installed, uninstall it first (signature change —
saved SMB login, favorites and history are lost on uninstall; sign in
again once). Play Protect may show "App scan recommended" once for the
signing key — tap "Scan app", or install via ADB. Restart the TV once
if the old banner still shows. Android 5 is no longer supported
(minSdk 23); saved SMB logins migrate automatically to encrypted
storage on first run — sign in again once only if the Keystore cannot
be used.

---

## v4.0.2 — 10 Dec 2026 (versionCode 40, phone 4.0.3 ported to TV)

APK: `nexplayer-4.0.2-tv-release.apk` — 51,478,183 bytes (49.1 MB),
versionCode **40**,
SHA-256 `3a34be35ef9d6a3d8450f358f018614c4669c9f0148afaf3e63f636714380be6`.

What: one real bug fix, ported from phone 4.0.3 — audio memory now
carries forward across the whole folder, exactly like subtitles already
do. New `FolderAudioPrefs.java`, a direct mirror of
`FolderSubtitlePrefs`.

How: picking an audio track now saves it BOTH per-file (`TrackPrefs`,
4.0.1) AND per-folder (`saveFolderAudioPick`). The folder pick is stored
as one JSON object in `Prefs` (`folder_audio_json`), folder URI -> track
name (or `__disabled__` for audio off), by track NAME, never index. On
open, restore precedence for audio is per-file pick > per-folder pick >
global preferred-language default; a stored name missing in the file
falls through to the next level. A later episode whose tracks don't
include the stored name falls back to the global default, same as
subtitles. `FolderSubtitlePrefs` and the per-file `TrackPrefs` behaviour
(1,000 cap + backup) are untouched. TV adaptations: the TV
`AudioRouter.openAudio` path is kept, the phone
`AudioPlayerActivity`/`AudioPlaybackService` branch is NOT ported.

Why: subtitles carried forward across a whole folder, but audio memory
was per-file only — the next episode in the same folder reverted to the
global language default instead of keeping the audio pick.

## v4.0.1 — 10 Dec 2026 (versionCode 39, phone 4.0.2 ported to TV)

APK: `nexplayer-4.0.1-tv-release.apk` — 51,477,478 bytes (49.1 MB),
versionCode **39**,
SHA-256 `67411afdbcffc93b16f5e76a7ca925f77b758af26d04c623ca387eaaa4633967`.

What: one real bug fix, ported from phone 4.0.2 — the player remembered
the subtitle pick but forgot the audio pick. New `TrackPrefs.java`
(copied verbatim from the phone): per-FILE audio + subtitle memory, by
track NAME, capped at 1,000 entries with a backup, exactly like History.

How: picks are stored as one JSON object in `Prefs`
(`track_prefs_json`), keyed by the file's credentials-stripped URI (the
same `historyKey` History uses, so the SMB password is never stored).
Each entry is `{"audio": "<name>" | "__disabled__", "sub": "<name>" |
"__disabled__", "updated": <ms>}`. On open, restore precedence is
per-file pick > per-folder subtitle pick > global language default; a
stored name missing in the file falls through; nameless "Track N"
tracks are never stored (they're really indices). Picking audio in the
"Audio & Subtitles" panel now saves the pick (`saveFileAudioPick`);
picking a subtitle saves it per-file too (`saveFileSubPick`) in addition
to the existing folder save, so later episodes in the same folder still
inherit the folder pick. Cap: 1,000 entries, oldest by `updated` pruned
on save. Backup: the previous known-good string is copied to
`track_prefs_json_bak` before overwriting main; a corrupt main falls
back to the backup and restores it.

Why: found in testing — disabling the subtitles was remembered, but
changing the audio track was forgotten: reopening a dual-audio file
always re-applied the global preferred-language default. The player had
subtitle memory (per-folder) but NO audio memory at all.
`FolderSubtitlePrefs` is untouched. TV
adaptations: the TV `AudioRouter.openAudio` path is kept, the phone
`AudioPlayerActivity`/`AudioPlaybackService` branch is NOT ported.
Nothing else changed: VideoIndex, SecretStore, NexLog, the split,
history cap/backup, delete hotfix, Dimm, Leanback, focus, favorites
row, libVLC SMB, badges-only. Tested on phone and TV — the fix works.

## v4.0.0 — 10 Dec 2026 (versionCode 38, phone 4.0/4.0.1 ported to TV)

APK: `nexplayer-4.0.0-tv-release.apk` — 51,476,175 bytes (49.1 MB),
versionCode **38**,
SHA-256 `864d87646589dc5b322736fd1e74681479ba1ff5d8dea37056441dacaf88418c`.

What: a major version for a major internal change — the phone 4.0/4.0.1
work, ported to TV: [Chitrarthrai](https://github.com/chitrarthrai)'s
VideoIndex, SecretStore, NexLog, the JSON saved-server store with the
4.0.1 migration fix, the security-review fixes, and three new settings,
plus the god-activity split adapted for TV. What you see on screen is
unchanged; everything that worked in 3.5.5 works the same way. Tested
on the Haier TV: works fine, and the TV's Local Network list
stayed intact — the migration carried the saved servers over properly
on TV, unlike the phone 4.0 hiccup.

How:
- Chitrarthrai's VideoIndex: local All Videos through the MediaStore
  catalogue instead of a folder walk, so videos in deeper folders that
  the walk never reached now show up. On TV, `MODE_ALL_VIDEOS` now uses
  `VideoIndex.allVideos()`; the old `scanAllVideos()` depth-4 walk was
  deleted.
- Chitrarthrai's SecretStore: saved SMB passwords are sealed with a
  Keystore AES-256-GCM key (his own rewrite of the 3.4–3.5.5
  `EncryptedSharedPreferences` encryption). Servers are stored as JSON
  entries in `nexplayer_logins.xml`, excluded from backup and device
  transfer. Replaces the 3.4–3.5.5 store; one-time migration carries
  logins over from the 3.4–3.5.5 encrypted file, the pre-3.4 plain
  prefs, and the unreleased feature-branch store, then deletes the old
  copies. Backup rules (`backup_rules.xml` /
  `data_extraction_rules.xml`) added and wired into the TV manifest.
  All 7 old `servers()` call sites converted to the new API.
- Chitrarthrai's NexLog: the app's own logging.
- Three new settings (his): verbose / debug logs, playback history
  on/off, show videos in `.nomedia` folders.
- Chitrarthrai's security review (`docs/SECURITY_REVIEW_3.4.md`) and
  its fixes: copy path-traversal checks, no plain-text SMB passwords,
  hashed password fingerprint in diagnostics, `vlc.log` cleanup,
  private APK staging, no symlink following.
- The 4.0.1 migration fix (his store, our fix): the migration reads
  the released 3.4–3.5.5 encrypted logins first and never commits an
  empty store while the legacy file exists — that's why the TV's saved
  servers survived, where phone 4.0's migration had emptied the list.
- The split, TV-adapted: `BrowserActivity` went from 2,825 lines to
  1,578. Its listing, selection, search and playback are now four own
  classes — `ItemSource`, `SelectionManager`, `SearchFilter`,
  `PlaybackLauncher`. TV adaptations: SelectionManager keeps the TV
  side-panel selection bar (not the phone top bar) with the Dimm tint;
  PlaybackLauncher uses TV `AudioRouter.openAudio` (the phone
  `AudioPlayerActivity` / `AudioPlaybackService` branch was NOT
  ported); TV `collectSubtitles()` and the TV Up-next dialog kept. TV
  long-press menu, pick-mode navigation, load/loadShares/sign-in,
  pin/view-mode, USB monitor, and side-panel/D-pad wiring deliberately
  stayed in BrowserActivity.

Why: 4.0.0 is a major bump because the internals changed this much even
though the screen looks the same — the split makes the code safe for
another developer to touch, and the new login store is the one every
screen now reads and writes through. No phone-only code came over —
no TransferService, no audio service. Kept from TV 3.5.5: history cap
1,000 + `history_json_bak` backup, delete hotfix, Dimm, Leanback,
focus, favorites row, libVLC SMB, badges-only.

---

## v3.5.5 — 10 Dec 2026 (versionCode 37, phone 3.5.5 ported to TV)

APK: `nexplayer-3.5.5-tv-release.apk` — 51,468,811 bytes (49.1 MB),
versionCode **37**,
SHA-256 `7c3d1bc90a9e82d9d351bf44eb3af5ba3774ef365c0eda880989661485ec7963`.

What: the phone 3.5.5 history fixes, ported file by file — the watch
history cap and the history backup. Nothing else changed: the 3.5.4
delete hotfix is carried over, resume and deletes work exactly as
before.

How:
- History cap (`HistoryStore`, MAX_ENTRIES 1,000): on every save the
  oldest entries by "updated" timestamp are dropped until the history
  is back under 1,000. The just-saved entry is always the newest, so
  it is never pruned. An already-over-cap history trims on the first
  save after the update.
- History backup (`history_json_bak`, new key in `Prefs`): on every
  save the last known-good history is copied to the backup BEFORE the
  new one overwrites the main. If the main ever comes back unreadable,
  `load()` falls back to the backup and restores it as the new main —
  a single bad write then loses at most the very last change, never
  the whole history. If the backup is unreadable too, only then does
  it reset to empty. The phone's shipped logic was run through five
  cases off-device (normal save+load, main corrupted, both corrupted,
  cap at 1,005 saves, backup contents) and behaved as designed in
  all five; the TV port is the same logic.

Why:
- The history was one unbounded JSON string (`history_json`) — every
  video ever played added an entry, every save rewrote the whole
  string, every load re-parsed it, and a single unreadable string
  made `load()` reset everything to `{}`. The cap stops the
  forever-growth; the backup means a single bad write loses at most
  the very last change. The Room/SQLite split-out is the proper
  long-term fix, not done yet.
- Phone flavor in this tree untouched (2.1/code 10). No phone-only
  code came over with this port — no TransferService, no audio
  service, same as 3.5.4.

---

## v3.5.4 hotfix — 10 Dec 2026 (versionCode 36, version name still 3.5.4)

APK: `nexplayer-3.5.4-tv-hotfix-release.apk` — 51,468,225 bytes (49.1 MB),
versionCode **36**,
SHA-256 `29e094baaa1bc0a1a1cb11fc3751e1cb2fff989ad3cf2cae9a89d199076c4001`.

- Deletes of SMB files could fail with "File is in use" (Samba
  `NT_STATUS_SHARING_VIOLATION`) long after a copy or a thumbnail load.
  The file was not open in any other app — our own handles were holding
  it on the server. (Found the hard way: the TV was the holder, so the
  delete failed from the phone too until the TV app was force-stopped.)
- `SmbjCopy`: openRead/openWrite now share READ+WRITE+DELETE (was
  READ-only / WRITE-only). How: the share mode is what tells Samba
  what others may do while a handle is open; without DELETE in it,
  any open copy handle blocked deleting that file. SMBJ's own code,
  jcifs and Windows Explorer all open with all three.
- `ThumbnailLoader`: the head-chunk download's stream closes now live
  in a `finally`. How: before, the closes sat after the read loop —
  if a read or write threw, the JCIFS stream (and the server-side
  handle) leaked until the app died. Nothing else changed: same copy
  engine, same speeds, same delete flow.

## v3.5.4 — 10 Dec 2026 (phone 3.4–3.5.4 ported to TV)

APK: `nexplayer-3.5.4-tv-release.apk` — 51,467,966 bytes (49.1 MB),
versionCode **35**,
SHA-256 `0afd2ade265ff3c757f9cd1dbb2444181945e4a88c8c31d6462296502613def8`.

What: the whole phone 3.4–3.5.4 line, ported file by file — password
encryption, SMB2/3 by default, the SMBJ copy engine with signing off,
16 parallel copy workers, minSdk 23, `extractNativeLibs=true`.

How:
- Password encryption (`Prefs`): saved SMB logins now live in
  `EncryptedSharedPreferences` (AES256_GCM master key in the Android
  Keystore), never in plain prefs, with lazy one-time migration of
  pre-3.4 plaintext entries. Why: passwords were stored in plaintext
  (and rode along in auto-backup), on a player that keeps a saved
  login to the home server.
- SMB2/3 by default (`SmbClient`): JCIFS `minVersion` SMB202 when the
  toggle is off, SMB311 max, signing off. Why: the Cudy router offers
  every dialect up to SMB 3.1.1 — it is NOT SMB1-only, so the old
  SMB1 default was an unmeasured inference. The "Prefer SMB 1" toggle
  stays as an escape hatch for genuine SMB1-only servers.
- SMBJ copy engine (`SmbjCopy`, new file, `FileCopier`): smbj 0.14.0.
  `FileCopier` tries SMBJ first for every SMB side and falls back to
  jcifs on any failure, so a failed SMBJ setup can only cost speed,
  never the copy. Discovery, share listing, delete, APK install and
  browse/playback are untouched (jcifs / libVLC). Why: jcifs caps at
  64 KB per SMB request, so the upload topped out at the router's
  ~460 small write requests/sec = 29 MB/s on the phone; SMBJ
  negotiates multi-credit and sends up to the server's max write size
  per request. The phone measured 63–66 MB/s stable both ways on the
  same router and file (past CX File Explorer) — the TV has the same
  engine now, but TV speeds have not been measured yet.
- SMBJ signing off, dialects pinned to SMB 2.1. Why: SMBJ signed
  every packet by default and the router's Samba advertises signing,
  so the phone paid an HMAC over every packet on both the phone and
  the router's weak CPU — the hidden tax behind the upload stalling
  at 33. On the phone the fix took the upload 33 → 39–41 stable.
- 16 parallel copy workers (was 8), 16 x 512 KB chunks both ways, no
  upload special-case. Why: with signing off, the old worker-count
  data (measured with the signing tax) is worthless, and more, smaller
  chunks balance better and keep more requests in flight.
- minSdk 21 → 23 (Android 5 gone; encryption needs API 23+) and
  `extractNativeLibs=true` (the minSdk bump flipped it off, which
  would have made the APK ~99 MB; back to ~49 MB).
- `ApkInstaller` only: the JCIFS summary line now takes the Prefer
  SMB 1 flag, so the About/diagnostics text matches the real config.

NOT ported — phone-only, kept out of the TV tree on purpose:
- `TransferService` (foreground dataSync service, notification,
  wake + Wi-Fi locks) — the TV is mains-powered and copies run in the
  foreground; it does not need background transfers.
- The `isCancelled()` helper and dead-activity guards — those belong
  to the background-service flow.
- The audio service. TV keeps its own `TvAudioPlayerActivity` and
  audio player, `isDimm()`, the ThemeHelper Dimm tint on copy
  dialogs, and its "v2.5.4" / "v3.0-tv" comments.
- Verified in the packaged APK: `SmbjCopy` and
  `EncryptedSharedPreferences` present; `TransferService` and the
  phone audio service absent.

---

## v3.3.3 — selection-panel rings fixed for real

APK: `nexplayer-3.3.3-tv-release.apk` — 50,456,935 bytes (48.1 MB),
versionCode **33**,
SHA-256 `89cea5d3412b148c215e5b70371603cbb1d5a373c457a477e7910c01528e4b8e`.

- **The blue ring on Delete in Dimm was a 3.3.2 regression** — 3.3.2
  fixed only the TV theme file, but the panel runs under the main
  Dimm theme, whose Delete selector still pointed at the blue-ringed
  asset. The main Dimm theme now maps Delete to the Dimm danger
  asset.
- **The ring-inside design was the distortion** — the old focused
  assets drew the 3dp ring inside the outline, shrinking the fill
  and tightening its corners, so pills looked cut down next to
  unfocused neighbours. The fill is now inset 3dp in both states and
  the ring is drawn in the band around the fill, so the fill is
  pixel-identical focused and unfocused and only the ring appears.
- Ring colour is the Select All ring colour: deep coral `#BD6868` in
  Dimm for all three, blue `#0084FF` in White for Select All/Delete.
  White COPY keeps its white ring (blue-on-blue would be invisible).
- 11 nine-patches redrawn. No layout, Java or phone change. Tested
  on the Haier: confirmed fine.

## v3.3.2 — one focus ring for all three panel buttons

APK: `nexplayer-3.3.2-tv-release.apk` — 50,483,744 bytes (48.1 MB),
versionCode **32**,
SHA-256 `70a28fe6b112e5ea3915d7e0d3992d76035e9ca4fc0d2b4cac42ee4ac529880a`.

- The COPY button (focused) wore a white ring around its pink fill
  while its siblings showed none. Focus-ring colours disagreed per
  button; recoloured to the theme focus colour (blue in White, deep
  coral in Dimm, same 3dp geometry), with a new Dimm danger focused
  asset and selector. No layout, Java or phone change.
- Note: this fix missed the main Dimm theme, so Delete kept a blue
  ring in Dimm — fixed in 3.3.3.

## v3.3.1 — selection actions move to a side panel (TV only)

APK: `nexplayer-3.3.1-tv-release.apk` — 50,479,290 bytes (48.1 MB),
versionCode **31**,
SHA-256 `7092808b342fbd785993a3a54af18311a8f06a96f80b3735693ed4b111b30d2a`.

- The COPY button in the top selection bar was cut off at the right
  edge, and the bar sat at the top — reaching it from the 100th file
  meant scrolling all the way back up. Selection actions now live in
  a 280dp side panel that appears only while selecting; the list
  column shrinks beside it so no row is ever overlapped. D-pad Right
  from a row jumps onto the panel, Left returns to the list. Same
  card, pills and gaps as the old bar, same delete/copy/select
  methods; the top bar never shows on TV now. Phone untouched.

## v3.3 — SMB server/share rows get the folder-row gap

APK: `nexplayer-3.3-tv-release.apk` — 50,478,364 bytes (48.1 MB),
versionCode **30**,
SHA-256 `679f2045381a23bb225a9f1ea8e8385bce9804c27ef7e65abb95fdfb639207a9`.

- Internal memory folder rows had a clear gap while SMB server rows
  (TR3000, LAPTOP) were stacked touching — no ItemDecoration
  anywhere, gaps come only from item margins; folder rows had 8dp
  bottom margin, server rows had none. Fix: 8dp bottom margin on the
  TV item_server.xml root; servers and shares both use that layout,
  so both got the gap. No Java code touched.

## v3.0.1 — All Videos header gap, Local Network scan row removed, About says Dimm

APK: `nexplayer-3.0.1-tv-release.apk` — 50,478,372 bytes (48.1 MB),
versionCode **29**,
SHA-256 `838864afd31da80d22f77d8e536b8152a304449055a8548155d4d986b0b2b62c`.

- All Videos header search + grid buttons were touching (0dp gap);
  the view-mode button now has the same 8dp gap as the star button,
  matching other folders.
- "Scan network for servers" row removed from Local Network (Add a
  new server card already scans via SmbSetupActivity, which is
  untouched); Local Network now lists saved servers only.
- About on TV now says "Dimm theme in Settings" via a TV-flavor
  string overlay; phone About still says dark theme (correct there).
  SMB core, buffers, badges and favorites untouched.

## v3.0 — port phone 2.5.7–3.2, with the TV cut

APK: `nexplayer-3.0-tv-release.apk` — 50,479,034 bytes (48.1 MB),
versionCode **28**,
SHA-256 `cbb5c9683d0a2067e3acd77c5355b1e83346da59e9956c137ca9464e510b82bc`.

- Phone 2.5.7–3.2 changes ported to the TV tree: speed, delete and
  copy fixes (%20 decoding + per-worker JCIFS contexts), popup
  scroll fix, pin-order favorites (favorites_json + migration),
  everything theme-aware for White/Dimm.
- The TV cut: the Favorite heading on TV is a plain label (clicking
  it opens NO panel); the horizontal favorites row (D-pad scrolling,
  sharp solid 18dp ring selectors, cards as-is, no "Folder" subtitle)
  is now the favorites UI. All Videos card moved to Browsing with a
  real flat newest-first list + TV-keyboard search.
- Consequence of the cut: nothing on Home opens the favorites popup
  anymore (its only opener was the old Favorite card) — popup code
  kept intact.

---

## v2.5.4 — ALL hardcoded author values removed (same as phone 2.5.6)

APK: `nexplayer-2.5.4-tv-release.apk` — 50,472,634 bytes (48.1 MB),
versionCode **27**,
SHA-256 `4f1b0aecc2f66c368862eb524d45bd6dbc2ae9dc51ea247b780f41c7105a601e`.

- **No more forced router.** Scans start from the real Wi-Fi gateway
  plus the subnet. No `192.168.10.1` anywhere in the scan, sort or
  quick scan.
- **One shared sort.** Last-used server first, then alphabetical. The
  three copied checks that pinned one address to the top are gone.
- **No more `TR3000`.** The name shown is only ever discovered (NBNS,
  then reverse DNS); if there is none, the IP is shown.
- **Blank setup form.** No prefilled login, no default host in code
  — the form prefills only from the host the user actually typed or
  selected. Known leftover: the TV setup layout
  (`app/src/tv/res/layout/activity_smb_setup.xml`, host field) still
  has the old `android:text` prefill, so on TV the host still shows
  it on first open. One-line removal, planned next.
- **No more share guesses.** No `sda1` / `sda` / `USB` fallback. If a
  server does not list its shares, the user types the share name once
  and it is remembered for that server.
- Phone flavor untouched; everything that worked stays working.

## v2.5.3 — 30 s history auto-save (TV only) + Up-next only when the episode genuinely ended

APK: `nexplayer-2.5.3-tv-release.apk` — 50,469,913 bytes (48.1 MB),
versionCode **26**,
SHA-256 `494bbe43e161b3014f811f592ca93b6c8751b7bf9f5fe73a823b95aaf486fa7b`.

- **30-second auto-save of watch history, TV only.** The position used
  to be saved only on events (pause, leave, finish, sleep timer,
  close), so a crash or TV power cut mid-play lost everything since
  the last event. Now, while an episode plays, the position is saved
  every 30 seconds — a crash or power cut loses at most 30 seconds.
  Only while playing, never while paused. Same save as before, so the
  history setting and the watched rule are unchanged. Also in the TV
  audio player.
- **Up-next prompt only when the episode genuinely ended.** The
  "Play next / Stay here" prompt used to appear on any return to the
  folder, including an intentional Back press mid-episode. Now it
  only appears when the episode counts as watched (position inside
  the last 3 minutes). An intentional Back just returns to the folder
  quietly, with the resume position still saved.
- Phone flavor untouched.

## v2.5.2 — version-only bump (source, no build)

- TV flavor: versionName `2.5.2`, versionCode **25** (above 2.5.1 code 24).
- No code changes, no new APK. About / Home About row / TV About card
  read the version dynamically, so a future 2.5.2 build shows "NexPlayer
  2.5.2" / "v2.5.2" on its own. Phone flavor untouched.

## v2.5.1 — Dimm palette rework

APK: `nexplayer-2.5.1-tv-release.apk` — 50,469,601 bytes (48.1 MB),
versionCode **24**,
SHA-256 `ace2a5e81369c9f3dccae8d6e3edd6dfdb6df17bb9883cd2c777d71175837130`.

- The v2.4 Dimm colours felt harsh, so the palette was reworked to
  soothing colours: primary coral pink `#EA9897`, background warm ivory
  `#F4EFE8`, secondary muted sage `#A3A88B`, surface cream `#E5D9CC`,
  text warm charcoal `#403A35`, focus outline deep coral `#BD6868`.
  The old pink background and `#A85D68` are gone.
- Nothing else changed — palette only, no new features.

## v2.5 — queue rows + Dimm reaching Home and the copy dialog

APK: `nexplayer-2.5-tv-release.apk` — 50,471,025 bytes (48.1 MB),
versionCode **23**,
SHA-256 `c4b9509d5bd16b2de97b37f9b2a8624bf5868be3ec84d525bef429c96e8201f0`.

- Fixed: audio queue rows showed only the playing song's name — the
  rest were white text on light cards, invisible. Every row shows its
  song now.
- Fixed: Dimm didn't reach Home (it sat underneath in the back stack)
  or the copy progress dialog. Home is recreated on resume when the
  theme changes, and the dialog is tinted per theme.

## v2.4 — options menu, audio icons, COPY HERE + Dimm theme

APK: `nexplayer-2.4-tv-release.apk` — 50,470,920 bytes (48.1 MB),
versionCode **22**,
SHA-256 `94ad38cad4616fbd5912a41aaf7d7e8d10896932ba3ddd5619a76d14a8adead8`.

- Fixed the awkward options menu (rows stretched to 126dp, text stuck
  at the top) — rebuilt compact like the favourites popup, 56dp rows.
- Fixed invisible audio player icons (white on white) — every button
  shows a clear icon now.
- Fixed COPY HERE sitting at the bottom of the list — now a fixed bar
  under the header.
- Added the Dimm theme (coral `#EA9897` replaces white, `#A85D68`
  replaces sky blue, all over the UI) replacing the broken dark mode
  on TV.

## v2.3 — delete, cross-platform copy, multi-select, audio player

APK: `nexplayer-2.3-tv-release.apk` — 50,406,217 bytes (48.1 MB),
versionCode **21**,
SHA-256 `b1b792d51e4bf57c8aad0567245e6b2f7a6c0da57d2de502606e0a9a80a43a48`.

- Added: delete files and folders (long-press OK, confirm first, never
  a storage root).
- Added: copy files and folders cross-platform (Internal / SMB / OTG)
  with the fast parallel engine.
- Added: TV-style multi-select + Select all.
- Added: proper audio player (no background play).
- Selectors on every control; sharp, solid buttons.
- Fixed: the TV layout's missing USB card slot (absent since the phone
  port).

## v2.2 — version-only bump (source, no build)

- TV flavor: versionName `2.2`, versionCode **20** (above 2.1 code 19).
- No code changes, no new APK. About / Home About row / TV About card
  read the version dynamically, so a future 2.2 build shows "NexPlayer
  2.2" / "v2.2" on its own. Phone flavor untouched at 1.1 / code 9.

## v2.1 — version-only bump (source, no build)

- TV flavor: versionName `2.1`, versionCode **19** (above 2.0 code 18).
- No code changes, no new APK. Phone flavor untouched at 1.1 / code 9.

## v2.0 — USB/OTG storage card + Permissions & setup wizard

APK: `nexplayer-2.0-tv-release.apk` — 48.0 MB, versionCode **18**,
SHA-256 `fe234bf50ee965e974e5d3d5ef943c7ebe1dfad3c5cd4ff1fc4232c7ee520538`.
Confirmed working on the 4K Android TV.

### Added — USB/OTG storage card (ported from original VLC)

- A "USB storage" card appears on Home (Browsing row) **only while a
  USB/OTG drive is plugged in and mounted** — plug it in, the card pops
  up with no restart needed; unplug it and the card disappears. The
  card never appears for internal storage or SMB, only real removable
  volumes.
- Ported from original VLC (`ExternalMonitor` — mount/unmount/eject
  broadcasts plus USB attach/detach, with a `/storage` fallback scan).
  Volumes are listed via `StorageManager` (removable + mounted +
  readable), labelled with the drive's own name.
- Tapping the card browses the drive like any other folder — same
  listing, same resolution badges, same resume / favorites / Up-next
  behaviour, same player and VLC decoding.
- Unplug safety: if you are browsing a USB folder and the drive is
  removed, the app shows "USB storage removed" and goes back Home —
  no crash, no stuck screen.
- APK install from local files: APKs in USB/internal folders are now
  listed too, and tapping one installs it the same way as from SMB
  (confirm dialog, install-unknown-apps gate, download-to-Downloads,
  real error messages) — no login, no SMB involved.

### Added — Permissions & setup wizard (Settings)

- Settings has a new "Permissions & setup" entry opening a 3-step
  wizard: **1. Storage** (live all-files / media access state, grant
  from here), **2. SMB User Mode** (saved servers, open the existing
  SMB setup to change the login), **3. USB / OTG** (attached devices
  and mounted volumes, live refresh, and what to do when a drive is
  attached but not mounted). D-pad usable throughout.
- The wizard reuses the existing screens and flows — nothing rebuilt.
  Leaving it never wipes or resets anything; a step only changes when
  you act on it.
- The monitor, wizard and local-APK code live in shared source, so the
  phone build reuses them later — only the phone Home wiring for the
  USB card is still to do.

### Not changed

Home cards stay 196×126dp, 3 file rows per screen, redesigned favorites
popup with focusable rows, SMB browsing/auth/saved login, media listing
and order, resolution badges, badges-only, favorites, resume, APK
install from SMB, Up-next prompt + per-folder subtitle memory +
Up-next chip, Downloads fix, diagnostics, background JCIFS
construction, anti-aliased corners, player, subtitles/audio, themes,
focus/selection. Streams stays deleted. Phone flavor untouched.

## v1.9 — fixed the v1.8 regressions

APK: `nexplayer-1.9-tv-release.apk` — 47.9 MB, versionCode **17**,
SHA-256 `12c5a19ce1cff5b91d26ce30500dbcf3fd470da345914152bb3386bf9cf4a2c7`.

### Fixed — Favorites popup: only CANCEL was selectable (v1.8 regression)

- The v1.8 popup used a `ListView` whose rows only answer
  `state_focused`, while list selection sets `state_selected` — so the
  rows never showed a focus ring and the D-pad could only ever reach
  CANCEL.
- Fixed: the rows are now real focusable views in a plain layout, with
  an explicit focus chain — Down moves through every favorite row to
  CANCEL, Up moves back, the first row takes focus when the popup
  opens, and OK on a row opens that folder. Behaviour otherwise
  identical.

### Fixed — corners distorted everywhere; clean and sharp now

- Root cause, measured: the nine-patch corner assets were drawn with
  no anti-aliasing — hard 1px staircases on every arc edge. At the
  smaller v1.8 card size the staircase read as wavy, distorted
  corners on every card, row and button.
- Fixed: **every TV nine-patch asset redrawn at 4× supersample, then
  downscaled to native size with LANCZOS** — real anti-aliased arc
  edges. The output assets stay at their exact native size (**0%
  upscale**, inside the 5–7% cap); the supersampled drawing is what
  makes the edges clean and sharp.
- Card assets now render 1:1 at the v1.8 size (392×252px native for
  196×126dp @2x) with **zero** stretch compression in their main use.
  Same colours, same 18dp radius, same 6px ring / 2px hairline, same
  concentric-corner rule. All asset self-checks passed (anti-aliased
  edges present in every rounded corner, stroke thickness, stretch
  zones only on straight middles).
- The v1.8 sizes are unchanged (home cards 196×126dp, file rows 104dp,
  3 per screen).

### Not changed

No behaviour changes: home cards stay ~30% smaller, 3 file rows per
screen, the redesigned favorites popup look, SMB, badges, favorites,
resume, APK install, Up-next + subtitle memory + chip, Downloads fix,
diagnostics, background JCIFS construction, player, themes, focus
elsewhere. Streams stays deleted.

## v1.8 — cosmetic: smaller home, denser rows, redesigned favorites popup

APK: `nexplayer-1.8-tv-release.apk` — 47.9 MB, versionCode **16**,
SHA-256 `ed704ede21e1f4c7e684f974500fdff79230f1d8228e37d59670d296f92ca3c3`.

### Changed — home cards ~30% smaller

- Home cards 280×180dp → **196×126dp** (exactly 70% linear), with
  icon, padding and text scaled to match so nothing is cramped or
  clipped. Same layout, same order, same rows, same D-pad focus.
  Corner radius stays asset-defined (18dp), so inside/outside corners
  stay concentric.

### Changed — folder rows smaller, 3 per screen

- File rows 134dp → **104dp** tall (smaller thumbnails, tighter
  padding, slightly smaller text), so 3 episodes fit on one screen
  instead of 2. Badges and the Up-next chip stay fully visible.
  Grid mode scaled to match. Same list, same order, same tap /
  long-press behaviour.

### Changed — favorites popup redesigned

- The old flat grey system dialog is gone. New custom dialog: white
  rounded card using the same nine-patch asset as the home cards,
  blue star + "Favorites" title, rows with the same 3dp blue focus
  ring as every card/button, and CANCEL as a proper blue primary pill.
  Same behaviour: same list, tap opens the favorite, CANCEL / Back
  dismisses. Every visible surface reuses a designed image asset —
  no XML shapes.

### Not changed

Cosmetic only — no behaviour changes at all. Phone flavor untouched.

## v1.7 — the real fix: APK install from SMB finally works

APK: `nexplayer-1.7-tv-release.apk` — 47.9 MB, versionCode **15**,
SHA-256 `b0c9223491261e36727a40dfaeaf63f5f402a9369f64eef19db6f2c092617098`.
Confirmed on the TV: the APK now downloads and installs/updates
successfully from SMB.

### Fixed — `NetworkOnMainThreadException` (the proven cause)

- The v1.6 diagnostics showed the exact exception for all three
  construction attempts: `NetworkOnMainThreadException`. JCIFS
  context construction does a network lookup
  (`InetAddress.getLocalHost()`) inside `new BaseContext(...)`, and
  Android forbids any network operation on the main thread — but the
  app built its JCIFS client in activity field initializers, which run
  on the UI thread. The exception was swallowed (v1.2–v1.5) or
  recorded (v1.6), the context stayed null, and every JCIFS call
  failed with a misleading error. It was never a login problem, never
  a network problem — the credentials were fine all along.
- Fixed: **the JCIFS context is now built on a background daemon
  worker thread** — the constructor only stores the properties and
  starts the thread, and does no network work. Every JCIFS use waits
  for the context (up to 10 s, background threads only — a main-thread
  caller never waits, so this can never freeze the app).
- Belt-and-braces: the device's own LAN IPv4 address is set as the
  JCIFS `laddr` (both `netbios.laddr` and `smb.client.laddr`), so
  construction never needs the hostname lookup at all. No IP is ever
  hardcoded — the address is enumerated from the device itself.

### Changed — diagnostics dialog trimmed

- The v1.6 dialog had grown very long (three full stack traces
  repeating). Now the dialog shows a short one-line summary per
  attempt, and the full detail goes only into the diagnostics text
  file. The dialog fits a TV screen again.

### Not changed

All v1.2–v1.6 features intact. Phone flavor untouched.


---

## Troubleshooting

- **No sound?** Go to Settings → Audio output and change it to
  **OpenSL ES**.
- **USB drive not showing?** The USB card only appears while a drive
  is plugged in and readable — unplug it and the card goes away.
- **APK won't install from the share?** The app asks for the install
  permission when needed; if the download fails, the on-screen Details
  show the exact error, and the same text is saved to
  `Downloads/NexPlayer-apk-diagnostics.txt`.
