"""Tests of the provenance gates on synthetic repositories.

Every repository here is built in a temporary folder from invented text. No test opens
AndrOBD, the network, or any path in docs/rewrite/derived-paths.txt.

Run: python3 -m unittest discover -s tools/provenance/tests -v
"""

from __future__ import annotations

import contextlib
import io
import os
import shutil
import subprocess
import sys
import tempfile
import textwrap
import threading
import time
import unittest
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))

import blame_check  # noqa: E402
import blame_lock  # noqa: E402
import overlap_check  # noqa: E402
import path_check  # noqa: E402
import provenance_common as pc  # noqa: E402

GIT_ENV = {
    "GIT_AUTHOR_NAME": "Fixture",
    "GIT_AUTHOR_EMAIL": "fixture@example.invalid",
    "GIT_COMMITTER_NAME": "Fixture",
    "GIT_COMMITTER_EMAIL": "fixture@example.invalid",
    "GIT_CONFIG_NOSYSTEM": "1",
}

# Invented "derived" text. Each line is long enough to survive normalisation.
DERIVED_SRC = textwrap.dedent(
    """\
    package com.fr3ts0n.legacy;

    import java.util.List;

    /** A planted derived class (synthetic). */
    public class Derived {
        private int quuxRegisterOffset = 0x7f;
        public int frobnicateWidget(int widgetCount, int spindleRatio) {
            int scaledWidgets = widgetCount * spindleRatio + quuxRegisterOffset;
            scaledWidgets ^= (scaledWidgets >>> 3) & 0x55aa;
            return clampToFlange(scaledWidgets, 0, 0x3fff);
        }
        private static int clampToFlange(int v, int lo, int hi) {
            return v < lo ? lo : (v > hi ? hi : v);
        }
    }
    """
)

# Invented "upstream" text: stands in for the AndrOBD mirror.
UPSTREAM_SRC = textwrap.dedent(
    """\
    package com.fr3ts0n.upstream;

    public class Upstream {
        public String describeGizmo(String gizmoLabel, long tickCount) {
            String banner = "gizmo:" + gizmoLabel + "@" + tickCount;
            banner = banner.replace("::", ":").toLowerCase(java.util.Locale.ROOT);
            return banner.length() > 40 ? banner.substring(0, 40) : banner;
        }
    }
    """
)

CLEAN_SRC = textwrap.dedent(
    """\
    package com.obddroid.link;

    /** Written fresh. */
    public final class Clean {
        private final int[] ringBuffer = new int[64];
        private int writeCursor;

        public void pushSample(int sample) {
            ringBuffer[writeCursor] = sample;
            writeCursor = (writeCursor + 1) % ringBuffer.length;
        }

        @Override
        public String toString() {
            return "Clean{cursor=" + writeCursor + "}";
        }
    }
    """
)

NEW_PACKAGES = "app/src/java/com/obddroid/link/\napp/src/test/java/com/obddroid/link/\n"
DERIVED_LIST = "# synthetic derived list\napp/src/java/legacy/Derived.java\napp/src/java/oldui/\n"


def run_git(repo, *args):
    env = dict(os.environ, **GIT_ENV)
    proc = subprocess.run(
        ["git", "-C", repo, "-c", "commit.gpgsign=false", *args],
        env=env,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=True,
    )
    return proc.stdout.decode().strip()


def write(repo, path, text):
    full = os.path.join(repo, path)
    os.makedirs(os.path.dirname(full), exist_ok=True)
    with open(full, "w", encoding="utf-8") as fh:
        fh.write(text)


def move(repo, src, dst):
    os.makedirs(os.path.dirname(os.path.join(repo, dst)), exist_ok=True)
    run_git(repo, "mv", src, dst)


def commit(repo, message):
    run_git(repo, "add", "-A")
    run_git(repo, "commit", "-q", "-m", message)
    return run_git(repo, "rev-parse", "HEAD")


def call(main, *argv):
    """Run a gate's main(); return (exit code, stdout + stderr)."""
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf), contextlib.redirect_stderr(buf):
        code = main(list(argv))
    return code, buf.getvalue()


class GateTestCase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="provenance-test-")
        # Never the machine's lock: a real gate may hold it.
        env = mock.patch.dict(os.environ, {blame_lock.LOCK_ENV: os.path.join(self.tmp, "blame.lock")})
        env.start()
        self.addCleanup(env.stop)
        self.repo = os.path.join(self.tmp, "repo")
        os.makedirs(self.repo)
        run_git(self.repo, "init", "-q", "-b", "main")
        write(self.repo, pc.DERIVED_PATHS_FILE, DERIVED_LIST)
        write(self.repo, pc.NEW_PACKAGES_FILE, NEW_PACKAGES)
        write(self.repo, "app/src/java/legacy/Derived.java", DERIVED_SRC)
        write(self.repo, "app/src/java/oldui/Screen.java", "public class Screen { int screenWidthPixels = 1080; }\n")
        write(self.repo, "app/src/java/own/CallSite.java", "class CallSite { void wireTheEngineHere() {} }\n")
        write(self.repo, "app/build.gradle", "android {\n    namespace 'com.example'\n}\n")
        write(self.repo, "docs/readme.md", "fixture\n")
        self.base = commit(self.repo, "base")
        run_git(self.repo, "checkout", "-q", "-b", "feature")

    def tearDown(self):
        shutil.rmtree(self.tmp, ignore_errors=True)


# --------------------------------------------------------------------- overlap


class NormaliseTest(unittest.TestCase):
    def test_drops_comments_imports_short_and_brace_lines(self):
        src = textwrap.dedent(
            """\
            package com.example;
            import java.util.Map;
            // a line comment that is long enough to count
            /* a block comment
               spanning lines that are long */
            int x = 1;
            }
            String url = "http://example.invalid/path"; // trailing
            """
        )
        self.assertEqual(
            pc.normalise_text(src, "A.java"),
            ['String url = "http://example.invalid/path";'],
        )

    def test_renames_fr3ts0n_and_collapses_whitespace(self):
        self.assertEqual(
            pc.normalise_line("  com.FR3TS0N.pids.Thing   thing  =  null;"),
            "com.obddroid.pids.Thing thing = null;",
        )

    def test_hash_comments_in_tables(self):
        self.assertEqual(
            pc.normalise_text("# header comment of the table\n0C\tEngine speed rpm\n", "t.tsv"),
            ["0C\tEngine speed rpm".replace("\t", " ")],
        )


class IdiomTest(unittest.TestCase):
    def test_one_line_idioms(self):
        for line in (
            "this.value = value;",
            "} catch (IllegalArgumentException expected) {",
            "} catch (IOException | RuntimeException e) {",
            "return this.service;",
            "private final Map<String, List<Integer>> byKey;",
            "if (format == null) {",
            "switch (pid) {",
            "public int getItemCount() {",
            '@SuppressLint("MissingPermission")',
            'assertEquals("kPa", v.unit());',
            "assertEquals(-1.5f, reading.value(), 0.001);",
            "if (!closed) {",
            "this.closedForGood = true;",
            "transport.close();",
        ):
            self.assertIsNotNone(pc.idiom_of(line), line)

    def test_lines_with_expression_are_not_idioms(self):
        for line in (
            "this.value = other;",
            "closed = isClosed(left);",
            "transport.write(frame);",
            "private int quuxRegisterOffset = 0x7f;",
            "int scaledWidgets = widgetCount * spindleRatio + quuxRegisterOffset;",
            "if (pid < 0 || pid > 0xFF) {",
            "assertEquals(0x7f, decode(buf, 3));",
            "assertTrue(store.values(ValueStore.ANY, ValueStore.ANY).isEmpty());",
            "public int frobnicateWidget(int widgetCount, int spindleRatio) {",
        ):
            self.assertIsNone(pc.idiom_of(line), line)

    def test_declared_identifiers(self):
        src = textwrap.dedent(
            """\
            package com.obddroid.link;
            // class CommentedOut
            public final class Outer<T> implements Runnable {
                enum Mode { FAST(1) { int x() { return 1; } }, @Deprecated SLOW(2), IDLE; int w; }
                private static final String TAG_NAME = "class Fake";
                public java.util.List<String> names(int a) { return helper(a); }
                void run() { if (ready(x)) { go(); } }
                interface Sink { void accept(T value); }
            }
            """
        )
        names = pc.declared_identifiers(src, "Outer.java")
        self.assertEqual(
            names,
            {"Outer", "Mode", "FAST", "SLOW", "IDLE", "x", "TAG_NAME", "names", "run",
             "Sink", "accept"},
        )
        self.assertEqual(pc.declared_identifiers(src, "outer.xml"), set())
        self.assertEqual(
            pc.line_identifiers('assertTrue(o.isDisabled("ATI"));'), {"assertTrue", "o", "isDisabled"}
        )

    def test_numbered_lines_follow_git(self):
        src = "package a;\n/* two\n lines */\nString urlOfTheThing = null;\n"
        self.assertEqual(pc.normalise_numbered(src, "A.java"), [(4, "String urlOfTheThing = null;")])


class OverlapGateTest(GateTestCase):
    def overlap(self, *extra):
        return call(overlap_check.main, "--repo", self.repo, "--base", "main", "--no-upstream", *extra)

    def test_clean_code_passes(self):
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "clean")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("overlap: PASS", out)

    def test_planted_match_from_derived_file_fails(self):
        planted = CLEAN_SRC.replace(
            "    public void pushSample(int sample) {",
            "    private int quuxRegisterOffset = 0x7f;\n"
            "    int frobnicate(int widgetCount, int spindleRatio) {\n"
            "        int scaledWidgets   =   widgetCount * spindleRatio + quuxRegisterOffset;\n"
            "        scaledWidgets ^= (scaledWidgets >>> 3) & 0x55aa;\n"
            "        return scaledWidgets;\n    }\n"
            "    public void pushSample(int sample) {",
        )
        write(self.repo, "app/src/java/com/obddroid/link/Planted.java", planted)
        commit(self.repo, "planted")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL app/src/java/com/obddroid/link/Planted.java: 3 matching line(s)", out)
        # Counts only by default: the matching text is not printed.
        self.assertNotIn("quuxRegisterOffset", out)
        code, out = self.overlap("--show")
        self.assertIn("scaledWidgets ^= (scaledWidgets >>> 3) & 0x55aa;", out)
        self.assertIn("derived@merge-base app/src/java/legacy/Derived.java", out)

    def test_two_matching_lines_pass(self):
        planted = CLEAN_SRC.replace(
            "    private int writeCursor;",
            "    private int writeCursor;\n    private int quuxRegisterOffset = 0x7f;\n"
            "    int f(int a) { int scaledWidgets = a; scaledWidgets ^= (scaledWidgets >>> 3) & 0x55aa;\n"
            "        scaledWidgets ^= (scaledWidgets >>> 3) & 0x55aa;\n return a; }",
        )
        write(self.repo, "app/src/java/com/obddroid/link/Two.java", planted)
        commit(self.repo, "two")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("ok   app/src/java/com/obddroid/link/Two.java: 2 matching line(s)", out)

    def test_matches_in_comments_do_not_count(self):
        body = "".join("// " + l + "\n" for l in DERIVED_SRC.splitlines())
        write(self.repo, "app/src/java/com/obddroid/link/Commented.java", CLEAN_SRC + body)
        commit(self.repo, "comments")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_PASS, out)

    def test_allowlisted_lines_do_not_count(self):
        allow = os.path.join(self.tmp, "allow.txt")
        with open(allow, "w") as fh:
            fh.write("private int quuxRegisterOffset = 0x7f;\n")
            fh.write("return v < lo ? lo : (v > hi ? hi : v);\n")
        write(
            self.repo,
            "app/src/java/com/obddroid/link/Allowed.java",
            CLEAN_SRC
            + "class X {\n    private int quuxRegisterOffset = 0x7f;\n    int scaledWidgets;\n"
            "    void f() {\n        scaledWidgets ^= (scaledWidgets >>> 3) & 0x55aa;\n    }\n"
            "    private static int clampToFlange(int v, int lo, int hi) {\n"
            "        return v < lo ? lo : (v > hi ? hi : v);\n    }\n}\n",
        )
        commit(self.repo, "allowlisted")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("4 matching line(s)", out)
        code, out = self.overlap("--allowlist", allow)
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("2 matching line(s)", out)

    # Four lines of Derived.java, each of which counts on its own.
    PLANT = (
        "    private int quuxRegisterOffset = 0x7f;\n"
        "    int f(int widgetCount, int spindleRatio) {\n"
        "        int scaledWidgets = widgetCount * spindleRatio + quuxRegisterOffset;\n"
        "        scaledWidgets ^= (scaledWidgets >>> 3) & 0x55aa;\n"
        "        return v < lo ? lo : (v > hi ? hi : v);\n"
        "    }\n"
    )

    def test_idioms_do_not_count(self):
        write(
            self.repo, "app/src/java/oldui/Holder.java",
            "class Holder {\n    private final ValueStore store;\n    Holder(ValueStore store) {\n"
            "        this.store = store;\n    }\n    public ValueStore getStore() {\n"
            "        return store;\n    }\n    void f() {\n        try { g(); }\n"
            "        } catch (IllegalArgumentException expected) {\n        }\n    }\n}\n",
        )
        self.base = commit(self.repo, "derived holder")
        run_git(self.repo, "branch", "-f", "main")
        write(
            self.repo, "app/src/java/com/obddroid/link/Holder.java",
            "class Holder {\n    private final ValueStore store;\n    Holder(ValueStore store) {\n"
            "        this.store = store;\n    }\n    public ValueStore getStore() {\n"
            "        return store;\n    }\n    void f() {\n        try { g(); }\n"
            "        } catch (IllegalArgumentException expected) {\n        }\n    }\n}\n",
        )
        commit(self.repo, "holder")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_PASS, out)
        # The class and constructor lines are not idioms and still match.
        self.assertIn("ok   app/src/java/com/obddroid/link/Holder.java: 2 matching line(s)", out)
        code, out = self.overlap("--count-idioms")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("6 matching line(s)", out)

    def test_changed_only_checks_added_lines(self):
        path = "app/src/java/com/obddroid/link/Grown.java"
        # Two old matches landed earlier (under the threshold); the branch adds one more.
        write(self.repo, path, CLEAN_SRC + "class G {\n" + "".join(self.PLANT.splitlines(True)[:2]) + "}\n}\n")
        self.base = commit(self.repo, "earlier clean work")
        run_git(self.repo, "branch", "-f", "main")
        grown = CLEAN_SRC + "class G {\n" + "".join(self.PLANT.splitlines(True)[:3]) + "}\n}\n"
        write(self.repo, path, grown + "class H {\n" + self.PLANT.splitlines(True)[4] + "}\n")
        commit(self.repo, "grow")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_FAIL, out)  # whole file: 3 matches
        code, out = self.overlap("--changed-only")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("added lines of 1 file(s)", out)
        self.assertIn("ok   %s: 2 matching line(s)" % path, out)

    def test_changed_only_new_file_is_checked_whole(self):
        write(self.repo, "app/src/java/com/obddroid/link/New.java", CLEAN_SRC + "class G {\n" + self.PLANT + "}\n")
        commit(self.repo, "new")
        code, out = self.overlap("--changed-only")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("4 matching line(s)", out)

    def test_changed_only_file_moved_in_from_outside_is_checked_whole(self):
        write(self.repo, "app/src/java/own/Staged.java", CLEAN_SRC + "class G {\n" + self.PLANT + "}\n")
        self.base = commit(self.repo, "staged outside the new packages")
        run_git(self.repo, "branch", "-f", "main")
        move(self.repo, "app/src/java/own/Staged.java", "app/src/java/com/obddroid/link/Staged.java")
        commit(self.repo, "move in")
        code, out = self.overlap("--changed-only")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL app/src/java/com/obddroid/link/Staged.java: 4 matching line(s)", out)

    def test_files_outside_new_packages_are_ignored(self):
        write(self.repo, "app/src/java/own/Copy.java", DERIVED_SRC)
        commit(self.repo, "copy outside")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_PASS, out)

    def test_planted_match_from_upstream_fails(self):
        upstream = os.path.join(self.tmp, "upstream")
        os.makedirs(upstream)
        run_git(upstream, "init", "-q", "-b", "master")
        write(upstream, "src/Upstream.java", UPSTREAM_SRC)
        pinned = commit(upstream, "upstream")
        write(upstream, "README.txt", "later upstream commit\n")
        commit(upstream, "later")

        lines = UPSTREAM_SRC.splitlines()[3:6]
        write(
            self.repo,
            "app/src/java/com/obddroid/link/FromUpstream.java",
            "package com.obddroid.link;\nclass FromUpstream {\n"
            "String describe(String gizmoLabel, long tickCount) {\n"
            + "\n".join(lines)
            + "\n}\n}\n",
        )
        commit(self.repo, "from upstream")
        cache = os.path.join(self.tmp, "cache", "mirror.git")
        code, out = call(
            overlap_check.main, "--repo", self.repo, "--base", "main",
            "--cache", cache, "--upstream-url", upstream,
            "--upstream-ref", pinned[:8], "--upstream-ref", "master",
        )
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL app/src/java/com/obddroid/link/FromUpstream.java: 3 matching line(s)", out)
        self.assertNotIn("gizmoLabel", out)
        # The mirror lives outside the worktree; nothing upstream lands in the repo.
        self.assertTrue(os.path.isdir(cache))
        self.assertEqual(run_git(self.repo, "status", "--porcelain"), "")
        # Second run works offline from the cache.
        code, out = call(
            overlap_check.main, "--repo", self.repo, "--base", "main", "--offline",
            "--cache", cache, "--upstream-url", "/nonexistent", "--upstream-ref", "master",
        )
        self.assertEqual(code, pc.EXIT_FAIL, out)

    # New-package API (obd-pcy): the clean side declares it, derived glue calls it.
    NEW_API_SRC = textwrap.dedent(
        """\
        package com.obddroid.link;

        public final class Linkage {
            public enum TetherState { TETHER_IDLE, TETHER_SNAPPED("gone") { }, TETHER_BOUND }
            public static final int MAX_TETHER_SLOTS = 8;
            public boolean isTetherMuted(String command) { return false; }
            public static Verdict refusal(String why) { return null; }
            int route(TetherState state, int pid) {
                if (pid < 0 || pid > 0xFFF) {
                    return Verdict.refusal(Reason.TETHER_UNWIRED).code();
                }
                switch (state) {
                    case TETHER_SNAPPED:
                        return slotsFor(MAX_TETHER_SLOTS);
                }
                assertTrue(link.isTetherMuted("ATI"));
                return 0;
            }
        }
        """
    )
    NEW_API_GLUE = (
        "class Glue {\n    int pump(int pid) {\n"
        "        if (pid < 0 || pid > 0xFFF) {\n"
        "            return Verdict.refusal(Reason.TETHER_UNWIRED).code();\n        }\n"
        "        switch (state) {\n            case TETHER_SNAPPED:\n"
        "                return slotsFor(MAX_TETHER_SLOTS);\n        }\n"
        "        assertTrue(link.isTetherMuted(\"ATI\"));\n        return 0;\n    }\n}\n"
    )

    def plant_glue(self):
        write(self.repo, "app/src/java/com/obddroid/link/Linkage.java", self.NEW_API_SRC)
        commit(self.repo, "new api")
        run_git(self.repo, "checkout", "-q", "main")
        run_git(self.repo, "merge", "-q", "--ff-only", "feature")
        write(self.repo, "app/src/java/oldui/Glue.java", self.NEW_API_GLUE)
        commit(self.repo, "derived glue calls the new api")
        run_git(self.repo, "checkout", "-q", "feature")
        run_git(self.repo, "merge", "-q", "--ff-only", "main")

    def test_derived_lines_naming_new_api_do_not_count(self):
        self.plant_glue()
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_PASS, out)
        # Only the pid range check names nothing the new packages declare.
        self.assertIn("ok   app/src/java/com/obddroid/link/Linkage.java: 1 matching line(s)", out)
        self.assertIn("4 derived line(s) name identifiers only the new packages declare", out)
        # The vocabulary rule (obd-1oo) leaves the same lines out on its own.
        code, out = self.overlap("--count-new-api")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("4 line(s) matching only derived files name only API vocabulary", out)
        code, out = self.overlap("--count-new-api", "--count-vocabulary")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL app/src/java/com/obddroid/link/Linkage.java: 5 matching line(s)", out)

    def test_name_the_derived_file_declares_still_counts(self):
        # Copying a derived method copies its declaration too: the name is not new API.
        lines = DERIVED_SRC.splitlines()
        copied = "\n".join(lines[7:15])
        write(
            self.repo, "app/src/java/com/obddroid/link/Copied.java",
            "package com.obddroid.link;\nclass Copied {\n" + copied + "\n}\n",
        )
        commit(self.repo, "copied")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertNotIn("not counted", out)

    def test_name_upstream_uses_still_counts(self):
        upstream = os.path.join(self.tmp, "upstream")
        os.makedirs(upstream)
        run_git(upstream, "init", "-q", "-b", "master")
        write(upstream, "src/Upstream.java", "class U { boolean isTetherMuted; int MAX_TETHER_SLOTS; }\n")
        commit(upstream, "upstream")
        self.plant_glue()
        code, out = call(
            overlap_check.main, "--repo", self.repo, "--base", "main",
            "--cache", os.path.join(self.tmp, "cache", "mirror.git"),
            "--upstream-url", upstream, "--upstream-ref", "master",
        )
        # The two lines naming only upstream names count again: range check + 2 = 3.
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL app/src/java/com/obddroid/link/Linkage.java: 3 matching line(s)", out)

    def test_cache_inside_worktree_is_refused(self):
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "clean")
        code, out = call(
            overlap_check.main, "--repo", self.repo, "--base", "main",
            "--cache", os.path.join(self.repo, ".cache", "up.git"), "--upstream-url", "/nonexistent",
        )
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertIn("inside the worktree", out)
        self.assertFalse(os.path.exists(os.path.join(self.repo, ".cache")))

    def test_offline_without_cache_is_an_error(self):
        code, out = call(
            overlap_check.main, "--repo", self.repo, "--base", "main", "--offline",
            "--cache", os.path.join(self.tmp, "none.git"),
        )
        self.assertEqual(code, pc.EXIT_ERROR, out)

    def test_base_without_a_derived_list_is_an_error(self):
        # obd-96q: a base older than derived-paths.txt left nothing derived to compare
        # with, and the copied text passed.
        run_git(self.repo, "rm", "-q", pc.DERIVED_PATHS_FILE)
        old = commit(self.repo, "before the list")
        write(self.repo, pc.DERIVED_PATHS_FILE, DERIVED_LIST)
        write(self.repo, "app/src/java/com/obddroid/link/Copied.java", DERIVED_SRC)
        commit(self.repo, "list and copy")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_FAIL, out)
        code, out = self.overlap("--base", old)
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertIn("%s is missing or empty at merge base %s" % (pc.DERIVED_PATHS_FILE, old[:10]), out)
        self.assertNotIn("PASS", out)


# ------------------------------------------- vocabulary and XML idioms (obd-1oo)

OLD_LAYOUT = textwrap.dedent(
    """\
    <?xml version="1.0" encoding="utf-8"?>
    <!-- synthetic derived layout -->
    <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:orientation="vertical">
        <TextView
            android:id="@+id/quux_gizmo_banner"
            android:layout_width="wrap_content"
            android:textColor="@color/text_primary_dark"
            android:text="@string/quux_gizmo_label"
            android:layout_marginStart="@dimen/old_gizmo_margin" />
        <com.example.oldui.SpindleView
            android:id="@+id/spindle_dial"
            android:layout_width="match_parent" />
    </LinearLayout>
    """
)

OLD_PANEL = textwrap.dedent(
    """\
    package com.example.oldui;

    public class Panel {
        static final int GIZMO_TURNS = 7;
        private SpindleView spindle;
        void windGizmo(int turns, Object board) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            GaugeBoard.shared().refreshDial(GaugeBoard.DIAL_LIMIT);
            Log.d(GaugeBoard.TAG, "dial" + GaugeBoard.DIAL_LIMIT);
            spindle.windGizmo(Panel.GIZMO_TURNS, board);
            spindle.setTag(R.id.quux_gizmo_banner, turns);
            float sprocketPitch = turns * 0.5f + GIZMO_TURNS;
            Toast.makeText(this, "Spindle is not wound", Toast.LENGTH_LONG).show();
            int[] table = {
                0x11, 0x22, 0x33, 0x44, 0x55,
            };
        }
    }
    """
)

GAUGE_BOARD = textwrap.dedent(
    """\
    package own;

    public final class GaugeBoard {
        static final String TAG = "gauges";
        static final int DIAL_LIMIT = 9;
        static GaugeBoard shared() { return null; }
        void refreshDial(int limit) { }
    }
    """
)


class VocabularyFixture(GateTestCase):
    """A derived layout, values and panel on main; the feature branch starts from it."""

    def setUp(self):
        super().setUp()
        run_git(self.repo, "checkout", "-q", "main")
        write(
            self.repo, pc.DERIVED_PATHS_FILE,
            DERIVED_LIST
            + "app/src/main/res/layout/old_screen.xml\napp/src/main/res/values/old_dimens.xml\n",
        )
        write(self.repo, pc.NEW_PACKAGES_FILE, NEW_PACKAGES + "app/src/main/res/layout/home_*.xml\n")
        write(self.repo, "app/src/main/res/layout/old_screen.xml", OLD_LAYOUT)
        write(
            self.repo, "app/src/main/res/values/old_dimens.xml",
            '<resources>\n    <dimen name="old_gizmo_margin">4dp</dimen>\n</resources>\n',
        )
        write(
            self.repo, "app/src/main/res/values/colors.xml",
            '<resources>\n    <color name="text_primary_dark">#DE000000</color>\n'
            '    <string name="quux_gizmo_label">Gizmo</string>\n</resources>\n',
        )
        write(self.repo, "app/src/java/oldui/Panel.java", OLD_PANEL)
        write(self.repo, "app/src/java/oldui/SpindleView.java", "public class SpindleView { }\n")
        write(self.repo, "app/src/java/own/GaugeBoard.java", GAUGE_BOARD)
        commit(self.repo, "derived layout and panel")
        run_git(self.repo, "checkout", "-q", "-B", "feature", "main")


class VocabularyGateTest(VocabularyFixture):
    """Mayor's ruling on obd-7ba.14: XML layout idioms and API vocabulary (obd-1oo)."""

    def overlap(self, *extra):
        return call(overlap_check.main, "--repo", self.repo, "--base", "main", "--no-upstream", *extra)

    HOME_LAYOUT = textwrap.dedent(
        """\
        <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:orientation="vertical">
            <TextView
                android:id="@+id/home_banner"
                android:layout_width="wrap_content"
                android:textColor="@color/text_primary_dark"
                android:text="@string/quux_gizmo_label" />
            <androidx.appcompat.widget.AppCompatTextView
                android:layout_width="match_parent" />
        </LinearLayout>
        """
    )

    def test_layout_idioms_do_not_count(self):
        write(self.repo, "app/src/main/res/layout/home_screen.xml", self.HOME_LAYOUT)
        commit(self.repo, "home layout")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("matching res XML line(s) are layout idioms; not counted", out)
        self.assertNotIn("home_screen.xml:", out)
        code, out = self.overlap("--count-idioms")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL app/src/main/res/layout/home_screen.xml", out)

    def test_derived_layout_block_with_derived_ids_fails(self):
        planted = self.HOME_LAYOUT.replace(
            "    <androidx.appcompat.widget.AppCompatTextView\n",
            "    <TextView\n"
            '        android:id="@+id/quux_gizmo_banner"\n'
            '        android:layout_width="wrap_content"\n'
            '        android:layout_marginStart="@dimen/old_gizmo_margin" />\n'
            "    <com.example.oldui.SpindleView\n"
            '        android:id="@+id/spindle_dial"\n',
        )
        write(self.repo, "app/src/main/res/layout/home_screen.xml", planted)
        commit(self.repo, "planted layout")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_FAIL, out)
        # Two derived-only ids, a derived-only dimen and a derived custom view.
        self.assertIn("FAIL app/src/main/res/layout/home_screen.xml: 4 matching line(s)", out)

    def test_id_declared_in_a_non_derived_file_is_vocabulary(self):
        run_git(self.repo, "checkout", "-q", "main")
        write(
            self.repo, "app/src/main/res/values/ids.xml",
            '<resources>\n    <item name="quux_gizmo_banner" type="id"/>\n'
            '    <item name="spindle_dial" type="id"/>\n'
            '    <dimen name="old_gizmo_margin">4dp</dimen>\n</resources>\n',
        )
        commit(self.repo, "ids")
        run_git(self.repo, "checkout", "-q", "-B", "feature", "main")
        planted = self.HOME_LAYOUT.replace(
            "    <androidx.appcompat.widget.AppCompatTextView\n",
            "    <TextView\n"
            '        android:id="@+id/quux_gizmo_banner"\n'
            '        android:layout_marginStart="@dimen/old_gizmo_margin" />\n'
            "    <com.example.oldui.SpindleView\n"
            '        android:id="@+id/spindle_dial"\n',
        )
        write(self.repo, "app/src/main/res/layout/home_screen.xml", planted)
        commit(self.repo, "planted layout")
        code, out = self.overlap()
        # Only the derived custom view still counts.
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("ok   app/src/main/res/layout/home_screen.xml: 1 matching line(s)", out)

    def java(self, body):
        return "package com.obddroid.link;\n\nclass Home {\n    void render(int turns) {\n" + body + "    }\n}\n"

    def test_lines_naming_only_vocabulary_do_not_count(self):
        write(
            self.repo, "app/src/java/com/obddroid/link/Home.java",
            self.java(
                "        getSupportActionBar().setDisplayHomeAsUpEnabled(true);\n"
                "        GaugeBoard.shared().refreshDial(GaugeBoard.DIAL_LIMIT);\n"
                '        Log.d(GaugeBoard.TAG, "dial" + GaugeBoard.DIAL_LIMIT);\n'
            ),
        )
        commit(self.repo, "home")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("3 line(s) matching only derived files name only API vocabulary", out)
        code, out = self.overlap("--count-vocabulary")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL app/src/java/com/obddroid/link/Home.java: 3 matching line(s)", out)

    def test_statement_with_derived_only_names_fails(self):
        write(
            self.repo, "app/src/java/com/obddroid/link/Home.java",
            self.java(
                "        spindle.windGizmo(Panel.GIZMO_TURNS, board);\n"
                "        spindle.setTag(R.id.quux_gizmo_banner, turns);\n"
                "        float sprocketPitch = turns * 0.5f + GIZMO_TURNS;\n"
            ),
        )
        commit(self.repo, "planted statements")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL app/src/java/com/obddroid/link/Home.java: 3 matching line(s)", out)
        self.assertNotIn("API vocabulary", out)

    def test_prose_and_number_rows_still_count(self):
        write(
            self.repo, "app/src/java/com/obddroid/link/Home.java",
            self.java(
                '        Toast.makeText(this, "Spindle is not wound", Toast.LENGTH_LONG).show();\n'
                "        int[] t = {\n            0x11, 0x22, 0x33, 0x44, 0x55,\n        };\n"
                "        getSupportActionBar().setDisplayHomeAsUpEnabled(true);\n"
            ),
        )
        commit(self.repo, "prose")
        code, out = self.overlap()
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("ok   app/src/java/com/obddroid/link/Home.java: 2 matching line(s)", out)

    def test_upstream_match_still_counts(self):
        upstream = os.path.join(self.tmp, "upstream")
        os.makedirs(upstream)
        run_git(upstream, "init", "-q", "-b", "master")
        write(upstream, "src/U.java", "class U {\n" + OLD_PANEL.split("{", 1)[1])
        commit(upstream, "upstream")
        write(
            self.repo, "app/src/java/com/obddroid/link/Home.java",
            self.java(
                "        getSupportActionBar().setDisplayHomeAsUpEnabled(true);\n"
                "        GaugeBoard.shared().refreshDial(GaugeBoard.DIAL_LIMIT);\n"
                '        Log.d(GaugeBoard.TAG, "dial" + GaugeBoard.DIAL_LIMIT);\n'
            ),
        )
        commit(self.repo, "home")
        code, out = call(
            overlap_check.main, "--repo", self.repo, "--base", "main",
            "--cache", os.path.join(self.tmp, "cache", "mirror.git"),
            "--upstream-url", upstream, "--upstream-ref", "master",
        )
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL app/src/java/com/obddroid/link/Home.java: 3 matching line(s)", out)


class VocabularyUnitTest(unittest.TestCase):
    def setUp(self):
        self.v = pc.Vocabulary()
        self.v.add_derived(OLD_PANEL, "app/src/java/oldui/Panel.java")
        self.v.add_derived("public class SpindleView { }\n", "app/src/java/oldui/SpindleView.java")
        self.v.add_derived(OLD_LAYOUT, "app/src/main/res/layout/old_screen.xml")
        self.v.add_non_derived(GAUGE_BOARD, "app/src/java/own/GaugeBoard.java")
        self.path = "app/src/main/res/layout/home.xml"

    def test_xml_idioms(self):
        for line in (
            "</LinearLayout>",
            "<androidx.recyclerview.widget.RecyclerView",
            'android:layout_width="match_parent"',
            'android:orientation="vertical" android:gravity="center_vertical|start">',
            '<TextView android:textAppearance="?android:attr/textAppearanceLarge" />',
            'android:background="?attr/selectableItemBackground"',
            'android:id="@+id/home_only_id"',
            'android:text="@string/declared_nowhere_in_tree"',
            'xmlns:android="http://schemas.android.com/apk/res/android"',
        ):
            self.assertTrue(pc.is_xml_idiom(line, self.v, self.path), line)
        for line in (
            'android:id="@+id/quux_gizmo_banner"',
            'android:layout_width="match_parent" android:id="@id/spindle_dial"',
            "<com.example.oldui.SpindleView",
            "</com.example.oldui.SpindleView>",
            'android:text="Spindle is not wound"',
            '<string name="x">Some words</string>',
            'tools:context=".oldui.Panel"',
        ):
            self.assertFalse(pc.is_xml_idiom(line, self.v, self.path), line)

    def test_api_vocabulary(self):
        p = "app/src/java/com/obddroid/link/Home.java"
        self.assertTrue(pc.is_api_vocabulary("GaugeBoard.shared().refreshDial(GaugeBoard.DIAL_LIMIT);", self.v, p))
        self.assertTrue(pc.is_api_vocabulary("view.setVisibility(View.GONE);", self.v, p))
        self.assertTrue(pc.is_api_vocabulary("findViewById(R.id.home_only_id);", self.v, p))
        self.assertFalse(pc.is_api_vocabulary("findViewById(R.id.spindle_dial);", self.v, p))
        self.assertFalse(pc.is_api_vocabulary("spindle.windGizmo(GIZMO_TURNS, board);", self.v, p))
        self.assertFalse(pc.is_api_vocabulary("0x11, 0x22, 0x33, 0x44, 0x55,", self.v, p))
        self.assertFalse(pc.is_api_vocabulary('Log.d(TAG, "Spindle is not wound");', self.v, p))

    def test_own_declaration_does_not_whitewash_itself(self):
        # A non-derived file that declares a derived name only vouches for other files.
        self.v.add_non_derived("class Copy { void windGizmo(int t, Object b) {} }\n", "own/Copy.java")
        line = "spindle.windGizmo(turns, board);"
        self.assertFalse(pc.is_api_vocabulary(line.replace("spindle", "GaugeBoard"), self.v, "own/Copy.java"))
        self.v.add_derived("class Q { Object spindle; void f(int turns, Object board) {} }\n", "oldui/Q.java")
        self.assertFalse(pc.is_api_vocabulary(line, self.v, "own/Other.java"))  # locals still count

    def test_non_derived_locals_and_sdk_members(self):
        p = "app/src/java/com/obddroid/link/Home.java"
        self.v.add_derived("class Builder { boolean f(Menu menu) { return true; } }\n", "oldui/B.java")
        line = "return super.onPrepareOptionsMenu(menu);"
        self.assertFalse(pc.is_api_vocabulary(line, self.v, p))
        # A parameter a non-derived file declares too is vocabulary.
        self.v.add_non_derived("class Own { void g(Menu menu) { } }\n", "own/Own.java")
        self.assertTrue(pc.is_api_vocabulary(line, self.v, p))
        # Builder is declared in a derived file, but here it is a member of an SDK type.
        self.assertTrue(pc.is_api_vocabulary("new AlertDialog.Builder(this)", self.v, p))
        self.assertFalse(pc.is_api_vocabulary("Builder dialogBuilder = new Builder();", self.v, p))

    def test_derived_overrides_and_locals(self):
        names = pc.declared_identifiers(
            "class A extends B {\n  @Override\n  public void onResume() { int localCount = 0;"
            " for (String part : parts) {} run(x -> x); }\n  void ownMethod(Bundle state) {}\n}\n",
            "A.java", locals_too=True, skip_overrides=True,
        )
        self.assertNotIn("onResume", names)
        for n in ("A", "ownMethod", "localCount", "part", "x", "state"):
            self.assertIn(n, names)

    def test_declared_resources(self):
        self.assertEqual(
            pc.declared_resources(None, "app/src/main/res/drawable-hdpi/ic_dial.9.png"),
            {("drawable", "ic_dial")},
        )
        res = pc.declared_resources(
            '<resources>\n  <style name="Theme.Dial" parent="Base">\n    <item name="x">1</item>\n'
            '  </style>\n  <string-array name="dial_modes"/>\n  <item name="dial_id" type="id"/>\n</resources>\n',
            "app/src/main/res/values-night/themes.xml",
        )
        self.assertEqual(res, {("style", "Theme_Dial"), ("array", "dial_modes"), ("id", "dial_id")})


# ----------------------------------------------------------------------- blame


class BlameXmlIdiomTest(VocabularyFixture):
    """Mayor's ruling on obd-i33: blame skips the XML layout idioms overlap skips."""

    def blame(self, *extra):
        return call(blame_check.main, "--repo", self.repo, "--base", "main", "--no-upstream", *extra)

    # Built line by line from OLD_LAYOUT, keeping only its generic attribute lines.
    IDIOM_LAYOUT = textwrap.dedent(
        """\
        <?xml version="1.0" encoding="utf-8"?>
        <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:orientation="vertical">
            <TextView
                android:id="@+id/home_banner"
                android:layout_width="wrap_content"
                android:textColor="@color/text_primary_dark"
                android:text="@string/quux_gizmo_label" />
        </LinearLayout>
        """
    )

    def test_idiom_only_layout_passes(self):
        write(self.repo, "app/src/main/res/layout/home_screen.xml", self.IDIOM_LAYOUT)
        commit(self.repo, "home layout")
        code, out = self.blame("--count-idioms", "--show")
        self.assertEqual(code, pc.EXIT_FAIL, out)  # the lines do trace to the derived layout
        self.assertIn("derived path app/src/main/res/layout/old_screen.xml", out)
        code, out = self.blame()
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("res XML line(s) are layout idioms; not counted", out)

    def test_layout_copied_with_derived_only_ids_fails(self):
        # Attribute by attribute from the derived layout, its derived-only ids, dimen
        # and custom view included.
        write(self.repo, "app/src/main/res/layout/home_screen.xml", OLD_LAYOUT)
        commit(self.repo, "copied layout")
        code, out = self.blame("--show")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL app/src/main/res/layout/home_screen.xml: 5 line(s)", out)
        for kept in ("@+id/quux_gizmo_banner", "@dimen/old_gizmo_margin", "oldui.SpindleView",
                     "@+id/spindle_dial", "synthetic derived layout"):
            self.assertIn(kept, out)
        self.assertNotIn('"match_parent"', out)
        self.assertNotIn("@color/text_primary_dark", out)

    def test_idioms_count_without_the_base(self):
        write(self.repo, "app/src/main/res/layout/home_screen.xml", self.IDIOM_LAYOUT)
        commit(self.repo, "home layout")
        code, out = call(blame_check.main, "--repo", self.repo, "--base", "nosuchbranch", "--no-upstream")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("base nosuchbranch not found, so XML layout idioms and API vocabulary lines count", out)


class BlameVocabularyTest(VocabularyFixture):
    """Mayor's ruling on obd-2d1: blame applies the overlap gate's API vocabulary rule.

    The derived Panel.java calls OBD-Droid's own GaugeBoard helper. A new file that makes
    the same calls is traced to Panel.java by ``-C -C``; those lines are not derived text.
    """

    HOME = "app/src/java/com/obddroid/link/HomeGlue.java"
    # The two GaugeBoard lines of OLD_PANEL, and nothing else from it.
    CALLS = (
        "        GaugeBoard.shared().refreshDial(GaugeBoard.DIAL_LIMIT);\n"
        '        Log.d(GaugeBoard.TAG, "dial" + GaugeBoard.DIAL_LIMIT);\n'
    )

    def blame(self, *extra):
        return call(blame_check.main, "--repo", self.repo, "--base", "main", "--no-upstream", *extra)

    def glue(self, body):
        return (
            "package com.obddroid.link;\n\npublic final class HomeGlue {\n"
            "    void showTheDialOnTheHomeScreen() {\n" + body + "    }\n}\n"
        )

    def test_calls_to_own_helper_do_not_count(self):
        write(self.repo, self.HOME, self.glue(self.CALLS))
        commit(self.repo, "home glue")
        code, out = self.blame("--count-vocabulary", "--show")
        self.assertEqual(code, pc.EXIT_FAIL, out)  # the calls do trace to the derived panel
        self.assertIn("FAIL %s: 2 line(s) trace to derived code" % self.HOME, out)
        self.assertIn("derived path app/src/java/oldui/Panel.java", out)
        code, out = self.blame()
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("NOT-COUNTED %s: 2 line(s)" % self.HOME, out)
        self.assertIn("2 Java or Kotlin line(s) in 1 file(s) name only API vocabulary; not counted", out)
        self.assertNotIn("GaugeBoard", out)  # counts and file names only
        code, out = self.blame("--show")
        self.assertIn("GaugeBoard.shared().refreshDial(GaugeBoard.DIAL_LIMIT);", out)
        code, out = self.blame("--all-lines")
        self.assertEqual(code, pc.EXIT_FAIL, out)

    def test_copied_body_still_fails(self):
        # The whole body of Panel.windGizmo: derived-only names, a derived-only id, a
        # prose literal and a row of numbers keep counting; the GaugeBoard calls do not.
        body = "\n".join(OLD_PANEL.splitlines()[6:16]) + "\n"
        write(self.repo, self.HOME, self.glue(body))
        commit(self.repo, "copied body")
        code, out = self.blame("--show")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL %s: 6 line(s) trace to derived code" % self.HOME, out)
        self.assertIn("NOT-COUNTED %s: 3 line(s)" % self.HOME, out)
        fail = out[out.index("FAIL "):]
        for kept in ("spindle.windGizmo(Panel.GIZMO_TURNS, board);", "R.id.quux_gizmo_banner",
                     "float sprocketPitch", "Spindle is not wound", "int[] table = {", "0x11, 0x22"):
            self.assertIn(kept, fail)
        self.assertNotIn("GaugeBoard", fail)
        self.assertNotIn("getSupportActionBar", fail)

    def plant_derived(self, path, text):
        run_git(self.repo, "checkout", "-q", "main")
        write(self.repo, path, text)
        commit(self.repo, "more derived text")
        run_git(self.repo, "checkout", "-q", "-B", "feature", "main")

    def test_line_with_a_comment_still_counts(self):
        remark = "        // Rewind before reading, since the dial keeps its last value.\n"
        tail = "        GaugeBoard.shared().refreshDial(GaugeBoard.DIAL_LIMIT); // rewind the dial first\n"
        self.plant_derived(
            "app/src/java/oldui/Winder.java",
            "public class Winder {\n    void rewindTheDial() {\n" + remark + tail + "    }\n}\n",
        )
        write(self.repo, self.HOME, self.glue(remark + tail))
        commit(self.repo, "home glue with the remarks")
        code, out = self.blame("--show")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL %s: 2 line(s) trace to derived code" % self.HOME, out)
        self.assertIn("derived path app/src/java/oldui/Winder.java", out)
        self.assertNotIn("NOT-COUNTED", out)

    def upstream_mirror(self, text):
        """A stand-in for the AndrOBD mirror, holding ``text`` under both refs blame reads."""
        mirror = os.path.join(self.tmp, "upstream")
        os.makedirs(mirror)
        run_git(mirror, "init", "-q", "-b", "master")
        write(mirror, "src/Upstream.java", text)
        commit(mirror, "upstream")
        run_git(mirror, "tag", overlap_check.UPSTREAM_REFS[0])
        return mirror

    def test_line_upstream_also_holds_still_counts(self):
        mirror = self.upstream_mirror(
            "class U {\n    void wind() {\n" + self.CALLS.splitlines()[0] + "\n    }\n}\n"
        )
        write(self.repo, self.HOME, self.glue(self.CALLS))
        commit(self.repo, "home glue")
        code, out = call(blame_check.main, "--repo", self.repo, "--base", "main", "--cache", mirror, "--show")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL %s: 1 line(s) trace to derived code" % self.HOME, out)
        self.assertIn("NOT-COUNTED %s: 1 line(s)" % self.HOME, out)
        self.assertIn("refreshDial", out[out.index("FAIL "):])

    def test_name_upstream_declares_still_counts(self):
        mirror = self.upstream_mirror("class GaugeBoard { static int DIAL_LIMIT; }\n")
        run_git(self.repo, "checkout", "-q", "main")
        run_git(self.repo, "rm", "-q", "app/src/java/own/GaugeBoard.java")
        commit(self.repo, "helper gone")
        run_git(self.repo, "checkout", "-q", "-B", "feature", "main")
        write(self.repo, self.HOME, self.glue(self.CALLS))
        commit(self.repo, "home glue")
        code, out = call(blame_check.main, "--repo", self.repo, "--base", "main", "--cache", mirror)
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL %s: 2 line(s) trace to derived code" % self.HOME, out)

    def test_base_without_a_derived_list_is_an_error(self):
        # obd-96q: with no list at the base every derived file declared API vocabulary,
        # so a line naming a derived-only class was not counted.
        listed = pc.show_file(self.repo, "main", pc.DERIVED_PATHS_FILE)
        run_git(self.repo, "rm", "-q", pc.DERIVED_PATHS_FILE)
        planted = "        SpindleView.shared().rewindTheSpindle(SpindleView.LIMIT);\n"
        write(
            self.repo, "app/src/java/oldui/SpindleView.java",
            "public class SpindleView {\n    static int LIMIT;\n    static SpindleView shared() { return null; }\n"
            "    void rewindTheSpindle(int limit) { }\n}\n",
        )
        write(
            self.repo, "app/src/java/oldui/Winder.java",
            "public class Winder {\n    void wind() {\n" + planted + "    }\n}\n",
        )
        old = commit(self.repo, "before the list")
        write(self.repo, pc.DERIVED_PATHS_FILE, listed)
        listing = commit(self.repo, "the list")
        write(self.repo, self.HOME, self.glue(planted))
        commit(self.repo, "home glue")
        code, out = self.blame("--base", listing)
        self.assertEqual(code, pc.EXIT_FAIL, out)
        code, out = self.blame("--base", old)
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertIn("%s is missing or empty at merge base %s" % (pc.DERIVED_PATHS_FILE, old[:10]), out)
        self.assertNotIn("PASS", out)

    def test_without_the_mirror_vocabulary_lines_count(self):
        write(self.repo, self.HOME, self.glue(self.CALLS))
        commit(self.repo, "home glue")
        code, out = call(
            blame_check.main, "--repo", self.repo, "--base", "main",
            "--cache", os.path.join(self.tmp, "none.git"),
        )
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("AndrOBD names not loaded (no upstream mirror at", out)
        self.assertIn("so API vocabulary lines count", out)
        self.assertNotIn("NOT-COUNTED", out)

    def test_without_the_base_vocabulary_lines_count(self):
        write(self.repo, self.HOME, self.glue(self.CALLS))
        commit(self.repo, "home glue")
        code, out = call(blame_check.main, "--repo", self.repo, "--base", "nosuchbranch", "--no-upstream")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("API vocabulary lines count", out)

    def test_declaration_moved_out_of_a_derived_file_still_counts(self):
        # Landed on main with no gate: a helper leaves the derived file for a new
        # package. At the merge base no derived file declares its names any more, but
        # the version of the derived file blame traces the lines to does.
        helper = (
            "    static int flywheelTorque(int crankRpm, int sprocketTeeth) {\n"
            "        int leverArm = crankRpm * sprocketTeeth + GaugeBoard.DIAL_LIMIT;\n"
            "        leverArm = Math.max(leverArm, GaugeBoard.DIAL_LIMIT * sprocketTeeth);\n"
            "        return Math.min(leverArm, crankRpm * GaugeBoard.DIAL_LIMIT);\n"
            "    }\n"
        )
        self.plant_derived(
            "app/src/java/oldui/Flywheel.java",
            "public class Flywheel {\n" + helper + "    int flywheelSerialNumber = 40417;\n}\n",
        )
        run_git(self.repo, "checkout", "-q", "main")
        write(
            self.repo, "app/src/java/oldui/Flywheel.java",
            "public class Flywheel {\n    int flywheelSerialNumber = 40417;\n}\n",
        )
        moved = "app/src/java/com/obddroid/link/Torque.java"
        write(self.repo, moved, "package com.obddroid.link;\n\nfinal class Torque {\n" + helper + "}\n")
        commit(self.repo, "moved with no gate")
        code, out = call(blame_check.main, "--repo", self.repo, "--rev", "main", "--base", "main", "--no-upstream", "--show")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL %s: 4 line(s) trace to derived code" % moved, out)
        self.assertIn("derived path app/src/java/oldui/Flywheel.java", out)
        self.assertNotIn("NOT-COUNTED", out)



class BlameGateTest(GateTestCase):
    def blame(self, *extra):
        return call(blame_check.main, "--repo", self.repo, *extra)

    def test_clean_code_passes(self):
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "clean")
        code, out = self.blame()
        self.assertEqual(code, pc.EXIT_PASS, out)

    def test_lines_copied_from_derived_path_fail(self):
        body = "\n".join(DERIVED_SRC.splitlines()[5:15])
        write(
            self.repo,
            "app/src/java/com/obddroid/link/Copied.java",
            "package com.obddroid.link;\n\npublic class Copied {\n" + body + "\n}\n",
        )
        commit(self.repo, "copied")
        code, out = self.blame()
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL app/src/java/com/obddroid/link/Copied.java", out)
        self.assertNotIn("scaledWidgets", out)
        code, out = self.blame("--show")
        self.assertIn("derived path app/src/java/legacy/Derived.java", out)

    IMPORTS = (
        "import java.io.BufferedReader;\nimport java.io.IOException;\n"
        "import java.io.InputStreamReader;\nimport java.util.ArrayList;\n"
        "import java.util.Collections;\nimport java.util.HashMap;\n"
    )

    def plant_imports(self, extra=""):
        """A derived file holding an import block, then a clean file reusing it."""
        write(
            self.repo,
            "app/src/java/oldui/Panel.java",
            "package com.fr3ts0n.oldui;\n\n" + self.IMPORTS + "\n" + extra
            + "public class Panel { int panelHeightPixels = 1920; }\n",
        )
        commit(self.repo, "derived panel")
        write(
            self.repo,
            "app/src/java/com/obddroid/link/Fresh.java",
            "package com.obddroid.link;\n\n" + self.IMPORTS + "\n" + extra + CLEAN_SRC.split("\n", 2)[2],
        )
        commit(self.repo, "fresh")

    def test_import_and_blank_lines_do_not_count(self):
        self.plant_imports()
        code, out = self.blame("--all-lines", "--show")
        self.assertEqual(code, pc.EXIT_FAIL, out)  # the plant does trace
        self.assertIn("import java.util.HashMap;", out)
        code, out = self.blame()
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("not counted", out)

    def test_copied_comment_still_fails(self):
        self.plant_imports(
            "// The flange spindle table is rebuilt whenever the quux register moves,\n"
            "// so callers must hold the widget lock while they read the ratio.\n"
        )
        code, out = self.blame("--show")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("flange spindle table", out)
        self.assertNotIn("import java", out)

    def test_allowlisted_lines_do_not_count(self):
        allow = os.path.join(self.tmp, "allow.txt")
        line = "        private static final long panelSerialMagicNumber = 0x5eedL;\n"
        self.plant_imports(line)
        code, out = self.blame("--show")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        with open(allow, "w", encoding="utf-8") as fh:
            fh.write("# test\n" + line)
        code, out = self.blame("--allowlist", allow)
        self.assertEqual(code, pc.EXIT_PASS, out)

    def test_file_moved_out_of_derived_directory_fails(self):
        move(self.repo, "app/src/java/oldui/Screen.java", "app/src/java/com/obddroid/link/Screen.java")
        commit(self.repo, "move")
        code, out = self.blame()
        self.assertEqual(code, pc.EXIT_FAIL, out)

    def test_earlier_name_of_derived_file_counts(self):
        # A file written under a name the list never held, renamed to a listed path,
        # copied from, then deleted together with its list entry. Only its earlier name
        # (found with git log --follow) ties the copied lines to it.
        write(self.repo, "app/src/java/pre/Gadget.java", UPSTREAM_SRC)
        commit(self.repo, "add gadget")
        move(self.repo, "app/src/java/pre/Gadget.java", "app/src/java/legacy3/Gadget.java")
        write(self.repo, pc.DERIVED_PATHS_FILE, DERIVED_LIST + "app/src/java/legacy3/Gadget.java\n")
        commit(self.repo, "rename gadget, list it")
        body = "\n".join(UPSTREAM_SRC.splitlines()[2:8])
        write(self.repo, "app/src/java/com/obddroid/link/Copied.java", "class Copied {\n" + body + "\n}\n")
        commit(self.repo, "copy")
        run_git(self.repo, "rm", "-q", "app/src/java/legacy3/Gadget.java")
        write(self.repo, pc.DERIVED_PATHS_FILE, DERIVED_LIST)
        commit(self.repo, "delete gadget")
        entries, former = blame_check.derived_history(self.repo, "HEAD")
        self.assertIn("app/src/java/legacy3/Gadget.java", entries)
        self.assertIn("app/src/java/pre/Gadget.java", former)
        code, out = self.blame("--show")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("derived path app/src/java/pre/Gadget.java", out)

    def test_lines_from_forbidden_commit_fail(self):
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        bad = commit(self.repo, "pretend fork commit")
        write(self.repo, "app/src/java/com/obddroid/link/Other.java", "class Other { int widgetsPerRow = 3; }\n")
        commit(self.repo, "later")
        code, out = self.blame("--forbidden-commit", bad[:7])
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FAIL app/src/java/com/obddroid/link/Clean.java", out)
        self.assertNotIn("Other.java", out)

    def test_shallow_clone_is_inconclusive(self):
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "clean")
        shallow = os.path.join(self.tmp, "shallow")
        subprocess.run(
            ["git", "clone", "-q", "--depth", "1", "--branch", "feature", "file://" + self.repo, shallow],
            check=True,
        )
        code, out = call(blame_check.main, "--repo", shallow)
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertIn("unshallow", out)


class BlameJobsTest(GateTestCase):
    """obd-51z: --jobs changes when the git blame calls run, and nothing else."""

    LINK = "app/src/java/com/obddroid/link/"

    def blame(self, *extra, repo=None):
        return call(blame_check.main, "--repo", repo or self.repo, "--base", "main", "--no-upstream", *extra)

    def same_for_every_jobs(self, *extra, repo=None):
        extra = ("--no-cache",) + extra  # every run blames every file (test_blame_cache.py has the cache)
        serial = self.blame("--jobs", "1", *extra, repo=repo)
        for jobs in ("2", "3", "4"):
            self.assertEqual(self.blame("--jobs", jobs, *extra, repo=repo), serial)
        self.assertEqual(self.blame(*extra, repo=repo), serial)
        return serial

    def clean_files(self, count=9):
        for n in range(count):
            text = CLEAN_SRC.replace("Clean", "Clean%d" % n).replace("ringBuffer", "ringBuffer%d" % n)
            write(self.repo, self.LINK + "Clean%d.java" % n, text)

    def copied_files(self):
        body = "\n".join(DERIVED_SRC.splitlines()[5:15])
        for name in ("Alpha", "Copied", "Zulu"):
            write(self.repo, self.LINK + name + ".java", "class %s {\n%s\n}\n" % (name, body))

    def git_failing_on(self, *names):
        """Patch blame_check's git: blaming a file with one of these names is a git error.

        Returns the list the blamed paths are recorded in.
        """
        real, asked = pc.git, []

        def git(repo, *args, **kwargs):
            if args[0] == "blame":
                asked.append(args[-1])
                if os.path.basename(args[-1]) in names:
                    # A path the commit does not hold: git itself fails, and names it.
                    args = args[:-1] + (args[-1] + ".missing",)
            return real(repo, *args, **kwargs)

        patcher = mock.patch.object(pc, "git", git)
        patcher.start()
        self.addCleanup(patcher.stop)
        return asked

    def test_passing_tree(self):
        self.clean_files()
        commit(self.repo, "clean")
        code, out = self.same_for_every_jobs()
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("blame: 9 file(s)", out)

    def test_failing_tree(self):
        self.clean_files()
        self.copied_files()
        commit(self.repo, "copied")
        code, out = self.same_for_every_jobs("--show")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        failed = [line.split(":")[0] for line in out.splitlines() if line.startswith("FAIL ")]
        self.assertEqual(failed, ["FAIL " + self.LINK + n + ".java" for n in ("Alpha", "Copied", "Zulu")])

    def test_records_come_in_path_order_when_a_later_blame_ends_first(self):
        later_done = threading.Event()

        def fake(repo, rev, path):
            if path == "a":
                self.assertTrue(later_done.wait(30), "the second blame never ran beside the first")
            else:
                later_done.set()
            return [{"text": path}]

        with mock.patch.object(blame_check, "blame_file", fake):
            got = list(blame_check.blame_files(self.repo, "HEAD", ["a", "b", "c"], 2))
        self.assertEqual(got, [(p, [{"text": p}]) for p in ("a", "b", "c")])

    def test_no_more_than_jobs_blames_at_once(self):
        lock, running, peak = threading.Lock(), [0], [0]

        def fake(repo, rev, path):
            with lock:
                running[0] += 1
                peak[0] = max(peak[0], running[0])
            time.sleep(0.01)
            with lock:
                running[0] -= 1
            return []

        with mock.patch.object(blame_check, "blame_file", fake):
            for jobs in (1, 2, 4):
                peak[0] = 0
                self.assertEqual(len(list(blame_check.blame_files(self.repo, "HEAD", list("abcdefghijkl"), jobs))), 12)
                self.assertLessEqual(peak[0], jobs)

    def test_git_error_in_one_file_exits_2_and_names_it(self):
        self.clean_files()
        self.copied_files()  # a finding elsewhere does not hide the error
        commit(self.repo, "copied")
        self.git_failing_on("Clean4.java")
        code, out = self.same_for_every_jobs()
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertIn("blame: ERROR: git blame", out)
        self.assertIn(self.LINK + "Clean4.java", out)
        self.assertNotIn("PASS", out)

    def test_the_first_error_in_path_order_is_the_one_reported(self):
        self.clean_files()
        commit(self.repo, "clean")
        self.git_failing_on("Clean2.java", "Clean3.java")
        code, out = self.same_for_every_jobs()
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertIn("Clean2.java", out)
        self.assertNotIn("Clean3.java", out)

    def test_an_error_drops_the_blames_that_have_not_started(self):
        self.clean_files(60)
        commit(self.repo, "clean")
        asked = self.git_failing_on("Clean0.java")
        code, out = self.blame("--jobs", "2")
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertLess(len(asked), 60)

    def test_shallow_clone(self):
        self.clean_files()
        commit(self.repo, "clean")
        shallow = os.path.join(self.tmp, "shallow")
        subprocess.run(
            ["git", "clone", "-q", "--depth", "1", "--branch", "feature", "file://" + self.repo, shallow],
            check=True,
        )
        code, out = self.same_for_every_jobs("--base", "HEAD", repo=shallow)
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertEqual(out.count("UNVERIFIED "), 9, out)
        self.assertIn("unshallow", out)

    def test_two_gates_at_once(self):
        self.clean_files()
        self.copied_files()
        commit(self.repo, "copied")
        cmd = [
            sys.executable, blame_check.__file__, "--repo", self.repo, "--base", "main", "--no-upstream", "--no-cache"
        ]
        alone = subprocess.run(cmd + ["--jobs", "1"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        self.assertEqual(alone.returncode, pc.EXIT_FAIL, alone.stdout)
        gates = [subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT) for _ in range(2)]
        for gate in gates:
            out, _ = gate.communicate()
            # One of them may have waited for the other (BlameLockTest).
            out = b"".join(line for line in out.splitlines(True) if b"wait" not in line)
            self.assertEqual((gate.returncode, out), (alone.returncode, alone.stdout))

    def test_jobs_outside_1_to_4_is_refused(self):
        for jobs in ("0", "5", "-1", "many"):
            with self.assertRaises(SystemExit) as caught, contextlib.redirect_stderr(io.StringIO()):
                blame_check.main(["--repo", self.repo, "--jobs", jobs])
            self.assertEqual(caught.exception.code, pc.EXIT_ERROR)


# ------------------------------------------------------------------------ path


class PathGateTest(GateTestCase):
    def path(self, role, *extra):
        return call(path_check.main, "--repo", self.repo, "--base", "main", "--role", role, *extra)

    def test_role_from_title(self):
        self.assertEqual(path_check.role_from_title("Rewrite (clean): gates"), "clean")
        self.assertEqual(path_check.role_from_title("Rewrite (integrator): cutover"), "integrator")
        self.assertIsNone(path_check.role_from_title("something else"))
        code, out = call(path_check.main, "--repo", self.repo, "--base", "main")
        self.assertEqual(code, pc.EXIT_ERROR, out)

    def test_clean_bead_in_new_packages_and_docs_passes(self):
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        write(self.repo, "app/src/test/java/com/obddroid/link/CleanTest.java", "class CleanTest {}\n")
        write(self.repo, "docs/notes.md", "notes\n")
        commit(self.repo, "clean")
        code, out = call(
            path_check.main, "--repo", self.repo, "--base", "main", "--title", "X (clean): y"
        )
        self.assertEqual(code, pc.EXIT_PASS, out)

    def test_clean_bead_outside_new_packages_fails(self):
        write(self.repo, "app/src/java/own/CallSite.java", "class CallSite { void changed() {} }\n")
        commit(self.repo, "edit call site")
        code, out = self.path("clean")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("app/src/java/own/CallSite.java", out)

    def test_clean_bead_touching_derived_fails(self):
        write(self.repo, pc.DERIVED_PATHS_FILE, DERIVED_LIST + "extra\n")
        commit(self.repo, "edit list")
        code, out = self.path("clean")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("only integrators edit derived-paths.txt", out)

    def test_clean_bead_build_lines(self):
        write(
            self.repo,
            "app/build.gradle",
            "android {\n    namespace 'com.example'\n    sourceSets {\n"
            "        test.java.srcDirs += ['src/test/java/com/obddroid/link']\n    }\n}\n",
        )
        commit(self.repo, "source set")
        code, out = self.path("clean")
        self.assertEqual(code, pc.EXIT_PASS, out)
        write(
            self.repo,
            "app/build.gradle",
            "android {\n    namespace 'com.example'\n}\n"
            "dependencies {\n    implementation 'org.example:library:1.0'\n}\n",
        )
        commit(self.repo, "dependency")
        code, out = self.path("clean")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("org.example:library", out)

    def test_gate_tooling_change_needs_review(self):
        write(self.repo, "tools/provenance/new-packages.txt", NEW_PACKAGES + "app/src/java/com/obddroid/ui2/\n")
        write(self.repo, "app/src/java/com/obddroid/ui2/Screen.java", "class Screen {}\n")
        commit(self.repo, "new package")
        code, out = self.path("clean")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("REVIEW", out)

    def test_copy_from_derived_fails_for_any_role(self):
        shutil.copy(
            os.path.join(self.repo, "app/src/java/legacy/Derived.java"),
            os.path.join(self.repo, "app/src/java/own/Derived.java"),
        )
        commit(self.repo, "copy")
        code, out = self.path("integrator")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("copied from derived path", out)

    def test_integrator_rules(self):
        write(self.repo, "app/src/java/own/CallSite.java", "class CallSite { void useLink() {} }\n")
        write(self.repo, "app/src/java/com/obddroid/legacybridge/Bridge.java", "class Bridge {}\n")
        run_git(self.repo, "rm", "-q", "app/src/java/oldui/Screen.java")
        write(self.repo, pc.DERIVED_PATHS_FILE, DERIVED_LIST.replace("app/src/java/oldui/\n", ""))
        write(self.repo, "docs/rewrite/legacy-baseline.md", "results\n")
        commit(self.repo, "wire")
        code, out = self.path("integrator")
        self.assertEqual(code, pc.EXIT_PASS, out)

        write(self.repo, "app/src/java/own/NewLogic.java", "class NewLogic {}\n")
        commit(self.repo, "logic")
        code, out = self.path("integrator")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("ADDED app/src/java/own/NewLogic.java", out)
        self.assertNotIn("ADDED app/src/java/com/obddroid/legacybridge/", out)

        write(self.repo, "app/src/main/res/layout/panel.xml", "<LinearLayout/>\n")
        commit(self.repo, "resource")
        code, out = self.path("integrator")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("ADDED app/src/main/res/layout/panel.xml", out)

    def test_integrator_adding_a_root_adds_files(self):
        write(self.repo, pc.NEW_PACKAGES_FILE, NEW_PACKAGES + "app/src/java/com/obddroid/ui2/\n")
        write(self.repo, "app/src/java/com/obddroid/ui2/Screen.java", "class Screen {}\n")
        commit(self.repo, "integrator with a new root")
        code, out = self.path("integrator")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("REVIEW M tools/provenance/new-packages.txt", out)
        self.assertIn("ADDED app/src/java/com/obddroid/ui2/Screen.java", out)
        # A clean bead adding the same root writes into a new package: nothing ADDED.
        self.assertNotIn("ADDED", self.path("clean")[1])

    def test_integrator_new_file_at_derived_path_fails(self):
        write(self.repo, "app/src/java/oldui/Helper.java", CLEAN_SRC)
        commit(self.repo, "helper in a derived directory")
        code, out = self.path("integrator")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("app/src/java/oldui/Helper.java: a new file at a derived path", out)

    def test_integrator_editing_new_package_fails(self):
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "edit link")
        code, out = self.path("integrator")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("integrators never edit the new packages", out)

    def test_spec_bead_docs_only(self):
        write(self.repo, "docs/ui-spec.md", "spec\n")
        commit(self.repo, "spec")
        self.assertEqual(self.path("spec")[0], pc.EXIT_PASS)
        write(self.repo, "app/src/java/own/CallSite.java", "class CallSite { }\n")
        commit(self.repo, "code")
        self.assertEqual(self.path("spec")[0], pc.EXIT_FAIL)


# ------------------------------------------------------------ integrator-added


class CrossReviewTest(unittest.TestCase):
    """cross_review on made-up lists (obd-3gi): no repository, no real path."""

    ROOTS = ["app/src/java/com/example/fresh/", "app/src/test/java/com/example/fresh/", "res/xml/fresh_paths.xml"]
    DERIVED = ["app/src/java/old/Legacy.java", "app/src/java/oldui/"]

    def review(self, items, attestation="yes"):
        return path_check.cross_review(items, self.ROOTS, self.DERIVED, attestation)

    def test_new_package_and_derived_together_is_mixed(self):
        notes, touched = self.review(
            [
                ("M", "app/src/java/com/example/fresh/Engine.java", None),
                ("A", "res/xml/fresh_paths.xml", None),
                ("M", "app/src/java/oldui/Screen.java", None),
                ("D", "app/src/java/old/Legacy.java", None),
                ("M", "app/src/java/own/CallSite.java", None),
            ]
        )
        self.assertEqual(
            notes,
            [
                "MIXED 2 new-package file(s) and 2 derived file(s) changed in one merge request "
                "(PLAN.md 5.3 rule 3); new-package: app/src/java/com/example/fresh/Engine.java, "
                "res/xml/fresh_paths.xml; derived: app/src/java/old/Legacy.java, app/src/java/oldui/Screen.java"
            ],
        )
        self.assertEqual(
            touched,
            [
                "new-package app/src/java/com/example/fresh/Engine.java",
                "new-package res/xml/fresh_paths.xml",
                "derived app/src/java/old/Legacy.java",
                "derived app/src/java/oldui/Screen.java",
            ],
        )

    def test_one_side_only_is_not_mixed(self):
        self.assertEqual(self.review([("M", "app/src/java/com/example/fresh/Engine.java", None)]), ([], []))
        derived_only = [("M", "app/src/java/oldui/Screen.java", None), ("M", "app/src/java/own/CallSite.java", None)]
        for attestation in path_check.ATTESTATIONS:
            self.assertEqual(self.review(derived_only, attestation), ([], []))

    def test_new_package_without_attestation_is_unattested(self):
        items = [("M", "app/src/test/java/com/example/fresh/EngineTest.java", None)]
        notes, touched = self.review(items, "no")
        self.assertEqual(
            notes,
            [
                "UNATTESTED 1 new-package file(s) changed and the bead has no clean-room attestation comment "
                "(PLAN.md 5.2 rule 7): app/src/test/java/com/example/fresh/EngineTest.java"
            ],
        )
        self.assertEqual(touched, ["new-package app/src/test/java/com/example/fresh/EngineTest.java"])
        notes, _ = self.review(items, "unchecked")
        self.assertEqual(len(notes), 1)
        self.assertEqual(
            notes,
            [
                "UNATTESTED 1 new-package file(s) changed and the clean-room attestation was not checked, "
                "no bead was read (PLAN.md 5.2 rule 7): app/src/test/java/com/example/fresh/EngineTest.java"
            ],
        )
        self.assertEqual(path_check.cross_review(items, self.ROOTS, self.DERIVED)[0], notes)  # the default

    def test_both_findings_together(self):
        notes, _ = self.review(
            [("M", "app/src/java/com/example/fresh/Engine.java", None), ("M", "app/src/java/oldui/Screen.java", None)],
            "no",
        )
        self.assertEqual([n.split(" ")[0] for n in notes], ["MIXED", "UNATTESTED"])

    def test_rename_counts_under_both_names(self):
        notes, _ = self.review(
            [("R090", "app/src/java/com/example/fresh/Screen.java", "app/src/java/oldui/Screen.java")]
        )
        self.assertEqual(len(notes), 1)
        self.assertIn("MIXED 1 new-package file(s) and 1 derived file(s)", notes[0])

    def test_copy_source_counts_as_derived_but_not_as_a_changed_new_file(self):
        notes, _ = self.review([("C075", "app/src/java/com/example/fresh/Copy.java", "app/src/java/old/Legacy.java")])
        self.assertIn("MIXED 1 new-package file(s) and 1 derived file(s)", notes[0])
        # Copying a new-package file out does not change the new packages.
        out_of = [("C075", "app/src/java/own/Copy.java", "app/src/java/com/example/fresh/Engine.java")]
        self.assertEqual(self.review(out_of, "no"), ([], []))

    def test_long_lists_are_cut_in_the_review_line_and_whole_in_touched(self):
        items = [("M", "app/src/java/com/example/fresh/F%02d.java" % i, None) for i in range(13)]
        items += [("M", "app/src/java/oldui/S%02d.java" % i, None) for i in range(11)]
        notes, touched = self.review(items)
        self.assertIn("MIXED 13 new-package file(s) and 11 derived file(s)", notes[0])
        self.assertIn("F09.java (+3 more); derived:", notes[0])
        self.assertNotIn("F10.java", notes[0])
        self.assertTrue(notes[0].endswith("S09.java (+1 more)"))
        self.assertEqual(len(touched), 24)


class CrossReviewGateTest(GateTestCase):
    """The same findings through path_check.main, for every role."""

    def path(self, *extra):
        return call(path_check.main, "--repo", self.repo, "--base", "main", *extra)

    def mixed_branch(self):
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        write(self.repo, "app/src/java/oldui/Screen.java", "public class Screen { int screenWidthPixels = 1440; }\n")
        commit(self.repo, "maintenance over both")

    def test_role_none_mixed_passes_with_review(self):
        self.mixed_branch()
        code, out = self.path("--role", "none", "--attestation", "yes")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("path: role none, 2 path(s) changed", out)
        self.assertIn(
            "REVIEW MIXED 1 new-package file(s) and 1 derived file(s) changed in one merge request "
            "(PLAN.md 5.3 rule 3); new-package: app/src/java/com/obddroid/link/Clean.java; "
            "derived: app/src/java/oldui/Screen.java\n",
            out,
        )
        self.assertIn("TOUCHED new-package app/src/java/com/obddroid/link/Clean.java\n", out)
        self.assertIn("TOUCHED derived app/src/java/oldui/Screen.java\n", out)
        self.assertNotIn("UNATTESTED", out)
        self.assertNotIn("screenWidthPixels", out)  # names and counts only

    def test_title_without_a_role_is_role_none(self):
        self.mixed_branch()
        code, out = self.path("--title", "Raise minSdk")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("path: role none", out)
        self.assertIn("REVIEW MIXED", out)
        self.assertIn("REVIEW UNATTESTED 1 new-package file(s) changed and the clean-room attestation was not", out)

    def test_role_none_refuses_no_path(self):
        write(self.repo, "app/src/java/own/CallSite.java", "class CallSite { void rewired() {} }\n")
        write(self.repo, "app/src/java/oldui/Screen.java", "public class Screen { int screenWidthPixels = 1440; }\n")
        commit(self.repo, "derived and own files, no new package")
        code, out = self.path("--role", "none", "--attestation", "no")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertNotIn("REVIEW", out)
        self.assertNotIn("TOUCHED", out)

    def test_clean_bead_attested_has_no_review(self):
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "clean")
        code, out = self.path("--role", "clean", "--attestation", "yes")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertNotIn("REVIEW", out)
        code, out = self.path("--role", "clean", "--attestation", "no")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("REVIEW UNATTESTED 1 new-package file(s) changed and the bead has no clean-room", out)

    def test_integrator_mixed_fails_and_is_reviewed(self):
        self.mixed_branch()
        code, out = self.path("--role", "integrator", "--attestation", "no")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("integrators never edit the new packages", out)
        self.assertIn("REVIEW MIXED", out)

    def test_root_and_derived_entry_added_by_the_branch_count(self):
        write(self.repo, pc.NEW_PACKAGES_FILE, NEW_PACKAGES + "app/src/java/com/obddroid/gauge/\n")
        write(self.repo, pc.DERIVED_PATHS_FILE, DERIVED_LIST + "app/src/java/own/CallSite.java\n")
        write(self.repo, "app/src/java/com/obddroid/gauge/Dial.java", CLEAN_SRC.replace("Clean", "Dial"))
        write(self.repo, "app/src/java/own/CallSite.java", "class CallSite { void rewired() {} }\n")
        commit(self.repo, "new root, newly listed derived file")
        code, out = self.path("--role", "none", "--attestation", "yes")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn(
            "new-package: app/src/java/com/obddroid/gauge/Dial.java; derived: app/src/java/own/CallSite.java", out
        )

    def test_file_copied_from_a_derived_path_is_mixed(self):
        write(self.repo, "app/src/java/com/obddroid/link/Derived.java", DERIVED_SRC)
        commit(self.repo, "copy")
        code, out = self.path("--role", "none", "--attestation", "yes")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("REVIEW MIXED 1 new-package file(s) and 1 derived file(s)", out)
        self.assertIn("derived: app/src/java/legacy/Derived.java", out)


class GateReviewTest(unittest.TestCase):
    """path_check.gate_review on made-up change lists (obd-r6r)."""

    def test_names_each_changed_gate_file(self):
        items = [
            ("M", "tools/provenance/land_gate.py", None),
            ("A", "tools/provenance/tests/test_new.py", None),
            ("M", "tools/provenance/new-packages.txt", None),
            ("D", "tools/provenance/README.md", None),
            ("M", "docs/rewrite/derived-paths.txt", None),
        ]
        self.assertEqual(
            path_check.gate_review(items),
            [
                "M tools/provenance/land_gate.py (gate tooling changed: the mayor reviews it)",
                "A tools/provenance/tests/test_new.py (gate tooling changed: the mayor reviews it)",
                "M tools/provenance/new-packages.txt (gate tooling changed: the mayor reviews it)",
                "D tools/provenance/README.md (gate tooling changed: the mayor reviews it)",
                "M docs/rewrite/derived-paths.txt (derived list changed: the mayor reviews it)",
            ],
        )

    def test_other_paths_are_not_gate_files(self):
        items = [
            ("M", "app/src/java/own/CallSite.java", None),
            ("A", "app/src/java/com/obddroid/link/Clean.java", None),
            ("M", "docs/rewrite/PLAN.md", None),
            ("M", "docs/rewrite/derived-paths.txt.bak", None),
            ("A", "tools/provenance.md", None),
            ("A", "tools/other/derived-paths.txt", None),
        ]
        self.assertEqual(path_check.gate_review(items), [])
        self.assertEqual(path_check.gate_review([]), [])

    def test_a_rename_counts_under_both_names(self):
        items = [
            ("R100", "tools/gates/blame_check.py", "tools/provenance/blame_check.py"),
            ("R090", "docs/derived.txt", "docs/rewrite/derived-paths.txt"),
            ("R100", "tools/provenance/moved_in.py", "scripts/moved_in.py"),
            ("R100", "docs/b.md", "docs/a.md"),
        ]
        self.assertEqual(
            path_check.gate_review(items),
            [
                "R tools/provenance/blame_check.py -> tools/gates/blame_check.py "
                "(gate tooling changed: the mayor reviews it)",
                "R docs/rewrite/derived-paths.txt -> docs/derived.txt (derived list changed: the mayor reviews it)",
                "R scripts/moved_in.py -> tools/provenance/moved_in.py (gate tooling changed: the mayor reviews it)",
            ],
        )

    def test_a_copy_counts_at_its_new_path_only(self):
        items = [
            ("C075", "scripts/helper.py", "tools/provenance/provenance_common.py"),
            ("C075", "tools/provenance/helper.py", "scripts/helper.py"),
        ]
        self.assertEqual(
            path_check.gate_review(items),
            ["C tools/provenance/helper.py (gate tooling changed: the mayor reviews it)"],
        )


class GateReviewGateTest(GateTestCase):
    """The gate-file REVIEW line through path_check.main, for every role (obd-r6r)."""

    TOOLING = "REVIEW A tools/provenance/extra.py (gate tooling changed: the mayor reviews it)\n"
    ROOTS = "REVIEW M tools/provenance/new-packages.txt (gate tooling changed: the mayor reviews it)\n"
    DERIVED = "REVIEW M docs/rewrite/derived-paths.txt (derived list changed: the mayor reviews it)\n"

    def path(self, role, *extra):
        return call(path_check.main, "--repo", self.repo, "--base", "main", "--role", role, *extra)

    def test_role_none_tooling_change_is_reviewed(self):
        write(self.repo, "tools/provenance/extra.py", "pass\n")
        write(self.repo, "app/src/java/own/CallSite.java", "class CallSite { void rewired() {} }\n")
        commit(self.repo, "tooling by a bead with no role")
        code, out = self.path("none")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn(self.TOOLING, out)
        self.assertEqual(out.count("REVIEW"), 1, out)
        self.assertNotIn("TOUCHED", out)

    def test_role_none_new_root_is_reviewed(self):
        # The bead's case: a bead with no role widens what clean beads may write.
        write(self.repo, pc.NEW_PACKAGES_FILE, NEW_PACKAGES + "app/src/java/com/obddroid/ui2/\n")
        commit(self.repo, "new root, no role")
        code, out = self.path("none")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn(self.ROOTS, out)

    def test_role_none_derived_list_change_is_reviewed(self):
        write(self.repo, pc.DERIVED_PATHS_FILE, DERIVED_LIST.replace("app/src/java/oldui/\n", ""))
        commit(self.repo, "shorter derived list, no role")
        code, out = self.path("none")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn(self.DERIVED, out)
        self.assertEqual(out.count("REVIEW"), 1, out)

    def test_every_role_prints_the_same_lines(self):
        write(self.repo, "tools/provenance/extra.py", "pass\n")
        write(self.repo, pc.NEW_PACKAGES_FILE, NEW_PACKAGES + "app/src/java/com/obddroid/ui2/\n")
        write(self.repo, pc.DERIVED_PATHS_FILE, DERIVED_LIST.replace("app/src/java/oldui/\n", ""))
        commit(self.repo, "all three kinds of gate file")
        # Whether the role may make the change is a separate matter (the exit code).
        expected = {
            "none": pc.EXIT_PASS,
            "integrator": pc.EXIT_PASS,
            "clean": pc.EXIT_FAIL,  # only integrators edit derived-paths.txt
            "spec": pc.EXIT_FAIL,  # docs/ only
        }
        for role, want in expected.items():
            code, out = self.path(role)
            self.assertEqual(code, want, "%s: %s" % (role, out))
            for line in (self.TOOLING, self.ROOTS, self.DERIVED):
                self.assertIn(line, out, role)
            self.assertEqual(out.count("REVIEW"), 3, "%s: %s" % (role, out))

    def test_moving_a_gate_file_away_is_reviewed(self):
        write(self.repo, "tools/provenance/extra.py", "def helper():\n    return 'made up, long enough to follow'\n")
        commit(self.repo, "a gate helper, landed earlier")
        run_git(self.repo, "branch", "-f", "main")
        move(self.repo, "tools/provenance/extra.py", "scripts/extra.py")
        commit(self.repo, "move it out of the gate folder")
        code, out = self.path("none")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn(
            "REVIEW R tools/provenance/extra.py -> scripts/extra.py (gate tooling changed: the mayor reviews it)\n",
            out,
        )

    def test_no_gate_file_no_line(self):
        write(self.repo, "app/src/java/own/CallSite.java", "class CallSite { void rewired() {} }\n")
        write(self.repo, "docs/rewrite/notes.md", "notes\n")
        commit(self.repo, "app and docs only")
        for role in ("none", "integrator"):
            code, out = self.path(role)
            self.assertEqual(code, pc.EXIT_PASS, out)
            self.assertNotIn("REVIEW", out)


class IntegratorAddedTest(GateTestCase):
    """obd-it2: integrators may add logic files outside legacybridge; the overlap and
    blame gates hold each one to the new-package standard."""

    HELPER = "app/src/java/own/LinkHelper.java"

    def gates(self, *extra):
        path = call(path_check.main, "--repo", self.repo, "--base", "main", "--role", "integrator")
        overlap = call(
            overlap_check.main, "--repo", self.repo, "--base", "main", "--no-upstream", *extra
        )
        blame = call(blame_check.main, "--repo", self.repo, "--base", "main", *extra)
        return path, overlap, blame

    def test_clean_helper_passes(self):
        write(self.repo, self.HELPER, CLEAN_SRC.replace("com.obddroid.link", "own"))
        commit(self.repo, "helper")
        self.assertEqual(path_check.integrator_added(self.repo, self.base, run_git(self.repo, "rev-parse", "HEAD")), [self.HELPER])
        (pcode, pout), (ocode, oout), (bcode, bout) = self.gates("--integrator")
        self.assertEqual(pcode, pc.EXIT_PASS, pout)
        self.assertIn("ADDED " + self.HELPER, pout)
        self.assertEqual(ocode, pc.EXIT_PASS, oout)
        self.assertIn("(1 integrator-added or extra)", oout)
        self.assertEqual(bcode, pc.EXIT_PASS, bout)
        self.assertIn("integrator-added (1)", bout)

    def planted_helper(self):
        """Mostly fresh code, so the path gate's copy detection does not see a copy,
        with the derived frobnicateWidget method carried in."""
        method = "\n".join(DERIVED_SRC.splitlines()[7:12])
        return CLEAN_SRC.replace("com.obddroid.link", "own").replace(
            "    @Override", method + "\n\n    @Override"
        )

    def test_helper_with_planted_derived_lines_fails(self):
        write(self.repo, self.HELPER, self.planted_helper())
        commit(self.repo, "helper carrying derived text")
        (pcode, pout), (ocode, oout), (bcode, bout) = self.gates("--integrator")
        self.assertEqual(pcode, pc.EXIT_PASS, pout)  # the path is allowed ...
        self.assertEqual(ocode, pc.EXIT_FAIL, oout)  # ... the text is not
        self.assertIn("FAIL " + self.HELPER, oout)
        self.assertEqual(bcode, pc.EXIT_FAIL, bout)
        self.assertIn("FAIL " + self.HELPER, bout)
        # Without --integrator the helper is outside the gates' reach.
        _, (ocode, _), (bcode, _) = self.gates()
        self.assertEqual((ocode, bcode), (pc.EXIT_PASS, pc.EXIT_PASS))

    def test_test_files_are_not_counted(self):
        write(self.repo, "app/src/test/java/own/CallSiteTest.java", "class CallSiteTest { void t() {} }\n")
        write(self.repo, "app/src/androidTest/java/own/CallSiteUiTest.java", "class CallSiteUiTest {}\n")
        commit(self.repo, "tests")
        (pcode, pout), (ocode, oout), (bcode, bout) = self.gates("--integrator")
        self.assertEqual(pcode, pc.EXIT_PASS, pout)
        self.assertNotIn("ADDED", pout)
        self.assertIn("(0 integrator-added or extra)", oout)
        self.assertEqual(bcode, pc.EXIT_PASS, bout)

    def test_extra_files_list(self):
        write(self.repo, self.HELPER, self.planted_helper())
        commit(self.repo, "helper")
        listing = os.path.join(self.tmp, "added.txt")
        write(self.tmp, "added.txt", "# from path_check ADDED lines\n" + self.HELPER + "\n")
        _, (ocode, oout), (bcode, bout) = self.gates("--extra-files", listing)
        self.assertEqual(ocode, pc.EXIT_FAIL, oout)
        self.assertEqual(bcode, pc.EXIT_FAIL, bout)
        write(self.tmp, "added.txt", "app/src/java/own/Missing.java\n")
        _, (ocode, oout), (bcode, bout) = self.gates("--extra-files", listing)
        self.assertEqual((ocode, bcode), (pc.EXIT_ERROR, pc.EXIT_ERROR), oout + bout)
        self.assertIn("not in", oout)


if __name__ == "__main__":
    unittest.main()
