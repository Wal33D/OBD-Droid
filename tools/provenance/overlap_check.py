#!/usr/bin/env python3
"""Overlap gate (docs/rewrite/PLAN.md section 3.8).

Compares every file in the new packages with AndrOBD (at 02871bfe and master) and with
the files listed in docs/rewrite/derived-paths.txt at the merge base. A file fails when
3 or more of its distinct normalised lines of at least 14 characters also appear in the
reference text, not counting lines on boilerplate-allowlist.txt.

AndrOBD is mirrored into a cache outside the worktree ($OBDDROID_ANDROBD_CACHE, default
~/.cache/obddroid-provenance/AndrOBD.git). Upstream and derived text are read into
memory only. The default output is file names and counts; --show prints the matching
lines, for reviewers only.

Exit codes: 0 pass, 1 overlap found, 2 the gate could not run.
"""

from __future__ import annotations

import argparse
import os
import subprocess
import sys
from typing import Dict, List, Optional, Sequence, Set, Tuple

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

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


def derived_reference(ref: Reference, repo: str, base_sha: str) -> int:
    derived = pc.derived_paths_at(repo, base_sha)
    if not derived:
        return 0
    entries = [(b, p) for b, p in pc.ls_tree(repo, base_sha) if pc.matches_any(p, derived)]
    blobs = pc.read_blobs(repo, [b for b, _ in entries])
    count = 0
    for blob_sha, path in entries:
        text = pc.decode(blobs.get(blob_sha, b""))
        if text is not None:
            add_reference(ref, "derived@merge-base", path, text)
            count += 1
    return count


def check_files(
    repo: str,
    rev: str,
    files: List[Tuple[str, str]],
    ref: Reference,
    allow: Set[str],
    min_lines: int,
) -> List[Tuple[str, List[str], bool]]:
    """Return (path, matching lines, failed) for every file with at least one match."""
    blobs = pc.read_blobs(repo, [b for b, _ in files])
    results = []
    for blob_sha, path in sorted(files, key=lambda e: e[1]):
        text = pc.decode(blobs.get(blob_sha, b""))
        if text is None:
            continue
        seen: Set[str] = set()
        hits: List[str] = []
        for line in pc.normalise_text(text, path):
            if line in seen:
                continue
            seen.add(line)
            if line in ref and line not in allow:
                hits.append(line)
        if hits:
            results.append((path, hits, len(hits) >= min_lines))
    return results


def main(argv: Optional[Sequence[str]] = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--repo", default=".", help="repository to check (default: current directory)")
    ap.add_argument("--rev", default="HEAD", help="revision whose new-package files are checked")
    ap.add_argument("--base", default="origin/main", help="target branch; derived files are read at merge-base(rev, base)")
    ap.add_argument("--changed-only", action="store_true", help="check only files changed since the merge base")
    ap.add_argument("--show", action="store_true", help="print the matching lines (reviewers only)")
    ap.add_argument("--cache", help="upstream mirror path (default: $%s or %s)" % (CACHE_ENV, DEFAULT_CACHE))
    ap.add_argument("--upstream-url", default=UPSTREAM_URL)
    ap.add_argument("--upstream-ref", action="append", help="upstream ref to compare (repeatable; default 02871bfe and master)")
    ap.add_argument("--no-upstream", action="store_true", help="compare with the derived files only")
    ap.add_argument("--refresh", action="store_true", help="fetch the upstream mirror before comparing")
    ap.add_argument("--offline", action="store_true", help="never touch the network; fail if the cache lacks a ref")
    ap.add_argument("--min-lines", type=int, default=3, help="matching lines that fail a file (default 3)")
    ap.add_argument("--allowlist", default=pc.ALLOWLIST_FILE, help="boilerplate allowlist file")
    ap.add_argument("--roots", help="file listing the new-package roots (default tools/provenance/new-packages.txt at --rev)")
    args = ap.parse_args(argv)

    try:
        repo = pc.repo_root(args.repo)
        rev_sha = pc.resolve_commit(repo, args.rev)
        if rev_sha is None:
            raise pc.GateError("revision %r not found" % args.rev)
        base_sha = pc.merge_base(repo, rev_sha, args.base)
        roots = pc.new_package_roots(repo, rev_sha, args.roots)

        files = [(b, p) for b, p in pc.files_under(repo, rev_sha, roots) if pc.is_text_path(p)]
        if args.changed_only:
            changed = set(
                pc.git(repo, "diff", "--name-only", "--diff-filter=ACMR", base_sha, rev_sha).splitlines()
            )
            files = [(b, p) for b, p in files if p in changed]

        ref: Reference = {}
        n_derived = derived_reference(ref, repo, base_sha)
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
            n_upstream = upstream_reference(ref, cache, resolved)

        allow = pc.load_allowlist(args.allowlist)
        results = check_files(repo, rev_sha, files, ref, allow, args.min_lines)
    except pc.GateError as exc:
        pc.eprint("overlap: ERROR: %s" % exc)
        return pc.EXIT_ERROR

    print(
        "overlap: %d file(s) checked against %d upstream and %d derived file(s); merge base %s"
        % (len(files), n_upstream, n_derived, base_sha[:10])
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
