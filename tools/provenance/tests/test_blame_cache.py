"""Tests of the blame gate's cache (obd-f8y): it may save time, never change a verdict.

Synthetic repositories only (see test_gates.py).

Run: python3 -m unittest discover -s tools/provenance/tests -v
"""

from __future__ import annotations

import json
import os
import subprocess
import sys
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
sys.path.insert(0, HERE)

import blame_cache  # noqa: E402
import blame_check  # noqa: E402
import provenance_common as pc  # noqa: E402
from test_gates import (  # noqa: E402
    CLEAN_SRC, DERIVED_LIST, DERIVED_SRC, NEW_PACKAGES, GateTestCase, VocabularyFixture, call, commit, move,
    run_git, write,
)

LINK = "app/src/java/com/obddroid/link/"
COPIED = "\n".join(DERIVED_SRC.splitlines()[5:15]) + "\n"


class CacheMixin:
    """Runs the gate with the cache, and compares it with a run that blames every file."""

    def cache_file(self, repo=None):
        git_dir = run_git(repo or self.repo, "rev-parse", "--absolute-git-dir")
        return os.path.join(git_dir, blame_cache.CACHE_FILE)

    def gate(self, *extra, repo=None):
        """(exit code, output, the paths git blame was run on)."""
        real, blamed = blame_check.blame_file, []

        def spy(where, rev, path):
            blamed.append(path)
            return real(where, rev, path)

        with mock.patch.object(blame_check, "blame_file", spy):
            code, out = call(
                blame_check.main, "--repo", repo or self.repo, "--base", "main", "--no-upstream", *extra
            )
        return code, out, sorted(blamed)

    @staticmethod
    def verdict(out):
        """The output without the line about the cache."""
        return [line for line in out.splitlines() if "file(s) blamed" not in line and "blame: cache" not in line]

    def same_as_full(self, *extra):
        """Run with the cache, then in full on the same tree; the verdicts must be equal."""
        code, out, blamed = self.gate("--show", *extra)
        saved = None
        if os.path.exists(self.cache_file()):
            with open(self.cache_file(), "rb") as fh:
                saved = fh.read()
        full_code, full_out, _ = self.gate("--show", "--no-cache", *extra)
        self.assertEqual((code, self.verdict(out)), (full_code, self.verdict(full_out)))
        if saved is not None:  # leave the cache as the first of the two runs left it
            with open(self.cache_file(), "wb") as fh:
                fh.write(saved)
        return code, out, blamed

    def clean_files(self, *names):
        for name in names:
            text = CLEAN_SRC.replace("Clean", name).replace("ringBuffer", "ringBuffer" + name)
            write(self.repo, LINK + name + ".java", text)

    def edit_cache(self, change):
        with open(self.cache_file(), encoding="utf-8") as fh:
            data = json.load(fh)
        change(data)
        with open(self.cache_file(), "w", encoding="utf-8") as fh:
            json.dump(data, fh)


class BlameCacheTest(CacheMixin, GateTestCase):
    A, B, C = LINK + "Alpha.java", LINK + "Bravo.java", LINK + "Copied.java"

    def setUp(self):
        super().setUp()
        self.clean_files("Alpha", "Bravo")
        commit(self.repo, "clean")
        code, self.first, blamed = self.gate()
        self.assertEqual((code, blamed), (pc.EXIT_PASS, [self.A, self.B]), self.first)

    def test_unchanged_files_are_reused_and_the_output_says_so(self):
        self.assertIn("blame: full run (no cache yet); all 2 file(s) blamed\n", self.first)
        code, out, blamed = self.same_as_full()
        self.assertEqual((code, blamed), (pc.EXIT_PASS, []), out)
        self.assertIn("blame: cache: reused the origins of 2 of 2 file(s), blamed 0\n", out)

    def test_an_unrelated_commit_and_a_merge_keep_the_entries(self):
        run_git(self.repo, "checkout", "-q", "main")
        write(self.repo, "docs/readme.md", "main moved\n")
        commit(self.repo, "main moves")
        run_git(self.repo, "checkout", "-q", "feature")
        run_git(self.repo, "merge", "-q", "--no-ff", "-m", "merge main", "main")
        code, out, blamed = self.same_as_full()
        self.assertEqual((code, blamed), (pc.EXIT_PASS, []), out)

    def test_a_derived_line_added_misses_and_fails(self):
        with open(os.path.join(self.repo, self.A), "a", encoding="utf-8") as fh:
            fh.write("class More {\n" + COPIED + "}\n")
        # -C -C looks for the source of lines added to an old file in the files of the same commit.
        write(self.repo, "app/src/java/legacy/Derived.java", DERIVED_SRC + "// touched\n")
        commit(self.repo, "copy derived lines into a file that passed")
        code, out, blamed = self.same_as_full()
        self.assertEqual((code, blamed), (pc.EXIT_FAIL, [self.A]), out)
        self.assertIn("FAIL " + self.A, out)
        self.assertIn("blame: cache: reused the origins of 1 of 2 file(s), blamed 1\n", out)

    def test_a_file_that_failed_is_never_stored(self):
        write(self.repo, self.C, "class Copied {\n" + COPIED + "}\n")
        commit(self.repo, "copied")
        for _ in range(3):
            code, out, blamed = self.same_as_full()
            self.assertEqual((code, blamed), (pc.EXIT_FAIL, [self.C]), out)

    def test_a_renamed_file_misses(self):
        move(self.repo, self.A, LINK + "Renamed.java")
        commit(self.repo, "rename")
        code, out, blamed = self.same_as_full()
        self.assertEqual((code, blamed), (pc.EXIT_PASS, [LINK + "Renamed.java"]), out)

    def test_a_derived_file_renamed_over_a_file_that_passed_misses_and_fails(self):
        run_git(self.repo, "rm", "-q", self.A)
        move(self.repo, "app/src/java/legacy/Derived.java", self.A)
        commit(self.repo, "a derived file takes the name")
        code, out, blamed = self.same_as_full()
        self.assertEqual((code, blamed), (pc.EXIT_FAIL, [self.A]), out)

    def test_a_history_rewrite_with_the_same_blob_misses_and_fails(self):
        # The same path and the same blob, but now the text comes out of a derived folder.
        blob = run_git(self.repo, "rev-parse", "HEAD:" + self.A)
        run_git(self.repo, "reset", "-q", "--hard", self.base)
        self.clean_files("Alpha", "Bravo")
        move_from = "app/src/java/oldui/Alpha.java"
        os.rename(os.path.join(self.repo, self.A), os.path.join(self.repo, move_from))
        commit(self.repo, "written as derived text")
        move(self.repo, move_from, self.A)
        commit(self.repo, "moved into the new package")
        self.assertEqual(run_git(self.repo, "rev-parse", "HEAD:" + self.A), blob)
        code, out, blamed = self.same_as_full()
        self.assertEqual((code, blamed), (pc.EXIT_FAIL, [self.A, self.B]), out)
        self.assertIn("FAIL " + self.A, out)

    def test_a_changed_derived_list_misses_and_fails(self):
        write(self.repo, "app/src/java/own/Source.java", CLEAN_SRC.replace("sample", "gaugeSample"))
        commit(self.repo, "own code")
        write(self.repo, self.C, CLEAN_SRC.replace("sample", "gaugeSample"))
        commit(self.repo, "a new file from own code")
        code, out, _ = self.gate()
        self.assertEqual(code, pc.EXIT_PASS, out)
        write(self.repo, pc.DERIVED_PATHS_FILE, DERIVED_LIST + "app/src/java/own/Source.java\n")
        commit(self.repo, "own code was derived after all")
        code, out, blamed = self.same_as_full()
        self.assertEqual((code, blamed), (pc.EXIT_FAIL, [self.A, self.B, self.C]), out)
        self.assertIn("full run (the lists, the scripts or git changed)", out)

    def test_changed_roots_allowlist_settings_or_scripts_miss(self):
        def all_blamed(*extra):
            code, out, blamed = self.gate(*extra)
            self.assertEqual((code, blamed), (pc.EXIT_PASS, [self.A, self.B]), out)
            self.assertIn("full run (the lists, the scripts or git changed)", out)

        allow = os.path.join(self.tmp, "allow.txt")
        with open(allow, "w", encoding="utf-8") as fh:
            fh.write("# another allowlist\n")
        all_blamed("--allowlist", allow)
        all_blamed()
        run_git(self.repo, "config", "diff.algorithm", "patience")
        all_blamed()
        write(self.repo, pc.NEW_PACKAGES_FILE, NEW_PACKAGES + "app/src/java/com/obddroid/ui/\n")
        commit(self.repo, "another root")
        all_blamed()
        tools = os.path.join(self.tmp, "tools")
        os.makedirs(tools)
        with open(os.path.join(tools, "blame_check.py"), "w", encoding="utf-8") as fh:
            fh.write("# other scripts\n")
        with mock.patch.object(pc, "HERE", tools):
            all_blamed()

    def test_the_first_run_of_a_day_is_full(self):
        with mock.patch.object(blame_cache, "today", return_value="2999-01-01"):
            code, out, blamed = self.gate()
            self.assertEqual((code, blamed), (pc.EXIT_PASS, [self.A, self.B]), out)
            self.assertIn("blame: full run (the first run today); all 2 file(s) blamed\n", out)
            self.assertEqual(self.gate()[2], [])

    def test_no_cache_blames_every_file_and_starts_the_cache_again(self):
        self.edit_cache(lambda data: data["entries"].update(stale={}))
        code, out, blamed = self.gate("--no-cache")
        self.assertEqual((code, blamed), (pc.EXIT_PASS, [self.A, self.B]), out)
        self.assertIn("blame: full run (--no-cache); all 2 file(s) blamed\n", out)
        with open(self.cache_file(), encoding="utf-8") as fh:
            self.assertEqual(sorted(json.load(fh)["entries"]), [self.A, self.B])
        self.assertEqual(self.gate()[2], [])

    def test_a_damaged_or_missing_entry_is_blamed_again(self):
        def swap(data):
            entries = data["entries"]
            entries[self.A], entries[self.B] = entries[self.B], entries[self.A]

        def shorten(data):
            data["entries"][self.A]["runs"][0][4] -= 1

        def other_origin(data):
            data["entries"][self.A]["runs"][0][1] = self.B

        with open(self.cache_file(), "rb") as fh:
            whole = fh.read()
        for change, blamed_again in (
            (lambda d: d["entries"].pop(self.A), [self.A]),
            (lambda d: d["entries"].update({self.A: None}), [self.A]),
            (lambda d: d["entries"][self.A].pop("seal"), [self.A]),
            (lambda d: d["entries"][self.A].pop("runs"), [self.A]),
            (shorten, [self.A]),
            (other_origin, [self.A]),
            (swap, [self.A, self.B]),
            (lambda d: d.update(entries=[]), [self.A, self.B]),
            (lambda d: d.pop("day"), [self.A, self.B]),
            (lambda d: d.update(format=0), [self.A, self.B]),
        ):
            with open(self.cache_file(), "wb") as fh:
                fh.write(whole)
            self.edit_cache(change)
            code, out, blamed = self.gate()
            self.assertEqual((code, blamed), (pc.EXIT_PASS, blamed_again), out)

    def test_a_damaged_cache_file_is_a_full_run(self):
        with open(self.cache_file(), "rb") as fh:
            whole = fh.read()
        for damage in (b"", whole[: len(whole) // 2], b"\xff\x00\x80", b"[]", b"null", b"7"):
            with open(self.cache_file(), "wb") as fh:
                fh.write(damage)
            code, out, blamed = self.gate()
            self.assertEqual((code, blamed), (pc.EXIT_PASS, [self.A, self.B]), out)
            self.assertIn("full run (the cache is unreadable)", out)

    def test_a_cache_that_cannot_be_written_does_not_change_the_verdict(self):
        with mock.patch.object(blame_cache.os, "replace", side_effect=OSError("disk full")):
            code, out, _ = self.gate("--no-cache")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("the cache was not written (disk full)", out)
        left = [n for n in os.listdir(os.path.dirname(self.cache_file())) if n.startswith(blame_cache.CACHE_FILE)]
        self.assertEqual(left, [blame_cache.CACHE_FILE])

    def test_the_cache_holds_no_text_and_is_not_in_the_work_tree(self):
        with open(self.cache_file(), encoding="utf-8") as fh:
            stored = fh.read()
        self.assertIn(self.A, stored)
        for word in ("pushSample", "ringBuffer", "Written fresh"):
            self.assertNotIn(word, stored)
        self.assertEqual(run_git(self.repo, "status", "--porcelain"), "")

    def test_a_worktree_has_its_own_cache(self):
        tree = os.path.join(self.tmp, "tree")
        run_git(self.repo, "worktree", "add", "-q", "--detach", tree, "feature")
        code, out, blamed = self.gate(repo=tree)
        self.assertEqual((code, blamed), (pc.EXIT_PASS, [self.A, self.B]), out)
        self.assertNotEqual(self.cache_file(tree), self.cache_file())
        self.assertTrue(os.path.exists(self.cache_file(tree)))

    def test_shallow_clone_replace_refs_and_grafts_turn_the_cache_off(self):
        shallow = os.path.join(self.tmp, "shallow")
        subprocess.run(
            ["git", "clone", "-q", "--depth", "1", "--branch", "feature", "file://" + self.repo, shallow],
            check=True,
        )
        code, out, _ = self.gate("--base", "HEAD", repo=shallow)
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertIn("cache off (shallow clone)", out)
        self.assertFalse(os.path.exists(self.cache_file(shallow)))

        grafts = os.path.join(self.repo, ".git", "info", "grafts")
        os.makedirs(os.path.dirname(grafts), exist_ok=True)
        with open(grafts, "w", encoding="utf-8") as fh:
            fh.write("")
        self.assertIn("cache off (grafts)", self.gate()[1])
        os.unlink(grafts)

        run_git(self.repo, "replace", "HEAD:docs/readme.md", "HEAD:app/build.gradle")
        code, out, blamed = self.gate()
        self.assertEqual((code, blamed), (pc.EXIT_PASS, [self.A, self.B]), out)
        self.assertIn("cache off (replace refs)", out)

    def test_integrator_added_files_are_cached_too(self):
        glue = "app/src/java/own/Glue.java"
        write(self.repo, glue, CLEAN_SRC.replace("Clean", "Glue").replace("ringBuffer", "glueBuffer"))
        commit(self.repo, "integrator adds a file")
        self.assertEqual(self.gate("--integrator")[2], [glue])
        code, out, blamed = self.same_as_full("--integrator")
        self.assertEqual((code, blamed), (pc.EXIT_PASS, []), out)

    def test_unusual_lines_come_back_as_git_gave_them(self):
        path = LINK + "Odd [1]*.java"
        full = os.path.join(self.repo, path)
        with open(full, "wb") as fh:
            fh.write(b"class Odd {\r\n\n\tString caf\xc3\xa9Label;\x0c\n  // stray \xff\xc3 bytes\n\n}")
        commit(self.repo, "odd")
        first = blame_check.blame_file(self.repo, "HEAD", path)
        self.gate()
        cache = blame_cache.BlameCache(
            self.repo, run_git(self.repo, "rev-parse", "HEAD"), [path], NEW_PACKAGES.split(), pc.ALLOWLIST_FILE, 1
        )
        self.assertEqual(cache.reused.get(path), first)


class BlameCacheVocabularyTest(CacheMixin, VocabularyFixture):
    """What a PASS rests on besides the file: the vocabulary at the merge base."""

    HOME = LINK + "HomeGlue.java"

    def test_a_lost_vocabulary_name_fails_a_file_whose_origins_are_reused(self):
        write(
            self.repo, self.HOME,
            "package com.obddroid.link;\n\npublic final class HomeGlue {\n    void showTheDialOnTheHomeScreen() {\n"
            "        GaugeBoard.shared().refreshDial(GaugeBoard.DIAL_LIMIT);\n    }\n}\n",
        )
        commit(self.repo, "home glue")
        code, out, _ = self.gate()
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("NOT-COUNTED " + self.HOME, out)
        # On main the helper goes, and a derived file declares its names.
        run_git(self.repo, "checkout", "-q", "main")
        move(self.repo, "app/src/java/own/GaugeBoard.java", "app/src/java/oldui/GaugeBoard.java")
        commit(self.repo, "the helper becomes derived")
        run_git(self.repo, "checkout", "-q", "feature")
        run_git(self.repo, "merge", "-q", "--no-ff", "-m", "merge main", "main")
        code, out, blamed = self.same_as_full()
        self.assertEqual((code, blamed), (pc.EXIT_FAIL, []), out)
        self.assertIn("FAIL " + self.HOME, out)
