#!/usr/bin/env python3
"""Prints the failed device tests from Android's JUnit XML, as GitHub annotations with stack traces.

  python3 scripts/device_failures.py [results dir]

The device test report (an HTML artifact) needs a download. This puts the failures in the job log.
"""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

DEFAULT_DIR = Path(__file__).resolve().parent.parent / "app/build/outputs/androidTest-results"


def failures(directory):
    for path in sorted(Path(directory).rglob("*.xml")):
        try:
            root = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        for case in root.iter("testcase"):
            for problem in case.findall("failure") + case.findall("error"):
                yield f"{case.get('classname', '?')}.{case.get('name', '?')}", problem.get("message") or "", problem.text or ""


def main():
    directory = sys.argv[1] if len(sys.argv) > 1 else DEFAULT_DIR
    found = list(failures(directory))
    if not found:
        print(f"No failed tests in {directory}. The run may have stopped before the tests, see the log above.")
    for name, message, trace in found:
        first = (message.splitlines() or trace.splitlines() or [""])[0]
        print(f"::error title={name}::{first[:300]}")
        print("\n".join(trace.splitlines()[:40]))
        print()


if __name__ == "__main__":
    main()
