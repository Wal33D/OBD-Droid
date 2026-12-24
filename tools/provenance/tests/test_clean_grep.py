"""Tests of tools/provenance/clean_grep on a synthetic repository.

The list of "derived" paths and every file here are invented and live in a temporary
folder. No test searches the real tree or opens a path in docs/rewrite/derived-paths.txt.

Run: python3 -m unittest discover -s tools/provenance/tests -v
"""

from __future__ import annotations

import contextlib
import importlib.machinery
import importlib.util
import io
import os
import shutil
import subprocess
import sys
import unittest
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(os.path.dirname(HERE), "clean_grep")

from test_gates import GateTestCase, commit, write  # noqa: E402

_loader = importlib.machinery.SourceFileLoader("clean_grep", SCRIPT)
clean_grep = importlib.util.module_from_spec(importlib.util.spec_from_loader("clean_grep", _loader))
sys.dont_write_bytecode, _saved = True, sys.dont_write_bytecode
try:
    _loader.exec_module(clean_grep)
finally:
    sys.dont_write_bytecode = _saved

# The fixture list in test_gates: one file and one folder.
LISTED_FILE = "app/src/java/legacy/Derived.java"
LISTED_DIR = "app/src/java/oldui/"
ENTRIES = [LISTED_FILE, LISTED_DIR]
SECRET = "plantedSecretText"


class ArgumentTest(unittest.TestCase):
    def test_one_exclusion_argument_per_listed_path(self):
        entries = ["a/One.java", "b/dir/", "c/Three.xml"]
        self.assertEqual(
            clean_grep.exclusions(entries),
            [":(top,exclude)a/One.java", ":(top,exclude)b/dir/", ":(top,exclude)c/Three.xml"],
        )

    def test_default_path_is_app_src(self):
        cmd = clean_grep.grep_command(["-n", "needle"], ENTRIES)
        cut = cmd.index("--")
        self.assertEqual(cmd[cmd.index("grep"):cut], ["grep", "--full-name", "-n", "needle"])
        self.assertEqual(cmd[cut + 1:], [":(top)app/src", *clean_grep.exclusions(ENTRIES)])

    def test_given_paths_replace_the_default_and_keep_the_exclusions(self):
        cmd = clean_grep.grep_command(["-l", "needle", "--", "docs", "app/src/test"], ENTRIES)
        self.assertEqual(cmd[cmd.index("--") + 1:], ["docs", "app/src/test", *clean_grep.exclusions(ENTRIES)])

    def test_no_pattern_is_refused(self):
        for args in ([], ["--", "docs"]):
            with self.assertRaises(ValueError):
                clean_grep.grep_command(args, ENTRIES)

    def test_hiding_file_names_is_refused(self):
        for flag in ("-h", "-nh", "-hn"):
            with self.assertRaises(ValueError):
                clean_grep.grep_command([flag, "needle"], ENTRIES)


class OutputCheckTest(unittest.TestCase):
    def listed(self, line):
        return clean_grep.belongs_to_listed_path(line, ENTRIES)

    def test_lines_from_a_listed_file(self):
        for line in (
            LISTED_FILE + ":12:" + SECRET,
            LISTED_FILE + ":" + SECRET,
            LISTED_FILE + "-11-" + SECRET,  # context line
            LISTED_FILE + "=9=" + SECRET,  # function line
            LISTED_FILE,  # -l, --heading
            LISTED_FILE + ":3",  # -c
            LISTED_FILE + "\0",  # -z
            "HEAD:" + LISTED_FILE + ":12:" + SECRET,  # search in a revision
            "Binary file " + LISTED_FILE + " matches",
            "Binary file HEAD:" + LISTED_FILE + " matches",
            "\x1b[35m" + LISTED_FILE + "\x1b[m\x1b[36m:\x1b[m12:" + SECRET,  # --color
        ):
            self.assertTrue(self.listed(line), line)

    def test_lines_from_a_listed_folder(self):
        self.assertTrue(self.listed(LISTED_DIR + "Screen.java:1:" + SECRET))
        self.assertTrue(self.listed(LISTED_DIR + "deep/er/Panel.java"))

    def test_glob_entries(self):
        entries = ["app/src/res/layout-*/old_*.xml"]
        self.assertTrue(clean_grep.belongs_to_listed_path("app/src/res/layout-land/old_list.xml:4:x", entries))
        self.assertTrue(clean_grep.belongs_to_listed_path("app/src/res/layout-land/old_list.xml", entries))
        self.assertFalse(clean_grep.belongs_to_listed_path("app/src/res/layout-land/new_list.xml:4:x", entries))

    def test_other_lines_pass(self):
        for line in (
            "app/src/java/own/CallSite.java:1:class CallSite {}",
            LISTED_FILE + "x:1:a longer file name",
            "app/src/java/legacy/Derived.kt:1:another file",
            "app/src/java/oldui.java:1:a file, not the folder",
            "docs/list.txt:7:" + LISTED_FILE,  # a document that names the path
            "12:text under a --heading line",
            "--",
        ):
            self.assertFalse(self.listed(line), line)

    def test_count(self):
        out = "app/src/java/own/A.java:1:x\n%s:2:y\n%sB.java:3:z\n" % (LISTED_FILE, LISTED_DIR)
        self.assertEqual(clean_grep.count_listed(out, ENTRIES), 2)
        self.assertEqual(clean_grep.count_listed("own/A.java\0%s\0" % LISTED_FILE, ENTRIES), 1)
        self.assertEqual(clean_grep.count_listed("", ENTRIES), 0)


class SearchTest(GateTestCase):
    """The script as a clean implementer runs it, in a throwaway repository."""

    def setUp(self):
        super().setUp()
        write(self.repo, LISTED_FILE, "class Derived { String needle = \"%s\"; }\n" % SECRET)
        write(self.repo, LISTED_DIR + "Panel.java", "class Panel { int needle; } // %s\n" % SECRET)
        write(self.repo, "app/src/java/own/Finder.java", "class Finder { int needle; }\n")
        write(self.repo, "docs/notes.md", "the needle is documented here\n")
        commit(self.repo, "needles")

    def run_script(self, *args, cwd=None, shell=None):
        argv = [SCRIPT, *args]
        if shell:
            argv = [shell, "-c", '"$0" "$@"', *argv]
        proc = subprocess.run(argv, cwd=cwd or self.repo, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        return proc.returncode, proc.stdout.decode(), proc.stderr.decode()

    def test_listed_paths_are_never_in_the_result(self):
        code, out, _ = self.run_script("-n", "needle")
        self.assertEqual(code, 0)
        self.assertEqual(out, "app/src/java/own/Finder.java:1:class Finder { int needle; }\n")

    def test_same_result_from_zsh_and_bash(self):
        for name in ("zsh", "bash", "sh"):
            shell = shutil.which(name)
            if not shell:
                continue
            code, out, _ = self.run_script("-l", "needle", shell=shell)
            self.assertEqual((code, out), (0, "app/src/java/own/Finder.java\n"), name)

    def test_given_paths(self):
        code, out, _ = self.run_script("-l", "needle", "--", "docs", "app/src")
        self.assertEqual(code, 0)
        self.assertEqual(out.split(), ["app/src/java/own/Finder.java", "docs/notes.md"])

    def test_naming_a_listed_path_still_finds_nothing(self):
        for path in (LISTED_FILE, LISTED_DIR, "app/src/java/legacy"):
            code, out, _ = self.run_script("needle", "--", path)
            self.assertEqual((code, out), (1, ""), path)

    def test_from_a_subfolder(self):
        sub = os.path.join(self.repo, "app/src/java")
        code, out, _ = self.run_script("-l", "needle", cwd=sub)
        self.assertEqual((code, out), (0, "app/src/java/own/Finder.java\n"))
        code, out, _ = self.run_script("-l", "needle", "--", "legacy", "oldui", "own", cwd=sub)
        self.assertEqual((code, out), (0, "app/src/java/own/Finder.java\n"))

    def test_search_in_a_revision(self):
        code, out, _ = self.run_script("-l", "needle", "HEAD")
        self.assertEqual((code, out), (0, "HEAD:app/src/java/own/Finder.java\n"))

    def test_nothing_found(self):
        code, out, _ = self.run_script("noSuchWordAnywhere")
        self.assertEqual((code, out), (1, ""))

    def test_missing_list_searches_nothing(self):
        os.remove(os.path.join(self.repo, "docs/rewrite/derived-paths.txt"))
        code, out, err = self.run_script("-n", "needle")
        self.assertEqual((code, out), (2, ""))
        self.assertIn("nothing was searched", err)

    def test_list_without_paths_searches_nothing(self):
        # The file is there but gives no exclusion, so every match would be printed.
        for text in ("", "\n\n", "# every path was removed\n\n   \n# app/src/java/legacy/Derived.java\n"):
            write(self.repo, "docs/rewrite/derived-paths.txt", text)
            for args in (("-n", "needle"), ("-l", "needle", "--", "app/src", "docs")):
                code, out, err = self.run_script(*args)
                self.assertEqual((code, out), (2, ""), (text, args))
                self.assertIn("lists no paths", err)
                self.assertIn("nothing was searched", err)
                self.assertNotIn(SECRET, err)

    def test_list_without_paths_never_reaches_git(self):
        write(self.repo, "docs/rewrite/derived-paths.txt", "# nothing listed\n")
        out, err = io.StringIO(), io.StringIO()
        with mock.patch.object(clean_grep, "run_git") as run_git:
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                code = clean_grep.main(["-n", "needle"], cwd=self.repo)
        self.assertEqual((code, out.getvalue()), (2, ""))
        run_git.assert_not_called()

    def test_no_pattern_and_hidden_names(self):
        for args in ((), ("-h", "needle")):
            code, out, err = self.run_script(*args)
            self.assertEqual((code, out), (2, ""), args)
            self.assertIn("usage:", err)

    def test_outside_a_repository(self):
        code, out, _ = self.run_script("needle", cwd=self.tmp)
        self.assertEqual((code, out), (2, ""))

    def test_result_with_a_listed_line_prints_nothing(self):
        # As if the exclusions had not applied: git answers with every match.
        def unfiltered(repo, command):
            cut = command.index("--")
            return subprocess.run(["git", *command[:cut], "--", "app/src"], cwd=repo, stdout=subprocess.PIPE)

        out, err = io.StringIO(), io.StringIO()
        with mock.patch.object(clean_grep, "run_git", unfiltered):
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                code = clean_grep.main(["-n", "needle"], cwd=self.repo)
        self.assertEqual(code, 3)
        self.assertEqual(out.getvalue(), "")
        self.assertIn("2 result line(s)", err.getvalue())
        self.assertNotIn(SECRET, err.getvalue())
        self.assertNotIn("Derived", err.getvalue())


if __name__ == "__main__":
    unittest.main()
