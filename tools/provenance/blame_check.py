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

In Java and Kotlin, a line that traces to a derived path is not counted when it names
only API vocabulary (obd-2d1, the overlap gate's obd-1oo rule; mayor, 2026-12-24): every
name on it is declared by a non-derived file of OBD-Droid at merge-base(rev, --base)
other than the file under check, or is an SDK name (declared by no derived and no
AndrOBD file), and the rest is literals. ``-C -C`` traces a call to OBD-Droid's own
helper to a derived file as soon as a derived file makes the same call. Such a line is
the caller's vocabulary, not derived text. These keep counting:

- a line that traces to the fork or re-import commit;
- a line AndrOBD also holds (the overlap gate's comparison with AndrOBD);
- a line with a comment on it, a prose string literal, or no name at all;
- a line naming something only derived files declare. Here "derived files" also means
  the version of the derived file the line is traced to, so a declaration moved out of
  a derived file keeps counting after the derived file has lost it.

The rule needs AndrOBD's lines and names. If the upstream mirror is not cached (blame
never fetches it) or --base is not in the history, API vocabulary lines count;
``--no-upstream`` applies the rule without AndrOBD. Each file with such lines is
printed as ``NOT-COUNTED`` with its count. ``--count-vocabulary`` counts them.

If the derived list is missing or empty at the merge base, the vocabulary would take
every derived file for OBD-Droid's own, so the gate exits 2 instead (obd-96q).

Blame needs history. In a shallow clone every line older than the shallow boundary is
blamed on the boundary commit, so the gate cannot tell where it came from: such lines
are reported as unverifiable and the gate exits 2. Run ``git fetch --unshallow`` first.

``--jobs N`` (1 to 4, default 2) sets how many ``git blame`` processes run at once
(obd-51z). It changes only when they run: the lines are judged and printed one file at a
time, in path order, so every value gives the same output. ``--jobs 1`` blames each file
just before it is judged, with no threads.

Only one run on the machine blames at a time (blame_lock.py; mayor, 2026-12-25), with git
at nice 10. A run that finds another one blaming says so and waits; after 30 minutes it
exits 2. A run that has no file to blame does not wait.

A file that passed is not blamed again while its path, its blob, the last commit that
touched it, the lists and the scripts stay the same (obd-f8y, blame_cache.py): what git
said about it is read from a cache in the checkout's git directory, and its lines are
judged again. The output says how many files were reused. The first run of the day in a
checkout blames every file; so does ``--no-cache``, which a release needs.

Exit codes: 0 pass, 1 a line traces to derived code, 2 the gate could not run.
"""

from __future__ import annotations

import argparse
import os
import sys
from collections import deque
from concurrent.futures import ThreadPoolExecutor
from typing import Dict, Iterator, List, Optional, Sequence, Set, Tuple

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import blame_cache  # noqa: E402
import blame_lock  # noqa: E402
import overlap_check  # noqa: E402
import path_check  # noqa: E402
import provenance_common as pc  # noqa: E402

FORBIDDEN_COMMITS = ("f104466", "e094e2a")

# git blame processes at once: the default, and the most --jobs accepts (obd-51z, obd-f8y).
DEFAULT_JOBS = 2
MAX_JOBS = 4
# How far git blame's priority is lowered: the laptop is shared.
BLAME_NICE = 10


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
    out = pc.git(repo, "blame", "-w", "-C", "-C", "-M", "--line-porcelain", rev, "--", path, nice=BLAME_NICE)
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


def blame_files(
    repo: str, rev: str, paths: Sequence[str], jobs: int
) -> Iterator[Tuple[str, List[Dict[str, object]]]]:
    """Yield (path, blame_file records) in the order of ``paths``, ``jobs`` blames at a time.

    An error is raised at the file it belongs to, after the files before it, as in a
    serial run; closing the generator drops the blames that have not started.
    """
    if jobs == 1:
        for path in paths:
            yield path, blame_file(repo, rev, path)
        return
    pool = ThreadPoolExecutor(max_workers=jobs)
    try:
        pending = deque((path, pool.submit(blame_file, repo, rev, path)) for path in paths)
        while pending:
            path, future = pending.popleft()  # popped, so its records are freed once judged
            yield path, future.result()
    finally:
        pool.shutdown(wait=True, cancel_futures=True)


def counts(text: str, allow: Set[str]) -> bool:
    """True if a blamed line carries expression the gate must check."""
    norm = pc.normalise_line(text)
    return norm is not None and not pc.is_boilerplate(norm, allow)


def load_vocabulary(
    repo: str, rev_sha: str, args: argparse.Namespace
) -> Tuple[Optional[pc.Vocabulary], Optional[Set[str]], str]:
    """The overlap gate's vocabulary at merge-base(rev, --base), AndrOBD's lines, a note.

    Returns (None, None, reason) when --base is not in this history: XML idioms and API
    vocabulary lines then count. AndrOBD's declarations and normalised lines come from
    the upstream mirror if it is cached (never fetched here). Without it a custom view
    only AndrOBD declares passes as XML vocabulary, and the second value is None: the
    Java and Kotlin rule cannot tell which lines AndrOBD holds, so it is not applied.
    With --no-upstream the second value is an empty set and the rule is applied.
    Raises GateError when the derived list is missing or empty at the merge base.
    """
    if pc.resolve_commit(repo, args.base) is None:
        return None, None, (
            "base %s not found, so XML layout idioms and API vocabulary lines count" % args.base
        )
    base_sha = pc.merge_base(repo, rev_sha, args.base)
    overlap_check.require_derived_list(repo, base_sha)
    declared: Set[str] = set()
    upstream: Optional[Dict[str, Tuple[str, str]]] = None
    note = "vocabulary at merge base %s" % base_sha[:10]
    cache = overlap_check.cache_path(args.cache)
    missing = ""
    if args.no_upstream:
        upstream = {}
        note += ", AndrOBD names and lines not loaded (--no-upstream)"
    elif not os.path.isdir(cache) or pc.is_inside(cache, repo):
        missing = "no upstream mirror at %s" % cache
    else:
        try:
            resolved = overlap_check.ensure_upstream(
                cache, overlap_check.UPSTREAM_URL, list(overlap_check.UPSTREAM_REFS), False, True
            )
        except pc.GateError as exc:
            missing = str(exc)
        else:
            upstream = {}
            overlap_check.upstream_reference(upstream, cache, resolved, None, declared)
    if missing:
        note += ", AndrOBD names not loaded (%s), so API vocabulary lines count" % missing
    lines = None if upstream is None else set(upstream)
    return overlap_check.build_vocabulary(repo, base_sha, rev_sha, declared), lines, note


class VocabularyRule:
    """Decides whether a Java or Kotlin line traced to a derived path counts (obd-2d1).

    The overlap gate's API vocabulary rule (provenance_common.is_api_vocabulary), with
    two additions that blame's evidence allows: a line with a comment on it always
    counts, and the names the traced version of the derived file declares are derived
    names, whether or not a derived file still declares them at the merge base.
    """

    def __init__(self, repo: str, vocab: pc.Vocabulary, upstream_lines: Set[str]) -> None:
        self.repo = repo
        self.vocab = vocab
        self.upstream_lines = upstream_lines
        self._origins: Dict[Tuple[str, str], pc.Vocabulary] = {}

    def _vocab_for(self, commit: str, origin: str) -> pc.Vocabulary:
        key = (commit, origin)
        if key not in self._origins:
            text = pc.show_file(self.repo, commit, origin)
            names = set() if text is None else pc.declared_identifiers(
                text, origin, locals_too=True, skip_overrides=True
            )
            widened = pc.Vocabulary()
            widened.api = self.vocab.api
            widened.res = self.vocab.res
            widened.derived_res = self.vocab.derived_res
            widened.aliases = self.vocab.aliases
            widened.derived_names = self.vocab.derived_names | names
            self._origins[key] = widened
        return self._origins[key]

    def is_vocabulary(
        self, norm: str, code: Optional[str], path: str, commit: str, origin: str
    ) -> bool:
        """``norm``: the blamed line, normalised. ``code``: the same line of the file
        with comments stripped (None if nothing is left)."""
        if pc.extension(path) not in pc.DECLARING_EXTENSIONS:
            return False
        if code != norm or norm in self.upstream_lines:
            return False
        return pc.is_api_vocabulary(norm, self._vocab_for(commit, origin), path)


def add_jobs_argument(ap: argparse.ArgumentParser) -> None:
    """--jobs, shared with land_gate.py, which passes it on."""
    ap.add_argument(
        "--jobs",
        type=int,
        choices=range(1, MAX_JOBS + 1),
        default=DEFAULT_JOBS,
        help="git blame processes at once (default %d, at most %d; 1 is serial); the output is the same"
        % (DEFAULT_JOBS, MAX_JOBS),
    )


def add_cache_argument(ap: argparse.ArgumentParser) -> None:
    """--no-cache, shared with land_gate.py, which passes it on."""
    ap.add_argument(
        "--no-cache",
        action="store_true",
        help="blame every file again, reusing nothing, and start the cache again from the result (every release needs this)",
    )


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
    ap.add_argument("--count-vocabulary", action="store_true", help="also count Java and Kotlin lines that trace to a derived path and name only API vocabulary (obd-2d1)")
    ap.add_argument("--cache", help="AndrOBD mirror for the vocabulary (default as overlap_check.py; read only if present)")
    ap.add_argument("--no-upstream", action="store_true", help="build the vocabulary without AndrOBD's declarations and lines")
    add_jobs_argument(ap)
    add_cache_argument(ap)
    path_check.add_extra_arguments(ap)
    args = ap.parse_args(argv)

    lock = blame_lock.BlameLock()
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
        rule: Optional[VocabularyRule] = None
        want_xml = not (args.all_lines or args.count_idioms) and any(pc.is_res_xml(p) for p in files)
        want_api = not (args.all_lines or args.count_vocabulary) and any(
            pc.extension(p) in pc.DECLARING_EXTENSIONS for p in files
        )
        if want_xml or want_api:
            vocab, upstream_lines, vocab_note = load_vocabulary(repo, rev_sha, args)
            if want_api and vocab is not None and upstream_lines is not None:
                rule = VocabularyRule(repo, vocab, upstream_lines)
            if not want_xml:
                vocab = None

        bad: Dict[str, List[Tuple[int, Dict[str, object], str]]] = {}
        spared: Dict[str, List[Tuple[int, Dict[str, object], str]]] = {}
        unverifiable: Dict[str, int] = {}
        skipped = 0
        skipped_xml = 0
        cache = blame_cache.BlameCache(
            repo, rev_sha, files, roots, args.allowlist, args.jobs, fresh=args.no_cache
        )
        cache_note = cache.describe()
        to_blame = [p for p in files if p not in cache.reused]
        if to_blame:
            lock.acquire(repo)
        for path, records in cache.in_order(files, blame_files(repo, rev_sha, to_blame, args.jobs)):
            xml = vocab is not None and pc.is_res_xml(path)
            code_lines: Optional[Dict[int, str]] = None
            for lineno, rec in enumerate(records, 1):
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
                    if rule is not None:
                        if code_lines is None:
                            whole = "\n".join(str(r.get("text", "")) for r in records)
                            code_lines = dict(pc.normalise_numbered(whole, path))
                        norm = pc.normalise_line(text)
                        if norm is not None and rule.is_vocabulary(
                            norm, code_lines.get(lineno), path, commit, origin
                        ):
                            spared.setdefault(path, []).append((lineno, rec, reason))
                            continue
                elif rec["boundary"] and shallow:
                    unverifiable[path] = unverifiable.get(path, 0) + 1
                if reason:
                    bad.setdefault(path, []).append((lineno, rec, reason))
            if path in bad or path in unverifiable:
                cache.failed(path)
            else:
                cache.passed(path, records)
        cache.save()
    except pc.GateError as exc:
        pc.eprint("blame: ERROR: %s" % exc)
        return pc.EXIT_ERROR
    finally:
        lock.release()

    print(
        "blame: %d file(s) in the new packages or integrator-added (%d); %d derived path "
        "entries, %d earlier names; %d blank, import, boilerplate or idiom line(s) not counted"
        % (len(files), len(extra), len(entries), len(former), skipped)
    )
    print("blame: %s" % cache_note)
    if vocab_note:
        print("blame: %s" % vocab_note)
    if skipped_xml:
        print(
            "blame: %d res XML line(s) are layout idioms; not counted (--count-idioms counts them)"
            % skipped_xml
        )
    for path in sorted(spared):
        print(
            "NOT-COUNTED %s: %d line(s) trace to a derived path but name only API vocabulary"
            % (path, len(spared[path]))
        )
        if args.show:
            for lineno, rec, reason in spared[path]:
                print("        %d (from %s line %s): %s" % (lineno, reason, rec["orig_line"], rec.get("text", "")))
    if spared:
        print(
            "blame: %d Java or Kotlin line(s) in %d file(s) name only API vocabulary; not counted "
            "(--count-vocabulary counts them)" % (sum(len(v) for v in spared.values()), len(spared))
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
