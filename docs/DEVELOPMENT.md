# Development

Media Keep is a Kotlin app with Jetpack Compose. It runs on Android 10 (API 29) and newer and builds against Android 17
(API 37).

## Build

**Android Studio:** open the project folder, let it sync and run `app`. Studio has to support Android Gradle Plugin 9.5
and needs the SDK platform for Android 17 (API 37), which it offers to install. Hundreds of "Unresolved reference"
errors mean the sync didn't finish: update Studio, then *File > Sync Project with Gradle Files*.

**Command line:** `./gradlew :app:assembleDebug` creates `app/build/outputs/apk/debug/app-debug.apk`.

Debug builds are signed with your computer's debug key. Android doesn't install them over a release, or a release over
them. To keep a release on your phone, try your changes on an emulator.

NewPipeExtractor is only published on JitPack. If JitPack ever stops serving the pinned commit, choose another one in
`gradle/libs.versions.toml`.

## Modules

| Module | Contents |
|---|---|
| `core` | Kotlin without Android: links, downloads, writing MP4, Opus and MP3, tags, subtitles, history, the update check. Most tests are here. |
| `engine-newpipe` | The only part that knows YouTube, through NewPipeExtractor. |
| `app` | The screens, the download service, saving to the phone, decoding, the updater. |

`scripts/` holds the release key script and what the workflows use. `docs/images` holds the README's pictures.

## How a download works

1. **Link.** `YouTubeLinkParser` checks the text on every keystroke, without network, and says what's wrong with it.
2. **Queue.** `WorkQueue` holds single videos, and `DownloadService` works through them in the foreground. A mix, album or
   playlist starts only when nothing else runs (`BatchDownloader`), one song after another. When YouTube starts to limit
   the network, the rest of the list stops instead of making it worse.
3. **Resolve.** `NewPipeExtractionEngine` gets the title, streams, thumbnails and captions.
4. **Download.** `HttpAudioDownloader` loads byte ranges and resumes after a dropped connection. The engine lists the
   ways to ask YouTube's servers for a stream, NewPipe's own first. The downloader keeps the one that works.
5. **Song.** `AudioFinisher` cuts, trims silence, measures loudness and writes the tags. Opus moves from WebM to Ogg, M4A
   from YouTube's fragments to a regular file, MP3 is encoded on the phone. Everything is processed from disk, so long
   tracks need no more memory than short ones.
6. **Video.** `DashMp4Muxer` merges the H.264 stream with the AAC audio and writes the tags along, without re-encoding.
   The song is saved first, so a failed video never costs it.
7. **Save.** `MediaStoreAudioSink` adds the file to `Music/MediaKeep` or `Movies/MediaKeep` and reads its size back.
   `HistoryLog` records every outcome, and `FailureExplainer` turns errors into plain words.

## Why it is built this way

- **NewPipeExtractor, at the commit NewPipe itself uses.** NewPipe's users try it every day. The workflows follow it
  ([Releases](RELEASES.md)). Its license, GPL-3.0-or-later, is why the app has the same one.
- **No sign-in and no tokens.** YouTube asks many clients for attestation tokens. The extractor uses one that needs none.
  That covers public videos, but not age-restricted or kids-only ones.
- **No FFmpeg.** It would add 10 to 30 MB per processor type. Rewriting MP4 and Opus needs a few hundred lines each, and
  MP3 uses LAME in Java (jump3r).
- **H.264 up to 1080p.** Above that YouTube only has VP9 and AV1, which many phones and TVs can't play from an MP4.
- **Mixes in the EU** need YouTube's consent cookie set to "configured". The engine sends that value. The app stores no
  cookies.
- **Subtitles and lyrics on Android 10** go to `Download/MediaKeep`: without a storage permission, Android 10 allows only
  media files in Music and Movies.
- **The app ID stays `io.github.rudolfhk.audiosaver`,** from the app's first name. With another one, Android would treat
  updates as a different app, without the history and settings.

## Replacing the extraction engine

YouTube breaks extractors regularly, so the rest of the app only knows the `ExtractionEngine` interface. A new engine
resolves a video ID to a title and streams, lists a mix or playlist page by page, and throws `AudioSaveException` with
the most fitting `FailureReason`. Put it in its own module and change the one line in `AudioSaverApp` that creates
`NewPipeExtractionEngine`.

## Icon and screenshots

After a change to a screen, `./gradlew :app:testDebugUnitTest -Pscreenshots` draws the pictures in `docs/images` again,
from the app's real screens with sample data (`ReadmeScreenshots`). No emulator needed.

## Baseline profile

`app/src/main/baseline-prof.txt` lets Android compile the app's own code ahead of time, for faster first starts. To see
what lands in the release APK:

```
./gradlew :app:assembleRelease
unzip -o app/build/outputs/apk/release/app-release.apk assets/dexopt/baseline.prof -d /tmp/prof
$ANDROID_HOME/cmdline-tools/latest/bin/profgen dumpProfile --profile /tmp/prof/assets/dexopt/baseline.prof \
  --apk $PWD/app/build/outputs/apk/release/app-release.apk \
  --map $PWD/app/build/outputs/mapping/release/mapping.txt --output /tmp/prof/dump.txt
grep -cE '^[HSP]*Lio/github/rudolfhk' /tmp/prof/dump.txt
```

## Workflows

| File | When | What |
|---|---|---|
| `build.yml` | every push | Unit tests, lint, the debug APK (artifact `audiosaver-debug-apk`), device tests on Android 10 and 15 |
| `daily.yml` | every day, once turned on | Tests against the real YouTube, extractor updates, automatic releases |
| `release.yml` | by hand, on a version tag, or from `daily.yml` | A signed release |
| `update-test.yml` | by hand, and when the updater changes | An installed version updates itself on an emulator |

Third-party actions are pinned to a commit, because a tag can be moved to other code. To update one, change the commit
and the version next to it. Jobs that hold the release key or may write to the repository don't use any.
