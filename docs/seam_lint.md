# SeamLint: checking a seam before comparing

SeamLint checks a `VerifierSeam` and the captures of its reference screen
before any candidate is compared with them, so that a report about the
candidate is not caused by the seam. Five static rules (S0 to S4) read the seam
source, and two runtime rules (R1 and R2) read the capture files of the
reference screen and, when given, a coverage report of its capture.

## Reference and candidate

The reference screen `L` is the screen that the seam was written against: the
legacy View screen of a migration, or the Compose screen at the base commit of
a regression check. The candidate screen `M` is the migrated screen, or the
Compose screen at the edited commit. The rules hold for both uses, so `Ref ==
Ref` means two captures of `L`, whichever toolkit `L` is in.

A seam that passes SeamLint can be trusted without reading it line by line: it
reads no UI internals that `M` may replace, idles both screens the same way,
anchors on a host that `M` keeps, probes the storage that `L` writes, captures
`L` the same way twice, and shows seeded content.

## Rules

| Rule | Name                 | Reads                     | An error when                      |
| :--- | :------------------- | :------------------------ | :--------------------------------- |
| S0   | Parses               | seam source               | never (warnings only)              |
| S1   | No UI reflection     | seam source               | it reads UI internals              |
| S2   | Symmetric idling     | seam source               | `awaitIdle()` moves a clock        |
| S3   | Neutral host anchors | seam source               | never (warnings only)              |
| S4   | Persistence guard    | seam and screen sources   | storage has no `Fact` probe        |
| R1   | `Ref == Ref`         | two captures of `L`       | they differ, or a trace threw      |
| R2   | Non-vacuous seed     | captures, coverage of `L` | the migrated roots show no content |

Findings are errors, warnings, or notes. An error fails the check; a warning
asks a reviewer to look; a note records something worth knowing.

### What a hook covers

The static rules apply to hooks: S1 to `stateProbe()` and `awaitIdle()` for
View reads and to every function for reflection, S2 to `awaitIdle()`, S3 to
`migrationTargets()`, and S4 to `stateProbe()` and `seed()`. A hook covers its
own declaration and every function of the same source that it calls or names
in a callable reference (`post(::settle)`), directly or through other helpers,
so a View read or a clock advance in a private helper
is found, and the finding names the helper, as in
`` `awaitIdle()` (through `settle()`) ``. A `Fact` built in a helper counts for
`stateProbe()`; a `Fact` in a function that `stateProbe()` never calls does
not.

The source is parsed with the Kotlin compiler's parser (`SeamSource`), not
compiled: the checks read the syntax tree, so comments and the text of string
literals never count as code, the code of `${...}` templates does, and a
function ends where the parser ends it, whatever its body spans. Names are not
resolved: a call reaches every function of the source with that name, and
calls into other files are not followed. A seam with syntax errors is still
checked, as far as the parser recovers, with a warning (S0) that names the
lines.

### S1: No UI reflection

Reflection (`getDeclaredField`, `declaredFields`, `getDeclaredMethod`,
`declaredMethods`, `Class.forName`, `declaredMemberProperties`,
`declaredMemberFunctions`, and the non-declared `getField`, `fields`,
`getMethod`, `methods`, `memberProperties`, `memberFunctions`, `javaField`,
`isAccessible`, `setAccessible`) anywhere in the seam is classified by the
words of the identifiers and strings on its line and the lines around it, in
the same function, split at camel case (`mainViewModel` gives `main`, `view`,
`model`):

*   **UI code** (`activity`, `fragment`, `dialog`, `view`, `adapter`, `holder`,
    `presenter`, `binding`, `widget`, `recycler`, `toolbar`, `layout`,
    `window`): an error. A migration replaces those classes and their fields.
*   **A dependency locator** (`dagger`, `hilt`, `koin`, `component`,
    `injector`, `application`, `database`, `dao`, `room`, `repository`,
    `retrofit`, `http`, `dispatchers`, `singleton`, `instance`, ...): a note.
    Reaching a database or an injector does not depend on the UI toolkit.
*   **Both**: a warning, to check that it reads no UI state, except in
    `stateProbe()`, `awaitIdle()`, or a helper they call, where a UI word makes
    it an error whatever else the lines name.
*   **Neither**: an error in `stateProbe()`, `awaitIdle()`, or a helper they
    call, where the read state may move with the migration; a warning
    elsewhere.

`stateProbe()` and `awaitIdle()` must not read the View hierarchy
(`findViewById`, `requireViewById`, a View binding, Espresso `onView`). A
binding read is an error, as is any read when the whole screen migrates or the
read names an `R.id` of a View that the task migrates; another read is a
warning, since the View may stay but a fact from the app's state is more robust.

### S2: Symmetric idling

`awaitIdle()` must idle each screen until it is idle, not move a clock: a
screen that is idle earlier would then be captured at another time than the
other. These are errors in `awaitIdle()` and its helpers:
`ShadowLooper.idleMainLooper(duration)`, `idleFor(...)`,
`ShadowSystemClock.advanceBy(...)`, `advanceTimeBy(...)`,
`SystemClock.setCurrentTimeMillis(...)`, `Thread.sleep(...)` (also a bare
`sleep(...)` imported from `Thread`, and `TimeUnit.<unit>.sleep(...)`),
`SystemClock.sleep(...)`, `advanceTimeByFrame()`,
`runUiThreadTasksIncludingDelayedTasks()`, and `runToEndOfTasks()`. A
wall-clock sleep inside a loop that a condition ends (a `while` or `do` loop,
or a `for` or `repeat` body that breaks or returns) is a note rather than an
error: it polls background threads without moving any clock that the screens
read, and the condition ends the wait. A sleep in a loop that runs a fixed
number of times is a fixed wait, and `SystemClock.sleep(...)` moves the system
clock under Robolectric, so both stay errors. `idleMainLooper()` without a
duration is fine, and so is a clock move in `seed()`, which runs the same way
before both screens open.

### S3: Neutral host anchors

`migrationTargets()` should return a container that the migration keeps. When
the whole screen migrates, an app `R.id` without `android.R.id.content` is a
warning: a migration to `ComponentActivity.setContent {}` removes the app's
containers, and the gate then finds no root. `findViewById(...)!!` is a warning
too: it throws instead of returning no root when the migrated screen no longer
inflates that View.

### S4: Persistence guard

When the task declares storage (`SeamTask.dataStorage`), `stateProbe()` must
emit at least one `Fact`; otherwise a candidate that drops a write would match.
Without a declaration, the sources of the screen and its state holders, when
given, are scanned for writes: `SharedPreferences` (`edit()`, `putString`,
...), DataStore (`edit {}`, `updateData {}`), and Room (`@Insert`, `@Update`,
`@Delete`, `@Upsert`, a writing `@Query`, a DAO's `insert...` call). A write
without facts is an error that names the file and line. A `seed()` that sets up
storage while `stateProbe()` emits no fact is a warning: the screen may only
read it.

A `stateProbe()` that calls code outside the seam source (a probe object of the
app's tests) may build its facts there, so its missing facts are warnings
rather than errors; logging and printing calls (`println`, `Log.d`, ...) do not
count as such code.

### R1: `Ref == Ref`

Capturing `L` twice in a row and matching the captures with
`EquivalenceMatcher` must give `MATCHED` in every category that decides:
behavior, component, and, when strict, accessibility and test selectors. Any
other verdict, `UNMATCHED` or `UNVERIFIED`, is an error whose details are the
compact diff: the screen, the seed, or the idling is not deterministic (an
unsettled asynchronous load, a wall-clock time in an intent), and a diff against
a candidate would report the same difference. A style difference is a warning,
since style does not decide. The migration gate is not read: `L` need not be
Compose.

The traces of `L` must run cleanly: an exception while opening the screen or in
a step is an error; a step whose target is `UNRESOLVED` or `AMBIGUOUS`, an
unverified step, and an unverified probe are warnings.

### R2: Non-vacuous seed

Under each profile, the screen as it opens must show at least one non-blank
text or one image that overlaps a migrated root (`GateFacts.roots`): an area
shared with the root, not only an edge. Otherwise `seed()` renders nothing to
compare, and every candidate would match. A screen whose texts in the roots are
all error texts (`Something went wrong`, `An error occurred`, `Unable to load
...`, `No internet connection`, ...) is an error too, even next to an icon. A
capture without migrated roots counts the whole screen, with a note. A profile
that the task expects but that was not captured is an error.

#### Coverage of the reference screen

A seed can show some content and still leave most of the screen's code idle:
an empty list, a missing optional field, a branch that only other data takes.
Writing the mock data of `seed()` is the seam author's work, not the oracle's,
so R2 measures it instead: given a coverage report of the run that captured
`L` (`--coverage`), it reads the line and branch coverage of the screen sources
(`CoverageLint`) and warns when the line coverage is below a recommended
minimum (`--min-coverage`, 50% by default), asking the author, or an agent, to
enrich `seed()`.

*   **Reports.** A JaCoCo XML report (the Gradle build, `jacocoTestReport`) or
    an LCOV file (`bazel coverage` writes `coverage.dat`), told apart by their
    content. The DTD that a JaCoCo report names is not loaded and external
    entities are not resolved, so reading needs no network. An XML file whose
    root is not `<report>` (a Cobertura report, for example) is rejected.
    Several reports merge by path: a line or an LCOV branch counts as covered
    when any report covers it. A JaCoCo `<line>` gives only the counts of its
    missed and covered branches (`mb`, `cb`), not which branches ran, so the
    branches of a line in two JaCoCo reports merge as the larger covered count,
    and reports of the two formats for one file are not merged branch by
    branch. A JaCoCo source file without `<line>` elements counts by its
    `LINE` and `BRANCH` counters, and an LCOV record without `DA:` lines by
    `LF:` and `LH:`.
*   **Scope.** Each `--screen-source` picks the files of the report whose paths
    end in the most path segments of it, at least the file name: a full path
    picks the file of its package even when another package has a file of that
    name, and a file name alone picks every file of that name, with a note. A
    screen source that the report does not list is a note. Without
    `--screen-source`, every file of the report counts.
*   **Findings.** Line coverage below the minimum is a warning that names the
    files with the lowest coverage and their uncovered lines; coverage at or
    above it is a note. Screen sources without executable lines in the report
    are a warning too: the capture ran without coverage, or `--screen-source`
    names other files. A line counts as covered when any of its code ran, as in
    JaCoCo, and percentages are rounded down.

## Command line

```shell
gradle :seamlint:seamLint --args="\
    --seam /path/to/ArticleSeam.kt \
    --screen-source /path/to/ArticleActivity.kt \
    --data-storage room --entire-migration \
    --reference /tmp/article/ref1 --reference-again /tmp/article/ref2 \
    --profiles phone_compact,phone_tall,tablet \
    --coverage /tmp/article/coverage.dat --min-coverage 60"
```

With Bazel (in `java/com/google/uiverification/seamlint`):
`bazel run :seam_lint -- ...`.

*   `--seam`: the static rules on a seam source.
*   `--screen-source` (repeatable), `--data-storage <kinds>`,
    `--entire-migration`, `--views-to-migrate <ids>`: the task's declarations
    (`SeamTask`), comma separated.
*   `--reference`: R2 and the trace health of R1 on a capture directory of `L`.
*   `--reference-again`: a second capture of `L`, taken right after the first,
    for the `Ref == Ref` diff of R1; `--strict` and `--accessibility <mode>`
    are passed to the diff.
*   `--coverage <file>` (repeatable): the coverage part of R2 on JaCoCo XML
    reports or LCOV files of the capture of `L`, scoped to the screen sources;
    `--min-coverage <percent>`, an integer from 0 to 100, sets the recommended
    minimum line coverage (50 by default) and needs `--coverage`.
*   `--json <file>`: the report as JSON too, with the seam metrics and the
    coverage (per file, with the first uncovered lines).

It prints the seam metrics (lines of code in total and per hook, `Fact` sites
in `stateProbe()`, `UiTrace` calls), the coverage (`coverage: 42/60 lines
(70%), 8/12 branches (66%) across 2 files`), one line per finding, and a last
line `seam lint: PASS` or `seam lint: FAIL` with the counts. It exits with 0
when no finding is an error, 1 when one is, and 64 on wrong arguments or files.

## Limits

*   The static rules match names in the syntax tree, not resolved symbols: a
    reflective call through an alias, a View read through an extension in
    another file, or a clock advance in a library helper is not seen.
*   Reachability follows calls and callable references to functions of the
    seam source by name. It does not follow a lambda stored in a property and
    called through it, a property getter, an `init` block, or an infix call, so
    a clock advance or a View read placed there is not seen.
*   Classifying reflection by words can be wrong both ways: a generic locator
    word near UI-coupled reflection outside the hooks downgrades it to a
    warning. The classification is in the message, and warnings ask a
    reviewer to decide.
*   S4 checks that some `Fact` is reachable from `stateProbe()`, not that the
    facts cover the writes it found: a constant fact silences it. It also
    treats any call that leaves the seam source as a place where facts may be
    built, whatever the probe does with its result.
*   S4 sees writes in the sources it is given. A write in a repository or a
    worker that the task does not list is not seen.
*   R1 catches nondeterminism that shows within two runs. A difference that
    shows once in many runs needs more captures.
*   Coverage tells how much code ran, not whether the captures compare it: a
    line that runs while the screen opens counts even when no trace or fact
    shows its effect. The minimum is a recommendation, so low coverage is a
    warning, never an error.

## Tests

`SeamSourceTest` checks what the checks read from the syntax tree: comments,
strings and templates, the functions and where they end (block and expression
bodies, functions without a body, extension functions, nested functions), what
a hook reaches, loops, and syntax errors. `SeamLintTest` checks each static
rule, both its findings and the code it must leave alone (comments, strings,
helpers it does not reach), and the metrics. `SeamLintReportTest` checks the
report, `ReferenceLintTest` checks R1 and R2 on capture files written with
`CaptureFiles`, `CoverageLintTest` reads JaCoCo reports (with their `DOCTYPE`,
offline) and LCOV files and checks the scope and the minimum of the coverage,
and `SeamLintMainTest` the command line.
