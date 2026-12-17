#!/usr/bin/env python3
"""Blame gate (docs/rewrite/PLAN.md section 3.8).

Runs ``git blame -w -C -C -M`` over every file in the new packages, and with
--integrator or --extra-files over the files an integrator branch adds elsewhere
(path_check.py ADDED lines; --base names the target branch). A line fails when
git traces it to:

- a path that docs/rewrite/derived-paths.txt lists, in any version of that file, or
  any earlier name of such a path (``git log --follow``);
- the fork commit f104466 or the re-import commit e094e2a.

Lines that carry no expression are not counted, because ``-C -C`` attributes such a
line to whichever older file first held it: blank lines, ``package`` and ``import``
lines, brace-only lines, bare ``return``/``break``/``continue``, lines under 14
characters, lines on boilerplate-allowlist.txt, and one-line idioms such as
``this.x = x;`` or a catch clause (provenance_common.IDIOMS). These are the lines the overlap
gate drops (provenance_common.normalise_line), except that a comment is still counted:
blame traces a copied comment as surely as copied code. ``--all-lines`` counts every
line.

In res XML, layout idioms are not counted either (obd-i33, the overlap gate's obd-1oo
rule): ``-C -C`` gives a generic attribute line to whichever older layout held it first.
provenance_common.is_xml_idiom decides, with the vocabulary the overlap gate builds at
merge-base(rev, --base) (overlap_check.build_vocabulary), AndrOBD's declarations
included when the upstream mirror is cached. Lines naming ids, strings, layouts or
views that only derived files declare still count. Without --base in the history the
vocabulary cannot be built and XML idioms count. ``--count-idioms`` counts them.

Blame needs history. In a shallow clone every line older than the shallow boundary is
blamed on the boundary commit, so the gate cannot tell where it came from: such lines
are reported as unverifiable and the gate exits 2. Run ``git fetch --unshallow`` first.

Exit codes: 0 pass, 1 a line traces to derived code, 2 the gate could not run.
"""

from __future__ import annotations

import argparse
import os
import sys
from typing import Dict, List, Optional, Sequence, Set, Tuple

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import overlap_check  # noqa: E402
import path_check  # noqa: E402
import provenance_common as pc  # noqa: E402

FORBIDDEN_COMMITS = ("f104466", "e094e2a")


def derived_history(repo: str, rev: str) -> Tuple[List[str], Set[str]]:
    """Union of derived-paths.txt over its history, and the earlier names of its files.

    Returns (entries, former names). Entries keep directory and glob forms; former
    names are exact paths found with ``git log --follow``.
    """
    entries: List[str] = []
    seen: Set[str] = set()
    versions = pc.git(repo, "log", "--format=%H", rev, "--", pc.DERIVED_PATHS_FILE).split()
    for sha in versions or [rev]:
        for entry in pc.derived_paths_at(repo, sha):
            if entry not in seen:
                seen.add(entry)
                entries.append(entry)
    former: Set[str] = set()
    for entry in entries:
        if entry.endswith("/") or any(ch in entry for ch in "*?["):
            continue
        out = pc.git(
            repo, "log", "--follow", "--name-only", "--format=", rev, "--", entry, check=False
        )
        former.update(line for line in out.splitlines() if line.strip())
    former.difference_update(entries)
    return entries, former


def blame_file(repo: str, rev: str, path: str) -> List[Dict[str, object]]:
    """Return one record per line: commit, origin path, original line number, boundary, text."""
    out = pc.git(repo, "blame", "-w", "-C", "-C", "-M", "--line-porcelain", rev, "--", path)
    records: List[Dict[str, object]] = []
    cur: Dict[str, object] = {}
    for line in out.split("\n"):
        if not line:
            continue
        if line.startswith("\t"):
            cur["text"] = line[1:]
            records.append(cur)
            cur = {}
            continue
        if not cur:
            parts = line.split(" ")
            cur = {"commit": parts[0], "orig_line": int(parts[1]), "boundary": False}
            continue
        key, _, value = line.partition(" ")
        if key == "filename":
            cur["filename"] = value
        elif key == "boundary":
            cur["boundary"] = True
    return records


def counts(text: str, allow: Set[str]) -> bool:
    """True if a blamed line carries expression the gate must check."""
    norm = pc.normalise_line(text)
    return norm is not None and not pc.is_boilerplate(norm, allow)


def xml_vocabulary(
    repo: str, rev_sha: str, args: argparse.Namespace
) -> Tuple[Optional[pc.Vocabulary], str]:
    """The overlap gate's vocabulary at merge-base(rev, --base), and a note for the report.

    Returns (None, reason) when --base is not in this history: XML idioms then count.
    AndrOBD's declarations come from the upstream mirror if it is cached (never fetched
    here); without it a custom view only AndrOBD declares passes as vocabulary.
    """
    if pc.resolve_commit(repo, args.base) is None:
        return None, "base %s not found, so XML layout idioms count" % args.base
    base_sha = pc.merge_base(repo, rev_sha, args.base)
    declared: Set[str] = set()
    note = "XML vocabulary at merge base %s" % base_sha[:10]
    cache = overlap_check.cache_path(args.cache)
    if args.no_upstream:
        note += ", AndrOBD names not loaded (--no-upstream)"
    elif not os.path.isdir(cache) or pc.is_inside(cache, repo):
        note += ", AndrOBD names not loaded (no upstream mirror at %s)" % cache
    else:
        try:
            resolved = overlap_check.ensure_upstream(
                cache, overlap_check.UPSTREAM_URL, list(overlap_check.UPSTREAM_REFS), False, True
            )
        except pc.GateError as exc:
            note += ", AndrOBD names not loaded (%s)" % exc
        else:
            overlap_check.upstream_reference({}, cache, resolved, None, declared)
    return overlap_check.build_vocabulary(repo, base_sha, rev_sha, declared), note


def main(argv: Optional[Sequence[str]] = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--repo", default=".", help="repository to check (default: current directory)")
    ap.add_argument("--rev", default="HEAD", help="revision to blame (default HEAD)")
    ap.add_argument("--base", default="origin/main", help="target branch, for --integrator (default origin/main)")
    ap.add_argument("--show", action="store_true", help="print each failing line with its origin")
    ap.add_argument("--forbidden-commit", action="append", help="commit (prefix) whose lines fail (repeatable; default f104466 and e094e2a)")
    ap.add_argument("--roots", help="file listing the new-package roots (default tools/provenance/new-packages.txt at --rev)")
    ap.add_argument("--allowlist", default=pc.ALLOWLIST_FILE, help="boilerplate allowlist file")
    ap.add_argument("--all-lines", action="store_true", help="also count blank, import, package, brace-only, short, allowlisted and idiom lines")
    ap.add_argument("--count-idioms", action="store_true", help="also count res XML layout idioms (obd-i33)")
    ap.add_argument("--cache", help="AndrOBD mirror for the XML vocabulary (default as overlap_check.py; read only if present)")
    ap.add_argument("--no-upstream", action="store_true", help="build the XML vocabulary without AndrOBD's declarations")
    path_check.add_extra_arguments(ap)
    args = ap.parse_args(argv)

    try:
        repo = pc.repo_root(args.repo)
        rev_sha = pc.resolve_commit(repo, args.rev)
        if rev_sha is None:
            raise pc.GateError("revision %r not found" % args.rev)
        shallow = pc.is_shallow(repo)
        forbidden = [c.lower() for c in (args.forbidden_commit or FORBIDDEN_COMMITS)]
        absent = [c for c in forbidden if pc.resolve_commit(repo, c) is None]
        if absent and not shallow:
            pc.eprint(
                "blame: note: commit(s) %s are not in this history; lines cannot trace to them"
                % ", ".join(absent)
            )
        roots = pc.new_package_roots(repo, rev_sha, args.roots)
        entries, former = derived_history(repo, rev_sha)
        extra: List[str] = []
        if args.integrator or args.extra_files:
            base_sha = pc.merge_base(repo, rev_sha, args.base) if args.integrator else rev_sha
            extra = [p for p in path_check.extra_files(repo, base_sha, rev_sha, args) if pc.is_text_path(p)]
        files = sorted(set(p for _, p in pc.files_under(repo, rev_sha, roots)) | set(extra))
        allow = pc.load_allowlist(args.allowlist)
        vocab: Optional[pc.Vocabulary] = None
        vocab_note = ""
        if not (args.all_lines or args.count_idioms) and any(pc.is_res_xml(p) for p in files):
            vocab, vocab_note = xml_vocabulary(repo, rev_sha, args)

        bad: Dict[str, List[Tuple[int, Dict[str, object], str]]] = {}
        unverifiable: Dict[str, int] = {}
        skipped = 0
        skipped_xml = 0
        for path in files:
            xml = vocab is not None and pc.is_res_xml(path)
            for lineno, rec in enumerate(blame_file(repo, rev_sha, path), 1):
                text = str(rec.get("text", ""))
                if not args.all_lines and not counts(text, allow):
                    skipped += 1
                    continue
                if xml and pc.is_xml_idiom(str(pc.normalise_line(text)), vocab, path):
                    skipped_xml += 1
                    continue
                commit = str(rec["commit"])
                origin = str(rec.get("filename", path))
                reason = None
                if any(commit.startswith(c) for c in forbidden):
                    reason = "commit %s" % commit[:10]
                elif pc.matches_any(origin, entries) or origin in former:
                    reason = "derived path %s" % origin
                elif rec["boundary"] and shallow:
                    unverifiable[path] = unverifiable.get(path, 0) + 1
                if reason:
                    bad.setdefault(path, []).append((lineno, rec, reason))
    except pc.GateError as exc:
        pc.eprint("blame: ERROR: %s" % exc)
        return pc.EXIT_ERROR

    print(
        "blame: %d file(s) in the new packages or integrator-added (%d); %d derived path "
        "entries, %d earlier names; %d blank, import, boilerplate or idiom line(s) not counted"
        % (len(files), len(extra), len(entries), len(former), skipped)
    )
    if vocab_note:
        print("blame: %s" % vocab_note)
    if skipped_xml:
        print(
            "blame: %d res XML line(s) are layout idioms; not counted (--count-idioms counts them)"
            % skipped_xml
        )
    for path in sorted(bad):
        print("FAIL %s: %d line(s) trace to derived code" % (path, len(bad[path])))
        if args.show:
            for lineno, rec, reason in bad[path]:
                print("        %d (from %s line %s): %s" % (lineno, reason, rec["orig_line"], rec.get("text", "")))
    if bad:
        print("blame: FAIL (%d file(s))" % len(bad))
        return pc.EXIT_FAIL
    if unverifiable:
        for path in sorted(unverifiable):
            print("UNVERIFIED %s: %d line(s) blamed on the shallow boundary" % (path, unverifiable[path]))
        print("blame: ERROR: shallow clone; run 'git fetch --unshallow' and re-run")
        return pc.EXIT_ERROR
    print("blame: PASS")
    return pc.EXIT_PASS


if __name__ == "__main__":
    sys.exit(main())
