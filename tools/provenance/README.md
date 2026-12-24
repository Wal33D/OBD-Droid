# Provenance gates

The three gates from [docs/rewrite/PLAN.md](../../docs/rewrite/PLAN.md) section 3.8
(bead R0b, obd-7ba.2). They check that the clean rewrite takes no text from AndrOBD or
from the derived files listed in
[docs/rewrite/derived-paths.txt](../../docs/rewrite/derived-paths.txt).

Python 3.9 or later, standard library only. Each gate exits **0** on pass, **1** on a
finding, and **2** when it cannot reach a verdict (bad arguments, missing history or base,
no upstream cache offline). The land-bot treats 1 and 2 alike: FIX-FIRST.

| Gate | Script | Checks |
|---|---|---|
| Overlap | `overlap_check.py` | text in the new packages that matches AndrOBD (`02871bfe` and `master`) or a derived file at the merge base |
| Blame | `blame_check.py` | lines in the new packages that `git blame -w -C -C -M` traces to a derived path, the fork commit `f104466` or the re-import commit `e094e2a` |
| Path | `path_check.py` | which paths the merge request touches, by the bead's role |

## Files

- `new-packages.txt`: the roots of the new, clean-room packages. The overlap and blame
  gates check every file under them; the path gate lets clean beads write there. The
  bead that creates a new package adds its roots (sources, tests, resources,
  transcripts).
- `boilerplate-allowlist.txt`: generic Java, JUnit and Android lines the overlap and
  blame gates do not count. Keep it short; never add a line that is specific to OBD.
- `provenance_common.py`: shared code (git access, path lists, normalisation).
- `clean_grep`: the search for clean implementers (see [Clean-room search](#clean-room-search)).
- `tests/`: tests on synthetic repositories built in a temporary folder.

## How the land-bot runs them

The refinery runs one command on every merge request, from the root of its rehearsal
checkout (obd-e4a):

```bash
python3 tools/provenance/land_gate.py --notify-mayor
```

`land_gate.py` does the steps below in order and ends with one summary:

1. If the branch changes anything under `tools/provenance/`, it runs the unit tests
   (`python3 -m unittest discover -s tools/provenance/tests`).
2. It reads the bead title: `--title`, or `bd show <id> --json` with the id from
   `--issue`, the branch name, the branch's upstream (the refinery's `temp` branch tracks
   the MR branch) or the commit subjects since the merge base. A title without
   `(clean)`, `(integrator)` or `(spec)` is not a rewrite bead, and step 3 is skipped.
   `--role clean|integrator|spec|none` sets the role directly.
3. For a rewrite bead it unshallows the checkout (the rig worktrees are shallow, and
   blame exits 2 without the history), keeps `OBDDROID_ANDROBD_CACHE` outside the
   worktree (default `~/.cache/obddroid-provenance/AndrOBD.git`), and runs the path,
   overlap (`--refresh --changed-only`) and blame gates as below, with `--integrator`
   for an integrator bead. The overlap gate checks only the lines the branch added
   (obd-wja): a match already on the target branch is not the MR's to fix, and main
   itself need not pass a whole-tree run. `--whole-tree` drops `--changed-only` for an
   audit; it has no place in the land gate.

Any check that exits 1 or 2, and a bead it cannot identify, prints `FIX-FIRST <check>`
and the script exits non-zero: the MR does not land. Path-gate `REVIEW` lines pass, are
printed as `REVIEW-FOR-MAYOR`, and with `--notify-mayor` are mailed to `mayor/` for
sign-off. `--offline` and `--no-upstream` pass through to the overlap gate;
`--no-unshallow` skips the fetch.

The same steps by hand:

On every merge request whose bead title carries `(clean)`, `(integrator)` or `(spec)`
(the rewrite beads, PLAN.md section 4.3), from the root of a checkout of the merge
request branch with the target branch fetched:

```bash
git fetch --unshallow 2>/dev/null || true     # blame needs the full history
git fetch origin main
export OBDDROID_ANDROBD_CACHE=~/.cache/obddroid-provenance/AndrOBD.git   # outside any worktree

python3 tools/provenance/path_check.py    --base origin/main --title "<bead title>"
python3 tools/provenance/overlap_check.py --base origin/main --refresh --changed-only
python3 tools/provenance/blame_check.py
```

For an `(integrator)` bead, add `--integrator` to the overlap and blame runs. They then
also check every file that the path gate prints as `ADDED` (see Roles below):

```bash
python3 tools/provenance/overlap_check.py --base origin/main --refresh --changed-only --integrator
python3 tools/provenance/blame_check.py   --base origin/main --integrator
```

`--extra-files <list>` (one path per line) adds files by hand instead.

- The first overlap run mirrors https://github.com/fr3ts0n/AndrOBD into the cache.
  `--refresh` fetches it again so `master` is current; if the fetch fails, the run warns
  and uses the cached refs. `--offline` never touches the network and fails if a ref is
  missing. The script refuses a cache path inside the worktree: upstream text is never
  stored in the repository, and upstream and derived file contents are read into memory
  only.
- **Output.** File names and counts only. A reviewer who has to see the matching lines
  passes `--show` to `overlap_check.py` or `blame_check.py` (PLAN.md: for reviewers
  only).
- **Path gate `REVIEW` lines.** A change to `tools/provenance/` (including
  `new-packages.txt`) passes the gate but is printed as `REVIEW`. The mayor signs these
  off, because a branch that adds a root to `new-packages.txt` widens what clean beads
  may write.
- **Whole tree.** Without `--changed-only`, the overlap gate checks every file under
  the new-package roots, not only the changed ones, so the same command serves the
  close-out (R7) and audits; the blame gate always checks the whole tree.
  `overlap_check.py --changed-only` limits a run to the lines the branch added since the
  merge base (`git diff -U0` hunks), in the files it changed: lines already in a file
  were gated when they landed (obd-bd2). A file the branch adds, or moves into the new
  packages from another path, is checked whole. The whole-tree run still sees every
  line, so it catches matches that arrive one or two per branch.
- **Roles.** `--title` reads the role from the bead title; `--role clean|integrator|spec`
  sets it directly.
  - clean: only the new packages, `docs/`, `tools/provenance/`, and build-file lines that
    name the new packages or their source sets. Never `derived-paths.txt` or a path it
    lists.
  - integrator: call-site edits, moves, deletions, build files, `docs/`,
    `derived-paths.txt` and new files under a `legacybridge` package are fine. Any other
    new file is allowed if no `derived-paths.txt` entry covers it. Such a file is
    printed as `ADDED`, and `--integrator` makes the overlap and blame gates check it
    like a file in a new package (obd-it2). New files under `app/src/test/` and
    `app/src/androidTest/` are not counted. A file at a derived path fails. The new
    packages at the merge base are never edited. A root the branch adds to
    `new-packages.txt` is flagged `REVIEW`, and its files are integrator-added.
  - spec: `docs/` only.
  - Any role: a file copied from a derived path fails.

## Rules the gates follow

- **Normalisation** (PROVENANCE.md section 2): `fr3ts0n` becomes `obddroid` (any case);
  comments are removed (`//` and `/* */` in Java, Kotlin and Gradle; `<!-- -->` in XML;
  `#` lines in tables and properties); whitespace is collapsed; `import` and `package`
  lines, brace-only lines, bare `return`/`break`/`continue` and lines under 14 characters
  are dropped. A file fails with 3 or more distinct matching lines (`--min-lines`).
- **One-line idioms** (obd-bd2). Lines that only repeat names any Java program would
  write do not count as matches in either gate: `this.x = x;`, catch clauses, `return x;`,
  field declarations without an initialiser, `if (x == null) {`, `if (!x) {`,
  `switch (x) {`, `x = <literal>;`, `x.close();`-style calls with no arguments,
  signatures with no parameters, annotations with at most one plain argument, and
  asserts whose arguments are only literals and argument-free accessors. The patterns
  are `IDIOMS` in `provenance_common.py`. A copied block still fails on the lines
  around them. `overlap_check.py --count-idioms` counts them again.
- **Lines written against the new code** (obd-pcy). Derived files include glue and call
  sites written after the new packages existed (`legacybridge/`, a derived activity that
  switches on a new enum). The overlap gate leaves out of the derived reference every
  derived line that names a *new-API identifier*: a type, enum constant, method or
  `static final` constant that a file under the new-package roots declares, that no
  derived file declares, and that AndrOBD (either ref) never names. Such a line was
  written against the new code, not taken from AndrOBD. A method copied from a derived
  file brings its declaration along, so its name stays derived and the copy still fails;
  lines that name only AndrOBD's words still count. The run prints how many lines it
  left out; `--count-new-api` keeps them. With `--no-upstream` the AndrOBD names are not
  known, so more lines are left out than in the full run. Declarations are read with
  regular expressions (`provenance_common.declared_identifiers`), not a parser.
- **XML layout idioms** (obd-1oo, mayor's ruling on obd-7ba.14). In `res/**/*.xml` the
  overlap gate does not count, against AndrOBD or the derived files:
  - closing tags (`</LinearLayout>`) and opening tags with no attribute on the line
    (`<TextView`);
  - attribute lines (with or without the opening tag, `/>` or `>`) whose every value is
    a literal (`vertical`, `match_parent`, `16dp`, `#DE000000`), an `@android:` or
    `?android:` reference, `@null`, or a reference to a resource that is *not declared
    only in derived files*. A resource is declared by its file under `res/<type>/`, by
    a `<string>`, `<color>`, `<style>`, `<item type="id">` ... entry in a values file,
    or by `@+id/` in any res XML; the declarations are read from the tree at the merge
    base. A library resource, declared nowhere in the tree, is an idiom.
  These still count: a reference (`@id/`, `@+id/`, `@string/`, `@layout/`, `@dimen/`,
  `?attr/` ...) declared in a derived file and in no non-derived file other than the one
  being checked; a tag, `class`, `android:name`, `tools:context` or `onClick` that names
  a class or method only derived code declares (a derived custom view); a literal with
  two or more words (prose, such as hard-coded text); and any line that is not tags and
  attributes only (`<string name="x">Text</string>`). `--count-idioms` counts XML idioms
  too.
- **API vocabulary** (obd-1oo, extends obd-pcy). In Java and Kotlin, a line that matches
  only the derived files, not AndrOBD, is not counted when every name on it (outside
  string and number literals) is API vocabulary:
  - declared by a non-derived file of OBD-Droid at the merge base: types, methods,
    constants, enum constants, fields, locals and parameters; the file under check does
    not vouch for itself, under its path at the merge base either when it was moved; or
  - an SDK or library name: declared by no derived file and no AndrOBD file (methods
    marked `@Override` there do not count as declarations). A member named through such
    a type (`AlertDialog.Builder`, `View.GONE`) is one too.
  `R.<type>.<name>` is read as a resource reference, under the XML rule above. Lines
  that match AndrOBD keep counting at full strength; so do lines with a prose string
  literal (two or more words) and lines with no name at all (rows of numbers). Names
  are read with regular expressions (`provenance_common.declared_identifiers` with
  `locals_too`), not a parser. The run prints how many lines each rule left out;
  `--count-vocabulary` counts them. `--show` marks a derived match that AndrOBD also
  holds with `(also upstream@...)`.
- **Derived paths for blame.** Every version of `derived-paths.txt` in the history
  counts, so a path stays covered after the integrator deletes it and its entry. Each
  listed file's earlier names (`git log --follow`) count too.
- **Lines blame does not count.** `git blame -C -C` gives a line that carries no
  expression to whichever older file first held it, so a fresh `import java.util.List;`
  or blank line can trace to the fork commit (obd-u46). The blame gate skips the lines
  normalisation drops (blank, `package` and `import` lines, brace-only lines, bare
  `return`/`break`/`continue`, lines under 14 characters) and lines on
  `boilerplate-allowlist.txt`. Unlike the overlap gate it still counts comments: a copied
  comment is copied text. `--all-lines` counts every line; `--allowlist` names another
  allowlist file.
- **XML layout idioms in blame** (obd-i33, mayor's ruling). `-C -C` also gives a generic
  attribute line (`android:layout_width="match_parent"`) to whichever older layout held
  it first, so the blame gate skips the res XML lines the overlap gate's XML idiom rule
  accepts (above), with the same vocabulary, read at merge-base(rev, `--base`). Lines
  naming ids, strings, layouts, dimens or views that only derived files declare still
  count. AndrOBD's declarations join the vocabulary when the upstream mirror is cached
  (blame never fetches it; `--cache` names it, `--no-upstream` leaves it out). If
  `--base` is not in the history the vocabulary cannot be built and XML idioms count.
  `--count-idioms` (or `--all-lines`) counts them.
- **Shallow clones.** Blame cannot see past a shallow boundary. Lines blamed on it are
  reported as `UNVERIFIED` and the gate exits 2.

## Clean-room search

PLAN.md section 5.2, rule 3: a clean implementer never searches the whole of `app/src`.
`clean_grep` is the one search to use (bead obd-vll). It is not a gate.

```bash
tools/provenance/clean_grep -n <pattern>                    # searches app/src
tools/provenance/clean_grep -l <pattern> -- docs app/src    # other paths go after --
```

- Everything before `--` goes to `git grep` unchanged, so its options work (`-n`, `-l`,
  `-i`, `-w`, `-E`, `-e`, `-C 2`). Options come before the pattern.
- The script adds one exclusion for each line of `derived-paths.txt`, each as its own
  argument. Typing them by hand has failed twice: once they were left out, and once zsh
  passed all of them as a single argument, which excludes nothing and gives no warning.
- Before printing, it checks every result line. If one belongs to a listed path, it
  prints no result and exits 3; stop and say so on the bead.
- `-h` is refused: it hides the file names, so the result could not be checked.
- Exit code: 0 found, 1 nothing found, 2 not searched (the list cannot be read, no
  pattern, not in a repository), 3 refused, anything else is git's own error.

## Tests

```bash
python3 -m unittest discover -s tools/provenance/tests -v
```

The tests build small git repositories from invented text: a planted match fails, clean
code passes. They never open AndrOBD, the network or a derived file.
