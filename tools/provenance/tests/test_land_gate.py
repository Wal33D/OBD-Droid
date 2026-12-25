"""Tests of land_gate.py, the refinery's driver for the provenance gates (obd-e4a).

Synthetic repositories only (see test_gates.py). bd and gt are stand-in scripts; the
overlap gate runs with --no-upstream, so nothing touches the network.

Run: python3 -m unittest discover -s tools/provenance/tests -v
"""

from __future__ import annotations

import json
import os
import stat
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
sys.path.insert(0, HERE)

import land_gate  # noqa: E402
import provenance_common as pc  # noqa: E402
from test_gates import CLEAN_SRC, DERIVED_LIST, GateTestCase, call, commit, move, run_git, write  # noqa: E402

PLANTED_SRC = CLEAN_SRC.replace(
    "    public void pushSample(int sample) {",
    "    private int quuxRegisterOffset = 0x7f;\n"
    "    int frobnicate(int widgetCount, int spindleRatio) {\n"
    "        int scaledWidgets   =   widgetCount * spindleRatio + quuxRegisterOffset;\n"
    "        scaledWidgets ^= (scaledWidgets >>> 3) & 0x55aa;\n"
    "        return scaledWidgets;\n    }\n"
    "    public void pushSample(int sample) {",
)

PASSING_TEST = "import unittest\n\nclass T(unittest.TestCase):\n    def test_ok(self):\n        pass\n"
FAILING_TEST = "import unittest\n\nclass T(unittest.TestCase):\n    def test_bad(self):\n        self.fail('x')\n"


class IssueFromTextTest(unittest.TestCase):
    def test_reads_polecat_branch_names(self):
        self.assertEqual(land_gate.issue_from_text("polecat/chrome/obd-e4a+mxro00vs", "obd"), "obd-e4a")
        self.assertEqual(
            land_gate.issue_from_text("origin/polecat/foundation/obd-7ba.12+mxrmo4sp", "obd"), "obd-7ba.12"
        )
        self.assertEqual(land_gate.issue_from_text("feat(link): engine (obd-7ba.12)", "obd"), "obd-7ba.12")

    def test_ignores_other_names(self):
        self.assertIsNone(land_gate.issue_from_text("temp", "obd"))
        self.assertIsNone(land_gate.issue_from_text("main", "obd"))
        self.assertIsNone(land_gate.issue_from_text("robd-x1", "obd"))


class LandGateTest(GateTestCase):
    def setUp(self):
        super().setUp()
        self.bin = os.path.join(self.tmp, "bin")
        os.makedirs(self.bin)
        self.mail_log = os.path.join(self.tmp, "mail.log")

    def script(self, name, body):
        path = os.path.join(self.bin, name)
        with open(path, "w", encoding="utf-8") as fh:
            fh.write("#!/bin/sh\n" + body)
        os.chmod(path, os.stat(path).st_mode | stat.S_IXUSR)
        return path

    def fake_bd(self, titles):
        """A bd whose 'show <id> --json' prints the given titles; unknown ids fail."""
        cases = "".join(
            "  %s) echo '%s' ;;\n" % (issue, json.dumps([{"id": issue, "title": title}]).replace("'", ""))
            for issue, title in titles.items()
        )
        return self.script("bd", 'case "$2" in\n%s  *) echo "no such issue" >&2; exit 1 ;;\nesac\n' % cases)

    def fake_bd_with_comments(self, titles, comments):
        """A bd that also answers 'comments <id> --json' with the given comment texts."""
        def cases(answers):
            return "".join("    %s) echo '%s' ;;\n" % (i, json.dumps(a).replace("'", "")) for i, a in answers.items())

        shown = {i: [{"id": i, "title": t}] for i, t in titles.items()}
        listed = {
            i: [{"id": n, "issue_id": i, "text": t} for n, t in enumerate(texts)] for i, texts in comments.items()
        }
        unknown = '    *) echo "no such issue" >&2; exit 1 ;;\n  esac ;;\n'
        return self.script(
            "bd",
            'case "$1" in\n  show) case "$2" in\n%s%s  comments) case "$2" in\n%s%sesac\n'
            % (cases(shown), unknown, cases(listed), unknown),
        )

    def mixed_branch(self, name="polecat/chrome/obd-abc+mx1"):
        """A branch that changes a new-package file and a derived file."""
        run_git(self.repo, "checkout", "-q", "-b", name)
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        write(self.repo, "app/src/java/oldui/Screen.java", "public class Screen { int screenWidthPixels = 1440; }\n")
        commit(self.repo, "maintenance over both")

    def fake_gt(self):
        return self.script("gt", 'printf "%%s\\n" "$@" > "%s"\n' % self.mail_log)

    def land(self, *extra):
        return call(land_gate.main, "--repo", self.repo, "--base", "main", "--no-upstream", "--no-unshallow", *extra)

    def test_not_a_rewrite_bead_skips_the_gates(self):
        write(self.repo, "app/src/java/own/CallSite.java", "class CallSite { void rewired() {} }\n")
        commit(self.repo, "app change")
        code, out = self.land("--title", "Fix the gauge colours")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("role none (not a rewrite bead)", out)
        self.assertIn("path_check.py --base main --role none", out)
        self.assertIn(
            "== overlap, blame: skipped (not a rewrite bead, and no file under a new-package root changed)", out
        )
        self.assertNotIn("overlap_check.py", out)
        self.assertNotIn("blame_check.py", out)
        self.assertIn("unit tests: skipped", out)
        self.assertIn("land: PASS (path)", out)
        self.assertNotIn("REVIEW", out)

    def test_clean_bead_runs_all_three_gates(self):
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "clean")
        code, out = self.land("--title", "R2 ring buffer (clean)")
        self.assertEqual(code, pc.EXIT_PASS, out)
        for gate in ("path: PASS", "overlap: PASS", "blame: PASS", "land: PASS (path, overlap, blame)"):
            self.assertIn(gate, out)

    def test_jobs_is_passed_to_the_blame_gate_only(self):
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "clean")
        code, out = self.land("--role", "clean", "--jobs", "1")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("blame_check.py --base main --jobs 1\n", out)
        self.assertEqual(out.count("--jobs"), 1, out)

    def test_no_cache_is_passed_to_the_blame_gate_only(self):
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "clean")
        code, out = self.land("--role", "clean")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertNotIn("--no-cache", out)
        code, out = self.land("--role", "clean")
        self.assertIn("blame: cache: reused the origins of 1 of 1 file(s), blamed 0\n", out)
        self.assertIn("land: PASS (path, overlap, blame)", out)
        code, out = self.land("--role", "clean", "--no-cache")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("blame_check.py --base main --jobs 2 --no-cache\n", out)
        self.assertIn("blame: full run (--no-cache); all 1 file(s) blamed\n", out)

    def test_changed_derived_list_misses_the_cache_and_is_a_review(self):
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "clean")
        self.land("--role", "clean")
        write(self.repo, pc.DERIVED_PATHS_FILE, DERIVED_LIST + "app/src/java/own/\n")
        commit(self.repo, "list another path")
        code, out = self.land("--role", "none")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("full run (the lists, the scripts or git changed); all 1 file(s) blamed", out)
        self.assertIn("REVIEW-FOR-MAYOR M docs/rewrite/derived-paths.txt", out)

    def test_planted_match_is_fix_first(self):
        write(self.repo, "app/src/java/com/obddroid/link/Planted.java", PLANTED_SRC)
        commit(self.repo, "planted")
        code, out = self.land("--role", "clean")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FIX-FIRST overlap (exit 1)", out)
        self.assertNotIn("land: PASS", out)

    def main_with_an_echoed_match(self):
        """obd-wja's case: main holds a clean file whose lines a derived file repeats later
        (a legacybridge file calling the clean API), so overlap matches it but blame does not."""
        echoed = (
            "        int gaugeSweepMillis = clampSweep(requestedSweep, ceilingMillis);\n"
            "        needleAnimator.retarget(gaugeSweepMillis, easingCurveIndex);\n"
            "        dialFaceRenderer.invalidateTicks(gaugeSweepMillis / tickSpacing);\n"
        )
        write(
            self.repo,
            "app/src/java/com/obddroid/link/Sweep.java",
            "class Sweep {\n    void sweep(int requestedSweep) {\n" + echoed + "    }\n}\n",
        )
        commit(self.repo, "clean sweep, landed earlier")
        with open(os.path.join(self.repo, "app/src/java/legacy/Derived.java"), "a", encoding="utf-8") as fh:
            fh.write("class Bridge {\n    void call(int requestedSweep) {\n" + echoed + "    }\n}\n")
        commit(self.repo, "legacy bridge repeats the clean lines")
        run_git(self.repo, "branch", "-f", "main")
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "clean")

    def test_match_already_on_main_is_not_the_mrs(self):
        # obd-wja: a match already on main must not refuse an MR that does not add it.
        self.main_with_an_echoed_match()
        code, out = self.land("--role", "clean")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("overlap_check.py --base main --no-upstream --changed-only", out)
        self.assertIn("overlap: PASS", out)
        self.assertIn("land: PASS (path, overlap, blame)", out)

    def test_whole_tree_still_sees_the_match_on_main(self):
        self.main_with_an_echoed_match()
        code, out = self.land("--role", "clean", "--whole-tree")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertNotIn("--changed-only", out)
        self.assertIn("FAIL app/src/java/com/obddroid/link/Sweep.java", out)
        self.assertIn("FIX-FIRST overlap (exit 1)", out)
        self.assertNotIn("FIX-FIRST blame", out)

    def test_path_violation_is_fix_first(self):
        write(self.repo, "app/src/java/own/CallSite.java", "class CallSite { void rewired() {} }\n")
        commit(self.repo, "outside the new packages")
        code, out = self.land("--role", "clean")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("FIX-FIRST path (exit 1)", out)

    def test_integrator_bead_checks_its_added_files(self):
        write(self.repo, "app/src/java/own/Glue.java", PLANTED_SRC.replace("Clean", "Glue"))
        commit(self.repo, "integrator adds a file")
        code, out = self.land("--title", "R5 wire it (integrator)")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("overlap_check.py --base main --no-upstream --changed-only --integrator", out)
        self.assertIn("FIX-FIRST overlap (exit 1)", out)

    def test_provenance_change_runs_the_unit_tests(self):
        write(self.repo, "tools/provenance/tests/test_fake.py", FAILING_TEST)
        commit(self.repo, "tooling")
        code, out = self.land("--role", "none")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("== unit tests:", out)
        self.assertIn("FIX-FIRST unit tests (exit 1)", out)

        write(self.repo, "tools/provenance/tests/test_fake.py", PASSING_TEST)
        commit(self.repo, "tooling fixed")
        code, out = self.land("--role", "none")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("land: PASS (unit tests, path)", out)

    def test_review_lines_are_surfaced_and_mailed(self):
        write(self.repo, pc.NEW_PACKAGES_FILE, "app/src/java/com/obddroid/link/\napp/src/java/com/obddroid/ui/\n")
        write(self.repo, "tools/provenance/tests/test_fake.py", PASSING_TEST)
        commit(self.repo, "new root")
        code, out = self.land("--title", "R3 ui root (clean)", "--notify-mayor", "--gt", self.fake_gt())
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("REVIEW-FOR-MAYOR M tools/provenance/new-packages.txt", out)
        self.assertIn("REVIEW lines mailed to the mayor", out)
        with open(self.mail_log, encoding="utf-8") as fh:
            mail = fh.read()
        self.assertIn("mail\nsend\nmayor/\n-s\nProvenance REVIEW: R3 ui root (clean)", mail)
        self.assertIn("M tools/provenance/new-packages.txt", mail)

    def test_attestation_wording(self):
        for text in (
            "Clean-room: I did not open any path in docs/rewrite/derived-paths.txt, the legacybridge\n"
            "packages, or AndrOBD. Sources: the spec, section 2.",
            "Clean-room attestation (ghoul, sessions 1 and 2): I did not open any path in the list.",
            "Notes first.\nclean-room:  i did not open the derived files.",
        ):
            self.assertTrue(land_gate.is_attestation(text), text)
        for text in (
            "",
            "MR created: obd-wisp-abc",
            "Clean-room (addendum after rebase): additional sources read were the spec.",
            "The clean-room rule: an integrator may open derived files. I did not open the new packages.",
            "I did not open any derived path.",
        ):
            self.assertFalse(land_gate.is_attestation(text), text)

    def test_mixed_merge_of_a_plain_bead_goes_to_the_mayor(self):
        self.mixed_branch()
        bd = self.fake_bd_with_comments({"obd-abc": "Raise minSdk to 24"}, {"obd-abc": ["MR created: obd-wisp-x"]})
        code, out = self.land("--bd", bd, "--notify-mayor", "--gt", self.fake_gt())
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("role none (not a rewrite bead)", out)
        self.assertIn("land: clean-room attestation comment on obd-abc: none", out)
        self.assertIn("path_check.py --base main --role none --attestation no", out)
        self.assertIn(
            "REVIEW-FOR-MAYOR MIXED 1 new-package file(s) and 1 derived file(s) changed in one merge request "
            "(PLAN.md 5.3 rule 3); new-package: app/src/java/com/obddroid/link/Clean.java; "
            "derived: app/src/java/oldui/Screen.java\n",
            out,
        )
        self.assertIn(
            "REVIEW-FOR-MAYOR UNATTESTED 1 new-package file(s) changed and the bead has no clean-room "
            "attestation comment (PLAN.md 5.2 rule 7): app/src/java/com/obddroid/link/Clean.java\n",
            out,
        )
        # obd-r6r: its new-package lines are gated as a clean bead's are.
        self.assertIn(
            "land: no role, and the branch changes 1 file(s) under a new-package root: "
            "overlap and blame run as for a clean bead\n",
            out,
        )
        self.assertIn("overlap_check.py --base main --no-upstream --changed-only\n", out)
        self.assertIn("blame_check.py --base main --jobs 2\n", out)
        self.assertNotIn("--integrator", out)
        self.assertNotIn("overlap, blame: skipped", out)
        self.assertIn("land: PASS (path, overlap, blame)", out)
        self.assertNotIn("screenWidthPixels", out)
        with open(self.mail_log, encoding="utf-8") as fh:
            mail = fh.read()
        self.assertIn("Provenance REVIEW: obd-abc Raise minSdk to 24", mail)
        self.assertIn("MIXED 1 new-package file(s) and 1 derived file(s)", mail)
        self.assertIn("UNATTESTED 1 new-package file(s)", mail)
        self.assertNotIn("TOUCHED", mail)

    def test_no_role_planted_match_in_a_new_package_is_fix_first(self):
        # obd-r6r: a maintenance bead's lines in a new package meet the overlap gate.
        write(self.repo, "app/src/java/com/obddroid/link/Planted.java", PLANTED_SRC)
        commit(self.repo, "maintenance, with lines that repeat a derived file")
        code, out = self.land("--title", "Raise minSdk to 24", "--attestation", "yes")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("role none (not a rewrite bead)", out)
        self.assertIn("overlap and blame run as for a clean bead", out)
        self.assertIn("FIX-FIRST overlap (exit 1)", out)
        self.assertNotIn("FIX-FIRST path", out)
        self.assertNotIn("land: PASS", out)
        # The same lines outside the new packages are not this gate's business.
        move(self.repo, "app/src/java/com/obddroid/link/Planted.java", "app/src/java/own/Planted.java")
        commit(self.repo, "moved out of the new package")
        code, out = self.land("--title", "Raise minSdk to 24")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("overlap, blame: skipped", out)

    def test_no_role_derived_file_moved_into_a_new_package_fails_blame(self):
        move(self.repo, "app/src/java/legacy/Derived.java", "app/src/java/com/obddroid/link/Derived.java")
        commit(self.repo, "maintenance moves a derived file into a new package")
        code, out = self.land("--role", "none", "--attestation", "yes")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("land: no role, and the branch changes 1 file(s) under a new-package root", out)
        self.assertIn("FIX-FIRST blame (exit 1)", out)

    def test_no_role_file_under_a_root_the_branch_adds_is_gated(self):
        write(self.repo, pc.NEW_PACKAGES_FILE, "app/src/java/com/obddroid/link/\napp/src/java/com/obddroid/ui/\n")
        write(self.repo, "app/src/java/com/obddroid/ui/Planted.java", PLANTED_SRC)
        write(self.repo, "tools/provenance/tests/test_fake.py", PASSING_TEST)
        commit(self.repo, "new root and a file under it, no role")
        code, out = self.land("--title", "Tidy the screens", "--attestation", "yes")
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn(
            "REVIEW-FOR-MAYOR M tools/provenance/new-packages.txt (gate tooling changed: the mayor reviews it)\n",
            out,
        )
        self.assertIn("land: no role, and the branch changes 1 file(s) under a new-package root", out)
        self.assertIn("FIX-FIRST overlap (exit 1)", out)

    def test_no_role_whole_tree_drops_changed_only(self):
        self.mixed_branch()
        code, out = self.land("--title", "Raise minSdk to 24", "--attestation", "yes", "--whole-tree")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("overlap_check.py --base main --no-upstream\n", out)

    def test_no_role_unreadable_roots_are_not_a_pass(self):
        run_git(self.repo, "rm", "-q", pc.NEW_PACKAGES_FILE)
        commit(self.repo, "main without a roots list")
        run_git(self.repo, "branch", "-f", "main")
        write(self.repo, "app/src/java/own/CallSite.java", "class CallSite { void rewired() {} }\n")
        commit(self.repo, "app change")
        code, out = self.land("--title", "Fix the gauge colours")
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertIn("WARN no tools/provenance/new-packages.txt in", out)
        self.assertIn("land: no role, and the new-package roots could not be read", out)
        for gate in ("path", "overlap", "blame"):
            self.assertIn("FIX-FIRST %s (exit 2)" % gate, out)

    def test_no_role_gate_file_changes_go_to_the_mayor(self):
        # obd-r6r: obd-3gi and obd-d46 changed the gates with no role and no line was printed.
        run_git(self.repo, "checkout", "-q", "-b", "polecat/chrome/obd-abc+mx1")
        write(self.repo, "tools/provenance/tests/test_fake.py", PASSING_TEST)
        write(self.repo, pc.DERIVED_PATHS_FILE, "# synthetic derived list\napp/src/java/legacy/Derived.java\n")
        commit(self.repo, "tooling and the derived list")
        bd = self.fake_bd({"obd-abc": "Land gate: one more check"})
        code, out = self.land("--bd", bd, "--notify-mayor", "--gt", self.fake_gt())
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("role none (not a rewrite bead)", out)
        tooling = "A tools/provenance/tests/test_fake.py (gate tooling changed: the mayor reviews it)"
        derived = "M docs/rewrite/derived-paths.txt (derived list changed: the mayor reviews it)"
        self.assertIn("REVIEW-FOR-MAYOR %s\n" % tooling, out)
        self.assertIn("REVIEW-FOR-MAYOR %s\n" % derived, out)
        self.assertEqual(out.count("REVIEW-FOR-MAYOR"), 2, out)
        self.assertIn("overlap, blame: skipped", out)
        self.assertIn("land: PASS (unit tests, path)", out)
        self.assertIn("REVIEW lines mailed to the mayor", out)
        with open(self.mail_log, encoding="utf-8") as fh:
            mail = fh.read()
        self.assertIn("mail\nsend\nmayor/\n-s\nProvenance REVIEW: obd-abc Land gate: one more check", mail)
        self.assertIn(tooling, mail)
        self.assertIn(derived, mail)

    def test_no_role_derived_list_alone_goes_to_the_mayor(self):
        write(self.repo, pc.DERIVED_PATHS_FILE, "# synthetic derived list\napp/src/java/legacy/Derived.java\n")
        commit(self.repo, "shorter derived list")
        code, out = self.land("--role", "none")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("unit tests: skipped", out)
        self.assertIn(
            "REVIEW-FOR-MAYOR M docs/rewrite/derived-paths.txt (derived list changed: the mayor reviews it)\n", out
        )

    def test_attested_clean_bead_has_no_review_line(self):
        run_git(self.repo, "checkout", "-q", "-b", "polecat/chrome/obd-abc+mx1")
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "clean")
        attestation = "Clean-room: I did not open any path in the derived list. Sources: the spec."
        bd = self.fake_bd_with_comments({"obd-abc": "R2 ring buffer (clean)"}, {"obd-abc": ["a note", attestation]})
        code, out = self.land("--bd", bd, "--notify-mayor", "--gt", self.fake_gt())
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("land: clean-room attestation comment on obd-abc: found", out)
        self.assertIn("--role clean --attestation yes", out)
        self.assertNotIn("REVIEW", out)
        self.assertFalse(os.path.exists(self.mail_log))

    def test_unattested_clean_bead_goes_to_the_mayor(self):
        run_git(self.repo, "checkout", "-q", "-b", "polecat/chrome/obd-abc+mx1")
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "clean")
        bd = self.fake_bd_with_comments({"obd-abc": "R2 ring buffer (clean)"}, {"obd-abc": []})
        code, out = self.land("--bd", bd)
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("REVIEW-FOR-MAYOR UNATTESTED 1 new-package file(s) changed and the bead has no", out)
        self.assertNotIn("MIXED", out)

    def test_attestation_flag_replaces_the_bead_lookup(self):
        self.mixed_branch()
        bd = self.fake_bd_with_comments({"obd-abc": "Raise minSdk to 24"}, {})  # 'bd comments' would fail
        code, out = self.land("--bd", bd, "--attestation", "yes")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertNotIn("clean-room attestation comment on", out)
        self.assertIn("REVIEW-FOR-MAYOR MIXED", out)
        self.assertNotIn("UNATTESTED", out)
        code, out = self.land("--title", "Raise minSdk to 24", "--attestation", "no")
        self.assertIn("UNATTESTED 1 new-package file(s) changed and the bead has no clean-room", out)

    def test_attestation_is_unchecked_without_a_bead(self):
        self.mixed_branch()
        code, out = self.land("--title", "Raise minSdk to 24")
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("path_check.py --base main --role none\n", out)
        self.assertIn(
            "REVIEW-FOR-MAYOR UNATTESTED 1 new-package file(s) changed and the clean-room attestation was not "
            "checked, no bead was read (PLAN.md 5.2 rule 7): app/src/java/com/obddroid/link/Clean.java\n",
            out,
        )

    def test_unreadable_comments_are_reported_as_unchecked(self):
        self.mixed_branch()
        bd = self.fake_bd_with_comments({"obd-abc": "Raise minSdk to 24"}, {})
        code, out = self.land("--bd", bd)
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("WARN bd comments obd-abc failed: no such issue; the attestation is unchecked", out)
        self.assertIn("UNATTESTED 1 new-package file(s) changed and the clean-room attestation was not checked", out)

    def test_comments_are_not_read_when_no_new_package_file_changes(self):
        run_git(self.repo, "checkout", "-q", "-b", "polecat/chrome/obd-abc+mx1")
        write(self.repo, "app/src/java/oldui/Screen.java", "public class Screen { int screenWidthPixels = 1440; }\n")
        commit(self.repo, "derived only")
        bd = self.fake_bd_with_comments({"obd-abc": "Raise minSdk to 24"}, {})  # 'bd comments' would fail
        code, out = self.land("--bd", bd)
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertNotIn("WARN", out)
        self.assertNotIn("REVIEW", out)

    def test_bead_from_branch_name(self):
        run_git(self.repo, "checkout", "-q", "-b", "polecat/chrome/obd-abc+mx1")
        write(self.repo, "docs/spec.md", "a spec\n")
        commit(self.repo, "spec")
        bd = self.fake_bd({"obd-abc": "R1 protocol notes (spec)"})
        code, out = self.land("--bd", bd)
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("bead obd-abc (from branch polecat/chrome/obd-abc+mx1)", out)
        self.assertIn("-> role spec", out)

    def test_bead_from_upstream_of_rehearsal_branch(self):
        run_git(self.repo, "checkout", "-q", "-b", "polecat/chrome/obd-abc+mx1")
        write(self.repo, "app/src/java/own/CallSite.java", "class CallSite { void rewired() {} }\n")
        commit(self.repo, "spec writes code")
        run_git(self.repo, "checkout", "-q", "-b", "temp", "--track", "polecat/chrome/obd-abc+mx1")
        bd = self.fake_bd({"obd-abc": "R1 protocol notes (spec)"})
        code, out = self.land("--bd", bd)
        self.assertEqual(code, pc.EXIT_FAIL, out)
        self.assertIn("bead obd-abc (from branch polecat/chrome/obd-abc+mx1)", out)
        self.assertIn("FIX-FIRST path (exit 1)", out)

    def test_bead_from_commit_subjects(self):
        run_git(self.repo, "checkout", "-q", "-b", "temp")
        write(self.repo, "docs/spec.md", "a spec\n")
        commit(self.repo, "docs: notes (obd-xyz)")
        bd = self.fake_bd({"obd-xyz": "Plain docs fix"})
        code, out = self.land("--bd", bd)
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("bead obd-xyz (from commit subjects)", out)

    def test_unknown_bead_is_fix_first(self):
        run_git(self.repo, "checkout", "-q", "-b", "temp")
        write(self.repo, "docs/spec.md", "a spec\n")
        commit(self.repo, "no bead id here")
        code, out = self.land("--bd", self.fake_bd({}))
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertIn("cannot tell which bead this is", out)
        self.assertIn("FIX-FIRST bead role (exit 2)", out)

        commit_msg = "docs: more (obd-gone)"
        write(self.repo, "docs/spec.md", "a spec, again\n")
        commit(self.repo, commit_msg)
        code, out = self.land("--bd", self.fake_bd({}))
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertIn("bd show obd-gone failed", out)


if __name__ == "__main__":
    unittest.main()
