#!/usr/bin/env python3
"""Moves Media Keep to the NewPipeExtractor version the NewPipe app builds against.

NewPipe's own `dev` branch names one extractor commit (or release) in gradle/libs.versions.toml.
That version is used by NewPipe's users every day, so it's the safest one to follow. This script
reads it, compares it with ours and, when it differs, updates every place that names the version.

  python3 scripts/extractor_update.py              # change the files of this checkout
  python3 scripts/extractor_update.py --root DIR   # change another checkout (daily.yml: the latest release)
  python3 scripts/extractor_update.py --check      # only say whether there is a newer one

For GitHub Actions it writes to $GITHUB_OUTPUT: `changed`, `code_changed` (false when the two
versions have the same extractor code and libraries, e.g. a release of a commit we already have),
`old`, `new`, `short`, `date`, and the paths of a pull request text (`body`) and of release notes
(`notes`), both outside the repository. Exit code 0 whether or not there is a newer version, 1 when
something can't be read.
"""

import argparse
import datetime
import os
import re
import subprocess
import sys
import tempfile
import urllib.request
from pathlib import Path

NEWPIPE_TOML = "https://raw.githubusercontent.com/TeamNewPipe/NewPipe/dev/gradle/libs.versions.toml"
EXTRACTOR_REPO = "https://github.com/TeamNewPipe/NewPipeExtractor"

ROOT = Path(__file__).resolve().parent.parent

OUR_PIN = re.compile(r'^newpipe-extractor = "([^"]+)"', re.M)
THEIR_PIN = re.compile(r'^teamnewpipe-newpipe-extractor\s*=\s*"([^"]+)"', re.M)
OUR_DATE = re.compile(r'const val EXTRACTOR_DATE = "([^"]+)"')
COMMIT = re.compile(r"[0-9a-f]{40}")
SAFE_REF = re.compile(r"[0-9A-Za-z][0-9A-Za-z._-]{0,63}")

# The extractor's own code and the libraries it ships with. Its root build file only holds its
# version string, so a release of a commit we already have changes nothing here.
CODE_PATHS = (
    "extractor/src/main",
    "timeago-parser/src/main",
    "extractor/build.gradle.kts",
    "timeago-parser/build.gradle.kts",
    "gradle/libs.versions.toml",
)


class Files:
    """The four files of a checkout that name the extractor version."""

    def __init__(self, root):
        root = Path(root)
        self.toml = root / "gradle/libs.versions.toml"
        self.engine = root / "engine-newpipe/src/main/kotlin/io/github/rudolfhk/audiosaver/engine/newpipe/NewPipeExtractionEngine.kt"
        self.readme = root / "README.md"
        self.previews = root / "app/src/main/java/io/github/rudolfhk/audiosaver/ui/SettingsScreen.kt"

    def ours(self):
        """Our pinned version and its date (EXTRACTOR_DATE)."""
        pin = OUR_PIN.search(self.toml.read_text())
        if not pin:
            fail(f"{self.toml} has no newpipe-extractor entry.")
        date = OUR_DATE.search(self.engine.read_text())
        if not date:
            fail(f"{self.engine.name} has no EXTRACTOR_DATE.")
        return pin.group(1), date.group(1)


def fail(message):
    print(f"::error title=Extractor update::{message}")
    sys.exit(1)


def newpipe_version(text):
    match = THEIR_PIN.search(text)
    if not match:
        fail("NewPipe's libs.versions.toml has no teamnewpipe-newpipe-extractor entry any more.")
    version = match.group(1)
    if not SAFE_REF.fullmatch(version):
        fail(f"Unexpected extractor version in NewPipe: {version!r}")
    return version


def short(version):
    return version[:7] if COMMIT.fullmatch(version) else version


def label(version, date):
    """How the version reads in the app: "87dea8c (2026-12-15)" or "v0.27.3 (2026-12-30)"."""
    return f"{short(version)} ({date})"


def readme_name(version):
    """How the README's "Pinned version" names it: "commit `87dea8c`" or "release `v0.27.3`"."""
    return f"commit `{short(version)}`" if COMMIT.fullmatch(version) else f"release `{version}`"


def compare(old, new):
    """New's committer date (YYYY-MM-DD) and the CODE_PATHS files that differ between the two.

    A shallow fetch of both versions without file contents: no API, no token, no rate limit.
    """
    def source(version):
        return version if COMMIT.fullmatch(version) else f"refs/tags/{version}"

    with tempfile.TemporaryDirectory() as tmp:
        def git(*args):
            return subprocess.run(["git", *args], cwd=tmp, check=True, capture_output=True, text=True).stdout.strip()
        try:
            git("init", "-q")
            git("fetch", "-q", "--depth", "1", "--filter=blob:none", EXTRACTOR_REPO,
                f"+{source(old)}:refs/compare/old", f"+{source(new)}:refs/compare/new")
            date = git("log", "-1", "--format=%cs", "refs/compare/new")
            names = git("diff", "--no-renames", "--name-only", "refs/compare/old", "refs/compare/new", "--", *CODE_PATHS)
        except subprocess.CalledProcessError as e:
            fail(f"Couldn't compare {short(old)} with {short(new)} in {EXTRACTOR_REPO}: {(e.stderr or '').strip()}")
    return date, [name for name in names.splitlines() if name]


def replace_once(text, pattern, new, path):
    result, count = re.subn(pattern, new, text, count=1, flags=re.M)
    if count != 1:
        fail(f"{path.name}: didn't find {pattern!r}")
    return result


def apply(files, old, old_date, new, new_date, today):
    toml = files.toml.read_text()
    toml = replace_once(toml, OUR_PIN.pattern, f'newpipe-extractor = "{new}"', files.toml)
    toml = replace_once(toml, r"(NewPipeExtractor commit the NewPipe app itself builds against \()[^)]*\)",
                        rf"\g<1>{new_date})", files.toml)
    files.toml.write_text(toml)

    engine = files.engine.read_text()
    engine = replace_once(engine, r'const val EXTRACTOR_VERSION = "[^"]*"',
                          f'const val EXTRACTOR_VERSION = "{label(new, new_date)}"', files.engine)
    engine = replace_once(engine, OUR_DATE.pattern, f'const val EXTRACTOR_DATE = "{new_date}"', files.engine)
    files.engine.write_text(engine)

    readme = files.readme.read_text()
    # Older READMEs said "commit `65cabc2` on `dev`".
    readme = re.sub(rf"(?:(?:commit|release) )?`{re.escape(short(old))}`(?: on `dev`)?", readme_name(new), readme)
    readme = re.sub(r"(builds against\s+)\(checked \d{4}-\d{2}-\d{2}\)", rf"\g<1>(checked {today})", readme)
    readme = readme.replace(old_date, new_date)
    files.readme.write_text(readme)

    previews = files.previews.read_text()
    files.previews.write_text(previews.replace(f"NewPipeExtractor {short(old)}", f"NewPipeExtractor {short(new)}"))


def versions_table(old, old_date, new, new_date, before="Before", after="After"):
    return f"""| | NewPipeExtractor | Date |
|---|---|---|
| {before} | [`{short(old)}`]({EXTRACTOR_REPO}/commit/{old}) | {old_date} |
| {after} | [`{short(new)}`]({EXTRACTOR_REPO}/commit/{new}) | {new_date} |

What changed in the extractor: {EXTRACTOR_REPO}/compare/{old}...{new}
"""


def pull_request_text(old, old_date, new, new_date, code_changed):
    same = "" if code_changed else "\nIts code and libraries are the same as before. Only its version name changed.\n"
    return f"""NewPipe's `dev` branch now builds against NewPipeExtractor `{short(new)}` ({new_date}). Media Keep follows it.
{same}
{versions_table(old, old_date, new, new_date)}
Changed here: `gradle/libs.versions.toml`, `EXTRACTOR_VERSION` and `EXTRACTOR_DATE` in `NewPipeExtractionEngine.kt`, the README and the settings preview.
"""


def release_notes(old, old_date, new, new_date, base):
    app = f"Media Keep {base}" if base else "the last release"
    return f"""**Automatic release.** The same app as {app}, with the NewPipeExtractor version the NewPipe app builds against now. When YouTube changes something, a newer extractor is usually the fix.

{versions_table(old, old_date, new, new_date, before=base or "Before", after="This release")}"""


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true", help="only report, change nothing")
    parser.add_argument("--root", type=Path, default=ROOT, help="the checkout to change (default: this one)")
    parser.add_argument("--base", help="the release that --root holds, for the release notes (e.g. v1.0.0)")
    parser.add_argument("--newpipe-toml", type=Path, help="read NewPipe's libs.versions.toml from this file (tests)")
    args = parser.parse_args(argv)

    files = Files(args.root)
    old, old_date = files.ours()

    if args.newpipe_toml:
        text = args.newpipe_toml.read_text()
    else:
        with urllib.request.urlopen(NEWPIPE_TOML, timeout=30) as response:
            text = response.read().decode()
    new = newpipe_version(text)

    outputs = {"changed": "false", "code_changed": "false", "old": old, "new": new, "short": short(new),
               "date": "", "body": "", "notes": ""}
    if new == old:
        print(f"Up to date: NewPipe also builds against {short(old)}.")
    else:
        new_date, code = compare(old, new)
        outputs.update(changed="true", code_changed=str(bool(code)).lower(), date=new_date)
        print(f"NewPipe moved from {short(old)} ({old_date}) to {short(new)} ({new_date}).")
        print(f"{len(code)} extractor files differ." if code else "The extractor's code and libraries are the same.")
        if not args.check:
            apply(files, old, old_date, new, new_date, datetime.date.today().isoformat())
            out = Path(os.environ.get("RUNNER_TEMP", tempfile.gettempdir()))
            body = out / "extractor-update.md"
            body.write_text(pull_request_text(old, old_date, new, new_date, bool(code)))
            notes = out / "extractor-release-notes.md"
            notes.write_text(release_notes(old, old_date, new, new_date, args.base))
            outputs.update(body=str(body), notes=str(notes))
            print(f"Files updated. Pull request text: {body}")

    if "GITHUB_OUTPUT" in os.environ:
        with open(os.environ["GITHUB_OUTPUT"], "a") as out:
            for key, value in outputs.items():
                out.write(f"{key}={value}\n")


if __name__ == "__main__":
    main()
