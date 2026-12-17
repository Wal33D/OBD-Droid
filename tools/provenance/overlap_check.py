#!/usr/bin/env python3
"""Overlap gate (docs/rewrite/PLAN.md section 3.8).

Compares every file in the new packages (and, with --integrator or --extra-files, the
files an integrator branch adds elsewhere) with AndrOBD (at 02871bfe and master) and with
the files listed in docs/rewrite/derived-paths.txt at the merge base. A file fails when
3 or more of its distinct normalised lines of at least 14 characters also appear in the
reference text, not counting lines on boilerplate-allowlist.txt or one-line idioms
(provenance_common.IDIOMS: ``this.x = x;``, catch clauses, ``return x;``, bare field
declarations, null and flag checks, argument-free calls and signatures, simple
annotations and asserts, and so on; --count-idioms counts them).

Derived files can take lines from the new packages: integrators write the legacybridge
glue and the call sites in derived files against the clean API, so they repeat the new
packages' own vocabulary (obd-7uu). Two rules keep that vocabulary from counting:

- The legacybridge glue is not reference text. It holds only type conversion and event
  forwarding written by integrators (PLAN.md 5.3); any AndrOBD or old-engine text in it
  is matched at its source, which stays in the reference. It stays in derived-paths.txt
  (never opened by clean implementers; the blame gate still traces lines to it).
  --include-glue compares it too.
- A match whose only source is a derived file (not AndrOBD) is set aside when the line
  was written before any derived file held it: ``git blame -w`` names the commit that
  wrote the line in the checked file, and if that commit is in the target branch and the
  derived files at its parent do not hold the line, the clean code cannot have taken it
  from them. A line written on the branch, or blamed on a boundary, still counts.
  --count-later-derived counts them all.

With --changed-only the gate checks only the lines the branch added since the merge
base, in the files it changed: lines that were already in a file were gated when they
landed. A file added by the branch, or moved into the new packages from elsewhere, is
checked whole.

AndrOBD is mirrored into a cache outside the worktree ($OBDDROID_ANDROBD_CACHE, default
~/.cache/obddroid-provenance/AndrOBD.git). Upstream and derived text are read into
memory only. The default output is file names and counts; --show prints the matching
lines, for reviewers only.

Exit codes: 0 pass, 1 overlap found, 2 the gate could not run.
"""

from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
from typing import Dict, List, Optional, Sequence, Set, Tuple

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import path_check  # noqa: E402
import provenance_common as pc  # noqa: E402

UPSTREAM_URL = "https://github.com/fr3ts0n/AndrOBD"
UPSTREAM_REFS = ("02871bfe", "master")
CACHE_ENV = "OBDDROID_ANDROBD_CACHE"
DEFAULT_CACHE = os.path.join("~", ".cache", "obddroid-provenance", "AndrOBD.git")

Reference = Dict[str, Tuple[str, str]]  # normalised line -> (source label, path)


def cache_path(arg: Optional[str]) -> str:
    raw = arg or os.environ.get(CACHE_ENV) or DEFAULT_CACHE
    return os.path.abspath(os.path.expanduser(raw))


def ensure_upstream(cache: str, url: str, refs: Sequence[str], refresh: bool, offline: bool) -> Dict[str, str]:
    """Make sure every ref resolves in the mirror; return ref -> commit sha."""
    if not os.path.isdir(cache):
        if offline:
            raise pc.GateError("no upstream cache at %s and --offline was given" % cache)
        os.makedirs(os.path.dirname(cache), exist_ok=True)
        pc.eprint("overlap: mirroring %s into %s" % (url, cache))
        proc = subprocess.run(["git", "clone", "--mirror", "--quiet", url, cache])
        if proc.returncode != 0:
            raise pc.GateError("could not clone %s" % url)
    elif refresh and not offline:
        proc = subprocess.run(["git", "-C", cache, "fetch", "--quiet", "--prune", "origin"])
        if proc.returncode != 0:
            pc.eprint("overlap: warning: fetch from %s failed; using the cached refs" % url)

    resolved = {}
    missing = []
    for ref in refs:
        sha = pc.resolve_commit(cache, ref)
        if sha is None:
            missing.append(ref)
        else:
            resolved[ref] = sha
    if missing and not offline and not refresh:
        subprocess.run(["git", "-C", cache, "fetch", "--quiet", "--prune", "origin"])
        for ref in list(missing):
            sha = pc.resolve_commit(cache, ref)
            if sha is not None:
                resolved[ref] = sha
                missing.remove(ref)
    if missing:
        raise pc.GateError("upstream ref(s) %s not found in %s" % (", ".join(missing), cache))
    return resolved


def add_reference(ref: Reference, label: str, path: str, text: str) -> None:
    for line in pc.normalise_text(text, path):
        ref.setdefault(line, (label, path))


def upstream_reference(ref: Reference, cache: str, resolved: Dict[str, str]) -> int:
    count = 0
    for name, sha in resolved.items():
        entries = [(b, p) for b, p in pc.ls_tree(cache, sha) if pc.is_text_path(p)]
        blobs = pc.read_blobs(cache, [b for b, _ in entries])
        for blob_sha, path in entries:
            text = pc.decode(blobs.get(blob_sha, b""))
            if text is not None:
                add_reference(ref, "upstream@%s" % name, path, text)
                count += 1
    return count


def derived_reference(
    ref: Reference, repo: str, base_sha: str, derived: Optional[List[str]] = None, glue: bool = False
) -> int:
    """Add the derived files at ``base_sha`` (the list at ``base_sha`` unless given).

    The legacybridge glue is left out unless ``glue`` is set.
    """
    if derived is None:
        derived = pc.derived_paths_at(repo, base_sha)
    if not derived:
        return 0
    entries = [
        (b, p)
        for b, p in pc.ls_tree(repo, base_sha)
        if pc.matches_any(p, derived) and (glue or not pc.is_glue_path(p))
    ]
    blobs = pc.read_blobs(repo, [b for b, _ in entries])
    count = 0
    for blob_sha, path in entries:
        text = pc.decode(blobs.get(blob_sha, b""))
        if text is not None:
            add_reference(ref, "derived@merge-base", path, text)
            count += 1
    return count


def blame_commits(repo: str, rev: str, path: str) -> Dict[int, Optional[str]]:
    """Line number -> the commit that wrote it (``git blame -w``); None on a shallow boundary.

    No -C: a line copied from another file must be dated by the copy, not by its source.
    """
    out = pc.git(repo, "blame", "-w", "--line-porcelain", rev, "--", path)
    result: Dict[int, Optional[str]] = {}
    sha = ""
    line_no = 0
    boundary = False
    for line in out.split("\n"):
        if line.startswith("\t"):
            result[line_no] = None if boundary else sha
            continue
        parts = line.split(" ")
        if len(parts) >= 3 and len(parts[0]) == 40 and all(c in "0123456789abcdef" for c in parts[0]):
            sha, line_no, boundary = parts[0], int(parts[2]), False
        elif line == "boundary":
            boundary = True
    return result


class History:
    """Answers: did the derived files hold a line before the checked code wrote it?"""

    def __init__(self, repo: str, base_sha: str, derived: List[str], glue: bool = False):
        self.repo = repo
        self.base_sha = base_sha
        self.derived = derived
        self.glue = glue
        self._in_base: Dict[str, bool] = {}
        self._before: Dict[str, Set[str]] = {}

    def in_base(self, sha: str) -> bool:
        if sha not in self._in_base:
            self._in_base[sha] = pc.git_ok(self.repo, "merge-base", "--is-ancestor", sha, self.base_sha)
        return self._in_base[sha]

    def derived_before(self, sha: str) -> Set[str]:
        """Normalised lines of the derived files at the parent of ``sha``."""
        if sha not in self._before:
            lines: Set[str] = set()
            parent = pc.resolve_commit(self.repo, sha + "^")
            if parent is not None:
                ref: Reference = {}
                derived_reference(ref, self.repo, parent, self.derived, self.glue)
                lines = set(ref)
            self._before[sha] = lines
        return self._before[sha]

    def came_later(self, line: str, commits: List[Optional[str]]) -> bool:
        """True if every occurrence was written in the target branch before a derived file held it."""
        for sha in commits:
            if sha is None or not self.in_base(sha) or line in self.derived_before(sha):
                return False
        return bool(commits)


def set_aside_later_derived(
    repo: str,
    rev_sha: str,
    results: List[Tuple[str, List[str], bool]],
    files: List[Tuple[str, str]],
    derived_only: Set[str],
    history: History,
    min_lines: int,
) -> Tuple[List[Tuple[str, List[str], bool]], int]:
    """Drop derived-only matches the new packages wrote first; return (results, lines dropped)."""
    blobs = pc.read_blobs(repo, [b for b, p in files])
    by_path = dict((p, b) for b, p in files)
    kept_results = []
    dropped = 0
    for path, hits, _ in results:
        candidates = [h for h in hits if h in derived_only]
        later: Set[str] = set()
        if candidates:
            text = pc.decode(blobs.get(by_path[path], b"")) or ""
            commits = blame_commits(repo, rev_sha, path)
            where: Dict[str, List[Optional[str]]] = {}
            for lineno, norm in pc.normalise_numbered(text, path):
                if norm in candidates:
                    where.setdefault(norm, []).append(commits.get(lineno))
            later = set(h for h in candidates if history.came_later(h, where.get(h, [])))
        kept = [h for h in hits if h not in later]
        dropped += len(later)
        if kept:
            kept_results.append((path, kept, len(kept) >= min_lines))
    return kept_results, dropped


_HUNK = re.compile(r"^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@")


def added_lines(repo: str, base_sha: str, rev_sha: str, roots: Sequence[str]) -> Dict[str, Optional[Set[int]]]:
    """Lines added between base and rev, by path at rev.

    The value is None when the whole file is new to the new packages (added, or renamed
    or copied from a path outside them); otherwise the set of added line numbers.
    """
    out = pc.git(
        repo, "diff", "--name-status", "-z", "-M", "--diff-filter=ACMR", base_sha, rev_sha
    )
    fields = out.split("\0")
    result: Dict[str, Optional[Set[int]]] = {}
    i = 0
    while i < len(fields) and fields[i]:
        status = fields[i]
        if status[0] in "RC":
            old, new = fields[i + 1], fields[i + 2]
            i += 3
        else:
            old = new = fields[i + 1]
            i += 2
        if status[0] == "A" or not pc.matches_any(old, roots):
            result[new] = None
            continue
        diff = pc.git(
            repo, "diff", "-U0", "--no-color", "--no-ext-diff",
            "%s:%s" % (base_sha, old), "%s:%s" % (rev_sha, new),
        )
        nums: Set[int] = set()
        for line in diff.splitlines():
            m = _HUNK.match(line)
            if m:
                start = int(m.group(1))
                count = 1 if m.group(2) is None else int(m.group(2))
                nums.update(range(start, start + count))
        result[new] = nums
    return result


def check_files(
    repo: str,
    rev: str,
    files: List[Tuple[str, str]],
    ref: Reference,
    allow: Set[str],
    min_lines: int,
    only: Optional[Dict[str, Optional[Set[int]]]] = None,
    idioms: bool = True,
) -> List[Tuple[str, List[str], bool]]:
    """Return (path, matching lines, failed) for every file with at least one match.

    ``only`` limits a file to the given line numbers (None: the whole file).
    """
    blobs = pc.read_blobs(repo, [b for b, _ in files])
    results = []
    for blob_sha, path in sorted(files, key=lambda e: e[1]):
        text = pc.decode(blobs.get(blob_sha, b""))
        if text is None:
            continue
        seen: Set[str] = set()
        hits: List[str] = []
        wanted = only.get(path) if only is not None else None
        for lineno, line in pc.normalise_numbered(text, path):
            if wanted is not None and lineno not in wanted:
                continue
            if line in seen:
                continue
            seen.add(line)
            if line in ref and not pc.is_boilerplate(line, allow, idioms):
                hits.append(line)
        if hits:
            results.append((path, hits, len(hits) >= min_lines))
    return results


def main(argv: Optional[Sequence[str]] = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--repo", default=".", help="repository to check (default: current directory)")
    ap.add_argument("--rev", default="HEAD", help="revision whose new-package files are checked")
    ap.add_argument("--base", default="origin/main", help="target branch; derived files are read at merge-base(rev, base)")
    ap.add_argument("--changed-only", action="store_true", help="check only the lines added since the merge base")
    ap.add_argument("--show", action="store_true", help="print the matching lines (reviewers only)")
    ap.add_argument("--cache", help="upstream mirror path (default: $%s or %s)" % (CACHE_ENV, DEFAULT_CACHE))
    ap.add_argument("--upstream-url", default=UPSTREAM_URL)
    ap.add_argument("--upstream-ref", action="append", help="upstream ref to compare (repeatable; default 02871bfe and master)")
    ap.add_argument("--no-upstream", action="store_true", help="compare with the derived files only")
    ap.add_argument("--refresh", action="store_true", help="fetch the upstream mirror before comparing")
    ap.add_argument("--offline", action="store_true", help="never touch the network; fail if the cache lacks a ref")
    ap.add_argument("--min-lines", type=int, default=3, help="matching lines that fail a file (default 3)")
    ap.add_argument("--allowlist", default=pc.ALLOWLIST_FILE, help="boilerplate allowlist file")
    ap.add_argument("--count-idioms", action="store_true", help="also count one-line idioms (this.x = x;, catch clauses, ...)")
    ap.add_argument(
        "--include-glue", action="store_true",
        help="also compare with the legacybridge glue (integrator text written against the new packages)",
    )
    ap.add_argument(
        "--count-later-derived", action="store_true",
        help="also count derived-file lines the new packages wrote before any derived file held them",
    )
    ap.add_argument("--roots", help="file listing the new-package roots (default tools/provenance/new-packages.txt at --rev)")
    path_check.add_extra_arguments(ap)
    args = ap.parse_args(argv)

    try:
        repo = pc.repo_root(args.repo)
        rev_sha = pc.resolve_commit(repo, args.rev)
        if rev_sha is None:
            raise pc.GateError("revision %r not found" % args.rev)
        base_sha = pc.merge_base(repo, rev_sha, args.base)
        roots = pc.new_package_roots(repo, rev_sha, args.roots)

        only: Optional[Dict[str, Optional[Set[int]]]] = None
        extra = set(path_check.extra_files(repo, base_sha, rev_sha, args))
        files = [
            (b, p)
            for b, p in pc.ls_tree(repo, rev_sha)
            if (pc.matches_any(p, roots) or p in extra) and pc.is_text_path(p)
        ]
        if args.changed_only:
            only = added_lines(repo, base_sha, rev_sha, roots)
            files = [(b, p) for b, p in files if p in only]

        derived = pc.derived_paths_at(repo, base_sha)
        ref: Reference = {}
        n_derived = derived_reference(ref, repo, base_sha, derived, args.include_glue)
        upstream_ref: Reference = {}
        n_upstream = 0
        if not args.no_upstream:
            cache = cache_path(args.cache)
            if pc.is_inside(cache, repo):
                raise pc.GateError(
                    "upstream cache %s is inside the worktree; upstream text must never be "
                    "stored in the repository. Point %s outside it." % (cache, CACHE_ENV)
                )
            refs = args.upstream_ref or list(UPSTREAM_REFS)
            resolved = ensure_upstream(cache, args.upstream_url, refs, args.refresh, args.offline)
            n_upstream = upstream_reference(upstream_ref, cache, resolved)
        derived_only = set(ref) - set(upstream_ref)
        for line, source in upstream_ref.items():
            ref.setdefault(line, source)

        allow = pc.load_allowlist(args.allowlist)
        results = check_files(
            repo, rev_sha, files, ref, allow, args.min_lines, only, not args.count_idioms
        )
        set_aside = 0
        if not args.count_later_derived:
            results, set_aside = set_aside_later_derived(
                repo, rev_sha, results, files, derived_only,
                History(repo, base_sha, derived, args.include_glue), args.min_lines,
            )
    except pc.GateError as exc:
        pc.eprint("overlap: ERROR: %s" % exc)
        return pc.EXIT_ERROR

    scope = "added lines of " if only is not None else ""
    print(
        "overlap: %s%d file(s) checked (%d integrator-added or extra) against %d upstream "
        "and %d derived file(s)%s; merge base %s"
        % (
            scope, len(files), len(extra), n_upstream, n_derived,
            "" if args.include_glue else " (legacybridge glue left out)", base_sha[:10],
        )
    )
    if set_aside:
        print(
            "overlap: %d derived-file match(es) set aside: the new packages wrote the line "
            "before any derived file held it (--count-later-derived counts them)" % set_aside
        )
    failed = 0
    for path, hits, bad in results:
        verdict = "FAIL" if bad else "ok  "
        print("%s %s: %d matching line(s)" % (verdict, path, len(hits)))
        failed += bad
        if args.show:
            for line in hits:
                label, src = ref[line]
                print("        %s  [%s %s]" % (line, label, src))
    if failed:
        print("overlap: FAIL (%d file(s) with %d or more matching lines)" % (failed, args.min_lines))
        return pc.EXIT_FAIL
    print("overlap: PASS")
    return pc.EXIT_PASS


if __name__ == "__main__":
    sys.exit(main())
