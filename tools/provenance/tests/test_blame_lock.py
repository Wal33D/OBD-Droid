"""Tests of the machine-wide blame lock (obd-f8y), on a lock file of their own.

Run: python3 -m unittest discover -s tools/provenance/tests -v
"""

from __future__ import annotations

import os
import subprocess
import sys
import time
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
sys.path.insert(0, HERE)

import blame_check  # noqa: E402
import blame_lock  # noqa: E402
import provenance_common as pc  # noqa: E402
from test_gates import CLEAN_SRC, GateTestCase, call, commit, write  # noqa: E402

HOLDER = (
    "import sys, time; sys.path.insert(0, sys.argv[1]); import blame_lock\n"
    "lock = blame_lock.BlameLock(); lock.acquire('/other/checkout'); print('held', flush=True); time.sleep(600)\n"
)


class BlameLockTest(GateTestCase):
    def setUp(self):
        super().setUp()
        write(self.repo, "app/src/java/com/obddroid/link/Clean.java", CLEAN_SRC)
        commit(self.repo, "clean")
        fast = mock.patch.object(blame_lock, "POLL", 0.05)
        fast.start()
        self.addCleanup(fast.stop)

    def blame(self, *extra):
        return call(blame_check.main, "--repo", self.repo, "--base", "main", "--no-upstream", *extra)

    def hold(self):
        """Another process that holds the lock until it is killed."""
        proc = subprocess.Popen([sys.executable, "-c", HOLDER, os.path.dirname(HERE)], stdout=subprocess.PIPE)
        self.addCleanup(proc.stdout.close)
        self.addCleanup(proc.wait)
        self.addCleanup(proc.kill)
        self.assertEqual(proc.stdout.readline(), b"held\n")
        return proc

    def test_a_second_run_waits_says_so_and_goes_on_when_the_holder_is_killed(self):
        holder = self.hold()
        blamed_at, killed_at = [], []
        real, real_eprint = blame_check.blame_file, pc.eprint

        def spy(*args):
            blamed_at.append(time.monotonic())
            return real(*args)

        def eprint(*args):
            real_eprint(*args)
            if "waiting" in args[0]:  # the run waits now: kill the holder
                killed_at.append(time.monotonic())
                holder.kill()

        with mock.patch.object(blame_check, "blame_file", spy), mock.patch.object(pc, "eprint", eprint):
            code, out = self.blame()
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertGreaterEqual(blamed_at[0], killed_at[0])
        self.assertIn(
            "blame: waiting for another blame run on this machine (pid %d in /other/checkout)" % holder.pid, out
        )
        self.assertIn("blame: the other run ended; waited ", out)

    def test_after_the_limit_it_stops_with_an_error_and_blames_nothing(self):
        self.hold()
        with mock.patch.object(blame_lock, "WAIT_LIMIT", 0.2), mock.patch.object(blame_check, "blame_file") as blamed:
            code, out = self.blame()
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertIn("blame: ERROR: another blame run (pid ", out)
        self.assertNotIn("PASS", out)
        blamed.assert_not_called()
        self.assertEqual(blame_lock.WAIT_LIMIT, 30 * 60)

    def test_a_run_with_nothing_to_blame_does_not_wait(self):
        self.assertEqual(self.blame()[0], pc.EXIT_PASS)
        self.hold()
        code, out = self.blame()
        self.assertEqual(code, pc.EXIT_PASS, out)
        self.assertIn("reused the origins of 1 of 1 file(s), blamed 0", out)
        self.assertNotIn("waiting", out)

    def test_the_lock_is_released_after_a_pass_a_failure_and_an_error(self):
        self.assertEqual(self.blame("--no-cache")[0], pc.EXIT_PASS)
        head = pc.resolve_commit(self.repo, "HEAD")
        self.assertEqual(self.blame("--no-cache", "--forbidden-commit", head)[0], pc.EXIT_FAIL)
        with mock.patch.object(blame_check, "blame_file", side_effect=pc.GateError("git broke")):
            self.assertEqual(self.blame("--no-cache")[0], pc.EXIT_ERROR)
        with mock.patch.object(blame_lock, "WAIT_LIMIT", 0.0):
            blame_lock.BlameLock().acquire(self.repo)

    def test_a_lock_that_cannot_be_opened_is_an_error(self):
        with mock.patch.dict(os.environ, {blame_lock.LOCK_ENV: self.tmp}):
            code, out = self.blame()
        self.assertEqual(code, pc.EXIT_ERROR, out)
        self.assertIn("cannot take the blame lock", out)

    def test_git_blame_runs_at_nice_10_and_two_jobs_by_default(self):
        real, seen = subprocess.run, []

        def spy(cmd, *args, **kwargs):
            seen.append(list(cmd))
            return real(cmd, *args, **kwargs)

        with mock.patch.object(pc.subprocess, "run", spy):
            code, out = self.blame()
        self.assertEqual(code, pc.EXIT_PASS, out)
        blames = [cmd for cmd in seen if "blame" in cmd]
        self.assertEqual([cmd[:4] for cmd in blames], [["nice", "-n", "10", "git"]])
        self.assertEqual(blame_check.DEFAULT_JOBS, 2)
