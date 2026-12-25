# Testing

## Automated tests

```
./gradlew :core:test :engine-newpipe:test :app:lintDebug   # on the PC
./gradlew :app:connectedDebugAndroidTest                   # on an emulator
python3 -m unittest discover -s scripts                    # the extractor update script
```

The tests that check audio and video files need `ffmpeg` on the PATH, otherwise they are skipped. The device tests
install the debug build, so run them on an emulator, not on a phone with a release. `build.yml` runs all of it on every
push, the device tests on Android 10 and 15.

| Area | Checked with |
|---|---|
| Links, titles, file names, time codes, subtitles, label descriptions | Plain input and output, also in other languages and scripts |
| Downloads | A local web server: ranges, dropped connections, rate limits, cancelling, parallel connections, a full disk |
| MP4, Opus, MP3, loudness | `ffmpeg` and `ffprobe`: files play, tags are readable, the audio is sample for sample the same |
| Queue, playlists, history, failure texts, updates | The logic alone, including broken files and several threads at once |
| On the device | What only Android can tell: decoding, saving through MediaStore and reading back like another app, places for subtitles, deleting, settings, the theme switch, the offer to update, the update job and installer |

**Real YouTube:** `LIVE_YOUTUBE=1 ./gradlew :engine-newpipe:test --tests '*Live*'`, best from a home network. YouTube
often asks servers to confirm they're not a bot. That counts as "no verdict", not as a failure. `daily.yml` runs these
every day once it's turned on.

## Checklist before a release

On a phone, with something you may download, such as Blender's *Big Buck Bunny* (CC BY):
`https://youtu.be/aqz-KE-bpKQ`

1. **Song:** paste the link and download the audio. It plays in a music app with title, artist and cover. The
   notification shows the progress.
2. **Video:** tick *Video* as well. The MP4 plays with sound in the gallery and can be skipped through.
3. **Cancel** in the middle: nothing is left in the folders.
4. **Playlist:** pick two songs of a playlist. Open it again: they start unticked with "Already downloaded".
5. **Album** from YouTube Music: its songs are in their own folder, numbered, with the album name.
6. **Queue:** add a second link while one downloads. It starts by itself.
7. **Share** a video from the YouTube app: the sheet opens over it, and the download runs in the notification.
8. **Failure:** try `https://youtu.be/aaaaaaaaaaa`, and a download in airplane mode. The card says what's wrong, and
   *Retry* works once the network is back.
9. **History:** search, play, retry, and remove an entry together with its file.
10. **Formats:** MP3 plays in the car or on Windows, M4A in the music app.
11. **Extras** in *Advanced settings*: a cut, loudness tags, tag editing, subtitles, lyrics.
12. **Rotation, dark mode, screen off:** the download goes on.
13. **Theme:** *Dark* in the side menu changes every screen and the share sheet at once, and it's still dark after the
    next start. *System* follows the phone again.

From the second release on:

14. **Update card:** with the older release installed, publish the new one, then turn *Check for updates* off and on
    (the app asks GitHub only once a day). *Download and install* keeps the history and settings.
15. **Automatic update:** turn on *Install updates automatically*, then close the app and stay on Wi-Fi. It installs
    within a few hours, or right away with
    `adb shell cmd jobscheduler run -f io.github.rudolfhk.audiosaver 1`.
