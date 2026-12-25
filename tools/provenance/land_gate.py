#!/usr/bin/env python3
"""Land gate: the provenance checks the refinery runs on a merge request (obd-e4a).

Run from the root of a checkout of the merge request (the refinery's rehearsal branch,
with the target branch merged in or not). In order:

1. Unit tests. When the branch changes anything under tools/provenance/, run
   ``python3 -m unittest discover -s tools/provenance/tests``.
2. Bead role. Read the bead title and look for "(clean)", "(integrator)" or "(spec)".
   The title comes from --title, or from ``bd show <id> --json`` where the id is --issue
   or is read from the branch name (current branch, then its upstream), then from the
   commit subjects since the merge base. No role: the MR is not a rewrite bead; the
   path gate runs with --role none, and step 4 runs only when the branch changes a
   file under a new-package root.
3. Path gate, on every MR (obd-3gi): path_check.py with the role (a checkout that
   step 4 will gate is unshallowed first: blame needs the history). When the branch
   changes a file under a new-package root, the bead's comments are read first
   (``bd comments <id> --json``) for the clean-room attestation of PLAN.md 5.2 rule 7,
   and the answer goes to path_check.py as --attestation yes or no. --attestation here
   gives the land-bot's own answer instead. With no bead id (--title, --role) and no
   --attestation, the attestation is unchecked and is reported like a missing one.
4. Rewrite beads, and a bead with no role whose branch changes a file under a
   new-package root (obd-r6r; it is gated as a clean bead is): keep the AndrOBD mirror
   outside any worktree, then run overlap_check.py --refresh --changed-only and
   blame_check.py (with --integrator for an integrator bead; --jobs is passed on to it,
   and sets only how many git blames run at once, obd-51z; the first blame run of the day in a checkout and
   every run with --no-cache blame all files, the others reuse what git said about files
   that passed and did not change; one run at a time blames on this machine, and a second
   one waits up to 30 minutes, then exits 2, obd-f8y; run every release with --no-cache). The overlap gate checks
   only the lines the branch added (obd-wja): a match already on the target branch is
   not this MR's to fix. --whole-tree checks every file in the new packages instead,
   for an audit (main itself may not pass it).

Every check prints its own lines, then this script prints one summary. A check that exits
1 (a finding) or 2 (no verdict: missing history, base or cache) is FIX-FIRST: the MR does
not land. Path-gate REVIEW lines pass but are printed as ``REVIEW-FOR-MAYOR``; with
--notify-mayor they are also mailed to the mayor; the land-bot holds the MR until the
mayor's sign-off is on the bead. They are printed whatever the role is, also with none:
a change to anything under tools/provenance/ (new-packages.txt included) or to
docs/rewrite/derived-paths.txt, one line per file (obd-r6r); MIXED, new-package files
and derived files changed in one MR; UNATTESTED, new-package files changed on a bead
with no clean-room attestation.

Exit codes: 0 pass, 1 a check found something, 2 a check could not reach a verdict.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
from typing import List, Optional, Sequence, Tuple

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import provenance_common as pc  # noqa: E402
from blame_check import add_cache_argument, add_jobs_argument  # noqa: E402
from overlap_check import CACHE_ENV, DEFAULT_CACHE  # noqa: E402
from path_check import NO_ROLE, ROLES, role_from_title, roots_for  # noqa: E402

PROVENANCE_DIR = "tools/provenance/"
TESTS_DIR = "tools/provenance/tests"
MAYOR = "mayor/"

# The attestation of PLAN.md 5.2 rule 7: "Clean-room: I did not open any path in ...".
# Beads also word it "Clean-room attestation (name, sessions 1 and 2): I did not open ...".
ATTESTATION = re.compile(r"\bclean-room\b[^:\n]{0,80}:\s*I did not open\b", re.IGNORECASE)


def issue_pattern(prefix: str) -> "re.Pattern[str]":
    return re.compile(r"(?<![A-Za-z0-9])(%s-[a-z0-9]+(?:\.[0-9]+)*)" % re.escape(prefix))


def issue_from_text(text: str, prefix: str) -> Optional[str]:
    """The first bead id in a branch name such as polecat/chrome/obd-e4a+mxro00vs."""
    m = issue_pattern(prefix).search(text or "")
    return m.group(1) if m else None


def branch_names(repo: str) -> List[str]:
    """The current branch, then its upstream (the refinery's temp branch tracks the MR)."""
    names = []
    for ref in ("HEAD", "@{upstream}"):
        out = pc.git(repo, "rev-parse", "--abbrev-ref", "--symbolic-full-name", ref, check=False).strip()
        if out and out != "HEAD":
            names.append(out)
    return names


def find_issue(repo: str, base_sha: str, prefix: str) -> Tuple[Optional[str], str]:
    """Return (bead id, where it was found)."""
    for name in branch_names(repo):
        found = issue_from_text(name, prefix)
        if found:
            return found, "branch %s" % name
    # Commit subjects on the branch only (not the target branch merged into it).
    subjects = pc.git(repo, "log", "--no-merges", "--format=%s", "%s..HEAD" % base_sha, check=False)
    ids = []
    for line in subjects.splitlines():
        for m in issue_pattern(prefix).finditer(line):
            if m.group(1) not in ids:
                ids.append(m.group(1))
    if len(ids) == 1:
        return ids[0], "commit subjects"
    if len(ids) > 1:
        return None, "commit subjects name several beads (%s)" % ", ".join(ids)
    return None, "no bead id in the branch name or commit subjects"


def bead_title(bd: str, issue: str, repo: str) -> str:
    try:
        proc = subprocess.run(
            [bd, "show", issue, "--json"], cwd=repo, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=60
        )
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise pc.GateError("bd show %s failed: %s" % (issue, exc))
    if proc.returncode != 0:
        raise pc.GateError(
            "bd show %s failed: %s" % (issue, proc.stderr.decode("utf-8", "replace").strip()[:300])
        )
    try:
        data = json.loads(proc.stdout.decode("utf-8", "replace"))
    except ValueError:
        raise pc.GateError("bd show %s --json did not print JSON" % issue)
    if isinstance(data, list):
        data = data[0] if data else {}
    title = data.get("title") if isinstance(data, dict) else None
    if not title:
        raise pc.GateError("bead %s has no title" % issue)
    return title


def is_attestation(text: str) -> bool:
    return bool(ATTESTATION.search(text or ""))


def bead_attested(bd: str, issue: str, repo: str) -> bool:
    """Whether a comment on the bead is a clean-room attestation."""
    try:
        proc = subprocess.run(
            [bd, "comments", issue, "--json"], cwd=repo, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=60
        )
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise pc.GateError("bd comments %s failed: %s" % (issue, exc))
    if proc.returncode != 0:
        raise pc.GateError(
            "bd comments %s failed: %s" % (issue, proc.stderr.decode("utf-8", "replace").strip()[:300])
        )
    try:
        data = json.loads(proc.stdout.decode("utf-8", "replace") or "[]")
    except ValueError:
        raise pc.GateError("bd comments %s --json did not print JSON" % issue)
    if isinstance(data, dict):
        data = data.get("comments") or []
    if not isinstance(data, list):
        raise pc.GateError("bd comments %s --json did not print a list" % issue)
    return any(is_attestation(c.get("text") or "") for c in data if isinstance(c, dict))


def new_package_changes(repo: str, base_sha: str, changed: Sequence[str]) -> List[str]:
    """The changed paths under a new-package root (merge base's roots plus the branch's)."""
    roots = roots_for(repo, base_sha, pc.resolve_commit(repo, "HEAD") or "HEAD")
    return [p for p in changed if pc.matches_any(p, roots)]


def changed_paths(repo: str, base_sha: str) -> List[str]:
    out = pc.git(repo, "diff", "--name-only", "--no-renames", base_sha, "HEAD")
    return [p for p in out.splitlines() if p]


def run_check(label: str, cmd: Sequence[str], repo: str, env: dict) -> Tuple[int, str]:
    """Run one check, echo its output, and return (exit code, output)."""
    print("== %s: %s" % (label, " ".join(cmd)), flush=True)
    lines = []
    with subprocess.Popen(list(cmd), cwd=repo, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT) as proc:
        assert proc.stdout is not None
        for raw in proc.stdout:  # as it comes: a blame run that waits for another says so (obd-f8y)
            lines.append(raw.decode("utf-8", "replace"))
            sys.stdout.write(lines[-1])
            sys.stdout.flush()
    out = "".join(lines)
    if out and not out.endswith("\n"):
        sys.stdout.write("\n")
    sys.stdout.flush()
    return proc.returncode, out


def unshallow(repo: str) -> None:
    if not pc.is_shallow(repo):
        return
    print("== unshallow: git fetch --unshallow (blame needs the full history)", flush=True)
    proc = subprocess.run(["git", "-C", repo, "fetch", "--quiet", "--unshallow"], stderr=subprocess.PIPE)
    if proc.returncode != 0:
        print(
            "WARN unshallow failed (%s); blame will exit 2"
            % proc.stderr.decode("utf-8", "replace").strip()[:200]
        )


def notify_mayor(gt: str, subject: str, body: str) -> bool:
    try:
        proc = subprocess.run(
            [gt, "mail", "send", MAYOR, "-s", subject, "-m", body],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=120,
        )
    except (OSError, subprocess.TimeoutExpired) as exc:
        print("WARN could not mail the mayor: %s" % exc)
        return False
    if proc.returncode != 0:
        print("WARN could not mail the mayor: %s" % proc.stderr.decode("utf-8", "replace").strip()[:200])
        return False
    return True


def main(argv: Optional[Sequence[str]] = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--repo", default=".", help="checkout of the merge request (default: current directory)")
    ap.add_argument("--base", default="origin/main", help="target branch (default origin/main)")
    who = ap.add_mutually_exclusive_group()
    who.add_argument("--title", help="bead title (skips the bd lookup)")
    who.add_argument("--issue", help="bead id whose title is read with bd")
    who.add_argument(
        "--role",
        choices=list(ROLES) + [NO_ROLE],
        help="bead role, skipping the title; 'none' is a bead that is not a rewrite bead",
    )
    ap.add_argument(
        "--attestation",
        choices=("yes", "no"),
        help="whether the bead has a clean-room attestation comment, instead of reading the bead's comments",
    )
    ap.add_argument("--prefix", default="obd", help="bead id prefix to look for (default obd)")
    ap.add_argument("--bd", default="bd", help="bd executable (default bd)")
    ap.add_argument("--gt", default="gt", help="gt executable, for --notify-mayor (default gt)")
    ap.add_argument("--notify-mayor", action="store_true", help="mail path-gate REVIEW lines to the mayor")
    ap.add_argument("--cache", help="AndrOBD mirror (default: $%s or %s)" % (CACHE_ENV, DEFAULT_CACHE))
    ap.add_argument("--offline", action="store_true", help="overlap gate: use the cached mirror, never fetch")
    ap.add_argument("--no-upstream", action="store_true", help="overlap gate: compare with derived files only")
    ap.add_argument(
        "--whole-tree",
        action="store_true",
        help="overlap gate: check every new-package file, not only the lines the branch added (audit)",
    )
    add_jobs_argument(ap)
    add_cache_argument(ap)
    ap.add_argument("--no-unshallow", action="store_true", help="do not fetch the full history first")
    args = ap.parse_args(argv)

    try:
        repo = pc.repo_root(args.repo)
        base_sha = pc.merge_base(repo, "HEAD", args.base)
        changed = changed_paths(repo, base_sha)
    except pc.GateError as exc:
        pc.eprint("land: ERROR: %s" % exc)
        print("FIX-FIRST land gate could not start (exit 2)")
        return pc.EXIT_ERROR

    py = sys.executable or "python3"
    results: List[Tuple[str, int]] = []
    review: List[str] = []
    env = dict(os.environ)

    # 1. Unit tests, when the gate tooling changes.
    if any(p.startswith(PROVENANCE_DIR) for p in changed):
        code, _ = run_check("unit tests", [py, "-m", "unittest", "discover", "-s", TESTS_DIR], repo, env)
        results.append(("unit tests", code))
    else:
        print("== unit tests: skipped (nothing under %s changed)" % PROVENANCE_DIR)

    # 2. Bead role.
    role: Optional[str] = None
    role_known = False
    issue: Optional[str] = args.issue
    label = ""
    try:
        if args.role:
            role = None if args.role == NO_ROLE else args.role
            label = "--role %s" % args.role
        else:
            title = args.title
            if title is None:
                if issue is None:
                    issue, where = find_issue(repo, base_sha, args.prefix)
                    if issue is None:
                        raise pc.GateError(
                            "cannot tell which bead this is (%s); pass --title, --issue or --role none" % where
                        )
                    print("land: bead %s (from %s)" % (issue, where))
                title = bead_title(args.bd, issue, repo)
            role = role_from_title(title)
            label = "%s%s" % ((issue + " ") if issue else "", title)
            print("land: title %r -> role %s" % (title, role or "none (not a rewrite bead)"))
        role_known = True
    except pc.GateError as exc:
        pc.eprint("land: ERROR: %s" % exc)
        results.append(("bead role", pc.EXIT_ERROR))

    # Which changed files lie under a new-package root. None: the roots cannot be read;
    # the gates below then run and say so themselves (exit 2).
    new_package: Optional[List[str]] = None
    if role_known:
        try:
            new_package = new_package_changes(repo, base_sha, changed)
        except pc.GateError as exc:
            print("WARN %s" % exc)
    # Step 4 gates a rewrite bead, and a bead with no role that changes new-package
    # files: those lines are held to the clean standard whoever wrote them (obd-r6r).
    gated = role is not None or (role_known and new_package != [])

    # 3. The path gate, on every merge request whose bead is known.
    if gated and not args.no_unshallow:
        unshallow(repo)
    if role_known:
        path_cmd = [py, os.path.join(HERE, "path_check.py"), "--base", args.base, "--role", role or NO_ROLE]
        try:
            if args.attestation:
                path_cmd += ["--attestation", args.attestation]
            elif issue is not None and new_package:
                attested = bead_attested(args.bd, issue, repo)
                print("land: clean-room attestation comment on %s: %s" % (issue, "found" if attested else "none"))
                path_cmd += ["--attestation", "yes" if attested else "no"]
        except pc.GateError as exc:
            # Not a failure of the MR: path_check.py reports the attestation as unchecked.
            print("WARN %s; the attestation is unchecked" % exc)
        code, out = run_check("path", path_cmd, repo, env)
        results.append(("path", code))
        review = [line[len("REVIEW "):] for line in out.splitlines() if line.startswith("REVIEW ")]

    # 4. The overlap and blame gates.
    if gated:
        if role is None:
            why = (
                "the new-package roots could not be read"
                if new_package is None
                else "the branch changes %d file(s) under a new-package root" % len(new_package)
            )
            print("land: no role, and %s: overlap and blame run as for a clean bead" % why)
        if args.cache:
            env[CACHE_ENV] = args.cache
        else:
            env.setdefault(CACHE_ENV, os.path.expanduser(DEFAULT_CACHE))
        integrator = ["--integrator"] if role == "integrator" else []

        overlap = [py, os.path.join(HERE, "overlap_check.py"), "--base", args.base]
        if args.no_upstream:
            overlap.append("--no-upstream")
        elif args.offline:
            overlap.append("--offline")
        else:
            overlap.append("--refresh")
        if not args.whole_tree:
            overlap.append("--changed-only")
        code, _ = run_check("overlap", overlap + integrator, repo, env)
        results.append(("overlap", code))

        blame = [py, os.path.join(HERE, "blame_check.py"), "--base", args.base, "--jobs", str(args.jobs)]
        if args.no_cache:
            blame.append("--no-cache")
        code, _ = run_check("blame", blame + integrator, repo, env)
        results.append(("blame", code))
    elif role_known:
        print("== overlap, blame: skipped (not a rewrite bead, and no file under a new-package root changed)")

    # Summary.
    print("== land gate summary")
    for line in review:
        print("REVIEW-FOR-MAYOR %s" % line)
    if review and args.notify_mayor:
        body = "Provenance path gate REVIEW lines for %s:\n\n%s\n\nThe gate passes them; they need your sign-off." % (
            label or "this merge request",
            "\n".join(review),
        )
        if notify_mayor(args.gt, "Provenance REVIEW: %s" % (label or "merge request")[:80], body):
            print("land: REVIEW lines mailed to the mayor")
    failed = [(name, code) for name, code in results if code != 0]
    for name, code in failed:
        print("FIX-FIRST %s (exit %d)" % (name, code))
    if not failed:
        print("land: PASS (%s)" % (", ".join(name for name, _ in results) or "nothing to check"))
        return pc.EXIT_PASS
    return pc.EXIT_FAIL if any(code == pc.EXIT_FAIL for _, code in failed) else pc.EXIT_ERROR


if __name__ == "__main__":
    sys.exit(main())
