# Releases

Android installs an update only over an app signed with the same key. So there is one key for all releases. It is
created on your computer, stays there, and is stored in the repository only as encrypted secrets.

## Publish

*Actions > Release > Run workflow*, with a version such as `1.0.0`. That also creates the tag. A tag pushed by hand
(`v1.0.0`) works as well.

The workflow runs the unit tests and lint, builds and signs the APK, checks the signature, and publishes
`MediaKeep-1.0.0.apk` with its SHA-256. It stops when a secret is missing, the version exists already, or the extractor is
older than in the latest release. Each part of the version goes up to 999.

## Updates in the app

When the app is opened, it asks GitHub for the latest release, at most every 6 hours. *Advanced settings > Check now* asks
at once. A newer release appears as a card. *Download and install* checks the file against GitHub's SHA-256, then the app
ID, version and signature, before Android asks to install it. Debug builds have another key, so they have to be uninstalled
once.

When a download, a list or a video fails the way it does after a change at YouTube, the app asks GitHub right away, at
most once an hour. If there is a newer version of the app or of NewPipeExtractor, a box next to the error offers automatic
updates and *Update now*. Without an answer from GitHub, or with *Check for updates* off, the box appears once the built-in
extractor is older than 60 days. The rules are in `OldExtractor`.

With *Install updates automatically* (off by default), a background job does this by itself, on Wi-Fi and only while the
app is closed and nothing downloads. It runs every 6 to 12 hours, as Android decides, and asks GitHub each time. A release
that the app found while it was open is installed a few minutes after closing it. Android 12 and newer install without
asking, once "Install unknown apps" is allowed for Media Keep. Android 10 and 11 show a notification to tap. Each release is
tried once, and once more if the permission came later.

`update-test.yml` proves it on an emulator: *Actions > Update test > Run workflow* installs the release before the latest
one and waits until it has updated itself. After a change to the updater, it also runs with two builds of the new code.

## Daily checks and automatic releases

`daily.yml` runs every day at 05:17 UTC, once you add these repository variables (*Settings > Secrets and variables >
Actions > Variables*) with the value `on`:

- **`DAILY_CHECKS`**: tests against the real YouTube. When the NewPipe app moves to a newer NewPipeExtractor, a pull
  request with it, tested. For that, turn on *Settings > Actions > General > Allow GitHub Actions to create and approve pull
  requests*.
- **`AUTO_RELEASE`**, too: that newer extractor is also released. The workflow takes the latest release, not the branch,
  changes only the extractor, and runs the live tests, the unit tests and the device tests. When all pass, it publishes the
  next patch version (`1.0.0` becomes `1.0.1`). The pull request is merged once its own tests pass. Anything else ships
  only when you publish it.

The first release is always by hand. To pause automatic releases, set `AUTO_RELEASE` to anything else. *Actions > Daily
checks > Run workflow* runs it at any time. GitHub turns schedules off after 60 days without activity in the repository:
*Enable workflow* turns them on again.
