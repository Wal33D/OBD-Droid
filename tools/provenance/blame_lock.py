"""One blame run at a time on this machine (obd-f8y; mayor, 2026-12-25).

``git blame`` over the new packages keeps several cores busy for minutes. Two such runs
beside a build took the laptop to load 100, and the beads database timed out for everyone.
So blame_check.py holds this lock while it blames; a run that finds it taken says so and
waits. After WAIT_LIMIT it stops with a GateError (exit 2), never with a PASS.

The lock is ``flock`` on one file for all checkouts, so the system releases it when the
process that holds it ends, however it ends. The file itself stays; do not delete it: a
run holding the deleted file and a run holding a new one would not see each other.
"""

from __future__ import annotations

import fcntl
import os
import time
from typing import Optional

import provenance_common as pc

DEFAULT_LOCK = "~/.cache/obddroid-provenance/blame.lock"
LOCK_ENV = "OBDDROID_BLAME_LOCK"  # another lock file, for the tests
WAIT_LIMIT = 30 * 60.0  # seconds
POLL = 2.0
REMIND = 5 * 60.0


class BlameLock:
    def __init__(self) -> None:
        self._fd: Optional[int] = None

    def acquire(self, repo: str) -> None:
        """Take the lock, waiting up to WAIT_LIMIT for the run that holds it."""
        path = os.path.expanduser(os.environ.get(LOCK_ENV) or DEFAULT_LOCK)
        try:
            os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
            self._fd = os.open(path, os.O_RDWR | os.O_CREAT, 0o644)
            start = time.monotonic()
            said = None
            while not self._try():
                waited = time.monotonic() - start
                if waited >= WAIT_LIMIT:
                    raise pc.GateError(
                        "another blame run (%s) held %s for %d minutes; nothing was blamed, run the gate again"
                        % (self._holder(), path, WAIT_LIMIT / 60)
                    )
                if said is None or waited - said >= REMIND:
                    pc.eprint(
                        "blame: waiting for another blame run on this machine (%s); %d s so far, at most %d"
                        % (self._holder(), waited, WAIT_LIMIT)
                    )
                    said = waited
                time.sleep(POLL)
            if said is not None:
                pc.eprint("blame: the other run ended; waited %d s" % (time.monotonic() - start))
            os.ftruncate(self._fd, 0)
            os.pwrite(self._fd, ("pid %d in %s" % (os.getpid(), repo)).encode("utf-8"), 0)
        except OSError as exc:
            self.release()
            raise pc.GateError("cannot take the blame lock %s: %s" % (path, exc))
        except BaseException:
            self.release()
            raise

    def _try(self) -> bool:
        assert self._fd is not None
        try:
            fcntl.flock(self._fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return False
        return True

    def _holder(self) -> str:
        assert self._fd is not None
        return os.pread(self._fd, 500, 0).decode("utf-8", "replace") or "unknown"

    def release(self) -> None:
        """Let the next run in. Harmless if the lock was never taken."""
        if self._fd is not None:
            os.close(self._fd)
            self._fd = None
