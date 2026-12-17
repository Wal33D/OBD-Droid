"""Shared helpers for the provenance gates (docs/rewrite/PLAN.md section 3.8).

Standard library only, Python 3.9 or later. Nothing here writes upstream or
derived text to disk: blobs are read through ``git cat-file`` into memory.
"""

from __future__ import annotations

import fnmatch
import os
import re
import subprocess
import sys
from typing import Dict, Iterable, Iterator, List, Optional, Sequence, Set, Tuple

HERE = os.path.dirname(os.path.abspath(__file__))

DERIVED_PATHS_FILE = "docs/rewrite/derived-paths.txt"
NEW_PACKAGES_FILE = "tools/provenance/new-packages.txt"
ALLOWLIST_FILE = os.path.join(HERE, "boilerplate-allowlist.txt")

# Exit codes shared by all three gates.
EXIT_PASS = 0
EXIT_FAIL = 1
EXIT_ERROR = 2  # the gate could not reach a verdict (missing history, bad arguments)


class GateError(Exception):
    """The gate cannot run; reported with exit code 2."""


# --------------------------------------------------------------------------- git


def git(repo: str, *args: str, check: bool = True, input_bytes: Optional[bytes] = None) -> str:
    proc = subprocess.run(
        ["git", "-C", repo, *args],
        input=input_bytes,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    if check and proc.returncode != 0:
        raise GateError(
            "git %s failed: %s" % (" ".join(args), proc.stderr.decode("utf-8", "replace").strip())
        )
    return proc.stdout.decode("utf-8", "replace")


def git_ok(repo: str, *args: str) -> bool:
    proc = subprocess.run(
        ["git", "-C", repo, *args], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL
    )
    return proc.returncode == 0


def repo_root(start: str) -> str:
    return git(start, "rev-parse", "--show-toplevel").strip()


def resolve_commit(repo: str, rev: str) -> Optional[str]:
    if not git_ok(repo, "rev-parse", "--verify", "--quiet", rev + "^{commit}"):
        return None
    return git(repo, "rev-parse", rev + "^{commit}").strip()


def merge_base(repo: str, rev: str, base: str) -> str:
    rev_sha = resolve_commit(repo, rev)
    base_sha = resolve_commit(repo, base)
    if rev_sha is None:
        raise GateError("revision %r not found" % rev)
    if base_sha is None:
        raise GateError(
            "base %r not found; fetch it first (git fetch origin main) or pass --base" % base
        )
    out = git(repo, "merge-base", rev_sha, base_sha, check=False).strip()
    if not out:
        raise GateError("no merge base between %s and %s" % (rev, base))
    return out


def is_shallow(repo: str) -> bool:
    return git(repo, "rev-parse", "--is-shallow-repository").strip() == "true"


def ls_tree(repo: str, rev: str) -> List[Tuple[str, str]]:
    """Return (blob sha, path) for every blob in ``rev``."""
    out = subprocess.run(
        ["git", "-C", repo, "ls-tree", "-r", "-z", "--full-tree", rev],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    if out.returncode != 0:
        raise GateError("git ls-tree %s failed: %s" % (rev, out.stderr.decode("utf-8", "replace")))
    entries = []
    for rec in out.stdout.split(b"\0"):
        if not rec:
            continue
        meta, path = rec.split(b"\t", 1)
        mode, kind, sha = meta.split(b" ")
        if kind == b"blob" and mode != b"120000":  # skip symlinks
            entries.append((sha.decode(), path.decode("utf-8", "replace")))
    return entries


def read_blobs(repo: str, shas: Iterable[str]) -> Dict[str, bytes]:
    """Read blobs in one ``git cat-file --batch`` call. Contents stay in memory."""
    wanted = list(dict.fromkeys(shas))
    if not wanted:
        return {}
    proc = subprocess.run(
        ["git", "-C", repo, "cat-file", "--batch"],
        input=("\n".join(wanted) + "\n").encode(),
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    if proc.returncode != 0:
        raise GateError("git cat-file failed: %s" % proc.stderr.decode("utf-8", "replace"))
    data = proc.stdout
    result: Dict[str, bytes] = {}
    pos = 0
    for sha in wanted:
        nl = data.index(b"\n", pos)
        header = data[pos:nl].split(b" ")
        pos = nl + 1
        if len(header) == 2 and header[1] == b"missing":
            continue
        size = int(header[2])
        result[sha] = data[pos : pos + size]
        pos += size + 1  # trailing newline after each object
    return result


def show_file(repo: str, rev: str, path: str) -> Optional[str]:
    if not git_ok(repo, "cat-file", "-e", "%s:%s" % (rev, path)):
        return None
    return git(repo, "show", "%s:%s" % (rev, path))


# ------------------------------------------------------------------ path lists


def parse_path_list(text: Optional[str]) -> List[str]:
    """Parse a path list: one path per line, ``#`` comments, blank lines ignored.

    A path ending in ``/`` names a directory and everything under it. ``*``, ``?`` and
    ``[...]`` are glob patterns.
    """
    if not text:
        return []
    paths = []
    for raw in text.splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("./"):
            line = line[2:]
        paths.append(line)
    return paths


def path_matches(path: str, entry: str) -> bool:
    if entry.endswith("/"):
        return path.startswith(entry)
    if any(ch in entry for ch in "*?["):
        return fnmatch.fnmatchcase(path, entry)
    return path == entry


def matches_any(path: str, entries: Sequence[str]) -> bool:
    return any(path_matches(path, e) for e in entries)


def derived_paths_at(repo: str, rev: str) -> List[str]:
    return parse_path_list(show_file(repo, rev, DERIVED_PATHS_FILE))


def new_package_roots(repo: str, rev: Optional[str] = None, override: Optional[str] = None) -> List[str]:
    """Roots of the new (clean-room) packages.

    ``override`` is a path to a list file (used by tests); otherwise the list is read
    from ``tools/provenance/new-packages.txt`` at ``rev``, or from the working tree.
    """
    if override:
        with open(override, encoding="utf-8") as fh:
            return parse_path_list(fh.read())
    if rev is not None:
        text = show_file(repo, rev, NEW_PACKAGES_FILE)
        if text is not None:
            return parse_path_list(text)
    local = os.path.join(repo, NEW_PACKAGES_FILE)
    if os.path.exists(local):
        with open(local, encoding="utf-8") as fh:
            return parse_path_list(fh.read())
    raise GateError("no %s in %s" % (NEW_PACKAGES_FILE, repo))


# --------------------------------------------------------------- normalisation

TEXT_EXTENSIONS = {
    ".java", ".kt", ".kts", ".gradle", ".groovy", ".xml", ".csv", ".tsv",
    ".properties", ".txt", ".elmt", ".json", ".md",
}
C_STYLE = {".java", ".kt", ".kts", ".gradle", ".groovy", ".json"}
HASH_COMMENT = {".csv", ".tsv", ".properties", ".txt", ".elmt"}

_WS = re.compile(r"\s+")
_FR3TS0N = re.compile(r"fr3ts0n", re.IGNORECASE)
_PUNCT_ONLY = re.compile(r"^[{}()\[\];,\s]*$")
_BARE = re.compile(r"^(return|break|continue)\s*;?$")
_XML_COMMENT = re.compile(r"<!--.*?-->", re.DOTALL)


def extension(path: str) -> str:
    return os.path.splitext(path)[1].lower()


def is_text_path(path: str) -> bool:
    return extension(path) in TEXT_EXTENSIONS


def strip_c_comments(src: str) -> str:
    """Remove // and /* */ comments, leaving string and char literals intact.

    Newlines inside block comments are kept so line structure survives.
    """
    out: List[str] = []
    i, n = 0, len(src)
    while i < n:
        c = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if c == "/" and nxt == "/":
            j = src.find("\n", i)
            i = n if j < 0 else j
        elif c == "/" and nxt == "*":
            j = src.find("*/", i + 2)
            body = src[i : (n if j < 0 else j + 2)]
            out.append("\n" * body.count("\n"))
            i = n if j < 0 else j + 2
        elif c in "\"'":
            if src.startswith('"""', i):
                j = src.find('"""', i + 3)
                j = n if j < 0 else j + 3
                out.append(src[i:j])
                i = j
                continue
            j = i + 1
            while j < n and src[j] != c and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            j = min(j + 1, n)
            out.append(src[i:j])
            i = j
        else:
            out.append(c)
            i += 1
    return "".join(out)


def normalise_line(line: str) -> Optional[str]:
    """Normalise one line as in PROVENANCE.md section 2; None if it is dropped."""
    line = _WS.sub(" ", _FR3TS0N.sub("obddroid", line)).strip()
    if len(line) < 14:
        return None
    if line.startswith("import ") or line.startswith("package "):
        return None
    if _PUNCT_ONLY.match(line) or _BARE.match(line):
        return None
    return line


def normalise_text(text: str, path: str) -> List[str]:
    """Return the normalised lines of a file, in order, duplicates kept."""
    ext = extension(path)
    if ext in C_STYLE:
        text = strip_c_comments(text)
    elif ext == ".xml":
        text = _XML_COMMENT.sub(lambda m: "\n" * m.group(0).count("\n"), text)
    lines = []
    for raw in text.splitlines():
        if ext in HASH_COMMENT and raw.lstrip().startswith("#"):
            continue
        norm = normalise_line(raw)
        if norm is not None:
            lines.append(norm)
    return lines


def decode(blob: bytes) -> Optional[str]:
    if b"\0" in blob[:8192]:
        return None
    return blob.decode("utf-8", "replace")


def load_allowlist(path: str = ALLOWLIST_FILE) -> Set[str]:
    allowed: Set[str] = set()
    if not os.path.exists(path):
        return allowed
    with open(path, encoding="utf-8") as fh:
        for raw in fh:
            if raw.lstrip().startswith("#"):
                continue
            norm = normalise_line(raw)
            if norm:
                allowed.add(norm)
    return allowed


# ----------------------------------------------------------------------- misc


def is_inside(child: str, parent: str) -> bool:
    child = os.path.realpath(child)
    parent = os.path.realpath(parent)
    return child == parent or child.startswith(parent.rstrip(os.sep) + os.sep)


def files_under(repo: str, rev: str, roots: Sequence[str]) -> List[Tuple[str, str]]:
    return [(sha, p) for sha, p in ls_tree(repo, rev) if matches_any(p, roots)]


def eprint(*args: object) -> None:
    print(*args, file=sys.stderr)


def iter_chunks(items: Sequence[str], size: int) -> Iterator[Sequence[str]]:
    for i in range(0, len(items), size):
        yield items[i : i + size]
