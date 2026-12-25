<p align="center"><img src="docs/images/icon.png" width="96" alt="Media Keep icon"></p>
<h1 align="center">Media Keep</h1>
<p align="center">Paste or share a YouTube link, and the song or video is saved on your phone.</p>
<p align="center">
  <a href="https://github.com/RudolfHK/yt-dwnl-app/releases/latest"><img src="https://img.shields.io/github/v/release/RudolfHK/yt-dwnl-app?label=release" alt="Latest release"></a>
  <a href="https://github.com/RudolfHK/yt-dwnl-app/actions/workflows/build.yml"><img src="https://github.com/RudolfHK/yt-dwnl-app/actions/workflows/build.yml/badge.svg" alt="Build status"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/RudolfHK/yt-dwnl-app" alt="License"></a>
</p>

<p align="center">
  <img src="docs/images/download.png" width="24%" alt="Downloading a video, two more wait in the queue">
  <img src="docs/images/playlist.png" width="24%" alt="Picking songs from a playlist">
  <img src="docs/images/history.png" width="24%" alt="History of downloads">
  <img src="docs/images/settings.png" width="24%" alt="Advanced settings">
</p>

## Features

- **Songs, videos or both.** Audio as Opus (YouTube's best, not re-encoded), M4A or MP3. Video as MP4, up to 1080p.
- **Mixes, albums and playlists.** Pick the songs you want. The ones you already have start unticked. Albums get their
  own folder with numbered tracks.
- **Save while you watch.** *Share > Media Keep* in the YouTube app opens a small sheet over it. Further links wait in
  a queue.
- **Tidy files.** "Artist - Song (Official Video)" becomes artist and title, with a square cover. Uploads from music
  labels also get the album and release date.
- **History.** Every download, searchable, to play, retry or delete. When something fails, it says why and what to do.
- **Extras in *Advanced settings*.** Cut the start and end, trim silence, add loudness tags (ReplayGain), edit tags before
  saving, subtitles (`.srt`) next to videos and synced lyrics (`.lrc`) next to songs.
- **Updates from within the app.** Android 12 and newer can install them on their own (off by default). When a download
  fails because the app is out of date, it offers to turn that on.
- **Light or dark,** or like the phone. The switch is in the side menu.

No account, no ads, no tracking and no storage permission. Media Keep only talks to YouTube and, for updates, to GitHub.
Your history stays on the phone.

## Install

You need Android 10 or newer.

1. On the phone, open the [latest release](https://github.com/RudolfHK/yt-dwnl-app/releases/latest) and download
   `MediaKeep-<version>.apk`.
2. Open it. Android asks once whether your browser may install apps. Allow it, then tap *Install*.

When a new version is out, the app shows a card with *Download and install*. To skip that step, turn on *Advanced
settings > Install updates automatically*.

## Use

1. Paste a YouTube link, or use *Share > Media Keep* in the YouTube app or a browser.
2. Pick *Audio*, *Video* or both, and tap *Download*.
3. Songs are in `Music/MediaKeep`, videos in `Movies/MediaKeep`. Music apps and the gallery find them by themselves.

## Good to know

- Private, age-restricted, members-only and paid videos can't be saved, because the app never signs in. Live streams
  work once they have ended.
- YouTube sometimes limits a network ("confirm you're not a bot"). Wait a while, or switch between Wi-Fi and mobile data.
- YouTube changes often. When downloads suddenly fail, a new version of the app usually fixes it.
- Android 10 keeps subtitles and lyrics in `Download/MediaKeep`, not next to the file.

## For developers

- [Development](docs/DEVELOPMENT.md): building, the modules, how a download works
- [Testing](docs/TESTING.md): automated tests and the checklist before a release
- [Releases](docs/RELEASES.md): the release key, publishing, automatic updates

## License

Free software under the [GPL-3.0-or-later](LICENSE), as required by
[NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor), which reads YouTube for the app. *About* in the app
lists all libraries.

## Personal use only

Media Keep is for your personal, private use. Save only what you have the right to: your own uploads, videos whose
license allows it (Creative Commons, for example), or what your local law lets you copy privately. Don't republish or
sell what you save. The app doesn't get around paywalls or copy protection. It isn't connected to or endorsed by YouTube
or Google, and following YouTube's terms is up to you.

This is about what you save with the app. The code itself stays free software under the license above.
