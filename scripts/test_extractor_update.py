"""Tests for extractor_update.py, on copies of this repository's real files. No network.

  python3 -m unittest discover -s scripts
"""

import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import extractor_update as eu  # noqa: E402

REPO = Path(__file__).resolve().parent.parent
COMMIT = "0123456789abcdef0123456789abcdef01234567"


class Checkout:
    """A temporary copy of the two files the script changes."""

    def __init__(self):
        self.root = Path(tempfile.mkdtemp())
        real, copy = eu.Files(REPO), eu.Files(self.root)
        for name in ("toml", "engine"):
            target = getattr(copy, name)
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(getattr(real, name), target)
        self.files = copy

    def text(self, name):
        return getattr(self.files, name).read_text()

    def remove(self):
        shutil.rmtree(self.root)


class Short(unittest.TestCase):
    """assertIn and assertNotIn print the whole file on failure. These print the part they look for."""

    def assertIn(self, needle, text, msg=None):
        self.assertTrue(needle in text, msg or f"{needle!r} not found")

    def assertNotIn(self, needle, text, msg=None):
        self.assertFalse(needle in text, msg or f"{needle!r} still there")


class ApplyTest(Short):
    def setUp(self):
        self.checkout = Checkout()
        self.files = self.checkout.files
        self.old, self.old_date = self.files.ours()

    def tearDown(self):
        self.checkout.remove()

    def test_a_commit_is_named_in_both_files(self):
        eu.apply(self.files, COMMIT, "2027-01-05")
        self.assertEqual(self.files.ours(), (COMMIT, "2027-01-05"))
        self.assertIn('const val EXTRACTOR_VERSION = "0123456 (2027-01-05)"', self.checkout.text("engine"))
        self.assertIn("builds against (2027-01-05)", self.checkout.text("toml"))
        for name in ("toml", "engine"):
            self.assertNotIn(eu.short(self.old), self.checkout.text(name))

    def test_a_release_reads_as_a_release(self):
        eu.apply(self.files, "v0.28.0", "2027-01-05")
        self.assertIn('const val EXTRACTOR_VERSION = "v0.28.0 (2027-01-05)"', self.checkout.text("engine"))
        eu.apply(self.files, COMMIT, "2027-02-01")
        self.assertEqual(self.files.ours(), (COMMIT, "2027-02-01"))

    def test_a_missing_entry_stops_the_script(self):
        self.files.engine.write_text("no version here")
        with self.assertRaises(SystemExit):
            eu.apply(self.files, COMMIT, "2027-01-05")

    def test_no_other_file_names_the_version(self):
        """Anywhere else it would be out of date after the next update."""
        listed = subprocess.run(["git", "ls-files", "*.kt", "*.kts", "*.md", "*.yml", "*.xml", "*.toml", "*.py"],
                                cwd=REPO, check=True, capture_output=True, text=True).stdout.splitlines()
        ours = {str(path.relative_to(REPO)) for path in (eu.Files(REPO).toml, eu.Files(REPO).engine)}
        naming = [name for name in listed if name not in ours and (REPO / name).exists()
                  and eu.short(self.old) in (REPO / name).read_text(encoding="utf-8")]
        self.assertEqual(naming, [])


class NewPipeVersionTest(unittest.TestCase):
    def test_reads_the_pin(self):
        text = 'foo = "1"\nteamnewpipe-newpipe-extractor = "v0.27.2"\n'
        self.assertEqual(eu.newpipe_version(text), "v0.27.2")

    def test_refuses_odd_values(self):
        for value in ("../evil", "$(rm -rf /)", "a b"):
            with self.subTest(value=value), self.assertRaises(SystemExit):
                eu.newpipe_version(f'teamnewpipe-newpipe-extractor = "{value}"\n')

    def test_refuses_a_missing_entry(self):
        with self.assertRaises(SystemExit):
            eu.newpipe_version("nothing = 1\n")


class MainTest(Short):
    def setUp(self):
        self.checkout = Checkout()
        self.out = Path(tempfile.mkdtemp())
        self.env = {k: os.environ.get(k) for k in ("GITHUB_OUTPUT", "RUNNER_TEMP")}
        os.environ["GITHUB_OUTPUT"] = str(self.out / "github-output")
        os.environ["RUNNER_TEMP"] = str(self.out)
        self.real_compare = eu.compare
        self.compared = []

    def tearDown(self):
        eu.compare = self.real_compare
        for key, value in self.env.items():
            if value is None:
                os.environ.pop(key, None)
            else:
                os.environ[key] = value
        self.checkout.remove()
        shutil.rmtree(self.out)

    def run_with(self, theirs, *extra, changed_files=("extractor/src/main/java/A.java",)):
        def fake_compare(old, new):
            self.compared.append((old, new))
            return "2027-01-05", list(changed_files)
        eu.compare = fake_compare
        toml = self.out / "newpipe.toml"
        toml.write_text(f'teamnewpipe-newpipe-extractor = "{theirs}"\n')
        eu.main(["--root", str(self.checkout.root), "--newpipe-toml", str(toml), *extra])
        lines = (self.out / "github-output").read_text().splitlines()
        return dict(line.split("=", 1) for line in lines)

    def test_up_to_date_changes_nothing(self):
        before = self.checkout.text("toml")
        old, _ = self.checkout.files.ours()
        outputs = self.run_with(old)
        self.assertEqual(outputs["changed"], "false")
        self.assertEqual(self.compared, [], "no network when nothing moved")
        self.assertEqual(self.checkout.text("toml"), before)

    def test_a_newer_version_with_new_code(self):
        outputs = self.run_with(COMMIT, "--base", "v1.0.0")
        self.assertEqual((outputs["changed"], outputs["code_changed"]), ("true", "true"))
        self.assertEqual((outputs["short"], outputs["date"]), ("0123456", "2027-01-05"))
        self.assertEqual(self.checkout.files.ours(), (COMMIT, "2027-01-05"))
        self.assertIn("NewPipeExtractor `0123456`", Path(outputs["body"]).read_text())
        notes = Path(outputs["notes"]).read_text()
        self.assertIn("The same app as Media Keep v1.0.0", notes)
        self.assertIn("| This release | [`0123456`]", notes)

    def test_a_new_name_for_the_same_code(self):
        outputs = self.run_with("v0.28.0", changed_files=())
        self.assertEqual((outputs["changed"], outputs["code_changed"]), ("true", "false"))
        self.assertIn("Only its version name changed", Path(outputs["body"]).read_text())

    def test_check_only_reports(self):
        before = self.checkout.text("engine")
        outputs = self.run_with(COMMIT, "--check")
        self.assertEqual(outputs["changed"], "true")
        self.assertEqual(outputs["body"], "")
        self.assertEqual(self.checkout.text("engine"), before)


if __name__ == "__main__":
    unittest.main()
