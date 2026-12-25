#!/usr/bin/env python3
"""Turns the live YouTube test results (JUnit XML) into a short Markdown table.

  python3 scripts/live_summary.py [results dir]

A skipped test whose message starts with "No verdict" was blocked by YouTube on this network
(bot check or rate limit). That says nothing about the app, so it's listed apart from failures.
"""

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

DEFAULT_DIR = Path(__file__).resolve().parent.parent / "engine-newpipe/build/test-results/test"


def results(directory):
    for file in sorted(Path(directory).glob("TEST-*LiveYouTubeTest.xml")):
        for case in ET.parse(file).getroot().iter("testcase"):
            failure = case.find("failure")
            if failure is None:
                failure = case.find("error")
            skipped = case.find("skipped")
            if failure is not None:
                yield case.get("name"), "Failed", failure.get("message") or ""
            elif skipped is not None:
                message = skipped.get("message") or ""
                yield case.get("name"), "No verdict" if message.startswith("No verdict") else "Skipped", message
            else:
                yield case.get("name"), "Passed", ""


def summary(rows):
    if not rows:
        return "### Live YouTube tests\n\nNo results. The build stopped before the tests ran.\n"
    counts = {state: sum(1 for _, s, _ in rows if s == state) for state in ("Passed", "Failed", "No verdict", "Skipped")}
    if counts["Failed"]:
        verdict = f"**{counts['Failed']} failed.** YouTube may have changed something."
    elif counts["Passed"]:
        verdict = "**All checks that got an answer passed.**"
    elif counts["No verdict"]:
        verdict = "**No verdict.** YouTube blocked this network, so nothing could be checked."
    else:
        verdict = "**Nothing ran.** The tests need LIVE_YOUTUBE=1."
    lines = [
        "### Live YouTube tests",
        "",
        verdict + " " + ", ".join(f"{n} {state.lower()}" for state, n in counts.items() if n),
        "",
        "| Test | Result | Note |",
        "|---|---|---|",
    ]
    for name, state, message in rows:
        note = " ".join(message.split())[:200].replace("|", "/")
        lines.append(f"| {name} | {state} | {note} |")
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    print(summary(list(results(sys.argv[1] if len(sys.argv) > 1 else DEFAULT_DIR))))
