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

Derived lines that name an identifier only the new packages declare (declared under the
new-package roots, declared in no derived file, never named by AndrOBD) are left out of
the derived reference: they were written against the new code, such as legacybridge
glue or a derived activity's switch on a new enum (obd-pcy). --count-new-api keeps them.

Mayor's ruling on obd-7ba.14 (obd-1oo). In res/**/*.xml, closing tags, opening tags with
no attributes and attribute lines whose values are literals or references to resources
not declared only in derived files are layout idioms (--count-idioms counts them). In
Java and Kotlin, a line that matches only derived files (not AndrOBD) is not counted when
every name on it is API vocabulary: declared by a non-derived file at the merge base
other than the file itself, or declared by no derived and no AndrOBD file (an SDK name).
Prose string literals and lines with no name keep counting. --count-vocabulary counts
them.

With --changed-only the gate checks only the lines the branch added since the merge
base, in the files it changed: lines that were already in a file were gated when they
landed. A file added by the branch, or moved into the new packages from elsewhere, is
checked whole.

AndrOBD is mirrored into a cache outside the worktree ($OBDDROID_ANDROBD_CACHE, default
~/.cache/obddroid-provenance/AndrOBD.git). Upstream and derived text are read into
memory only. The default output is file names and counts; --show prints the matching
lines, for reviewers only.

If the derived list is missing or empty at the merge base (a --base older than the commit
that added it), there is nothing derived to compare with: the gate exits 2 (obd-96q).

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


def upstream_reference(
    ref: Reference,
    cache: str,
    resolved: Dict[str, str],
    names: Optional[Set[str]] = None,
    declared: Optional[Set[str]] = None,
) -> int:
    """Add the upstream lines to ``ref``; collect every identifier upstream names in ``names``.

    ``declared`` collects every name upstream declares, locals included (obd-1oo).
    """
    count = 0
    for name, sha in resolved.items():
        entries = [(b, p) for b, p in pc.ls_tree(cache, sha) if pc.is_text_path(p)]
        blobs = pc.read_blobs(cache, [b for b, _ in entries])
        for blob_sha, path in entries:
            text = pc.decode(blobs.get(blob_sha, b""))
            if text is not None:
                add_reference(ref, "upstream@%s" % name, path, text)
                if names is not None:
                    names.update(pc.identifiers(text))
                if declared is not None:
                    declared |= pc.declared_identifiers(text, path, locals_too=True, skip_overrides=True)
                count += 1
    return count


def require_derived_list(repo: str, base_sha: str) -> None:
    """Stop (exit 2) when the merge base has no derived list to compare with (obd-96q)."""
    if not pc.derived_paths_at(repo, base_sha):
        raise pc.GateError(
            "%s is missing or empty at merge base %s, so there is nothing derived to compare "
            "with; use a --base that has the list" % (pc.DERIVED_PATHS_FILE, base_sha[:10])
        )


def derived_texts(repo: str, base_sha: str) -> List[Tuple[str, str]]:
    """(path, text) of every derived file at the merge base."""
    derived = pc.derived_paths_at(repo, base_sha)
    if not derived:
        return []
    entries = [(b, p) for b, p in pc.ls_tree(repo, base_sha) if pc.matches_any(p, derived)]
    blobs = pc.read_blobs(repo, [b for b, _ in entries])
    out = []
    for blob_sha, path in entries:
        text = pc.decode(blobs.get(blob_sha, b""))
        if text is not None:
            out.append((path, text))
    return out


def new_api_names(
    repo: str,
    files: List[Tuple[str, str]],
    derived: List[Tuple[str, str]],
    upstream_names: Set[str],
) -> Set[str]:
    """Identifiers that only the new packages declare (obd-pcy).

    A name counts when a new-package file declares it (a type, enum constant, method or
    constant), no derived file declares it, and AndrOBD never names it. A derived line
    that names one was written against the new code, so it is not derived text.
    """
    blobs = pc.read_blobs(repo, [b for b, _ in files])
    declared: Set[str] = set()
    for blob_sha, path in files:
        text = pc.decode(blobs.get(blob_sha, b""))
        if text is not None:
            declared |= pc.declared_identifiers(text, path)
    for path, text in derived:
        declared -= pc.declared_identifiers(text, path)
    return declared - upstream_names


def renames(repo: str, base_sha: str, rev_sha: str) -> Dict[str, str]:
    """New path -> old path for every file renamed between base and rev."""
    out = pc.git(repo, "diff", "--name-status", "-z", "-M", "--diff-filter=R", base_sha, rev_sha)
    fields = out.split("\0")
    result = {}
    i = 0
    while i + 2 < len(fields) and fields[i]:
        result[fields[i + 2]] = fields[i + 1]
        i += 3
    return result


def build_vocabulary(
    repo: str, base_sha: str, rev_sha: str, upstream_declared: Set[str]
) -> pc.Vocabulary:
    """Declarations at the merge base, split into derived and non-derived files (obd-1oo)."""
    derived = pc.derived_paths_at(repo, base_sha)
    entries = pc.ls_tree(repo, base_sha)
    wanted = [
        (b, p) for b, p in entries
        if pc.extension(p) in pc.DECLARING_EXTENSIONS or pc.is_res_xml(p)
    ]
    blobs = pc.read_blobs(repo, [b for b, _ in wanted])
    vocab = pc.Vocabulary()
    vocab.aliases = renames(repo, base_sha, rev_sha)
    vocab.derived_names |= upstream_declared
    for blob_sha, path in entries:
        text = None
        if blob_sha in blobs:
            text = pc.decode(blobs[blob_sha])
        elif not pc.declared_resources(None, path):
            continue
        if pc.matches_any(path, derived):
            vocab.add_derived(text, path)
        else:
            vocab.add_non_derived(text, path)
    return vocab


def derived_reference(
    ref: Reference, derived: List[Tuple[str, str]], skip_names: Optional[Set[str]] = None
) -> int:
    """Add the derived lines to ``ref``, leaving out lines that name a ``skip_names`` entry.

    Returns the number of distinct lines left out.
    """
    skipped: Set[str] = set()
    for path, text in derived:
        for line in pc.normalise_text(text, path):
            if skip_names and not pc.line_identifiers(line).isdisjoint(skip_names):
                skipped.add(line)
                continue
            ref.setdefault(line, ("derived@merge-base", path))
    return len(skipped - set(ref))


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
    vocab: Optional[pc.Vocabulary] = None,
    upstream: Optional[Set[str]] = None,
    vocabulary: bool = True,
    skipped: Optional[Dict[str, int]] = None,
) -> List[Tuple[str, List[str], bool]]:
    """Return (path, matching lines, failed) for every file with at least one match.

    ``only`` limits a file to the given line numbers (None: the whole file). With
    ``vocab``, res XML layout idioms (when ``idioms``) and, in Java and Kotlin, lines
    that match only the derived files and name only API vocabulary (when
    ``vocabulary``; ``upstream`` holds the upstream lines) are not counted (obd-1oo).
    ``skipped`` collects how many lines each rule left out.
    """
    upstream = upstream or set()
    if skipped is None:
        skipped = {}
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
            if line not in ref or pc.is_boilerplate(line, allow, idioms):
                continue
            if vocab is not None:
                if idioms and pc.is_res_xml(path) and pc.is_xml_idiom(line, vocab, path):
                    skipped["xml"] = skipped.get("xml", 0) + 1
                    continue
                if (
                    vocabulary
                    and pc.extension(path) in pc.DECLARING_EXTENSIONS
                    and line not in upstream
                    and pc.is_api_vocabulary(line, vocab, path)
                ):
                    skipped["api"] = skipped.get("api", 0) + 1
                    continue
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
    ap.add_argument("--count-vocabulary", action="store_true", help="count derived-only matches that name only API vocabulary (obd-1oo)")
    ap.add_argument("--count-new-api", action="store_true", help="keep derived lines that name identifiers only the new packages declare")
    ap.add_argument("--roots", help="file listing the new-package roots (default tools/provenance/new-packages.txt at --rev)")
    path_check.add_extra_arguments(ap)
    args = ap.parse_args(argv)

    try:
        repo = pc.repo_root(args.repo)
        rev_sha = pc.resolve_commit(repo, args.rev)
        if rev_sha is None:
            raise pc.GateError("revision %r not found" % args.rev)
        base_sha = pc.merge_base(repo, rev_sha, args.base)
        require_derived_list(repo, base_sha)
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

        upstream: Reference = {}
        upstream_names: Set[str] = set()
        upstream_declared: Set[str] = set()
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
            n_upstream = upstream_reference(upstream, cache, resolved, upstream_names, upstream_declared)

        derived = derived_texts(repo, base_sha)
        n_derived = len(derived)
        skip_names: Set[str] = set()
        if not args.count_new_api:
            root_files = [(b, p) for b, p in pc.ls_tree(repo, rev_sha) if pc.matches_any(p, roots)]
            skip_names = new_api_names(repo, root_files, derived, upstream_names)
        ref: Reference = {}
        n_new_api = derived_reference(ref, derived, skip_names)
        for line, origin in upstream.items():
            ref.setdefault(line, origin)

        vocab = build_vocabulary(repo, base_sha, rev_sha, upstream_declared)
        allow = pc.load_allowlist(args.allowlist)
        skipped: Dict[str, int] = {}
        results = check_files(
            repo, rev_sha, files, ref, allow, args.min_lines, only, not args.count_idioms,
            vocab, set(upstream), not args.count_vocabulary, skipped,
        )
    except pc.GateError as exc:
        pc.eprint("overlap: ERROR: %s" % exc)
        return pc.EXIT_ERROR

    scope = "added lines of " if only is not None else ""
    print(
        "overlap: %s%d file(s) checked (%d integrator-added or extra) against %d upstream "
        "and %d derived file(s); merge base %s"
        % (scope, len(files), len(extra), n_upstream, n_derived, base_sha[:10])
    )
    if n_new_api:
        print(
            "overlap: %d derived line(s) name identifiers only the new packages declare; "
            "not counted (--count-new-api counts them)" % n_new_api
        )
    if skipped.get("xml"):
        print(
            "overlap: %d matching res XML line(s) are layout idioms; not counted "
            "(--count-idioms counts them)" % skipped["xml"]
        )
    if skipped.get("api"):
        print(
            "overlap: %d line(s) matching only derived files name only API vocabulary; "
            "not counted (--count-vocabulary counts them)" % skipped["api"]
        )
    failed = 0
    for path, hits, bad in results:
        verdict = "FAIL" if bad else "ok  "
        print("%s %s: %d matching line(s)" % (verdict, path, len(hits)))
        failed += bad
        if args.show:
            for line in hits:
                label, src = ref[line]
                also = ""
                if label.startswith("derived") and line in upstream:
                    also = " (also %s %s)" % upstream[line]
                print("        %s  [%s %s]%s" % (line, label, src, also))
    if failed:
        print("overlap: FAIL (%d file(s) with %d or more matching lines)" % (failed, args.min_lines))
        return pc.EXIT_FAIL
    print("overlap: PASS")
    return pc.EXIT_PASS


if __name__ == "__main__":
    sys.exit(main())
