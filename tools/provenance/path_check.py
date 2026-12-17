#!/usr/bin/env python3
"""Path gate (docs/rewrite/PLAN.md section 3.8).

Checks which paths a merge request touches, by the role of its bead:

- clean: only the new packages (with their tests and transcripts), docs/, the gate
  tooling in tools/provenance/, and build-file lines that add the new packages. Never
  docs/rewrite/derived-paths.txt and never a path it lists.
- integrator: new code files (.java, .kt) only under a legacybridge package. Call-site
  edits, deletions, build files, docs/ and derived-paths.txt are allowed. The new
  packages are not edited.
- spec: docs/ only.

The role comes from --role, or from a bead title passed with --title: "(clean)",
"(integrator)" or "(spec)".

Exit codes: 0 pass, 1 a path is outside the role, 2 the gate could not run.
"""

from __future__ import annotations

import argparse
import os
import re
import sys
from typing import List, Optional, Sequence, Tuple

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import provenance_common as pc  # noqa: E402

BUILD_FILES = (
    "build.gradle",
    "settings.gradle",
    "gradle.properties",
    "*/build.gradle",
    "*.gradle.kts",
    "gradle/libs.versions.toml",
)
CODE_EXTENSIONS = {".java", ".kt"}
GATE_DIR = "tools/provenance/"
ROLES = ("clean", "integrator", "spec")

# A changed build-file line is fine for a clean bead when it is blank, a brace, a
# comment, or names a new package / source set.
_TRIVIAL_BUILD_LINE = re.compile(r"^\s*([{}()\[\],]*|//.*|/\*.*|\*.*)\s*$")
_SOURCE_SET_WORDS = re.compile(r"\b(srcDirs?|srcDir|sourceSets|java|resources|test)\b")


def role_from_title(title: str) -> Optional[str]:
    for role in ROLES:
        if "(%s)" % role in title.lower():
            return role
    return None


def is_build_file(path: str) -> bool:
    return pc.matches_any(path, BUILD_FILES)


def is_new_package(path: str, roots: Sequence[str]) -> bool:
    return pc.matches_any(path, roots)


def changes(repo: str, base: str, rev: str) -> List[Tuple[str, str, Optional[str]]]:
    """(status letter, path, old path for renames/copies) for base..rev."""
    out = pc.git(repo, "diff", "--name-status", "-z", "-M", "-C", "--find-copies-harder", base, rev)
    fields = out.split("\0")
    result = []
    i = 0
    while i < len(fields) and fields[i]:
        status = fields[i]
        letter = status[0]
        if letter in "RC":
            result.append((status, fields[i + 2], fields[i + 1]))
            i += 3
        else:
            result.append((status, fields[i + 1], None))
            i += 2
    return result


def build_lines_ok(repo: str, base: str, rev: str, path: str, roots: Sequence[str]) -> List[str]:
    """Return the changed lines of a build file that a clean bead may not make."""
    diff = pc.git(repo, "diff", "-U0", base, rev, "--", path)
    hints = set()
    for root in roots:
        parts = root.strip("/").split("/")
        hints.add(root.strip("/"))
        if "java" in parts:
            hints.add(".".join(parts[parts.index("java") + 1 :]))
    bad = []
    for line in diff.splitlines():
        if line.startswith(("+++", "---")) or line[:1] not in ("+", "-"):
            continue
        body = line[1:]
        if _TRIVIAL_BUILD_LINE.match(body):
            continue
        if any(h and h in body for h in hints):
            continue
        if _SOURCE_SET_WORDS.search(body) and ("src" in body or "sourceSets" in body):
            continue
        bad.append(line)
    return bad


def check(role: str, items, roots, derived, repo, base, rev):
    """Return (violations, review notes)."""
    violations: List[str] = []
    review: List[str] = []
    for status, path, old in items:
        letter = status[0]
        touched = [path] + ([old] if old and letter == "R" else [])
        is_new_file = letter in "AC" or (letter == "R" and status[1:] != "100")

        if letter == "C" and old and (pc.matches_any(old, derived) or old == pc.DERIVED_PATHS_FILE):
            violations.append("%s %s: copied from derived path %s" % (letter, path, old))
            continue

        if path.startswith(GATE_DIR) or path == pc.NEW_PACKAGES_FILE:
            review.append("%s %s (gate tooling changed: the mayor reviews it)" % (letter, path))

        if role == "spec":
            if not all(p.startswith("docs/") for p in touched):
                violations.append("%s %s: spec beads change docs/ only" % (letter, path))
            continue

        if role == "clean":
            for p in touched:
                if p == pc.DERIVED_PATHS_FILE:
                    violations.append("%s %s: only integrators edit derived-paths.txt" % (letter, p))
                elif pc.matches_any(p, derived):
                    violations.append("%s %s: a derived path (clean beads never touch it)" % (letter, p))
                elif is_new_package(p, roots) or p.startswith("docs/") or p.startswith(GATE_DIR):
                    pass
                elif is_build_file(p) and letter == "M":
                    for line in build_lines_ok(repo, base, rev, p, roots):
                        violations.append("%s %s: build line not about the new packages: %s" % (letter, p, line))
                else:
                    violations.append("%s %s: outside the new packages, docs/ and tools/provenance/" % (letter, p))
            continue

        # integrator
        if any(is_new_package(p, roots) for p in touched):
            violations.append("%s %s: integrators never edit the new packages" % (letter, path))
        elif not is_new_file or letter == "D":
            pass  # call-site edits, moves and deletions
        elif path.startswith("docs/") or is_build_file(path) or "/legacybridge/" in "/" + path:
            pass
        elif pc.extension(path) in CODE_EXTENSIONS:
            violations.append("%s %s: new code files go only under a legacybridge package" % (letter, path))
        else:
            violations.append("%s %s: new file outside docs/, build files and legacybridge" % (letter, path))
    return violations, review


def main(argv: Optional[Sequence[str]] = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--repo", default=".", help="repository to check (default: current directory)")
    ap.add_argument("--rev", default="HEAD", help="tip of the merge request (default HEAD)")
    ap.add_argument("--base", default="origin/main", help="target branch (default origin/main)")
    ap.add_argument("--role", choices=ROLES, help="bead role")
    ap.add_argument("--title", help="bead title; the role is read from '(clean)', '(integrator)' or '(spec)'")
    ap.add_argument("--roots", help="file listing the new-package roots (default tools/provenance/new-packages.txt)")
    args = ap.parse_args(argv)

    role = args.role or (role_from_title(args.title) if args.title else None)
    if role is None:
        pc.eprint("path: ERROR: give --role, or a --title containing (clean), (integrator) or (spec)")
        return pc.EXIT_ERROR
    try:
        repo = pc.repo_root(args.repo)
        rev_sha = pc.resolve_commit(repo, args.rev)
        if rev_sha is None:
            raise pc.GateError("revision %r not found" % args.rev)
        base_sha = pc.merge_base(repo, rev_sha, args.base)
        # The roots and derived list at the merge base decide; roots added by this branch
        # count too, but changing the list is flagged for review.
        roots = pc.new_package_roots(repo, base_sha, args.roots)
        if not args.roots:
            for r in pc.new_package_roots(repo, rev_sha):
                if r not in roots:
                    roots.append(r)
        derived = pc.derived_paths_at(repo, base_sha)
        items = changes(repo, base_sha, rev_sha)
        violations, review = check(role, items, roots, derived, repo, base_sha, rev_sha)
    except pc.GateError as exc:
        pc.eprint("path: ERROR: %s" % exc)
        return pc.EXIT_ERROR

    print("path: role %s, %d path(s) changed since %s" % (role, len(items), base_sha[:10]))
    for note in review:
        print("REVIEW %s" % note)
    for v in violations:
        print("FAIL %s" % v)
    if violations:
        print("path: FAIL (%d)" % len(violations))
        return pc.EXIT_FAIL
    print("path: PASS")
    return pc.EXIT_PASS


if __name__ == "__main__":
    sys.exit(main())
