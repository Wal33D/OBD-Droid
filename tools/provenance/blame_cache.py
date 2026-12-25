"""The blame gate's cache: where the lines of files that passed came from (obd-f8y).

``git blame -C -C`` is nearly all of a land gate's time, and between two gates few files
change. This module keeps what git said about each file that PASSED, so blame_check.py
can skip the ``git blame`` call for it. It keeps no verdict: every line is judged again
on every run, with the lists, the earlier names and the vocabulary of that run. A PASS
also rests on the vocabulary at the merge base, which can change while a file does not.

What is stored for a line: the commit, path and line number git traced it to, and whether
that commit is a boundary. Never its text: that is read from the file's blob.

A file's entry is used only if all of these are as they were when it was stored; anything
else, a missing or damaged entry included, means the file is blamed again:

- its path, its blob, and the last commit that touched it (``git rev-list -1 <rev> --
  <path>``). Blame of a revision is blame of that commit, whose id covers all the history
  before it, so a rewritten history does not match;
- the context: derived-paths.txt and the new-package roots, every script and list in
  tools/provenance, git's version and its blame and diff settings.

The first run of each day that uses a checkout's cache is a full run, and so is
``--no-cache``: nothing is reused, and the cache starts again from its results. In a
shallow clone, or with replace refs or grafts, the cache is neither read nor written.

The file is ``provenance-blame-cache.json`` in the checkout's own git directory (a
worktree has its own), so it is never committed.
"""

from __future__ import annotations

import hashlib
import json
import os
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor
from typing import Dict, Iterator, List, Optional, Sequence, Tuple

import provenance_common as pc

CACHE_FILE = "provenance-blame-cache.json"
FORMAT = 1

Record = Dict[str, object]
Records = List[Record]


def today() -> str:
    return time.strftime("%Y-%m-%d")


def _digest(value: object) -> str:
    return hashlib.sha256(json.dumps(value, sort_keys=True).encode("utf-8")).hexdigest()


def why_off(repo: str) -> Optional[str]:
    """Why this repository's history cannot be keyed by commit ids, or None if it can."""
    if pc.is_shallow(repo):
        return "shallow clone"
    if pc.git(repo, "for-each-ref", "--count=1", "refs/replace").strip():
        return "replace refs"
    grafts = pc.git(repo, "rev-parse", "--git-path", "info/grafts").strip()
    if os.path.exists(os.path.join(repo, grafts)):
        return "grafts"
    return None


def context(repo: str, rev: str, roots: Sequence[str], allowlist: str) -> str:
    """A hash of everything besides the file and its history that an entry was made under."""
    parts: List[Tuple[str, str]] = [
        ("git", pc.git(repo, "version")),
        ("settings", pc.git(repo, "config", "--get-regexp", r"^(blame|diff)\.", check=False)),
        ("derived", pc.show_file(repo, rev, pc.DERIVED_PATHS_FILE) or ""),
        ("new packages", pc.show_file(repo, rev, pc.NEW_PACKAGES_FILE) or ""),
        ("roots", "\n".join(roots)),
    ]
    tools = [os.path.join(pc.HERE, n) for n in sorted(os.listdir(pc.HERE)) if n != "README.md"]
    for path in tools + [allowlist]:
        if os.path.isfile(path):
            with open(path, "rb") as fh:
                parts.append((os.path.basename(path), hashlib.sha256(fh.read()).hexdigest()))
    return _digest(parts)


def last_commits(repo: str, rev: str, paths: Sequence[str], jobs: int) -> Dict[str, str]:
    """The last commit that touched each path, as ``git blame`` would reach it from ``rev``."""

    def last(path: str) -> str:
        return pc.git(repo, "--literal-pathspecs", "rev-list", "-1", rev, "--", path).strip()

    with ThreadPoolExecutor(max_workers=jobs) as pool:
        return dict(zip(paths, pool.map(last, paths)))


def pack(records: Records) -> List[List[object]]:
    """Blame records as runs of [commit, path, boundary, first original line, lines]."""
    runs: List[List[object]] = []
    for rec in records:
        origin = [rec["commit"], rec.get("filename"), rec["boundary"]]
        line = int(str(rec["orig_line"]))
        if runs and runs[-1][:3] == origin and int(str(runs[-1][3])) + int(str(runs[-1][4])) == line:
            runs[-1][4] = int(str(runs[-1][4])) + 1
        else:
            runs.append(origin + [line, 1])
    return runs


def unpack(runs: Sequence[Sequence[object]], text: str) -> Optional[Records]:
    """The records ``pack`` was given, with the lines of ``text``; None if they do not fit."""
    lines = text.split("\n")
    if lines[-1] == "":
        lines.pop()
    records: Records = []
    for commit, filename, boundary, first, count in runs:
        for n in range(int(str(count))):
            rec: Record = {"commit": commit, "orig_line": int(str(first)) + n, "boundary": boundary}
            if filename is not None:
                rec["filename"] = filename
            records.append(rec)
    if len(records) != len(lines):
        return None
    for rec, line in zip(records, lines):
        rec["text"] = line
    return records


class BlameCache:
    """The cache of one run: ``reused`` holds the records of the files not to blame."""

    def __init__(
        self, repo: str, rev: str, files: Sequence[str], roots: Sequence[str], allowlist: str,
        jobs: int, fresh: bool = False,
    ) -> None:
        self.reused: Dict[str, Records] = {}
        self.note = ""
        self._files = len(files)
        self._entries: Dict[str, object] = {}
        self._keys: Dict[str, Tuple[str, str]] = {}
        self.off = why_off(repo)
        if self.off:
            return
        self._path = os.path.join(pc.git(repo, "rev-parse", "--absolute-git-dir").strip(), CACHE_FILE)
        self._context = context(repo, rev, roots, allowlist)
        self._day = today()
        blobs = {path: sha for sha, path in pc.ls_tree(repo, rev)}
        known = [p for p in files if p in blobs]
        commits = last_commits(repo, rev, known, jobs)
        self._keys = {p: (blobs[p], commits[p]) for p in known if commits[p]}
        self.full = "--no-cache" if fresh else self._load()
        if not self.full:
            self._reuse(repo)

    def _load(self) -> str:
        """Read the cache file; return why this is a full run, or '' if entries may be used."""
        if not os.path.exists(self._path):
            return "no cache yet"
        try:
            with open(self._path, encoding="utf-8") as fh:
                data = json.load(fh)
            if data["format"] != FORMAT or not isinstance(data["entries"], dict):
                return "the cache is unreadable"
            if data["day"] != self._day:
                return "the first run today"
            if data["context"] != self._context:
                return "the lists, the scripts or git changed"
        except (OSError, ValueError, KeyError, TypeError):
            return "the cache is unreadable"
        self._entries = data["entries"]
        return ""

    def _seal(self, path: str, runs: object) -> str:
        """Ties an entry to its key and context, so a damaged or misplaced one never fits."""
        return _digest([FORMAT, self._context, path, list(self._keys[path]), runs])

    def _reuse(self, repo: str) -> None:
        fits = {}
        for path in self._keys:
            entry = self._entries.get(path)
            if isinstance(entry, dict) and entry.get("seal") == self._seal(path, entry.get("runs")):
                fits[path] = entry["runs"]
        texts = pc.read_blobs(repo, [self._keys[p][0] for p in fits])
        for path, runs in fits.items():
            blob = texts.get(self._keys[path][0])
            records = None if blob is None else unpack(runs, blob.decode("utf-8", "replace"))
            if records is not None:
                self.reused[path] = records

    def in_order(
        self, files: Sequence[str], blamed: Iterator[Tuple[str, Records]]
    ) -> Iterator[Tuple[str, Records]]:
        """(path, records) for every file, in order; ``blamed`` yields those not reused."""
        for path in files:
            if path in self.reused:
                yield path, self.reused.pop(path)
            else:
                yield next(blamed)

    def passed(self, path: str, records: Records) -> None:
        """Keep the origins of a file that passed."""
        if not self.off and path in self._keys:
            runs = pack(records)
            self._entries[path] = {"runs": runs, "seal": self._seal(path, runs)}

    def failed(self, path: str) -> None:
        self._entries.pop(path, None)

    def describe(self) -> str:
        """The line the gate prints; call it before the records are used up."""
        if self.off:
            return "cache off (%s); all %d file(s) blamed" % (self.off, self._files)
        if self.full:
            return "full run (%s); all %d file(s) blamed" % (self.full, self._files)
        return "cache: reused the origins of %d of %d file(s), blamed %d" % (
            len(self.reused), self._files, self._files - len(self.reused)
        )

    def save(self) -> None:
        """Write the cache in one step. A failure costs the next run time, not its verdict."""
        if self.off:
            return
        data = {"format": FORMAT, "day": self._day, "context": self._context, "entries": self._entries}
        tmp = None
        try:
            fd, tmp = tempfile.mkstemp(prefix=CACHE_FILE + ".", dir=os.path.dirname(self._path))
            with os.fdopen(fd, "w", encoding="utf-8") as fh:
                json.dump(data, fh, separators=(",", ":"))
            os.replace(tmp, self._path)
        except OSError as exc:
            pc.eprint("blame: note: the cache was not written (%s)" % exc)
            if tmp and os.path.exists(tmp):
                os.unlink(tmp)
