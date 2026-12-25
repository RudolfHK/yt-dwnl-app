# Media Keep

*(Formerly "ReelTune", originally "Audio Saver" — renamed in December 2026, once it saved videos as well as songs.)*

A small, single-purpose Android app: **paste or share a YouTube link → the song (and/or the video) appears on your phone.**
Paste a **mix, album or playlist** link instead and it lists the songs so you can tick which ones to download.
For a single video you choose what to save: **audio, video (MP4), or both**. A **history** lists every download — what was
saved where, and what failed and why, in plain words. It is searchable, plays a saved file on tap and can delete
files from the phone. New links can be added while a download runs: they wait in a **queue**. Sharing a video from
the YouTube app opens a **small sheet** over it: pick audio or video, tap Download, keep watching. Optional **advanced
settings** (side menu) add Opus or MP3 output, cutting intros and silence, loudness tags, cover art, smarter titles,
editing tags before saving, subtitles next to videos and synced lyrics next to songs (both optional), "only new songs" for playlists, parallel downloads and an
update check.
No library, no accounts, no in-app playback, no browsing.

> **Personal use only.** Use this app only for content you have the right to download: your own uploads, content under a
> licence that allows it (e.g. Creative Commons), or where personal copies are permitted by your local law. It does not
> and will not bypass paid or DRM-protected content. This is the same stance NewPipe takes; the app shows this notice too.

- Kotlin + Jetpack Compose, minSdk 29 (Android 10), compile/target SDK 37 (Android 17)
- Extraction: [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor), behind a swappable interface
- Output: Opus by default (YouTube's best audio stream as a `.opus` file, not re-encoded, so it's ready right after
  the download), with embedded title/artist/year tags and the thumbnail as cover art, saved to `Music/MediaKeep`
  through MediaStore — **no storage permission**. Optionally M4A (YouTube's own AAC, not re-encoded, written as a
  standard M4A) or MP3 (encoded on the phone, for old players).
- License: **GPL-3.0-or-later** (required by NewPipeExtractor, see below)

## The name

**Media Keep** — it keeps your media: the songs and videos behind YouTube links, saved on the phone. Plain and
descriptive, and without "YouTube"/"Tube", which are Google trademarks. (The shortlist also had *ReelTune* — the
name for a few days — *VidTune*, *ClipKeep*, *TuneReel* and *KeepTrack*.) People see "Media Keep"; wherever the name
ends up in a path or file name it's written without the space: `Music/MediaKeep`, `Movies/MediaKeep`,
`MediaKeep-1.2.apk`. Renaming again means the `app_name` string, `MediaStoreAudioSink.FOLDER` and the release file
name in `release.yml`.

- New files go to `Music/MediaKeep` and `Movies/MediaKeep`. Files saved under the earlier names stay where they are
  (`…/AudioSaver`, `…/ReelTune`); the history still finds and plays them.
- The internal package and application id (`io.github.rudolfhk.audiosaver`) are unchanged on purpose: a new id
  would make Android treat it as a different app — no update over the old one, history and settings gone.

## Building

- **Android Studio** Rabbit 3 or newer (AGP 9.5, compileSdk 37): open the project folder, let it sync, run
  the `app` configuration. Install *Android 17 (API 37) SDK Platform* in the SDK Manager if Studio asks.
  If the editor shows hundreds of red "Unresolved reference" errors and marks most of the code "never used", the
  sync didn't finish (usually an older Studio or the missing API 37 platform), not a problem in the code: update,
  then *File → Sync Project with Gradle Files* (and, if needed, *File → Invalidate Caches → Restart*).
  A healthy project has no lint warnings (`./gradlew :app:lintDebug`) and no compiler warnings.
- **Command line:** `./gradlew :app:assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`
- **CI:** every push runs `.github/workflows/build.yml`: unit tests, lint and the debug APK (attached to the run as
  the `audiosaver-debug-apk` artifact, so you can install without building locally), plus **instrumented tests on
  Android emulators (API 29 and 35)** that check the video and audio files the way a phone reads them. The
  real-YouTube tests run in `daily.yml` (see *Daily checks*).
- **Releases:** `release.yml`, see *Releases and updates* below.

NewPipeExtractor is only published on JitPack. If JitPack ever fails to serve the pinned commit, do what NewPipe does:
change the hash in `gradle/libs.versions.toml` (e.g. use a different, newer commit, or add/remove a character so JitPack
rebuilds it).

## Releases and updates

Every release must be signed with the same key. Android installs an update only over an app with the same
signature, so a lost key means every user has to uninstall and start over. The key lives on your computer and in
the repository's secrets, never in the repository.

### The release key (once)

On your own computer, in a bash terminal (on Windows *Git Bash*, which comes with Git for Windows), ideally with the
GitHub CLI signed in (`gh auth login`). The script finds `keytool` in Android Studio's usual folders:

```
./scripts/create-release-key.sh
```

It asks for a password (twice, at least 12 characters) and creates `~/mediakeep-release.p12`: RSA 4096, valid for
100 years. With `gh` it then stores the four secrets and the certificate fingerprint for you. Without `gh` it writes
`~/mediakeep-release.p12.base64.txt` and prints what to add under *Settings > Secrets and variables > Actions*:

| Name | Kind | Value |
|---|---|---|
| `AUDIOSAVER_KEYSTORE_BASE64` | secret | the content of the `.base64.txt` file |
| `AUDIOSAVER_KEYSTORE_PASSWORD` | secret | the password |
| `AUDIOSAVER_KEY_ALIAS` | secret | `mediakeep` |
| `AUDIOSAVER_KEY_PASSWORD` | secret | the same password |
| `RELEASE_CERT_SHA256` | variable | the fingerprint the script printed (optional, recommended) |

Then delete the `.base64.txt` file and keep `mediakeep-release.p12` and the password in a password manager or a
second safe place. Key files are in `.gitignore`.

### Publishing a release

*Actions > Release > Run workflow*, enter a version like `1.0.0`. Or push a tag: `git tag v1.0.0 && git push origin
v1.0.0`. The workflow:

- stops with "No release key" when a secret is missing. It never publishes a build signed with a throwaway key.
- derives the version code from the version: `1.2.3` becomes `1002003`, so a higher version always installs over a
  lower one. Each part goes up to 999. `1.2` counts as `1.2.0`.
- runs the unit tests and lint, builds the release APK and checks its signature. With `RELEASE_CERT_SHA256` set, a
  different key stops the release.
- publishes `MediaKeep-1.0.0.apk`, its `.sha256` file, the SHA-256 and the certificate fingerprint in the release notes.

*Run workflow* shows up for workflows on the default branch. On another branch, push a tag instead.

Debug builds (Android Studio, the CI artifact) are signed with a different key. A phone with such a build has to
uninstall it once before the first release installs. After that, releases update each other.

### Updating in the app

With *Check for updates* on, the update card offers **Download and install** when a newer release has an APK:

1. The app downloads the APK from the release and compares its SHA-256 with the one GitHub lists for the file (or
   the `.sha256` file). A wrong or missing checksum stops here.
2. It reads the APK: same app, a higher version, signed with the same key as the installed app. A copy signed with
   another key (a test build) gets "This copy of Media Keep is signed with a different key (a test build), so it
   can't update itself", not a failed install.
3. The first time, Android asks to allow "Install unknown apps" for Media Keep. The card waits and goes on after
   *Allow*.
4. Android shows its own "Update this app?" dialog. Android checks the signature again itself.

The card shows the progress, *Cancel* during the download and a clear message with *Try again* when something fails.
Downloads are kept in the app's cache until that version is installed.

### Automatic updates (off by default)

*Advanced settings > Install updates automatically* (needs *Check for updates*). A background job runs every 6
hours or so, only on Wi-Fi (an unmetered network) with enough battery and storage, and survives reboots:

1. When a check is due, it runs it. Still once a day at most.
2. It downloads a newer release and checks it exactly like *Download and install*.
3. While a download runs or waits, or a Media Keep screen (the share sheet too) is open, it waits: again after 15
   minutes, then 30, 45 and so on.
4. Android 12 and newer install it without a dialog. The app holds `UPDATE_PACKAGES_WITHOUT_USER_ACTION`, which lets
   an app update itself. Android needs "Install unknown apps" allowed for Media Keep once, the setting shows *Allow*
   until it is. Afterwards a notification says "Updated to 1.0.1".
5. Android 10 and 11 can't install without asking. There, and whenever Android wants an OK anyway, the notification
   "Media Keep 1.0.1 is ready" opens Android's dialog.

Each release is tried once. One that can't be installed here (signed with another key) isn't downloaded again.
Turning the setting off and on again forgets that.

### Daily checks (off by default)

`daily.yml` does nothing on its schedule until you turn it on: *Settings > Secrets and variables > Actions >
Variables*, add `DAILY_CHECKS` with the value `on`. *Actions > Daily checks > Run workflow* works at any time.

- **Live YouTube tests:** the real-YouTube tests, every day at 05:17 UTC. When YouTube answers GitHub's network
  with a bot check or a rate limit, the test counts as "no verdict" (skipped), not as failed. A real failure turns
  the run red, and GitHub emails you. The run summary lists every test with its result.
- **NewPipeExtractor updates:** reads which extractor the NewPipe app's `dev` branch builds against. When that
  differs from ours, it changes the version everywhere (`scripts/extractor_update.py`), runs the unit tests, lint,
  the debug build and the live tests with it, and opens a pull request with the results. A failing test makes it a
  draft. For this, allow *Settings > Actions > General > Allow GitHub Actions to create and approve pull requests*.
- **Automatic releases:** only with a second variable, `AUTO_RELEASE` with the value `on`. See below.

GitHub runs schedules only from the default branch, and turns them off after 60 days without activity in the
repository. Pull requests opened by Actions don't start the Build workflow: run it on the branch for the device tests.

### Automatic releases (off by default)

With `AUTO_RELEASE` set to `on` (next to `DAILY_CHECKS`), a newer extractor reaches the phones without you:

1. The daily run takes the **latest release**, not the branch, so unreleased work never ships by itself. It changes
   only the NewPipeExtractor version, to the one the NewPipe app builds against. A new version name for the same
   code is skipped.
2. The live YouTube tests run with it. A failure stops here. A bot check ("no verdict") doesn't.
3. The commit goes to a temporary branch such as `auto-release/v1.0.1`. `build.yml` runs on it exactly as for a
   push: unit tests, lint, the debug build and both emulators.
4. Only when all of that passed, `release.yml` publishes it as the next patch version (`1.0.0` becomes `1.0.1`),
   signed with the release key, with both extractor versions and the live results in the notes. The temporary
   branch is deleted afterwards. The release's tag keeps the commit.
5. The extractor pull request is merged too when its tests passed, so a later release from the branch keeps the new
   extractor. `release.yml` refuses a release with an older extractor than the latest release ("Merge the extractor
   pull request first").

Phones with *Install updates automatically* then update by themselves, the others show the update card.

- **The first release is by hand.** Automatic releases build on the latest one, so publish `1.0.0` yourself.
- **Pause** by setting `AUTO_RELEASE` to anything else, or deleting it. The pull requests keep coming.
- A failed run tries again the next day, until the latest release has NewPipe's extractor.
- After a patch version of 999, publish the next version by hand.

## Project layout

```
core/            Pure Kotlin/JVM, no Android. Unit-tested on the JVM.
  link/          YouTubeLinkParser: paste/share text -> VideoId, or a mix/album/playlist CollectionRef, or why not
  collection/    CollectionListing: the pick-your-songs list (selection, load more, de-dup, 200-song cap, only new songs)
  engine/        ExtractionEngine interface + models + FailureReason   <-- the seam
                 BugReport: the "Copy for a bug report" text (versions, device, failure, IPs hidden)
  download/      HttpAudioDownloader: ranged, resumable, cancellable HTTP download with progress, optional
                 parallel chunks
  tag/           Mp4Tagger: iTunes-style tags, cover and ReplayGain into M4A/MP4 in one streaming pass (no FFmpeg);
                 TitleParser: "Artist - Song (Official Video)" -> artist + title; CoverGeometry: square crop;
                 TopicDescription: album, label and release date from YouTube's "Provided to YouTube by" text
  audio/         AudioAnalyzer: EBU R128 loudness (ReplayGain 2.0 / R128 gain) and silence detection on PCM;
                 TimeRange/TimeCodes: cuts; PcmDecoder: the interface Android implements with MediaCodec
  opus/          WebmOpusRemuxer: YouTube's WebM Opus -> standard Ogg Opus with tags and cover, no re-encoding
  mp3/           Mp3Exporter: PCM -> MP3 (LAME via jump3r, pure Java) + ID3v2.3/ID3v1 tags
  video/         DashMp4Muxer: merges YouTube's video-only + audio-only streams into one MP4 and cuts audio at
                 frame boundaries (no FFmpeg); VideoQuality: picks the H.264 stream for the chosen quality
  pipeline/      AudioDownloadPipeline: resolve -> download -> (review tags) -> process -> tag -> save -> verify,
                 emits DownloadState; AudioFinisher: the format/cut/loudness step; Processing: the options
                 BatchDownloader: runs the selected songs through that pipeline one by one;
                 WorkQueue: what runs now and the single links waiting behind it
  subtitle/      SubtitleChooser (which caption track) + SubtitleConverter (YouTube srv1 or WebVTT -> SRT or LRC)
  history/       HistoryLog (JSON lines) + HistoryRecorder
  update/        UpdateChecker: latest app / NewPipeExtractor release from api.github.com,
                 ApkDownloader: the release APK, checked against its SHA-256,
                 BackgroundUpdate: what "Install updates automatically" does next
engine-newpipe/  The ONLY module that imports NewPipeExtractor (pure JVM)
app/             Android: Compose UI, quick share sheet (ShareActivity), foreground service with the queue,
                 notifications, MediaStore sink, advanced settings, MediaCodec decoder, Bitmap cover cropper,
                 tag-review dialog, update card, AppUpdater (download, check, Android's installer),
                 AutoUpdates + UpdateJob (installing updates in the background),
                 MediaFiles (delete with Android's consent), baseline-prof.txt (startup profile)
scripts/         create-release-key.sh (once, on your computer), extractor_update.py and live_summary.py (daily.yml)
.github/         build.yml (every push), release.yml (releases), daily.yml (daily checks and automatic releases,
                 off by default)
```

**Swapping the extraction engine** (this *will* be needed one day — YouTube breaks extractors on purpose): write a new
`ExtractionEngine` implementation (resolve a `VideoId` to title/uploader/year + one audio stream URL, list a
mix/album/playlist page by page, throw
`AudioSaveException` with the most specific `FailureReason`), put it in its own module, and change the single line in
`AudioSaverApp.kt` that constructs `NewPipeExtractionEngine`. Nothing else in the app knows which library is used.

---

## Research notes: choosing the extraction approach (October 2026)

### What I checked

| Candidate | State (Oct 2026) | Verdict |
|---|---|---|
| **NewPipeExtractor** | Active. Last release v0.26.5 (2026-08-15); `dev` has commits through 2026-10-13. Pure Java, no native code, no Python. Used by NewPipe itself and by most FOSS YouTube clients (LibreTube, Tubular, …; PipePipe uses a fork). | **Chosen** |
| yt-dlp on Android (youtubedl-android / Chaquopy) | The most robust extractor overall and updated fastest, but needs an embedded Python runtime (+ usually FFmpeg): tens of MB per ABI, slow cold start, extra moving parts. | Rejected by the constraints (no embedded Python, APK size). Could be dropped in later as a second `ExtractionEngine`. |
| PipePipeExtractor (NewPipeExtractor fork) | Active, has experimental SABR work. Smaller user base, same GPL licence. | Good fallback engine if upstream falls behind. |
| Invidious / Piped APIs | Require a third-party server instance. | Rejected: "no backend" constraint, and public instances come and go. |

### Why NewPipeExtractor, and which version

- **Fit:** plain Java library, already proven on Android at large scale, exposes exactly what this app needs: the
  audio-only stream list with format, bitrate and byte length, plus title/uploader/upload date, and typed exceptions
  for age-restricted / private / geo-blocked / paid / "sign in to confirm you're not a bot" / unavailable — which map
  directly onto this app's specific error messages.
- **Current YouTube situation:** YouTube now gates many clients behind attestation tokens ("PO tokens", from BotGuard /
  DroidGuard) and is moving playback to its SABR protocol. In August 2026 NewPipeExtractor removed the ANDROID, IOS and
  WEB_EMBEDDED clients from its code (PR #1529, "remove broken unused clients", released in v0.27.0) because nobody
  can generate tokens for them; stream URLs now come from a client that doesn't need one.
  Consequences that matter here: regular public videos work without a token provider; kids-only videos and
  age-restricted videos do not (no login), and YouTube may show "confirm you're not a bot" to some IPs — the app
  reports these specifically rather than as a generic failure.
- **Pinned version:** commit `87dea8c`, the exact extractor the NewPipe app's own `dev` branch builds against
  (checked 2026-12-25), so NewPipe's users exercise it daily. It's served by JitPack
  (`com.github.TeamNewPipe:NewPipeExtractor:<commit>`), the project's official channel. Switching to a release is a
  one-line change in `libs.versions.toml`.
- **No PoTokenProvider:** NewPipe ships a WebView-based BotGuard runner for the WEB client. It's not needed for the
  streams this app uses, and it's a sizeable chunk of complexity, so it's left out. If YouTube starts requiring it for
  all clients, that's the first thing to add (inside `engine-newpipe`, nothing else changes).
- **Install requirements:** JitPack repository (restricted to the `com.github.TeamNewPipe` group in
  `settings.gradle.kts`), core library desugaring with `desugar_jdk_libs_nio` because minSdk < 33, and NewPipe's R8
  keep rules for Rhino/protobuf (`app/proguard-rules.pro`).

### License: GPL-3.0-or-later

NewPipeExtractor is GPL-3.0-or-later, so any APK that includes it must be distributed under GPL-3.0 too, with source.
For a personal tool (or a FOSS app) that's fine, and the project is licensed accordingly (`LICENSE`). It would **not** be
fine for a closed-source or proprietary app — in that case the `engine-newpipe` module would have to be replaced by a
non-GPL engine (the interface makes that mechanically easy, but no comparable non-GPL extractor exists today).

### Audio format: Opus by default, M4A/MP3 as options, no FFmpeg

*Originally the app saved M4A only (below). Early December 2026 MP3 became the default; since 5 December 2026
**Opus is the default**: it's YouTube's best stream and needs no encoding, so a song is ready right after the
download, while MP3 encoding took noticeable time per song. Opus plays on Android, Windows, macOS/iOS and most
apps; some old car stereos can't play it, which is what the MP3 option is for. The reasoning below still describes
the M4A option.*

YouTube offers audio-only streams as AAC-LC ~128 kbps in MP4 (itag 140), HE-AAC 48 kbps (139) and Opus in WebM
(249/250/251). The app picks the original-language, highest-bitrate **M4A** stream and saves it **without re-encoding**:

- It plays natively everywhere (Android, iOS, cars, Navidrome/Jellyfin without server-side transcoding).
- Any transcode (e.g. to MP3) would be lossy-to-lossy, slower, battery-hungry, and need FFmpeg or LAME in the APK —
  roughly 10–30 MB per ABI. That cost buys nothing here, so it was rejected.
- **Tags:** ID3 is the MP3 tag format; MP4/M4A files carry the same information as iTunes-style `ilst` atoms
  (`©nam` title, `©ART` artist, `aART` album artist, `©day` year, `©cmt` comment = the source URL). That is what
  Android's media scanner, TagLib (Navidrome), Jellyfin, foobar2000, iTunes etc. read for M4A, so that's what is written.
  The uploader's YouTube "Artist - Topic" suffix is stripped, so label uploads file under the real artist.
- YouTube's M4A is DASH *fragmented* MP4 (brand `dash`, `sidx`, dozens of `moof`/`mdat` fragments). Many players —
  Samsung Music, car head-units, Windows — can't play that layout or show 0:00. So every M4A is first rewritten as a
  **regular M4A** (`ftyp, moov, mdat`, complete sample tables, `moov` first, brand `M4A `) by `DashMp4Muxer` — the
  same thing yt-dlp's FFmpeg "FixupM4a" remux does — with the AAC frames copied untouched, then tagged by
  `Mp4Tagger`. *(Until December 2026 the app only patched tags and brand into the fragmented file; on a test phone
  M4A downloads were reported not to work on a real phone. Tests now check the saved file has no fragments, on the JVM and on an emulator.)*
  `Mp4Tagger`'s own tests round-trip four real ffmpeg-produced MP4 layouts and check with ffprobe/ffmpeg that the tags
  read back and the **decoded audio is bit-identical**.
- If a video has no M4A stream (rare), the Opus stream is saved as a tagged `.opus` file instead, and the app says so.
  If tagging fails for an unexpected file layout, the untagged audio is still saved and the app says so.
- Opus and MP3 are available as options (see *Advanced settings*). MP3 costs about 200 KB of pure-Java LAME (jump3r,
  LGPL) rather than an FFmpeg build, and uses the phone's own MediaCodec decoder — so the "no FFmpeg" rule holds.

### Background work and storage

- **Foreground service, type `dataSync`**, started from the visible activity. The download survives leaving the app or
  locking the screen; the notification shows the same phase/progress and has a Cancel action. On Android 15+ dataSync
  services have a daily time budget; `onTimeout` is handled and reported as a specific error. (Android 14+'s
  "user-initiated data transfer jobs" would be the long-term alternative if `dataSync` is ever restricted further;
  WorkManager was not needed for a single, user-started, non-deferrable job.)
- **Scoped storage:** `MediaStore.Audio.Media` insert with `RELATIVE_PATH = Music/MediaKeep` and `IS_PENDING`, so no
  `READ/WRITE_EXTERNAL_STORAGE` permission at all (minSdk 29 is what makes this true on every supported device).
  Permissions requested: `INTERNET`, `FOREGROUND_SERVICE(_DATA_SYNC)`, optional `POST_NOTIFICATIONS`, and for
  updates `REQUEST_INSTALL_PACKAGES`. *Install updates automatically* adds `UPDATE_PACKAGES_WITHOUT_USER_ACTION`,
  `RECEIVE_BOOT_COMPLETED` (the job survives reboots) and `ACCESS_NETWORK_STATE` (it waits for Wi-Fi).

### Design decisions carried over from the server-side (yt-dlp/FastAPI) implementation

| Lesson | Here |
|---|---|
| Validate before extracting | `YouTubeLinkParser` runs on every keystroke with no network; the button is disabled until there's an 11-char ID, and invalid input says *why* (not YouTube, playlist link, ID has 10 characters, …). |
| Background job with real phases | Foreground service; `DownloadState` = Resolving → Downloading → Saving → Done / Failed / Cancelled. |
| Percent only when known | Determinate bar only when the byte length is known (from the extractor or `Content-Length`); otherwise indeterminate with bytes received — never a guessed number. |
| Tag the file | Title, artist, album artist, year, source URL embedded; file named `Artist - Title.m4a`. |
| Confirm the file that landed | After saving, the size is read back from the stored file itself and must equal what was written; the actual (possibly de-duplicated) name and folder are read back from MediaStore. A zero/mismatched size is reported as a storage error, not success. |
| Surface the real error | Each failure shows a specific reason (age-restricted, private, region-locked, unavailable, bot check, rate-limited, network, extractor broken, …) plus the underlying message, selectable for bug reports. "Extractor broken" also names the extractor version. |

---

## Mixes, albums and playlists

| Link | Recognised as | What happens |
|---|---|---|
| `watch?v=X&list=RD…` ("copy link" while a mix plays), `youtu.be/X?list=RD…`, `playlist?list=RDX` | **Mix** | Songs listed (first page ≈25, *Load more* for more, de-duplicated, max 200). Choice of *Whole mix* or *Just this song*. |
| `music.youtube.com/watch?…&list=RDAMVM…` / `RDCLAK…` | **YouTube Music mix** | Same as a mix. |
| `playlist?list=OLAK5uy_…` | **Album** | Songs listed; saved to `Music/MediaKeep/<Album>/` as `03 - Title.m4a` with album, album-artist and track-number (`3/10`, position in the whole album) tags. YouTube's "Album - " title prefix is removed. |
| `playlist?list=PL…` (and other public lists) | **Playlist** | Songs listed; saved like single songs (a playlist is not an album, so no album tags). |
| `list=LL` / `WL` | rejected | "Liked"/"Watch later" are private and need sign-in; a video link that merely carries such a list still works as a single video. |

- The list loads automatically ~0.4 s after a list link appears (no request per keystroke). Everything selectable is
  ticked; deleted/private/members-only/live entries are shown but can't be ticked.
- **Audio, video or both** for every ticked song — the same two checkboxes as for a single video (videos of a whole
  mix are large; the screen says so). A song whose audio was saved but whose video failed counts as saved, with the
  reason shown; the history records it as partly saved and its *Retry* asks only for the video.
- **One batch at a time**, songs downloaded one after another in the same foreground service (notification:
  "Song 3 of 12", the current song's percentage, speed and time left, Cancel all). A failing song is marked with its specific reason and the batch carries on — except on
  *rate-limited* or *confirm you're not a bot*, where it stops and marks the rest "Not attempted" instead of hammering
  YouTube. A 1 s pause between songs keeps the request rate polite. The summary offers *Retry failed (n)* (album
  songs keep their track numbers) and *Open folder*.
- **EU consent cookie:** YouTube only serves mixes in the EU when its `SOCS` consent cookie is set to "configured
  cookies" (NewPipeExtractor's `setConsentAccepted(true)`); with the default "reject all" value mix extraction fails
  there. The app sends that value. It keeps no cookie jar, so nothing is stored or tracked.

## Audio, video or both (single videos)

Two equal checkboxes, both remembered: **Audio** (Opus by default) and **Video (MP4)**. Any combination works; with neither the
download button is disabled and says why. The button follows the choice (*Download audio* / *Download video* /
*Download audio + video*); the quality chips — *Best (up to 1080p)*, *720p*, *480p*, *360p* — appear when Video is on.
The audio goes to `Music/MediaKeep/`, the MP4 to `Movies/MediaKeep/Artist - Title.mp4` (MediaStore Video
collection, so galleries list it; still no storage permission). Mixes, albums and playlists offer the same choice.

**Progress.** While downloading, the card and the notification show the percentage, the size, the **current speed**
(sliding 4-second window, so it neither jumps nor lags) and the **time left** for everything still to download — shown
once a second of data exists and only when the total size is known. Encoding an MP3 (or analysing loudness) shows
its own percentage and time left. The notification is refreshed at most twice a second (Android drops faster
updates, which used to leave it showing stale progress).

**Which audio format.** "Audio" is Opus by default: YouTube's best stream, not re-encoded, ready as soon as it's
downloaded. MP3 (encoded on the phone, a few seconds per song, plays on any old car stereo) and M4A (YouTube's AAC,
not re-encoded) are one tap away in Advanced settings.

**Video only** still downloads the audio stream — it's the MP4's soundtrack — but saves only the MP4. If the video
can't be made, that's a normal failed download (red card, specific reason, *Retry*), not a half success.

**Why it needs merging.** YouTube no longer serves any single file with picture *and* sound: in the extractor's
recorded responses (Aug–Oct 2026) the client NewPipe uses returns only video-only and audio-only DASH streams —
H.264 up to 1080p, plus VP9 and AV1. So the app downloads the **H.264** video-only stream at or below the chosen
height (higher fps, then bitrate, break ties) and merges it with the AAC audio it already downloaded. H.264 because
it plays on every phone, gallery and TV; above 1080p YouTube only offers VP9/AV1, which many devices can't play in
MP4, so that's out of scope.

**How, without FFmpeg.** Both streams are fragmented MP4. `DashMp4Muxer` reads every fragment's sample table
(`trun`, with the `tfhd`/`trex` defaults and all three ways of addressing the data) and writes an **ordinary,
non-fragmented MP4**: `ftyp`, `moov` (both tracks with rebuilt `stts`/`ctts`/`stss`/`stsc`/`stsz`/`stco`|`co64`
tables and real durations), then one `mdat` with the sample data of both tracks interleaved by time. `moov` first,
so it starts playing before it's fully read. Nothing is decoded or re-encoded, so quality is exactly YouTube's and
it's fast. The merged file is then tagged (title, artist, year, source URL) like the audio.

*Why not keep the fragments* (the first version did): Android's own MP4 extractor (MediaExtractor/MediaPlayer)
moves to the next fragment in the file and treats one without its track as the end — so on phones such files
played **one second** of video. ffmpeg, VLC and ExoPlayer cope, which is why only the emulator test caught it.

**How the streams are requested.** With this extractor version every stream URL comes from YouTube's visionOS
client. NewPipe's own player fetches those with the visionOS User-Agent, as a POST with the byte range in a
`range=` query parameter (`YoutubeHttpDataSource`); the app first used a plain GET with a desktop User-Agent and a
`Range` header. Which of these YouTube accepts can't be checked from CI (bot check), so the engine lists the
styles in order — NewPipe player style, GET + visionOS UA, GET + desktop UA — and the downloader moves to the next
when YouTube refuses one (HTTP 400/401/403) and keeps whichever works. A server that ignores the range parameter
and sends the whole file is caught by its `Content-Length`, never written as wrong bytes.
`LiveStreamRequestDiagnostic` (opt-in live test) prints which styles work today.

**Flow and failures.** Resolving → Downloading (one bar over audio + video when both sizes are known) → Saving the
audio → Merging video and audio → saving the video. **With both selected, the audio is saved first**, so a video
problem never costs the song: the result shows "Audio saved, but the video failed: <specific reason>" with **Retry
video**, which downloads only what the video needs and doesn't save a second audio copy. Every *Retry* repeats
exactly what that download asked for, not whatever the checkboxes say now. Free space is checked *before* the video
download (≈ 2 × video + 2 × audio while working); not enough is reported up front. Other specific video failures:
no H.264 stream (*No downloadable MP4 video stream found*), audio only available as Opus/WebM (can't go in an MP4),
HTTP errors, merge errors. Cancel stops everything and leaves no partial video.

## Download queue

A single link can be added while another download runs. The button then says **Add to queue**, a short note says
"Added to the queue (number 2)", and the link field is cleared for the next one. The **Up next** card under the
progress lists what waits (title if the history knows it, else the link, plus audio/video and quality), each with a
remove button, and *Clear queue* when more than one waits. The queue starts the next download on its own.

- *Cancel* stops only the download that runs. The queue goes on with the next one.
- The same link twice is refused with "Already in the queue or downloading".
- The notification shows "2 waiting" next to the progress. If Android stops the service at its background time limit,
  one notification says how many queued downloads were not started.
- **Lists stay one at a time:** a mix, album or playlist starts only when nothing runs (its progress replaces the song
  list), and the link field is locked while it runs. Single links shared or retried meanwhile wait behind it.
- `WorkQueue` (core) holds the order. It is tested with four threads adding while the service takes work, so no item is
  lost or started twice. `DownloadService` stays in the foreground between items and stops when the queue is empty.

## Quick save when sharing

*Share → Media Keep* in the YouTube app (or a browser) opens a **bottom sheet over that app**, not the whole app
(`ShareActivity`, a see-through window). It shows the remembered *Audio / Video* choice and quality (the same choice
as in the app), "Saved before on …" when the history knows the video, and *Download* (*Add to queue* when something
runs). After the tap the sheet closes and the progress is in the notification. A short note says
"Downloading. The progress is in the notification." or the queue position.

- Mix, album and playlist links, and anything that isn't a plain video link, open the full app with the link filled in.
- *Open app* in the sheet does the same for a single video, e.g. to use *Cut start and end*.
- The notification permission is asked once, on the first download, as in the app.
- With *Edit tags before saving* on, the notification says "Tap to check the tags" and opens the app with the dialog.
- *Quick save when sharing* (Advanced settings, on by default) turns the sheet off: sharing then opens the app as before.

## Subtitles and lyrics

Two switches in the *Subtitles and lyrics* card of Advanced settings, **both off by default** (new installs and
*Reset*):

- *Subtitles for videos* saves the captions of every downloaded video as a `.srt` file with the video's name, e.g.
  `Artist - Title.mp4` and `Artist - Title.de.srt`. Video players (VLC, MX Player, Kodi, most TVs) then show them by
  themselves.
- *Lyrics for music* saves the same captions as synced lyrics next to every downloaded song: `Artist - Title.opus`
  gets `Artist - Title.lrc`, in the same folder (album songs in the album folder). Music players that read `.lrc`
  files (Poweramp, Musicolet, Retro Music and others) show the lines in time with the song. For songs, captions are
  often the lyrics, sometimes only speech recognition.

- **Which track:** captions written by people beat YouTube's speech recognition. Among those, the phone's languages
  come first (in the order of the system settings, "de-AT" also takes "de"), then English, then the video's own
  language. Speech recognition is used only when nothing else exists.
- **Conversion** (core, no library): YouTube's `srv1` XML, or WebVTT, to SRT. HTML entities (YouTube escapes some
  twice) are decoded, inline styling is dropped, the repeated lines of YouTube's "roll-up" captions are removed, and
  overlapping cues are cut so players never show two at once. Written as UTF-8 with a byte order mark, which older
  TVs need for accents and other scripts.
- **LRC:** `[ti:]` and `[ar:]` from the tags, then one `[mm:ss.xx]` line per caption (wrapped lines joined). In
  breaks of 1.5 s or more an empty timed line clears the lyrics. Sound labels like `[Music]` or `(Applause)` and the
  ♪ around lines are left out. When the song was cut (*Cut start and end* or *Trim silence*), the timings move with
  the cut and lines outside it are dropped. With both switches on, the captions are downloaded only once.
- **Where:** on **Android 11 and newer** next to the video in `Movies/MediaKeep` and next to the song in
  `Music/MediaKeep` (MediaStore takes `application/x-subrip` and `application/lrc` there through the Files
  collection). **Android 10** doesn't let an app without storage permission put a non-media file there ("allowed
  directories are Download, Documents"), so there both go to `Download/MediaKeep`. Checked on real Android systems
  in CI (`SubtitleOnDeviceTest`, API 29 and 35), and the result card says where each file went.
- Best effort: a video without captions, or a caption download that fails, never costs the video or the song. The
  result card says why no `.srt` or `.lrc` was saved ("No lyrics. This video has no subtitles.").
- The history keeps the `.srt` and `.lrc` with their download, so *Also delete the files from the phone* deletes
  them too.

## Tags from "Topic" uploads

Songs that labels deliver to YouTube ("Artist - Topic" channels) have an auto-generated description:
"Provided to YouTube by …", "Title · Artist", the album, "℗ 2019 Label", "Released on: 2019-05-10". `TopicDescription`
(core) reads it, and the song gets the **album**, the **release date** (instead of the upload year), the **label** and
the **copyright** line as tags, in all three formats:

| | M4A / MP4 | Opus (Vorbis comments) | MP3 (ID3v2.3) |
|---|---|---|---|
| Album | `©alb` | `ALBUM` | `TALB` |
| Date | `©day` = 2019-05-10 | `DATE` = 2019-05-10 | `TYER` 2019 + `TDAT` 1005 |
| Label | `----:com.apple.iTunes:LABEL` | `LABEL`, `ORGANIZATION` | `TPUB` |
| Copyright | `cprt` | `COPYRIGHT` | `TCOP` ("2019 Label", as ID3 requires) |

Only that exact auto-generated form is read; descriptions people wrote are left alone. An album download keeps the
album name from the album itself.

## History

*History* in the side menu (or the right half of the screen on tablets) opens the **history**: every finished download, newest first — single links and each song of a
mix/album batch (with the mix/album name). Each entry shows the title, artist, time and, per requested format,
either where the file was saved (name, folder, size, video quality) or why it failed — in plain words with what to
do, the original error message one tap away (*Technical details*). Filters: *All / Saved / Failed* (partly saved entries count as failed — something is
missing). Saved entries have *Play* and *Open folder*; failed and partly saved ones have *Retry*, which puts the link
back and asks again **only for what failed** (a partly saved entry retries just the video). Batch songs retry as
single audio downloads. *Clear* (with confirmation) empties the list; files stay on the phone.

- **Search** above the filters: every word must appear in the title, artist, list name, file name or video id. Case
  and accents don't matter ("beyonce halo" finds "Beyoncé - Halo"). The filter counts follow the search.
- **Tap a saved entry to play it** (*Play* and *Open folder* stay on the card).
- **Remove** (bin icon) asks first. The entry goes from the list, and with *Also delete the files from the phone*
  ticked, its saved files are deleted too (unticked by default). Files the app saved itself go without a question.
  A file Android still shows to the app but no longer counts as the app's needs the user's OK: Android 11+ asks once
  for all of them (`MediaStore.createDeleteRequest`), Android 10 asks per file (`RecoverableSecurityException`).
  Declining deletes nothing and keeps the entry. A file Android doesn't show to the app any more (deleted in another
  app) counts as gone already: MediaStore answers with a plain `SecurityException` for such rows, so there is no
  system prompt, and the message says "Deleted. 1 file was gone already."

- Not recorded: downloads you cancelled, and batch songs a cancelled batch never reached. Batch songs skipped
  because YouTube started rate-limiting *are* recorded as failed ("Not attempted: …") — those are the ones to retry.
- Pasting a link that's already in the history as saved shows "Already saved <when>" under the field, and tapping
  *Download* first asks **"Already downloaded"**: what was saved before (MP3 / M4A / Opus / video and quality),
  file name, folder and when (up to the three newest), then *Download again* or *Cancel*. Nothing is overwritten —
  Android adds a number to a repeated file name. Retries skip the question (they were asked for explicitly).
- In mix, album and playlist lists, songs saved before carry a small **"Already downloaded · MP3 · 13 Nov"** label
  (and, with *Only new songs* on, start unticked).
- Stored only on the phone: an append-only JSON-lines file in app-private storage (`files/history.jsonl`, excluded
  from backup), newest 1000 entries. A half-written line after a crash is skipped on the next start, not fatal.

## When something fails

Every failure is shown **in plain words** — what happened, and what to do — instead of the library's message: e.g.
"YouTube refused the download — the link expired or YouTube blocked this request. *What to do:* Tap Retry — it asks
YouTube for a fresh link." `FailureExplainer` (core) picks the story from the failure reason and makes it specific
from well-known patterns in the original message (HTTP 403/404/5xx, no network, timeouts, secure-connection
problems, full storage, an interrupted transfer, Android's background time limit). The original message stays
available under *Technical details* (selectable). **Copy for a bug report** there puts everything a maintainer needs
on the clipboard: app version and build date, NewPipeExtractor version, Android version and API level, device model,
the failure reason, the original message and the video link. Addresses that YouTube writes into stream links (`ip=`)
and other IPv4 addresses are replaced, because bug reports are usually public. Nothing is sent anywhere: the text
only goes where you paste it. Used on the result card, for a failed video next
to a saved song, for song-list errors, in batch rows ("Not attempted — the batch stopped: …"), in the notification
and in the history.

## Advanced settings

*Advanced settings* in the side menu (☰). Everything is persisted; the defaults keep the app "paste, download".

| Setting | Default | What it does |
|---|---|---|
| **Audio format** | Opus | **Opus** (default since 5 Dec 2026). Installs still on the earlier MP3 default move to Opus once; an M4A choice is kept. If a video has no Opus stream, M4A is saved and the card says so. **MP3**: decoded with MediaCodec and encoded on the phone (LAME CBR 192 kbps, ID3v2.3 + ID3v1, cover); plays everywhere; shows encoding progress. **M4A** (AAC as-is, rewritten as a standard M4A). **Opus**: YouTube's higher-quality stream (≈160 kbps, itag 251) remuxed from WebM into a standard Ogg Opus `.opus` file (RFC 7845) with Vorbis-comment tags and the cover — no re-encoding, bit-identical audio; needs a newer player. **MP3**: decoded with MediaCodec and encoded on the phone (LAME CBR 192 kbps, ID3v2.3 + ID3v1) for old car stereos; slower and a generation of lossy coding. With *Video* also ticked, the MP4 still gets YouTube's AAC (an extra ~3 MB download for Opus). If the chosen format isn't possible (no Opus stream, decoder missing), the song is saved in the next best format and the card says so. |
| **Cut start and end** | off | Start/end fields (`m:ss`, `h:mm:ss`, `83`, `1:23.5`) under single links, e.g. to skip a music video's intro. M4A/Opus are cut at codec frame boundaries (≈20 ms) without re-encoding; Opus keeps the standard 80 ms pre-roll so the first sound is clean; MP3 is cut sample-exactly. Audio file only. |
| **Trim silence** | off | Decodes once, finds where the sound starts and ends (peak below −50 dBFS, 150 ms margin kept) and cuts there, combined with a manual cut. Also for batches. |
| **Loudness tags** | off | EBU R128 / ITU-R BS.1770 integrated loudness of the (cut) song → **ReplayGain 2.0** track gain/peak (reference −18 LUFS) in M4A (`----:com.apple.iTunes:REPLAYGAIN_*`) and MP3 (`TXXX`), **`R128_TRACK_GAIN`** in Opus (RFC 7845 forbids REPLAYGAIN_* there). The audio itself is unchanged; players with ReplayGain support play songs from different videos at a similar volume. Measured within 0.3 LU of ffmpeg's `ebur128`. |
| **Cover art** | on | Largest thumbnail, letterbox bars of 4:3 thumbnails skipped. Songs get the centre square (JPEG ≤720 px) in M4A (`covr`), Opus (`METADATA_BLOCK_PICTURE`) and MP3 (`APIC`); the MP4 gets the whole 16:9 picture (≤1280 px wide). A failed thumbnail only costs the cover. |
| **Smart titles** | on | "Artist - Song (Official Video) [HD]" → artist *Artist*, title *Song*; removes official video/audio/lyric video/visualizer/HD/4K/remastered noise, keeps meaningful brackets (*feat.*, *Remix*, *Live*, *Acoustic*); recognises –, —, ~ and quoted titles; leaves "- Topic" channels alone (their titles are already clean). |
| **Edit tags before saving** | off | Single links: a dialog with title, artist and album appears as soon as the video is resolved, while the download continues. *Save* writes those tags (and file name); *Cancel download* cancels and leaves nothing behind. The notification says "Tap to check the tags", which opens the dialog (also after a quick save from the share sheet). |
| **Subtitles for videos** | off | Videos only: the best caption track as `<video name>.<language>.srt` next to the MP4 (Android 10: in `Download/MediaKeep`). See *Subtitles and lyrics*. |
| **Lyrics for music** | off | Songs only: the best caption track as synced lyrics, `<song name>.lrc` next to the song (Android 10: in `Download/MediaKeep`). See *Subtitles and lyrics*. |
| **Quick save when sharing** | on | Sharing a video link opens the small sheet over the other app. Off: sharing opens the whole app with the link filled in. |
| **Only new songs** | on | Re-opening a mix/album/playlist ticks only songs the history hasn't saved as audio yet; the others are marked "saved before" and can still be ticked. |
| **Parallel chunk downloads** | off | **Shows what it gains:** while the video downloads, "Parallel download: 3 connections · ≈2.4× as fast as one connection", afterwards a summary on the result card ("Downloaded over 3 connections at 6.1 MB/s · ≈2.7× …", or "no faster than one connection on this network", or why it wasn't used: file too small, server sends whole files only, YouTube allowed only one connection); the notification says "3 connections". The single-connection speed is *measured*: the first chunk is always fetched alone and timed from a quarter of the way in (so connection set-up doesn't make one connection look slow); the parallel phase's average is compared with it. Parallel chunks go over **HTTP/1.1 on purpose** — over HTTP/2, which YouTube's servers speak, OkHttp would multiplex the "parallel" requests onto *one* connection (it did until December 2026; a test against an HTTP/2 server now checks they're separate). Big video files are fetched over up to 3 connections (2 MB chunks into their place in the file). The first chunk always goes alone, to settle the request style; on HTTP 429 the download drops back to one connection instead of failing; a host that ignores Range falls back to the normal download. |
| **Check for updates** | on | At most once a day, two anonymous requests to `api.github.com` (nothing else, nothing about you): this app's latest release and NewPipeExtractor's. A card says when a newer app build exists, or when NewPipeExtractor has a release newer than the built-in version (About shows which). That's usually the fix when YouTube breaks things. "YouTube changed something" errors then also say so. Dismissing hides the card until a different release appears; offline it retries an hour later. For a newer app release the card offers *Download and install* (see *Updating in the app*). |
| **Install updates automatically** | off | Needs *Check for updates*. Installs a new release in the background, only on Wi-Fi, while Media Keep is closed and nothing downloads. Android 12 and newer install without asking (after allowing "Install unknown apps" once), Android 10 and 11 show a notification to tap. See *Automatic updates*. |

## Look and feel

- **Palette:** orange (actions), purple (accents, section icons, the icon background) and near-black (dark
  surfaces), defined once in `ui/Theme.kt` as full Material 3 light and dark schemes. Brand colours on every phone —
  no wallpaper ("dynamic") colours — and every text/background pair is at least WCAG AA (4.5:1). The window
  background, notification accent and icon use the same values, so there's no colour jump at launch.
- **Launch splash (Android 12+):** set explicitly in the theme (`values-v31`) — the M-and-arrow glyph on a purple circle
  over the app's background — as its own drawable, so the system never draws a copy of the old launcher icon it may
  still have cached. CI builds now get a rising `versionCode` (the run number), so phones refresh everything they
  cache per version; before, every build was version 1 and looked "unchanged" to the system.
- **Icon (since 5 Dec 2026):** an **M whose middle V turns into a download arrow** — the M of Media Keep, and
  saving media. White legs, orange V and arrow, on the purple-to-black gradient. Adaptive icon with a monochrome layer
  for themed icons (Android 13+), scaled to stay inside the 66 dp safe zone of every launcher mask; the splash, the
  in-app logo and the notification icon use the same glyph. Before choosing it, it was compared with well-known M
  marks: MEGA (a plain white M on a red circle, cloud storage) and Motorola (a pointed "batwing" M in a circle) are
  the closest; this one differs in colour, letter shape and the built-in arrow. "M plus arrow" is also a common
  generic motif. That was a plausibility check, not a formal trademark clearance. (Earlier: a waveform with a
  download arrow.)
- **Main screen header:** just the logo, the name and a menu button (☰). It opens a **side menu** sliding in from
  that side (from the left in right-to-left languages) with *Download* (the main screen, marked while it shows),
  *History* (number of entries), *Advanced settings* ("2 changed" when not on defaults), *Help* and *About*. The ✕
  next to the app name, back, a swipe or a tap outside closes it and leaves the screen behind as it was. *Download*
  leads back to the main screen from History or Settings. On tablets the history is already on screen, so the menu
  leaves it out.
- **Screens:** History and Advanced settings share one header — back arrow, centred title, and the screen's action
  (*Clear*, *Reset*) as a visible tonal button. Both actions ask for confirmation first. *Help*: how a download
  works, why some fail. *About*: version and build date, extraction engine and every library with version and
  licence, © year, licence, link to this repository, the full personal-use notice. The "Personal use only" notice
  on the main screen is a compact warning strip.
- **Advanced settings** are grouped into cards (Audio format · Cut and loudness · Tags and cover art · Subtitles and lyrics ·
  Mixes, albums and playlists · Downloads and updates), each with an icon and a one-line description. The format is a segmented
  choice with an explanation of the selected format right below it; every setting that differs from the
  defaults is tinted and marked *Changed*, and *Reset* only appears when something was changed.
- **Tablets / unfolded phones** (≥ 840 dp): downloader and history side by side; content is capped at 720 dp wide.

## Faster start

`app/src/main/baseline-prof.txt` is a **baseline profile** for the app's own code: two wildcard rules that mark every
class and method under `io/github/rudolfhk/audiosaver/` as used at startup. At build time it is merged with the
profiles Compose and the other libraries ship and packaged as `assets/dexopt/baseline.prof`. Play installs compile
those methods ahead of time; for APKs from GitHub, `androidx.profileinstaller` (now a direct dependency) hands the
profile to Android, which compiles it in the background soon after the first start. Without it, the first starts,
the share sheet and the first download run partly in the interpreter.

Check what lands in the release APK (R8 renames classes, so the mapping is needed; profgen wants absolute paths):

```
./gradlew :app:assembleRelease
unzip -o app/build/outputs/apk/release/app-release.apk assets/dexopt/baseline.prof -d /tmp/prof
$ANDROID_HOME/cmdline-tools/latest/bin/profgen dumpProfile --profile /tmp/prof/assets/dexopt/baseline.prof \
  --apk $PWD/app/build/outputs/apk/release/app-release.apk \
  --map $PWD/app/build/outputs/mapping/release/mapping.txt --output /tmp/prof/dump.txt
grep -cE '^[HSP]*Lio/github/rudolfhk' /tmp/prof/dump.txt
```

December 2026: **1,648 rules for the app's own code** (373 classes, 1,275 methods), up from 37 that only came in
through Compose's profile. The whole profile grew from 10,030 to 11,832 rules.

## Test plan

### Automated (JVM, run anywhere: `./gradlew :core:test :engine-newpipe:test`)

| Suite | Covers |
|---|---|
| `YouTubeLinkParserTest` (13) | watch / youtu.be share links (`?si=`) / m. / music. / shorts / live / embed / nocookie / bare IDs / links inside shared text; mix (incl. seed derivation, genre mixes), music mix, album and playlist links; private (`LL`/`WL`) and malformed lists; empty, garbage, other hosts, look-alike hosts, wrong-length IDs, channel links, with reasons |
| `Mp4TaggerTest` (11, needs ffmpeg on PATH) | release date, label and copyright from a Topic description; cover (`covr`) and ReplayGain freeform atoms; YouTube-style DASH fMP4, fragmented+`mfra`, faststart (`stco`), moov-at-end; album / album-artist / track `3/10` tags; no album fields for mixes; re-tagging replaces tags; junk and truncated input rejected. Verified with ffprobe + bit-identical decoded-audio MD5 |
| `CollectionListingTest` (8) | only new songs (saved ones unticked, also after *Load more*, still tickable), default selection, unavailable rows, toggle / all / none, load-more de-dup keeping the user's choices, looping mix ends, 200-song cap, album vs mix batch contexts |
| `DashMp4MuxerTest` (10, needs ffmpeg) | audio cut at frame boundaries (decoded duration, clean decode); YouTube-style DASH (relative offsets, `dash` brand, sidx) and absolute-offset fragments with other fps/timescales/sample rates; audio longer than video; DASH zero-length edit lists; verified with ffprobe/ffmpeg: h264+aac, duration, no decode errors, **decoded video and audio bit-identical to the inputs** (B-frame order included); structural checks: regular `ftyp/moov/mdat` layout, keyframe table for video, chunks interleaved, durations in `mvhd`/`tkhd` (ffmpeg would hide these); merged file taggable; swapped, non-fragmented, junk and truncated inputs rejected. Every check was confirmed to fail when the code it guards is broken. |
| `VideoOnDeviceTest` (5, **Android emulator, API 29 + 35, in CI**) | merges YouTube-style fixtures *on the device* and reads the result like a phone: `MediaMetadataRetriever` (duration, video + audio, 320×240, title/artist), `MediaExtractor` (both tracks demux to the end, seeking lands near the target), `MediaPlayer.prepare`; saves through the real MediaStore sink into `Movies/MediaKeep` and reads it back from there; checks Android reads the audio file's title/artist/album/track tags |
| `VideoQualityTest` (5) | tallest H.264 within the ceiling (never VP9/AV1), 60 fps preferred, smallest if all are taller, no H.264 → none |
| `VideoPipelineTest` (17, needs ffmpeg) | subtitles saved next to the video with its name (people's captions in the phone language picked, SRT content, no temp files), no captions or a failing caption server never cost the video, captions only fetched when asked for; lyrics saved as `<song name>.lrc` next to the song (LRC content, MIME, no temp files), album songs' lyrics in the album folder, lyric timings follow a cut start, no captions or a failing caption server never cost the song, subtitles plus lyrics fetch the captions once; audio + merged, tagged, playable MP4; one progress bar over both, phase order; video HTTP failure keeps the audio; video only saves just the MP4; a failing video-only download is a real failure; no H.264 / not enough space / Opus-only audio reported without downloading the video; cancel mid-video leaves no temp or partial files |
| `HistoryTest` (21) | `.lrc` and `.srt` kept with single and batch entries (delete takes them, play and summary don't list them, old entries have none); search (case, accents, word order, file names, list names, video ids), one prepared search per history answers every keystroke like a fresh one; one entry removed, on disk too;  what was saved before (newest first, failures left out, "MP3 + Video 720p") for the duplicate question and list labels; batch songs with video record both files (retry asks only for what failed); saved-audio lookup for "only new songs"; one entry per finished download however many progress updates; title/artist kept; partial (audio ✓ video ✗), video-only, failures before a title was known; cancelled not recorded; batch songs recorded once each, cancelled ones skipped, retry runs recorded again; survives restart (newest first); corrupt/half-written lines skipped; 1000-entry cap with compaction; clear; "already saved" ignores failures; unknown future reasons read back; retry asks only for what failed |
| `BatchDownloaderTest` (7) | audio + video per song (a failed video keeps the song, video-only fails like any download); settings reach every song but manual cut and tag dialog don't; order, carries on after a failure, stops on rate-limiting without further requests, cancel keeps finished songs and cancels the rest, album track numbers/folder/tags, retry-failed keeps album context |
| `TitleParserTest` (8) | "Artist - Song (Official Video) [HD]", multi-word artists ("Media Keep - Device Test"), meaningful brackets kept, quoted titles, "- Topic" channels, no separator → channel is the artist, never strips everything, noise words inside names left alone |
| `AudioAnalyzerTest` (6, needs ffmpeg) | integrated loudness within 0.3 LU of ffmpeg `ebur128` (quiet tone, loud noise, mono, 44.1 kHz); ReplayGain relative to −18 LUFS and R128 to −23 in Q7.8; peak; leading/trailing silence found with a margin; nothing to trim and silent files; time ranges |
| `WebmOpusRemuxerTest` (7, needs ffmpeg) | release date, label (`LABEL`, `ORGANIZATION`) and copyright; WebM → Ogg Opus decodes to exactly the same samples (so Ogg CRC, pre-skip and end padding are right — breaking any of them fails it), tags/R128 gain/cover readable, a cover spanning several Ogg pages, cuts at packet boundaries, packet durations from the TOC byte, non-WebM rejected |
| `Mp3ExporterTest` (4, needs ffmpeg) | release date as `TYER` + `TDAT`, label as `TPUB`, copyright as `TCOP`; 192 kbps with the same loudness and duration as the source, ID3 tags/ReplayGain/cover readable, mono and exact cuts |
| `CoverGeometryTest` (5) | 16:9 picture area for videos (bars dropped), 16:9 → centre square, letterboxed 4:3 skips the black bars, a dark picture isn't mistaken for bars, largest thumbnail wins |
| `ProcessingPipelineTest` (15, needs ffmpeg) | parallel-chunk reports reach the progress and the saved video (and none without the option); end to end over HTTP: **M4A saved as a regular MP4** (no fragments, moov first, 7 s, audio sample-identical to YouTube's, tags + cover), an already-regular M4A kept (and a cut on it reported); speed and time left reported after a second of a throttled download; a mix with audio + video saves both for every song; a missing largest thumbnail falls back to the next (an invalid thumbnail URL no longer fails the download); cancelling the tag dialog stops a running download at once (not after it finished); Opus with smart title + cover + R128; MP3 with ReplayGain matching ffmpeg; silence trimming without re-encoding; Opus cut; edited tags written; cancelling the tag dialog saves nothing and leaves no temp files; fallbacks (no Opus stream, no decoder, thumbnail 404) never cost the song; smart titles/cover off; Opus audio + video downloads AAC for the MP4, one progress bar over three downloads, the MP4's cover 1280×720 while the song's is 720×720 |
| `WorkQueueTest` (6) | order and queue positions, the same link refused while queued or running, remove/clear, lists start only when idle, Android's time limit drops what waits, 50 rounds of four threads adding while a runner takes work (nothing lost, nothing twice) |
| `TopicDescriptionTest` (8) | "Provided to YouTube by" descriptions: title, several artists, album, label from the ℗ line (else the distributor), release date over ℗ year, impossible dates, credit lines never taken for the album, descriptions people wrote ignored, HTML descriptions; HTML to text (entities, `<br>`, links) |
| `SubtitlesTest` (11) | track choice (people over speech recognition, phone language exact then base, English, then the first), srv1 with double escaping, overlaps and empty or self-closing cues, WebVTT with header, notes, cue settings, inline tags and hours, YouTube roll-up repeats removed, SRT output, cues without a duration; LRC output (header without brackets, wrapped lines joined, blank line in breaks, over an hour), sound labels and ♪ left out, cut shifts and drops cues |
| `BugReportTest` (4) | the report's lines in order, no video line without a video, `ip=` and IPv4 addresses hidden, very long messages cut |
| `TimeCodesTest` (4) | `m:ss` / `h:mm:ss` / seconds / fractions, invalid input, ranges, plain digits on an Arabic phone |
| `ApkDownloaderTest` (9) | the update APK: checked against GitHub's digest with progress, or against the `.sha256` file. A wrong checksum, a short download or no checksum at all keeps nothing. HTTPS only. An already checked download is reused, cancel stops a stalled download at once, old downloads are cleaned up |
| `BackgroundUpdateTest` (8) | *Install updates automatically*: off stops the job, nothing newer or no APK does nothing, Android 12+ installs without a dialog and 10/11 ask, a running download or an open screen waits, a release is tried once, a newer one again |
| `AutoUpdateOnDeviceTest` (5, **Android emulator, API 29 + 35, in CI**) | the job follows the setting (scheduled, kept, gone), waits for an unmetered network, battery and storage and survives reboots. An automatic installer session asks Android for no dialog (API 31+), the card's keeps it. Android's question becomes a notification, not a dialog over the app. After an update that notification goes |
| `test_extractor_update.py` (12, **Python**, `python3 -m unittest discover -s scripts`) | the extractor bump on copies of the real files: a commit or a release named the same way everywhere, back from a release to a commit, the old wording replaced, a missing entry stops it. NewPipe's version read, odd values refused. The outputs for Actions: up to date changes nothing, new code, a new name for the same code, *check only* |
| `UpdateOnDeviceTest` (5, **Android emulator, API 29 + 35, in CI**) | before Android's installer: a broken download isn't an app, the installed version isn't an update, another app is refused, the installed key is recognised. Android's answers (confirm, cancel, conflict, other) become the right card states |
| `NoVerdictWhenBlockedTest` (4) | a bot check or rate limit, also deep inside another error or as the end of a download, makes a live test "no verdict". Every other failure stays a failure |
| `UpdateCheckerTest` (10) | the release APK with its digest or `.sha256` file (malformed digests and releases without an APK ignored), nothing newer, newer extractor than the pinned commit date, release on the pinned day isn't newer, newer app wins the hint, prereleases ignored, HTTP errors/garbage throw, version comparison, once a day |
| `AudioProcessingOnDeviceTest` (7, **Android emulator, API 29 + 35, in CI**) | MediaCodec decodes AAC and Opus (rate, channels, length); loudness and silence through MediaCodec match ffmpeg; Bitmap cover crop skips letterbox bars (square for songs, 16:9 for videos); Android reads covers from M4A and MP3 (`getEmbeddedPicture`), Opus tags, MediaExtractor/MediaPlayer accept the Opus/MP3/cut M4A; MediaStore keeps `.opus` / `.mp3` names |
| `TransferRateTest` (6) | nothing before a second of data, follows speed changes within the window, smooths bursts, no estimate when stalled or the size is unknown, absurd estimates hidden, restart resets; "1.8 MB/s" / "3 min 05 s" formatting |
| `SubtitleOnDeviceTest` (2, **Android emulator, API 29 + 35, in CI**) | where Android lets the app put a `.srt` and a `.lrc`: `Movies/MediaKeep` next to the videos and `Music/MediaKeep/<album>` next to the songs on API 35, `Download/MediaKeep` on API 29 (Android 10 refuses non-media files in Movies/ and Music/); the bytes read back unchanged |
| `SettingsOnDeviceTest` (4, **Android emulator, API 29 + 35, in CI**) | *Subtitles for videos* and *Lyrics for music* are off on a new install (no caption languages asked for), lyrics turned on survive a restart and *Reset* turns them off again, an earlier *Save subtitles* choice is kept. *Install updates automatically* is off, stays on after a restart and does nothing without *Check for updates* |
| `DeleteOnDeviceTest` (3, **Android emulator, API 29 + 35, in CI**) | "delete the files too": the app's own audio, video, `.lrc` and `.srt` files are deleted without a question and are gone from MediaStore. A file deleted earlier in another app is counted as "gone already" (no system prompt, no error) and doesn't stop the others |
| `PipelineOnDeviceTest` (4, **Android emulator, API 29 + 35, in CI**) | the whole pipeline on Android (MediaCodec, Bitmap cropper, MediaStore; YouTube replaced by an interceptor serving fixtures with Range support), each saved file read back through its `content://` URI with `MediaMetadataRetriever` and `MediaPlayer`: MP3 (default) with tags and cover; **M4A as a regular file** (no `moof`, `moov` first, right duration, cover); Opus; audio + video |
| `FailureExplainerTest` (6) | every reason has a title/explanation/action and agrees on retrying; real messages (NewPipe, OkHttp, Android, own) map to the specific story: no internet vs timeout vs secure connection vs interrupted, HTTP 403/404/5xx, merge failure, early end, background time limit, full storage, permission |
| `ConnectionReportTest` (3) | gain = parallel speed / measured single-connection speed; live and result texts, "no faster" below 1.15× |
| `ParallelOverHttp2Test` (2, TLS + HTTP/2 MockWebServer) | parallel chunks open ≥ 3 separate connections over HTTP/1.1 even though the server offers HTTP/2 (without the fix all ten requests shared connection 0); a normal download keeps HTTP/2 |
| `HttpAudioDownloaderTest` (26) | parallel: separate connections and a measured gain of 2–3.6× with three per-connection-limited responses (baseline within 300–700 kB/s of the real 500 kB/s), "too small" and "server sends whole files" reported, rate-limit fallback reported, nothing reported with one connection; chunked Range download, determinate vs indeterminate progress, server ignoring Range, resume after mid-chunk disconnect, a line (or a parallel lane) that drops three times in a row but brings new bytes each time still finishes, 403 / 429, persistent network failure, empty responses, prompt cancel of a stalled read; request styles: NewPipe player style (POST, `range`/`rn` parameters, headers), fallback after a refusal that sticks for later chunks, a server ignoring the range parameter detected, refusal by every style names them, fallback for unknown sizes; parallel: same bytes over ≤3 connections, first chunk alone, progress monotonic, one connection by default, 429 drops back to one and finishes, 429 with one connection is a real rate-limit failure, Range-ignoring host falls back, player style with unique `rn` across connections, a refusal moves every connection to the next style once |
| `AudioDownloadPipelineTest` (11) | a Topic description adds album, release year/date and label to the tags; phase order, tagged output, temp-file cleanup, extractor error pass-through (no download attempted), untaggable → saved with warning, WebM path, lying/failing storage → STORAGE error, cancel → Cancelled, file-name sanitising |
| `FileNamesTest` (4) | album track numbers in plain digits on Arabic, Persian, Bengali and Marathi phones (`03 - Title`, not `٠٣ - Title`), long file and folder names never cut through an emoji, an emoji that fits is kept |
| `DistinctFormatSinkTest` (2) | a format the decoder reports again reaches the sink only when it changed, the same format reported mid-track leaves the MP3 byte-identical (without the guard LAME starts over) |
| `NewPipeExtractionEngineTest` (12) | Opus stream choice (original track, highest bitrate, progressive only); NewPipe exception → `FailureReason` mapping keeps the original message; stream choice (original track, M4A over Opus, bitrate, progressive only); "- Topic" cleanup; playlist entries → items (incl. `&list=` URLs), non-downloadable entries, album title prefix; only progressive MP4 video-only streams offered, size from itag data or the "1080p60" label |
| `LiveYouTubeTest` (6) + `LiveStreamRequestDiagnostic` (1), opt-in: `LIVE_YOUTUBE=1 ./gradlew :engine-newpipe:test --tests '*Live*'` | Real YouTube: resolves a Creative-Commons video, full pipeline to a tagged file, unavailable ID → `UNAVAILABLE`, lists that video's mix and loads a second page, saves a merged ≤480p MP4 (audio + video, and video only) and checks it with ffprobe/ffmpeg; the diagnostic prints which request styles YouTube's stream servers accept. A bot check or rate limit makes a test "no verdict" (skipped), not failed. Runs daily in `daily.yml` once `DAILY_CHECKS` is `on`. **Run this first when "downloads stopped working"** — it tells you whether YouTube/the extractor broke. |

### Manual, on a device or emulator

Use content you're allowed to download, e.g. Blender's *Big Buck Bunny* (CC BY): `https://youtu.be/aqz-KE-bpKQ`.

1. **Valid link.** Paste the link (or tap *Paste*). Expect instantly "Valid link · video ID aqz-KE-bpKQ" and the button
   enabled. Tap *Download audio*: card shows *Resolving stream…* (indeterminate) → *Downloading* with a percentage and
   "x MB of y MB" → *Tagging and saving…* → *✓ Saved* with the file name, `Music/MediaKeep` and size. The notification
   mirrors the progress, then shows "Saved to Music/MediaKeep". *Play* opens a music player, *Share* opens the share
   sheet, *Open folder* opens the Files app on that folder (or explains where the file is if no app can). In a music
   app, the track shows the right title, artist ("Blender") and year rather than "Unknown artist".
2. **Invalid / garbage input.** Try `hello`, `https://vimeo.com/123`, `https://youtu.be/abc`,
   `https://www.youtube.com/playlist?list=PL…`, a channel URL. Each shows a specific inline reason, the field is marked
   as an error and the button stays disabled. Works identically in airplane mode (no network involved).
3. **Share intent.** With *Quick save when sharing* off (for the sheet see step 26), in the YouTube app:
   *Share → Media Keep*. The app opens with the link pre-filled and validated
   (also try sharing from a browser, where the text may include the page title). Repeat with the app already open in
   the background — the new link must replace the old one.
4. **Cancelled download.** Start a long video, tap *Cancel* at ~30 %: the card shows "Download cancelled." with *Retry*,
   the notification disappears, and **no** file (and no half-written entry) appears in `Music/MediaKeep`. Repeat using
   the notification's *Cancel* action, and once while still *Resolving*.
5. **Failure case.** `https://youtu.be/aaaaaaaaaaa` (valid format, no such video): fails with "Video unavailable" and
   the extractor's own message, plus *Retry*. Then turn on airplane mode and download a valid link: "Network error"
   with the underlying exception; turn the network back on and *Retry* succeeds.
6. **Mix.** Play any song in the YouTube app, open its *Mix*, use *Share → Copy link* and paste (or *Share → Audio
   Saver*). Expect "Mix link · pick the songs below", the chips *Whole mix* / *Just this song*, and within a second or
   two the song list with everything ticked. Untick a few, tap *Load more* (more songs appear, none repeated, your
   choices kept), then *Download N selected*: the card shows "Song 1 of N" with an overall bar and the current song's
   phase; each row turns ✓ / ✗ with a reason. The notification shows the same with *Cancel all*. Switch to *Just this
   song* and it behaves like a normal single-song link.
7. **Album.** Paste a YouTube Music album link (`music.youtube.com/playlist?list=OLAK5uy_…`). Download 2 of its songs:
   they land in `Music/MediaKeep/<Album>/` as `01 - …`, `05 - …`, and a music app groups them under the album with the
   right track numbers.
8. **Batch cancel and retry.** Start a 10-song batch, tap *Cancel all* during song 3: songs 1–2 stay saved, the rest
   show "cancelled", no partial file remains. Put the phone in airplane mode during a batch: affected songs fail with
   "Network error"; turn it back on and *Retry failed* downloads just those.
9. **Private list.** `https://www.youtube.com/playlist?list=WL` → inline "Watch later … can't be read without signing in".
10. **Video.** Tick *Video (MP4)* (keep *Audio*), pick *720p*, paste `https://youtu.be/aqz-KE-bpKQ`, tap *Download audio +
    video*: one bar runs across both downloads ("Audio + video · …" in the notification), then *Merging video and
    audio…*. The result shows the audio *and* "Video saved (720p)" with its own Play/Share/Open folder; the MP4 is in
    `Movies/MediaKeep`, plays with sound in the gallery, shows the right length, and seeking works. Kill the network
    during the video part: the audio is still saved, the card says why the video failed, *Retry video* fixes it
    without a second audio file. Mix/album links don't show the checkboxes; *Just this song* on a mix link does.
11. **Video only / neither.** Untick *Audio*: the button says *Download video*; only an MP4 appears (nothing new in
    `Music/MediaKeep`). With airplane mode on it fails like any download (red card, *Retry*); *Retry* again saves only
    the video. Untick both: the button is disabled and "Pick audio, video or both." appears.
12. **History.** After the steps above, open ☰ → *History*: saved songs show where they went (and the video quality),
    the failed ones their reason; *Failed* filters them; *Retry* on a partly saved entry downloads just the video;
    *Play* opens the file. Paste a link you saved before: "Already saved …" appears under the field, and downloading
    it again still works. Force-stop the app and reopen: the history is still there. *Clear* empties it, the files
    stay.
13. **Advanced settings.** Open ☰ → *Advanced settings*; every switch shows what it does and survives an app restart; *Reset*
    restores the defaults. Set **Opus**: the result is `Artist - Title.opus` in `Music/MediaKeep`, plays in the
    phone's music app with title/artist and the cover. Set **MP3**: the card shows *Encoding MP3…*, the result plays
    in a basic player and in a car via USB. Back to M4A: the music app shows the **cover** (thumbnail, square, no black
    bars). Paste a music video titled like "Artist - Song (Official Video)": file and tags are *Artist* / *Song*.
14. **Cut.** Turn on *Cut start and end*, paste a music video with an intro, enter `0:25` as start: the saved file
    starts at the music. `2:00` / `1:00` shows "The end must be after the start" and disables the button. Turn on
    *Trim silence*: a song with silent seconds at the end no longer has them.
15. **Loudness.** Turn on *Loudness tags*, save a quiet and a loud song, play both in a player with ReplayGain (e.g.
    Poweramp, foobar2000, Navidrome): similar volume.
16. **Edit tags.** Turn on *Edit tags before saving*, download a song: the dialog appears while the progress bar
    keeps moving. Change the album and *Save*: the music app shows that album. Again with *Cancel download*: nothing
    is saved. Leave the app while the dialog is open: the notification says it's waiting; tapping it brings it back.
17. **Only new songs.** Download 3 songs of a playlist, paste the playlist again: those 3 are unticked and marked
    "saved before", the header says "3 already saved, not ticked".
18. **Parallel chunks.** Turn it on, download a 1080p video: noticeably faster on a fast connection; the file plays.
19. **Update card.** With a GitHub release newer than the installed version (or a NewPipeExtractor release after
    2026-12-19), the card appears on the next launch (at most daily); *Dismiss* hides it for that release; turning
    the check off hides it and stops all requests to GitHub.
20. **Look.** History: back arrow, centred title, *Clear* button → confirmation that says how many entries go and that
    files stay. Settings: changing a switch tints it and shows *Changed*; *Reset* appears and asks first. ? shows the
    help, ⓘ the version, build date, libraries and the GitHub link (opens the browser). A downloaded video shows a
    16:9 cover in the gallery, the song a square one. Light and dark mode both use orange/purple; the launcher icon
    is the M with the download arrow, and with themed icons on it follows the wallpaper.
21. **Formats and progress.** Fresh install: Settings shows **Opus** selected and downloads are ready right after the
    download (an `.opus` file). Switch to MP3: downloads end in *Encoding MP3… 45% · 12 s left* and play in any
    player and in the car. Help (☰ → Help) is short, without dashes or semicolons. Switch to M4A: the `.m4a` plays in Samsung Music / the car / Windows
    with the right length. During any download the card and the notification show e.g. "1.8 MB/s · 12 s left". Paste a
    mix link: the Audio/Video checkboxes are there; tick Video and download 2 songs: each gives an MP3 and an MP4.
    Launch the app on Android 12+: the splash shows the M-and-arrow icon on a purple circle, never an older icon.
22. **Rename, menu, duplicates, errors, parallel.** The launcher and share sheet say *Media Keep*; new files land in
    `Music/MediaKeep` / `Movies/MediaKeep`. The header has only logo, name and ☰; ☰ slides the menu in from the right
    with History (count), Advanced settings ("2 changed"), Help, About; back closes it. Download a song twice: the
    second time a dialog lists the first download (type, file, folder, date) — *Cancel* stops, *Download again*
    saves a second copy. Open a mix with a song you have: "Already downloaded · MP3 · <date>" under it. Airplane
    mode + download: "No internet connection — Check Wi-Fi or mobile data…", *Technical details* shows the raw
    message; the history entry says the same. Turn on *Parallel chunk downloads*, download a 1080p video: the card
    shows "Parallel download: 3 connections · ≈N× as fast as one connection" and the result keeps the summary.
23. **Tablet / dark mode.** On a tablet or in landscape on a foldable: downloader and history side by side, content
    not stretched across the screen. In dark mode no white flash at launch; on Android 13+ with themed icons on, the
    launcher icon follows the wallpaper colours.
24. **Robustness extras.** Lock the screen / switch apps mid-download (it continues); rotate during a download (progress
   survives); deny the notification permission (download still works, just without a notification).
25. **Queue.** Start a long video, paste a second link: the button says *Add to queue*, a note says "Added to the
    queue (number 1)", the field clears and *Up next* lists it. Add a third, remove it with ✕, add it again. *Cancel*
    the running one: the next starts by itself. The notification shows "1 waiting". Paste a playlist while something
    runs: *Download N selected* is disabled with "Lists can start when the current downloads are done."
26. **Share sheet.** In the YouTube app, *Share → Media Keep* on a video: a sheet slides up over YouTube with the
    audio/video choice. *Download*: the sheet closes, YouTube keeps playing, the notification shows the progress.
    Share the same video again: "Saved before on …". Share while a download runs: *Add to queue*. Share a mix
    (*Share* while a mix plays, or a playlist): the full app opens with the list. Turn off *Quick save when sharing*:
    sharing opens the app. With *Edit tags before saving* on, the notification says "Tap to check the tags"; tapping
    it opens the dialog.
27. **Subtitles and lyrics.** On a fresh install both switches are off and nothing but the MP4 or song is saved. Turn
    on *Subtitles for videos*, download the video of a song with captions: `Artist - Title.<lang>.srt` appears next
    to the MP4 (Android 10: in `Download/MediaKeep`), VLC shows the captions. A video without captions says "This
    video has no subtitles." and still saves the MP4. Turn on *Lyrics for music*, download the same song as audio:
    `Artist - Title.lrc` appears next to it in `Music/MediaKeep`, and a music player that reads `.lrc` files shows
    the lines in time. Remove the entry in History with *Also delete the files*: the `.lrc` goes too.
28. **Topic tags.** Download a song from an "Artist - Topic" channel (YouTube Music): the music app shows the album and
    the release year; a tag editor shows the label and the copyright line.
29. **History search and delete.** Type part of a title or artist (without accents): only matching entries stay, the
    counts follow. Tap an entry: it plays. Bin icon → *Remove*: the entry goes, the file stays. Again with *Also delete
    the file from the phone*: the file is gone from the music app. Delete a saved file in a file manager first, then
    remove its entry with *Also delete*: no Android question, the message says "Deleted. 1 file was gone already."
30. **Bug report.** Make a download fail (airplane mode), open *Technical details* → *Copy for a bug report*, paste it
    in a note: versions, Android, device, reason, message and the video link, no IP address.
31. **Side menu.** ☰ → ✕ closes the menu. From History or Settings, ☰ → *Download* goes back to the main screen;
    *Download* is marked while the main screen shows.
32. **Update from the app.** Install release 1.0.0, publish 1.0.1, turn *Check for updates* off and on (or open the
    app a day later): the card says *Download and install*. Tap it: progress, then Android asks once for "Install
    unknown apps", then "Update this app?". After *Update* the app restarts as 1.0.1 with history and settings
    kept. With a debug build installed instead, the card says the copy is signed with a different key and nothing
    is installed.
33. **Automatic update.** With 1.0.0 installed, turn on *Install updates automatically* (on Android 12+ tap *Allow*
    once) and publish 1.0.1. The app asks GitHub once a day at most, so turn *Check for updates* off and on again:
    that asks at once. Close the app and stay on Wi-Fi. `adb shell cmd jobscheduler run -f
    io.github.rudolfhk.audiosaver 1` starts the job at once, otherwise it runs within about 6 hours. Android 12+:
    the app updates without a dialog, then "Updated to 1.0.1". Android 10 and 11: "Media Keep 1.0.1 is ready", a
    tap opens Android's dialog. With the app open or a download running, nothing happens until it's closed.

## Known limitations

- Age-restricted, members-only, kids-only and private videos can't be downloaded (no login, by design).
- YouTube may answer "Sign in to confirm you're not a bot" for some networks/IPs; the app reports exactly that.
- If YouTube ever served an M4A that the rewrite can't read, the file is saved in YouTube's layout with a warning
  that some players may not play it (the song is never lost over this).
- MP3 export re-encodes with a pure-Java LAME: a 4-minute song takes several seconds on a mid-range phone, longer on
  old ones. M4A or Opus are instant and lossless with respect to what YouTube serves.
- Cuts of M4A/Opus snap to codec frames (≈20–23 ms); that's inaudible, but not sample-exact.
- The update check can only see releases published on GitHub (tags `v*` in this repository); a self-built APK with a
  higher version simply never sees a card.
- *Download and install* works only for copies signed with the release key. A debug build has to be uninstalled
  once. Only *Install updates automatically* on Android 12 and newer updates without Android's dialog.
- Video: H.264 only, so at most 1080p (YouTube serves higher resolutions only as VP9/AV1).
- Not yet verified against real YouTube: the request style YouTube's stream servers accept (see above; the app
  falls back automatically) and very long videos. Run the live tests from a home network to confirm.
- One download at a time, by design: further single links wait in the queue, and a list starts only when nothing
  runs. A batch or the queue doesn't survive the app process being killed; saved songs stay, the rest can be added
  again.
- Subtitles and lyrics: one caption track per video, as SRT or LRC (no styling). On Android 10 they land in
  `Download/MediaKeep`, where players don't find them by themselves. Lyrics are only as good as the video's captions,
  and they are not embedded in the audio file. Files saved before this version aren't linked to their history entry,
  so deleting such an entry leaves its `.srt` behind.
- Mixes are generated by YouTube per request, so the song list can differ between two loads of the same link, and
  they're endless: the app stops at 200 songs. Personalised "My Mix" contents need sign-in; without it YouTube returns
  a generic mix for the seed song.
