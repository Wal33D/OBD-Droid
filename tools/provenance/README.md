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
| Path | `path_check.py` | which paths the merge request touches, by the bead's role; on every merge request, new-package files changed together with derived files or without a clean-room attestation |

## Files

- `new-packages.txt`: the roots of the new, clean-room packages. The overlap and blame
  gates check every file under them; the path gate lets clean beads write there. The
  bead that creates a new package adds its roots (sources, tests, resources,
  transcripts).
- `boilerplate-allowlist.txt`: generic Java, JUnit and Android lines the overlap and
  blame gates do not count. Keep it short; never add a line that is specific to OBD.
- `provenance_common.py`: shared code (git access, path lists, normalisation).
- `blame_lock.py`: lets one blame run at a time work on this machine.
- `blame_cache.py`: what the blame gate keeps between runs (see
  [Blame cache](#blame-cache)).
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
   `(clean)`, `(integrator)` or `(spec)` is not a rewrite bead: its role is `none`, and
   step 4 runs only if the branch changes a file under a new-package root.
   `--role clean|integrator|spec|none` sets the role directly.
3. It runs the path gate on every merge request (obd-3gi), with the role from step 2
   (a checkout that step 4 will gate is unshallowed first).
   If the branch changes a file under a new-package root, it first reads the bead's
   comments (`bd comments <id> --json`) for the clean-room attestation and passes the
   answer on as `--attestation yes` or `--attestation no`. See
   [Review lines on every merge request](#review-lines-on-every-merge-request).
4. For a rewrite bead (unshallowed in step 3: the rig worktrees are shallow, and
   blame exits 2 without the history) it keeps `OBDDROID_ANDROBD_CACHE` outside the
   worktree (default `~/.cache/obddroid-provenance/AndrOBD.git`), and runs the
   overlap (`--refresh --changed-only`) and blame gates as below, with `--integrator`
   for an integrator bead. The overlap gate checks only the lines the branch added
   (obd-wja): a match already on the target branch is not the MR's to fix, and main
   itself need not pass a whole-tree run. `--whole-tree` drops `--changed-only` for an
   audit; it has no place in the land gate.

   A bead with no role gets the same two gates, run as for a clean bead, when its
   branch changes a file under a new-package root (obd-r6r): the roots at the merge
   base plus any root the branch adds; added, changed and deleted files count. The
   script says so first:

   ```
   land: no role, and the branch changes <n> file(s) under a new-package root: overlap and blame run as for a clean bead
   ```

   The path gate still refuses no path of such a bead. When no such file changes, it
   prints `== overlap, blame: skipped (not a rewrite bead, and no file under a
   new-package root changed)`. If the roots cannot be read, the gates run and exit 2.

Any check that exits 1 or 2, and a bead it cannot identify, prints `FIX-FIRST <check>`
and the script exits non-zero: the MR does not land. Path-gate `REVIEW` lines pass, are
printed as `REVIEW-FOR-MAYOR`, and with `--notify-mayor` are mailed to `mayor/` in one
mail per run. The land-bot holds a merge request with such a line, `land: PASS`
included, until the mayor's sign-off is on the bead. `--offline` and `--no-upstream`
pass through to the overlap gate, `--jobs` and `--no-cache` to the blame gate;
`--no-unshallow` skips the fetch.

**Every release run uses `--no-cache`**, so that no release rests on a stored result:

```bash
python3 tools/provenance/land_gate.py --no-cache      # or blame_check.py --no-cache
```

### Review lines on every merge request

Three findings go to the mayor whatever the bead's role is, also when it has none.
All three pass the gate. They name files and counts, never a line of a file:

```
REVIEW <status> <path> (gate tooling changed: the mayor reviews it)
REVIEW <status> <path> (derived list changed: the mayor reviews it)
REVIEW MIXED <n> new-package file(s) and <m> derived file(s) changed in one merge request (PLAN.md 5.3 rule 3); new-package: <files>; derived: <files>
REVIEW UNATTESTED <n> new-package file(s) changed and the bead has no clean-room attestation comment (PLAN.md 5.2 rule 7): <files>
REVIEW UNATTESTED <n> new-package file(s) changed and the clean-room attestation was not checked, no bead was read (PLAN.md 5.2 rule 7): <files>
```

- **Gate files** (obd-r6r). The first wording is printed once for each changed file
  under `tools/provenance/`: the gates, their tests, this README, `new-packages.txt`.
  The second is printed when `docs/rewrite/derived-paths.txt` changes. `<status>` is
  git's letter: `A` added, `M` changed, `D` deleted, `C` copied. A renamed file counts
  under both names and is printed as `R <old path> -> <new path>`. A root added to
  `new-packages.txt` widens what clean beads may write, and an entry taken off
  `derived-paths.txt` narrows what the gates compare with, so the mayor signs off
  every such change. Until obd-r6r these lines were printed for rewrite beads only, and
  never for `derived-paths.txt`: obd-3gi and obd-d46 changed the gates on beads with no
  role and landed with no line.
- **MIXED** (obd-3gi; on 2026-12-23 two maintenance merges changed new-package files
  and derived files in one session, and no gate said so).
  The branch changes at least one file under a new-package root and at least
  one path that `derived-paths.txt` lists. Whoever works on derived files does not edit
  the new packages (PLAN.md 5.3 rule 3).
- **UNATTESTED.** The branch changes at least one file under a new-package root, and no
  comment on the bead is the attestation of PLAN.md 5.2 rule 7. A comment counts when
  it contains `Clean-room: I did not open` (any case); up to 80 characters may stand
  between `Clean-room` and the colon, as in `Clean-room attestation (ghoul, sessions 1
  and 2): I did not open ...`. Notes and the description are not read. Write the
  comment before you run the land gate: with `--notify-mayor` a missing one is mailed.
- **Which lists.** The roots and the derived list at the merge base, plus every entry
  the branch adds to either. Added, changed and deleted files all count, and a renamed
  file counts under both names. The source of a copied file counts as a derived path.
- **Long lists.** Each list in a line holds 10 names at most, then `(+<k> more)`.
  `path_check.py` prints every file as `TOUCHED new-package <path>` or
  `TOUCHED derived <path>`; these lines are not mailed.
- **The attestation answer.** `path_check.py` does not read beads. It takes
  `--attestation yes|no|unchecked` (default `unchecked`, which is reported like `no`,
  in the last wording above). `land_gate.py` reads the comments of the bead it found.
  `land_gate.py --attestation yes|no` gives the land-bot's own answer and skips the
  lookup. With `--title` or `--role` there is no bead id, so without `--attestation`
  the answer is `unchecked`; so it is when `bd comments` fails (a `WARN` line says so).
- An `(integrator)` or `(spec)` bead that changes a new-package file still fails the
  path gate as before; the lines above come with the `FAIL`.

The same steps by hand, from the root of a checkout of the merge request branch with the
target branch fetched. The path gate runs on every merge request. The overlap and blame
gates run when the bead title carries `(clean)`, `(integrator)` or `(spec)` (the rewrite
beads, PLAN.md section 4.3):

```bash
git fetch --unshallow 2>/dev/null || true     # blame needs the full history
git fetch origin main
export OBDDROID_ANDROBD_CACHE=~/.cache/obddroid-provenance/AndrOBD.git   # outside any worktree

python3 tools/provenance/path_check.py    --base origin/main --title "<bead title>" --attestation yes|no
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
- **Path gate `REVIEW` lines.** A change to anything under `tools/provenance/`
  (including `new-packages.txt`) or to `docs/rewrite/derived-paths.txt` passes the gate
  but is printed as `REVIEW`, and so are `MIXED` and `UNATTESTED`. All of them are
  printed on every merge request, whatever the role (see
  [Review lines on every merge request](#review-lines-on-every-merge-request)).
- **Whole tree.** Without `--changed-only`, the overlap gate checks every file under
  the new-package roots, not only the changed ones, so the same command serves the
  close-out (R7) and audits; the blame gate always checks the whole tree.
  `overlap_check.py --changed-only` limits a run to the lines the branch added since the
  merge base (`git diff -U0` hunks), in the files it changed: lines already in a file
  were gated when they landed (obd-bd2). A file the branch adds, or moves into the new
  packages from another path, is checked whole. The whole-tree run still sees every
  line, so it catches matches that arrive one or two per branch.
- **Roles.** `--title` reads the role from the bead title; `--role
  clean|integrator|spec|none` sets it directly.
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
  - none (a title without a role): no path is refused; the `REVIEW` lines apply, and
    `land_gate.py` runs the overlap and blame gates when a new-package file changes.
  - clean, integrator or spec: a file copied from a derived path fails.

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
- **API vocabulary in blame** (obd-2d1, mayor's ruling 2026-12-24). `-C -C` traces a
  call to OBD-Droid's own helper to a derived file as soon as a derived file makes the
  same call. So in Java and Kotlin the blame gate does not count a line traced to a
  derived path when the overlap gate's API vocabulary rule (above) accepts it: every
  name on it is declared by a non-derived file at merge-base(rev, `--base`) other than
  the file under check, or is an SDK name, and the rest is literals. Blame is stricter
  than the overlap gate in two ways:
  - a line with a comment on it always counts;
  - the names declared by the version of the derived file the line is traced to are
    derived names, so a declaration moved out of a derived file keeps counting after
    the derived file has lost it.

  These also keep counting: lines traced to the fork or re-import commit, lines AndrOBD
  also holds, prose string literals, lines with no name, and lines naming something
  only derived files or AndrOBD declare. The rule needs the upstream mirror: if it is
  not cached, or `--base` is not in the history, API vocabulary lines count and the run
  says so (`--no-upstream` applies the rule without AndrOBD). Each file with such lines
  is printed as `NOT-COUNTED <file>: <n> line(s)`, and `--show` prints the lines.
  `--count-vocabulary` (or `--all-lines`) counts them.
- **Shallow clones.** Blame cannot see past a shallow boundary. Lines blamed on it are
  reported as `UNVERIFIED` and the gate exits 2.
- **Blame jobs** (obd-51z). `blame_check.py --jobs N` runs N `git blame` processes at
  once, each at nice 10: 1 to 4, default 2. It changes only when they run. Files are judged and printed
  in the same order, so the output is the same for every N, and an error in one file
  still exits 2 and names it. `--jobs 1` is the serial run.
- **One blame run at a time** (obd-f8y, mayor's rule 2026-12-25). `git blame` is heavy, and
  two runs beside a build once stopped the beads database for everyone. A run takes a
  lock before it blames (`blame_lock.py`: `flock` on
  `~/.cache/obddroid-provenance/blame.lock`, one file for every checkout). The system
  releases it when the process ends, also when it is killed; do not delete the file. A
  second run prints `blame: waiting for another blame run on this machine (pid ...)`,
  waits, and after 30 minutes stops with exit 2, never with a PASS. A run whose files are
  all reused from the cache below blames nothing and does not wait.
  `OBDDROID_BLAME_LOCK` names another lock file; it is for the tests.

### Blame cache

`git blame -C -C` over every new-package file is nearly all of a land gate's time, and few
files change between two merge requests. So the blame gate does not blame a file again when
it passed before and nothing it was blamed under has changed (obd-f8y, `blame_cache.py`).

- **What is kept.** For each line of a file that passed: the commit, path and line number
  git traced it to. No text, and no verdict: every line is judged again on every run, with
  that run's lists, earlier names and vocabulary. This matters because a PASS can end
  while the file stays the same, for example when a helper's only non-derived declaration
  leaves main (the API vocabulary rule).
- **When it is used.** The file's path, its blob and the last commit that touched it are
  the same, and so are `derived-paths.txt`, `new-packages.txt`, everything in this folder
  except this README and the tests, git's version and its `blame.*` and `diff.*` settings.
  Otherwise, and when an entry is missing or damaged, the file is blamed again. A file
  that failed is never kept.
- **Full runs.** The first run of each day in a checkout blames every file, and so does
  `--no-cache`. Both start the cache again from their own results.
- **Never** in a shallow clone, or with replace refs or grafts: there a commit id does not
  stand for its history.
- **Where.** `provenance-blame-cache.json` in the checkout's own git directory (`git
  rev-parse --absolute-git-dir`; each worktree has its own). It is never committed, and
  deleting it is safe.
- **What the output says**, on one line:

  ```
  blame: cache: reused the origins of 237 of 239 file(s), blamed 2
  blame: full run (the first run today); all 239 file(s) blamed
  blame: cache off (shallow clone); all 239 file(s) blamed
  ```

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
