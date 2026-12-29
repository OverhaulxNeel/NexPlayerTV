<p align="center">
  <img src="docs/app-icon.png" width="128" height="128" alt="NexPlayer TV icon">
</p>

# NexPlayer TV

A personal VLC-based video player for Android TV, made for playing movies
and series from an SMB share.

It finds the server on your Wi-Fi, signs in once, remembers the login
encrypted, and plays everything with real VLC codecs — 1080p series,
4K HDR movies — on a clean Leanback home screen made for the TV.

Package: `neel.nex.player` · Current version: **7.1.1** (Dec 2026,
versionCode 73) · Latest release: [v7.1.1](https://github.com/OverhaulxNeel/NexPlayerTV/releases/tag/v7.1.1).

The phone version lives in the separate [NexPlayer](https://github.com/OverhaulxNeel/NexPlayer) repo.

## What's new in 7.1.1

- Discovery/SMB, DLNA, player, library/history/favourites and
  APK/install hardening round: bounded discovery and listing caps,
  stricter track/history/favourite matching, partial-list and
  unreadable-folder notices, and a USB storage crash gate for
  older Android versions (OTG behaviour unchanged).

## What's new in 7.1.0

- Security port round: credential, DLNA, SMB, log, file-operation,
  favourites and update-check hardening from the phone audit fixes,
  adapted for TV. UI, selectors and playback unchanged.

## What's new in 7.0.4

- Stale discovered SMB servers are pruned by a completed scan;
  long-press an unsaved discovered server to Remove it. Saved
  servers always stay.

## What's new in 7.0.3

- DLNA titles can never trigger the install flow; name-host servers resolve before play; saved logins are not auto-resent on a proven different network.

## What's new in 7.0.2

- First play after an update no longer waits on a font-cache rebuild (prewarm re-runs once per version).

## What's new in 7.0.1

- Smart-sign upload speed stable (copy wake/Wi-Fi locks, phone parity).

## What's new in 7.0.0

- libVLC 3.7.8, player aspect/freeze/fluidity fixes, SMB login/forget/signing fixes ported from phone 7.0.0.

## What's new in 6.0.6

- Final dead-code cleanup; UI and playback unchanged.

## What's new in 6.0.5

- White inner rectangle inside cards on focus change fixed.

## What's new in 6.0.4

Familiar layout restored, clearer accent focus, smooth selector crossfade, no floating lift or airy spacing.

## What's new in 6.0.3

- No whole-screen transitions; favourite star state is clear again.
- Floating-air polish: focus crossfades and a slight lift, roomier
  grid/header/chip/settings spacing, smoother list scrolling.

## What's new in 6.0.2

- Seamless opaque screen transitions: no ghost overlap or double titles.

## What's new in 6.0.1

- One-page About, 25% less-round selectors, debug-log fix, consistent screen motion.

## What's new in 6.0.0

- DLNA media servers, built in and off by default — turn it on in
  Settings and a DLNA card appears in Browsing. Read-only browse/play.
- Google now-playing: TV playback shows in phone/Google media
  controls with play, pause, seek, next and stop.
- SMB sign-in has a **Remember password** box; unticked keeps the
  password only until the app closes. Email usernames now play.
- Prefer SMB 1 is off by default (a stored on flips off once; the
  toggle stays for old servers).
- Hardened release build: code/resource shrinking, no backup,
  HTTPS-only, v2+v3 signing, minimum Android 7 (API 24).
- Gentle fade/slide polish on controls, panels and listings.
- Update checks now point at the OverhaulxNeel account.

Full history: [CHANGELOG.md](CHANGELOG.md).

## Features

- **Leanback home** — Favorite + All Videos rows, Browsing, Other, D-pad
  navigation with a focus ring that follows the card's rounded corners.
- **All Videos, indexed** — from the MediaStore catalogue, so videos in
  deeper folders show up.
- **D-pad player** — OK play/pause, Left/Right ±10s, Menu for
  subtitles/audio/layout panels, focusable seek bar.
- **SMB, the VLC way** — LAN discovery, share/folder browsing with libVLC,
  the native VLC login dialog, logins sealed with a Keystore AES-256-GCM
  key and stored as JSON, SMB2/3 by default (up to 3.1.1) with a *Prefer
  SMB 1* toggle for old servers.
- **Smart resume** — resumes at the exact second you stopped (unless in
  the last 3 minutes), opens a folder on the next unwatched episode, and
  remembers subtitles per folder. History is capped at 1,000 entries and
  backed up, so one corrupt history can't wipe every resume position.
- **Audio & subtitle memory** — your audio and subtitle picks are
  remembered per file, by track name, so a manual pick (or "Disable
  track") survives reopening. Capped at 1,000 entries, backed up like
  History. Audio picks also carry forward across the whole folder, so
  the next episode plays the same audio without picking again.
- **Resolution badges** — 4K / 1080p / 720p / SD by the shorter side, from
  parsed video-track metadata.
- **Copy & delete** — delete files and folders, copy between Internal, SMB
  and OTG with the fast SMBJ parallel engine, multi-select with Select all.
- **USB storage** — plug in a USB/OTG drive and a card appears on Home;
  unplug it and it's gone.
- **Install APKs from the share** — tap an APK in an SMB folder to download
  and install it.
- **Audio player** — songs open in a proper player with a queue.
- **DLNA (off by default)** — media servers on your Wi-Fi (a PC, NAS,
  Jellyfin, Plex) in Browsing, read-only, via libVLC's UPnP.
- **Google now-playing** — MediaSession title/artwork/state with
  play/pause/seek/next/stop for phone and Google media controls.
- **Dimm theme** — a warm theme (coral, ivory, cream, sage) that replaces
  dark mode on TV.
- **Setup wizard & settings** — permissions and SMB setup in Settings, plus
  verbose logs, history on/off, and show videos in `.nomedia` folders.
- **VLC-faithful decoding** — per-file hardware decoding, VLC's deblocking,
  network caching tuned for SMB.

## Tech

**SMB signing** — each SMB packet can carry a signature proving it
was not altered in transit. Signing costs speed, so three modes:
*Sign On* signs everything, safest and slowest. *Sign Off* signs
nothing, fastest. *Smart Sign* (default) signs browsing, login and
playback, and leaves bulk copy unsigned for full speed.

- Engine: prebuilt libVLC **3.7.8** (`org.videolan.android:libvlc-all:3.7.8`).
- SMB discovery: JCIFS-ng 2.1.10; browsing is libVLC; copy engine is SMBJ 0.14.0 with jcifs fallback.
- Java · AGP 8.5.2 · compileSdk / targetSdk 34 · minSdk 24 · Leanback 1.0.0.
- Tested on a 4K Android TV.

## Troubleshooting

- **No sound?** Settings → Audio output → **OpenSL ES**.
- **USB drive not showing?** The card only appears while a drive is plugged
  in and readable.
- **APK won't install from the share?** The on-screen Details show the exact
  error.

## Build

Requirements: JDK 17, Android SDK with platform 34 + build-tools 34.0.0,
Gradle 8.14.1.

```bash
./restore-assets.sh   # decodes the binary assets (icons, banner, nine-patches, wrapper)
./gradlew assembleTvRelease
# APK: app/build/outputs/apk/tv/release/app-tv-release.apk
```

`local.properties` (with `sdk.dir`) is not in the repo — create it or set
`ANDROID_HOME`. The release keystore is not in the repo, so a build from
here is unsigned and cannot install over a released APK without
uninstalling first.

Binary files (launcher PNGs, TV banner, nine-patch PNGs, Gradle wrapper jar)
are stored base64-encoded under `binary-assets/` — the GitHub API only
carries text — and `restore-assets.sh` decodes them back.

## Source tree

```text
NexPlayerTV/
├── app/                        # Android TV app module
│   ├── build.gradle            # app build config (version, signing, shrinking)
│   ├── proguard-rules.pro      # R8 keep rules
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/           # shared app source (package neel.nex.player)
│       │   └── res/            # layouts, drawables, values, themes
│       ├── tv/                 # TV (Leanback) source set: java/ + res/
│       ├── phone/              # phone-flavour source set: java/ + res/
│       └── test/               # unit tests
├── docs/                       # spec, final-build notes, security review
├── binary-assets/              # base64-encoded binaries (icons, banner, nine-patches, wrapper)
├── restore-assets.sh           # decodes binary-assets/ back into place
├── build.gradle                # root build config
├── settings.gradle             # Gradle project settings
├── gradle.properties           # Gradle/AndroidX properties
├── gradle/                     # Gradle wrapper
├── gradlew / gradlew.bat       # Gradle wrapper launchers
├── CHANGELOG.md                # release history
├── LICENSE                     # GPLv2
└── README.md                   # this file
```

## Credits

- **[Chitrarthrai](https://github.com/chitrarthrai)** — collaborator since
  Dec 2026. He implemented VideoIndex, SecretStore, NexLog, the three new
  settings, the VAPT security audit and hardening, the security review (`docs/SECURITY_REVIEW_3.4.md`) and its
  fixes (copy path-traversal checks, no plain-text SMB passwords, hashed
  password fingerprint, `vlc.log` cleanup, private APK staging, no symlink
  following), and the JSON saved-server store + migration. On top of his
  work we did the TV-adapted activity split and the migration fix that
  keeps the Local Network list intact.

Built on [VideoLAN](https://www.videolan.org/)'s libVLC and the VLC for Android
open-source project.

## License

GPLv2 — see `LICENSE`.
