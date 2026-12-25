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


def git(
    repo: str, *args: str, check: bool = True, input_bytes: Optional[bytes] = None, nice: int = 0
) -> str:
    """Run git and return its output. ``nice`` lowers its priority by that much."""
    proc = subprocess.run(
        (["nice", "-n", str(nice)] if nice else []) + ["git", "-C", repo, *args],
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


def normalise_numbered(text: str, path: str) -> List[Tuple[int, str]]:
    """Return (line number, normalised line) for the lines of a file that survive.

    Line numbers count from 1 and follow git's (lines end at ``\n``), so they can be
    matched with the hunks of ``git diff``. Comment stripping keeps newlines.
    """
    ext = extension(path)
    if ext in C_STYLE:
        text = strip_c_comments(text)
    elif ext == ".xml":
        text = _XML_COMMENT.sub(lambda m: "\n" * m.group(0).count("\n"), text)
    lines = []
    for lineno, raw in enumerate(text.split("\n"), 1):
        if ext in HASH_COMMENT and raw.lstrip().startswith("#"):
            continue
        norm = normalise_line(raw)
        if norm is not None:
            lines.append((lineno, norm))
    return lines


def normalise_text(text: str, path: str) -> List[str]:
    """Return the normalised lines of a file, in order, duplicates kept."""
    return [norm for _, norm in normalise_numbered(text, path)]


# ------------------------------------------------------------------- idioms

# One-line Java shapes that any program writes and that carry no expression of their
# own beyond the names they repeat (obd-bd2). The gates match them on normalised lines
# (comments gone, whitespace collapsed), so a line on its own is never evidence of
# copying. A copied block still fails on the lines around them.
_ID = r"[A-Za-z_$][\w$]*"
_QUAL = r"[A-Za-z_$][\w$.]*"
_TYPE = _QUAL + r"(?:<[\w$.,<>?\[\] ]*>)?(?:\[\])*"
_MODS = r"(?:(?:public|protected|private|static|final|transient|volatile|abstract|synchronized) )*"
_ACCESSOR = _ID + r"(?:\(\))?(?:\." + _ID + r"(?:\(\))?)*"
_LITERAL = r"(?:\"(?:[^\"\\]|\\.)*\"|'(?:[^'\\]|\\.)*'|-?\.?\d[\w.]*|true|false|null)"
_ARG = "(?:%s|%s)" % (_LITERAL, _ACCESSOR)

IDIOMS = [
    # this.value = value;
    ("field assignment", re.compile(r"^this\.(" + _ID + r") = \1;$")),
    # } catch (IllegalArgumentException expected) {   catch (IOException | X e) {
    ("catch clause", re.compile(
        r"^(?:\} ?)?catch \((?:final )?" + _QUAL + r"(?: ?\| ?" + _QUAL + r")* " + _ID + r"\) ?\{$")),
    # return service;   return this.service;
    ("plain return", re.compile(r"^return (?:this\.)?" + _ID + r";$")),
    # private final ValueStore store;
    ("field declaration", re.compile(r"^" + _MODS + _TYPE + " " + _ID + r";$")),
    # if (format == null) {   switch (pid) {
    ("null check", re.compile(r"^(?:\} ?else )?if \((?:this\.)?" + _ID + r" [!=]= null\) ?\{$")),
    ("switch", re.compile(r"^switch \((?:this\.)?" + _ID + r"\) ?\{$")),
    # if (!closed) {
    ("flag check", re.compile(r"^(?:\} ?else )?if \(!(?:this\.)?" + _ID + r"\) ?\{$")),
    # closed = true;   this.count = 0;
    ("literal assignment", re.compile(r"^(?:this\.)?" + _ID + " = " + _LITERAL + ";$")),
    # transport.close();
    ("argument-free call", re.compile(r"^(?:this\.)?" + _ID + r"\." + _ID + r"\(\);$")),
    # public int getItemCount() {   public void run() throws IOException {
    ("no-argument signature", re.compile(
        r"^" + _MODS + r"(?:<[^>]*> )?" + _TYPE + " " + _ID
        + r"\(\)(?: throws " + _QUAL + r"(?:, ?" + _QUAL + r")*)? ?\{$")),
    # @SuppressLint("MissingPermission")   @Override
    ("annotation", re.compile(r"^@" + _QUAL + r"(?:\((?:\"[^\"]*\"|" + _QUAL + r")?\))?$")),
    # assertEquals("kPa", v.unit());  arguments are literals or argument-free accessors
    ("simple assertion", re.compile(
        r"^(?:Assert\.)?assert\w*\(" + _ARG + r"(?:, ?" + _ARG + r")*\);$")),
]


def idiom_of(norm: str) -> Optional[str]:
    """Name of the one-line idiom a normalised line is, or None."""
    for name, rx in IDIOMS:
        if rx.match(norm):
            return name
    return None


def is_boilerplate(norm: str, allow: Set[str], idioms: bool = True) -> bool:
    """True if a normalised line is on the allowlist or (with ``idioms``) a one-line idiom."""
    return norm in allow or (idioms and idiom_of(norm) is not None)


# ------------------------------------------------------ new-API identifiers

# A line in a derived file that names an identifier only the new packages declare was
# written against the new code (legacybridge glue, a call site in a derived activity),
# not taken from AndrOBD (obd-pcy). The overlap gate leaves such lines out of the
# derived reference.
_ID_RX = re.compile(r"[A-Za-z_$][\w$]*")
_STRING_RX = re.compile(r"\"(?:[^\"\\\n]|\\.)*\"|'(?:[^'\\\n]|\\.)*'")
_TYPE_DECL = re.compile(r"\b(?:class|interface|enum|record|object)\s+(" + _ID + r")")
_ENUM_OPEN = re.compile(r"\benum\s+" + _ID + r"[^{;]*\{")
_METHOD_DECL = re.compile(
    r"(?<![\w$.])(" + _QUAL + r"(?:\s*<[\w$.,?\[\] <>]*>)?(?:\s*\[\])*)\s+(" + _ID + r")\s*\(")
_KOTLIN_FUN = re.compile(r"\bfun\s+(?:<[^>]*>\s*)?(?:[\w$.]+\.)?(" + _ID + r")\s*\(")
_CONSTANT_DECL = re.compile(
    r"\b(?:static\s+final|final\s+static)\s+" + _TYPE + r"\s+(" + _ID + r")\s*=")
_ANNOTATION = re.compile(r"^\s*@" + _QUAL + r"(?:\s*\([^)]*\))?")
DECLARING_EXTENSIONS = {".java", ".kt"}
_NOT_A_TYPE = {
    "return", "new", "throw", "else", "case", "yield", "assert", "instanceof", "import",
    "package", "extends", "implements", "throws", "default", "goto", "do",
}
JAVA_KEYWORDS = {
    "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
    "const", "continue", "default", "do", "double", "else", "enum", "extends", "final",
    "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
    "interface", "long", "native", "new", "package", "private", "protected", "public",
    "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
    "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false",
    "null", "var", "record", "yield", "fun", "val", "object",
}


def strip_strings(src: str) -> str:
    """Replace string and char literals by empty ones."""
    return _STRING_RX.sub('""', src)


def identifiers(text: str) -> Set[str]:
    """Every identifier-shaped word of a text (``fr3ts0n`` read as ``obddroid``)."""
    return set(_ID_RX.findall(_FR3TS0N.sub("obddroid", text)))


def line_identifiers(norm: str) -> Set[str]:
    """Identifiers a normalised line names outside its string literals."""
    return set(_ID_RX.findall(strip_strings(norm))) - JAVA_KEYWORDS


def _enum_constants(src: str, start: int) -> Set[str]:
    """Constants of the enum whose body opens just before ``start``."""
    names: Set[str] = set()
    depth = 0
    segment: List[str] = []
    for i in range(start, len(src)):
        c = src[i]
        if c in "({[":
            depth += 1
        elif c in ")]" or (c == "}" and depth > 0):
            depth -= 1
        elif depth == 0 and c in ",;}":
            m = _ID_RX.match(_ANNOTATION.sub("", "".join(segment)).strip())
            if m:
                names.add(m.group(0))
            segment = []
            if c != ",":
                break
            continue
        if depth == 0:
            segment.append(c)
    return names


_VAR_DECL = re.compile(
    r"(?<![\w$.])(" + _QUAL + r"(?:\s*<[\w$.,?\[\] <>]*>)?(?:\s*\[\])*)\s+(" + _ID + r")\s*(?=[=;,):])")
_KOTLIN_VAR = re.compile(r"\b(?:val|var)\s+(" + _ID + r")")
_LAMBDA_PARAMS = re.compile(r"(?:\(([\w$,\s]*)\)|(?<![\w$.])(" + _ID + r"))\s*->")


def _is_override(src: str, start: int) -> bool:
    """True if the declaration starting at ``start`` carries @Override (or Kotlin override)."""
    head = max(src.rfind(";", 0, start), src.rfind("{", 0, start), src.rfind("}", 0, start))
    prefix = src[head + 1 : start]
    return "@Override" in prefix or re.search(r"\boverride\b", prefix) is not None


def declared_identifiers(
    text: str, path: str, locals_too: bool = False, skip_overrides: bool = False
) -> Set[str]:
    """Names a Java or Kotlin file declares: types, enum constants, methods, constants.

    ``locals_too`` adds fields, local variables, parameters and lambda parameters.
    ``skip_overrides`` leaves out methods marked @Override (Kotlin ``override``): their
    name belongs to the type they override, often the SDK.

    A regular-expression reading, not a parser: it may miss a declaration or take a
    rare expression for one.
    """
    if extension(path) not in DECLARING_EXTENSIONS:
        return set()
    src = strip_strings(strip_c_comments(text))
    names = set(_TYPE_DECL.findall(src))
    names.update(_CONSTANT_DECL.findall(src))
    for m in _KOTLIN_FUN.finditer(src):
        if not (skip_overrides and _is_override(src, m.start())):
            names.add(m.group(1))
    for m in _ENUM_OPEN.finditer(src):
        names.update(_enum_constants(src, m.end()))
    for m in _METHOD_DECL.finditer(src):
        type_word = m.group(1).split("<")[0].strip().rsplit(".", 1)[-1]
        if type_word in _NOT_A_TYPE:
            continue
        if skip_overrides and _is_override(src, m.start()):
            continue
        names.add(m.group(2))
    if locals_too:
        for m in _VAR_DECL.finditer(src):
            type_word = m.group(1).split("<")[0].strip().rsplit(".", 1)[-1]
            if type_word not in _NOT_A_TYPE:
                names.add(m.group(2))
        names.update(_KOTLIN_VAR.findall(src))
        for m in _LAMBDA_PARAMS.finditer(src):
            names.update(_ID_RX.findall(m.group(1) or m.group(2) or ""))
    return names - JAVA_KEYWORDS


# ------------------------------------------- API vocabulary and XML idioms (obd-1oo)

# Mayor's ruling on obd-7ba.14 (2026-12-17). A line that matches only a derived file is
# not a match when every name on it is API vocabulary: declared (locals included) by a non-derived
# file of OBD-Droid at the merge base other than the file under check, or declared by no
# derived file and no AndrOBD file (an SDK or library name; a member named through such a
# type, as in AlertDialog.Builder, is one too). In res/**/*.xml, closing tags, bare opening tags and attribute
# lines whose values are literals or references to resources that are not declared only
# in derived files are idioms. Names and resources declared only in derived files (and,
# for names, AndrOBD) still count; so do prose literals and lines with no name at all.

RES_FILE_TYPES = {
    "layout", "drawable", "mipmap", "menu", "anim", "animator", "xml", "raw", "color",
    "font", "navigation", "interpolator", "transition",
}
_VALUE_TAG_TYPES = {
    "string": "string", "color": "color", "dimen": "dimen", "style": "style", "attr": "attr",
    "declare-styleable": "styleable", "integer": "integer", "bool": "bool", "array": "array",
    "string-array": "array", "integer-array": "array", "plurals": "plurals",
    "fraction": "fraction", "drawable": "drawable", "id": "id",
}
_RES_PATH = re.compile(r"(?:^|/)res/([a-z]+)(?:-[^/]*)?/([^/]+)$")
_XML_TAG_OPEN = re.compile(r"<([\w.:-]+)((?:\s+[\w.:-]+\s*=\s*(?:\"[^\"]*\"|'[^']*'))*)\s*/?>", re.DOTALL)
_XML_ATTR = re.compile(r"([\w.:-]+)\s*=\s*(?:\"([^\"]*)\"|'([^']*)')")
_ID_DECL = re.compile(r"@\+id/([\w.]+)")
_XML_CLOSE = re.compile(r"^</([\w.:-]+)\s*>$")
_XML_BARE_OPEN = re.compile(r"^<([\w.:-]+)\s*/?>?$")
_XML_ATTR_LINE = re.compile(
    r"^(?:<([\w.:-]+)\s+)?((?:[\w.:-]+\s*=\s*(?:\"[^\"]*\"|'[^']*')\s*)+)(?:/?>)?$")
_RES_REF = re.compile(r"^[@?](\+)?(?:\*?([\w.]+):)?(?:([\w-]+)/)?([\w.]+)$")
_R_REF = re.compile(r"(?<![\w$.])(?:[\w$]+\.)*R\.(\w+)\.(\w+)")
_CLASS_NAME = re.compile(r"^\.?" + _ID + r"(?:\." + _ID + r")+$")
_PROSE = re.compile(r"[A-Za-z]{2,}\s+[A-Za-z]{2,}")
_NUMBER = re.compile(r"(?<![\w$])\.?\d[\w.]*")
_QUALIFIED = re.compile(r"(?<![\w$])" + _ID + r"(?:\s*\.\s*" + _ID + r")*")
_NAME_ATTRS = {"class", "name", "context", "onClick", "layout_behavior"}


def is_res_xml(path: str) -> bool:
    return extension(path) == ".xml" and ("/" + path).find("/res/") >= 0


def _res_key(rtype: str, name: str) -> Tuple[str, str]:
    return (rtype, name.replace(".", "_"))


def declared_resources(text: Optional[str], path: str) -> Set[Tuple[str, str]]:
    """(type, name) of the Android resources a file declares.

    A file under res/<type>/ declares itself; a values file declares its <string>,
    <color>, <style>, ... entries; any res XML declares the ids it names as ``@+id/``.
    ``text`` may be None for a binary file.
    """
    m = _RES_PATH.search(path)
    if not m:
        return set()
    rtype, fname = m.group(1), m.group(2)
    out: Set[Tuple[str, str]] = set()
    if rtype in RES_FILE_TYPES:
        out.add(_res_key(rtype, fname.split(".")[0]))
    if text is None or extension(path) != ".xml":
        return out
    text = _XML_COMMENT.sub("", text)
    out.update(_res_key("id", n) for n in _ID_DECL.findall(text))
    if rtype == "values":
        for tag in _XML_TAG_OPEN.finditer(text):
            attrs = {a: v1 or v2 for a, v1, v2 in _XML_ATTR.findall(tag.group(2))}
            name = attrs.get("name")
            if not name:
                continue
            kind = _VALUE_TAG_TYPES.get(tag.group(1))
            if tag.group(1) == "item" and attrs.get("type"):
                kind = attrs["type"]
            if kind:
                out.add(_res_key(kind, name))
    return out


class Vocabulary:
    """Who declares which names and resources at the merge base (obd-1oo).

    ``api`` and ``res``: name (or (type, name)) -> the non-derived files that declare it.
    ``derived_names`` and ``derived_res``: what derived files (and, for names, AndrOBD)
    declare. A name counts for a file when a derived file declares it and no non-derived
    file other than the one being checked (under its path at the merge base too, given
    in ``aliases`` for a moved file) does.
    """

    def __init__(self) -> None:
        self.api: Dict[str, Set[str]] = {}
        self.res: Dict[Tuple[str, str], Set[str]] = {}
        self.derived_names: Set[str] = set()
        self.derived_res: Set[Tuple[str, str]] = set()
        self.aliases: Dict[str, str] = {}  # path at rev -> path at the merge base

    def _self(self, path: str) -> Set[str]:
        return {path, self.aliases.get(path, path)}

    def add_non_derived(self, text: Optional[str], path: str) -> None:
        if text is not None:
            for name in declared_identifiers(text, path, locals_too=True):
                self.api.setdefault(name, set()).add(path)
        for key in declared_resources(text, path):
            self.res.setdefault(key, set()).add(path)

    def add_derived(self, text: Optional[str], path: str) -> None:
        if text is not None:
            self.derived_names |= declared_identifiers(text, path, locals_too=True, skip_overrides=True)
        self.derived_res |= declared_resources(text, path)

    def name_counts(self, name: str, path: str) -> bool:
        if name not in self.derived_names:
            return False
        return not (self.api.get(name, set()) - self._self(path))

    def is_sdk_type(self, name: str) -> bool:
        """A capitalised name no OBD-Droid, derived or AndrOBD file declares."""
        return name[:1].isupper() and name not in self.derived_names and name not in self.api

    def resource_counts(self, rtype: str, name: str, path: str) -> bool:
        key = _res_key(rtype, name)
        if key not in self.derived_res:
            return False
        return not (self.res.get(key, set()) - self._self(path))


def _has_prose(norm: str) -> bool:
    return any(_PROSE.search(s) for s in _STRING_RX.findall(norm))


def is_api_vocabulary(norm: str, vocab: Vocabulary, path: str) -> bool:
    """True if a normalised Java or Kotlin line names only API vocabulary and literals.

    ``R.<type>.<name>`` is read as a resource reference. A line with no name at all (a
    row of numbers) or with a prose string literal is not vocabulary.
    """
    if _has_prose(norm):
        return False
    src = strip_strings(norm)
    refs = _R_REF.findall(src)
    if any(vocab.resource_counts(t, n, path) for t, n in refs):
        return False
    src = _NUMBER.sub(" ", _R_REF.sub(" ", src))
    names: Set[str] = set()
    for chain in _QUALIFIED.finditer(src):
        parts = re.split(r"\s*\.\s*", chain.group(0))
        # Members named through an SDK type (AlertDialog.Builder, View.GONE) are SDK.
        names.add(parts[0])
        if not vocab.is_sdk_type(parts[0]):
            names.update(parts[1:])
    names -= JAVA_KEYWORDS
    if not names and not refs:
        return False
    return not any(vocab.name_counts(n, path) for n in names)


def _class_name_ok(value: str, vocab: Vocabulary, path: str) -> bool:
    return not any(vocab.name_counts(n, path) for n in _ID_RX.findall(value))


def _xml_value_ok(tag: Optional[str], attr: str, value: str, vocab: Vocabulary, path: str) -> bool:
    if attr.startswith("xmlns"):
        return True
    if value.startswith("@") or value.startswith("?"):
        if value in ("@null", "@empty"):
            return True
        m = _RES_REF.match(value)
        if not m:
            return False
        if m.group(2) == "android":
            return True
        rtype = m.group(3) or ("attr" if value.startswith("?") else None)
        return rtype is not None and not vocab.resource_counts(rtype, m.group(4), path)
    if _PROSE.search(value):
        return False
    local = attr.rsplit(":", 1)[-1]
    if "/values" in path and tag in _VALUE_TAG_TYPES and local == "name":
        return not vocab.resource_counts(_VALUE_TAG_TYPES[tag], value, path)
    if local == "parent":
        return not vocab.resource_counts("style", value, path)
    if _CLASS_NAME.match(value) or local in _NAME_ATTRS:
        return _class_name_ok(value, vocab, path)
    return True


def is_xml_idiom(norm: str, vocab: Vocabulary, path: str) -> bool:
    """True if a normalised res XML line is a layout idiom.

    Closing tags, opening tags with no attributes on the line, and lines of attributes
    whose values are literals or references to resources not declared only in derived
    files. A tag that names a class (a custom view) must name API vocabulary.
    """
    for rx in (_XML_CLOSE, _XML_BARE_OPEN):
        m = rx.match(norm)
        if m:
            return _class_name_ok(m.group(1), vocab, path)
    m = _XML_ATTR_LINE.match(norm)
    if not m:
        return False
    tag = m.group(1)
    if tag and "." in tag and not _class_name_ok(tag, vocab, path):
        return False
    return all(
        _xml_value_ok(tag, attr, v1 or v2, vocab, path)
        for attr, v1, v2 in _XML_ATTR.findall(m.group(2))
    )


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
