#!/usr/bin/env python3
"""Moves Media Keep to the NewPipeExtractor version the NewPipe app builds against.

NewPipe's own `dev` branch names one extractor commit (or release) in gradle/libs.versions.toml.
That version is used by NewPipe's users every day, so it's the safest one to follow. This script
reads it, compares it with ours and, when it differs, updates every place that names the version.

  python3 scripts/extractor_update.py            # change the files
  python3 scripts/extractor_update.py --check    # only say whether there is a newer one

For GitHub Actions it writes `changed`, `old`, `new`, `short`, `date` and `body` (the path of a
pull request text, outside the repository) to $GITHUB_OUTPUT. Exit code 0 whether or not there is
a newer version, 1 when something can't be read.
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
TOML = ROOT / "gradle/libs.versions.toml"
ENGINE = ROOT / "engine-newpipe/src/main/kotlin/io/github/rudolfhk/audiosaver/engine/newpipe/NewPipeExtractionEngine.kt"
README = ROOT / "README.md"
PREVIEWS = ROOT / "app/src/main/java/io/github/rudolfhk/audiosaver/ui/SettingsScreen.kt"

OUR_PIN = re.compile(r'^newpipe-extractor = "([^"]+)"', re.M)
THEIR_PIN = re.compile(r'^teamnewpipe-newpipe-extractor\s*=\s*"([^"]+)"', re.M)
COMMIT = re.compile(r"[0-9a-f]{40}")
SAFE_REF = re.compile(r"[0-9A-Za-z][0-9A-Za-z._-]{0,63}")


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


def kind(version):
    return "dev" if COMMIT.fullmatch(version) else "release"


def commit_date(version):
    """The committer date (YYYY-MM-DD). A shallow fetch: no API, no token, no rate limit."""
    with tempfile.TemporaryDirectory() as tmp:
        def git(*args):
            return subprocess.run(["git", *args], cwd=tmp, check=True, capture_output=True, text=True).stdout.strip()
        git("init", "-q")
        git("fetch", "-q", "--depth", "1", "--filter=blob:none", EXTRACTOR_REPO, version)
        return git("log", "-1", "--format=%cs", "FETCH_HEAD")


def replace_once(text, pattern, new, path):
    result, count = re.subn(pattern, new, text, count=1, flags=re.M)
    if count != 1:
        fail(f"{path.name}: didn't find {pattern!r}")
    return result


def apply(old, old_date, new, new_date, today):
    label = f"{short(new)} ({kind(new)}, {new_date})"

    toml = TOML.read_text()
    toml = replace_once(toml, OUR_PIN.pattern, f'newpipe-extractor = "{new}"', TOML)
    toml = replace_once(toml, r"(NewPipeExtractor commit the NewPipe app itself builds against \()[^)]*\)",
                        rf"\g<1>{kind(new)}, {new_date})", TOML)
    TOML.write_text(toml)

    engine = ENGINE.read_text()
    engine = replace_once(engine, r'const val EXTRACTOR_VERSION = "[^"]*"', f'const val EXTRACTOR_VERSION = "{label}"', ENGINE)
    engine = replace_once(engine, r'const val EXTRACTOR_DATE = "[^"]*"', f'const val EXTRACTOR_DATE = "{new_date}"', ENGINE)
    ENGINE.write_text(engine)

    readme = README.read_text()
    readme = re.sub(rf"(commit )?`{re.escape(short(old))}` on `dev`",
                    f"commit `{short(new)}` on `dev`" if kind(new) == "dev" else f"release `{new}`", readme)
    readme = re.sub(r"builds against \(checked \d{4}-\d{2}-\d{2}\)", f"builds against (checked {today})", readme)
    readme = readme.replace(old_date, new_date)
    README.write_text(readme)

    previews = PREVIEWS.read_text()
    PREVIEWS.write_text(previews.replace(f"NewPipeExtractor {short(old)}", f"NewPipeExtractor {short(new)}"))


def pull_request_text(old, old_date, new, new_date):
    return f"""NewPipe's `dev` branch now builds against NewPipeExtractor `{short(new)}` ({new_date}). Media Keep follows it.

| | Version | Date |
|---|---|---|
| Before | [`{short(old)}`]({EXTRACTOR_REPO}/commit/{old}) | {old_date} |
| After | [`{short(new)}`]({EXTRACTOR_REPO}/commit/{new}) | {new_date} |

What changed in the extractor: {EXTRACTOR_REPO}/compare/{old}...{new}

Changed here: `gradle/libs.versions.toml`, `EXTRACTOR_VERSION` and `EXTRACTOR_DATE` in `NewPipeExtractionEngine.kt`, the README and the settings preview.
"""


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true", help="only report, change nothing")
    parser.add_argument("--newpipe-toml", help="read NewPipe's libs.versions.toml from this file (tests)")
    parser.add_argument("--date", help="use this commit date instead of asking git (tests)")
    args = parser.parse_args()

    ours = OUR_PIN.search(TOML.read_text())
    if not ours:
        fail("gradle/libs.versions.toml has no newpipe-extractor entry.")
    old = ours.group(1)
    old_date = re.search(r'const val EXTRACTOR_DATE = "([^"]+)"', ENGINE.read_text()).group(1)

    if args.newpipe_toml:
        text = Path(args.newpipe_toml).read_text()
    else:
        with urllib.request.urlopen(NEWPIPE_TOML, timeout=30) as response:
            text = response.read().decode()
    new = newpipe_version(text)

    outputs = {"changed": "false", "old": old, "new": new, "short": short(new), "date": "", "body": ""}
    if new == old:
        print(f"Up to date: NewPipe also builds against {short(old)}.")
    else:
        new_date = args.date or commit_date(new)
        outputs.update(changed="true", date=new_date)
        print(f"NewPipe moved from {short(old)} ({old_date}) to {short(new)} ({new_date}).")
        if not args.check:
            apply(old, old_date, new, new_date, datetime.date.today().isoformat())
            body = Path(os.environ.get("RUNNER_TEMP", tempfile.gettempdir())) / "extractor-update.md"
            body.write_text(pull_request_text(old, old_date, new, new_date))
            outputs["body"] = str(body)
            print(f"Files updated. Pull request text: {body}")

    if "GITHUB_OUTPUT" in os.environ:
        with open(os.environ["GITHUB_OUTPUT"], "a") as out:
            for key, value in outputs.items():
                out.write(f"{key}={value}\n")


if __name__ == "__main__":
    main()
