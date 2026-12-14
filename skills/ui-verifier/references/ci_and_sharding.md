# UI Verifier: Workflows, CI Presubmit, Display Profiles, Sharding, and SeamLint

## 4. Workflow A: View -> Compose migration

Directories: keep captures outside `build/`, which `./gradlew clean` wipes. Use absolute paths and
run the commands from the repository root.
```bash
UIV="$(git rev-parse --show-toplevel)/.ui-verifier/NoteEditor"    # add .ui-verifier/ to .gitignore
```

**A1. Before touching app code.**
- Do the setup (§1).
- Write the seam with `override val autoTraces: Boolean = true` and the two tests (§2).
- Decide which optional checks you want (§6), because the baseline must be captured with their
  capture flags. For TalkBack parity, use `-Dui_verification.accessibility=true` on **both**
  captures and diff with `-Dui.verifier.accessibility=strict`.
- Record the baseline commit: `BASELINE_SHA=$(git rev-parse HEAD)`.

**A2. Capture the View baseline. Explore once, all profiles in one command.**
```bash
rm -rf "$UIV/legacy"
./gradlew :app:<TestTask> --tests 'com.example.notes.NoteEditorUiCaptureTest*' \
    -Dui_verification.output_dir="$UIV/legacy" -Dui_verification.autotraces=explore \
    -Dui_verification.accessibility=true
```
Then check the seam:
- `cat "$UIV/legacy/phone_compact/nondeterminism.json"` lists values that differed between two
  replays of the View code.
  - App-generated ids and random tokens are fine.
  - Values from the seam (the time, unsorted collections, data still loading) are seam bugs: fix
    `seed()` / `stateProbe()` / `awaitIdle()` and capture again.
- `head -40 "$UIV/legacy/phone_compact/coverage.txt"`: what the traces exercised and missed (7.3).
  - Fix missing parts by changing `seed()` (e.g. an empty list hides rows), adding `inputCases()`,
    or adding hand traces. Then capture again.

**A3. Migrate.**
- Keep the target id: make the container a `ComposeView` with that id, or put a `ComposeView`
  inside it and call `setContent {}`. Alternatively target `android.R.id.content`.
- Rebuild every child in Compose with the same visible texts, hints/labels, content descriptions,
  icons, and states (enabled, checked, selected, focused, error). Traces find elements by these.
- Wire the same business logic: intents (same extras and flags), results, DB and pref writes,
  network calls.
- Keep the theme and resources (strings, dimens, colors, drawables).
- Embedded Views under the target fail the gate. Exceptions:
  - The default-excluded platform views are allowed when embedded with `AndroidView`: `WebView`,
    Play services `MapView` / `AdView` / `BaseAdView`, `SurfaceView`, `TextureView`, CameraX
    `PreviewView`.
  - For another View you must keep (a chart, a player), declare it on both sides
    (`excludedClasses()` or `verifierSkip`, §8.5). It is then not verified.

**A4. Capture the candidate and diff. Repeat until `overall: MATCHED`.**
```bash
rm -rf "$UIV/migrated"
./gradlew :app:<TestTask> --tests 'com.example.notes.NoteEditorUiCaptureTest*' \
    -Dui_verification.output_dir="$UIV/migrated" -Dui_verification.baseline_dir="$UIV/legacy" \
    -Dui_verification.accessibility=true
./gradlew :app:<TestTask> --tests 'com.example.notes.NoteEditorUiDiffTest*' \
    -Dui_verification.legacy_dir="$UIV/legacy" -Dui_verification.migrated_dir="$UIV/migrated" \
    -Dui_verification.report_file="$UIV/report.txt" -Dui.verifier.accessibility=strict
```
Read the compact summary (§7.1). Fix in this order:
1. **behavior** (side effects, state probes, steps not run, exceptions);
2. **component** (missing or unexpected elements, text, image, toggle/enabled/focus state);
3. **accessibility**, if strict;
4. **migration gate** (`not compose:` lines);
5. **style** last: one pass, without breaking MATCHED.

For the style pass, capture both sides with `-Dui_verification.screenshots=true` (re-capture the
baseline from the worktree below) and render side-by-side HTML (§8.2).

**Re-capturing the baseline** after a seam bug, or to add capture flags. Never capture the
baseline from migrated code. Capture it from a worktree of the baseline commit, with your current
test and build files copied in. Build files are copied here because the old commit lacks the §1
setup. If the migration also bumped library versions, revert those lines in the worktree copy:
the baseline must be built with the original libraries.
```bash
copy_verifier_files() {   # $1 = base commit, $2 = worktree dir; run from the repository root
    for f in $(git diff --name-only --diff-filter=d "$1" -- '*.gradle' '*.gradle.kts' '*.toml' '*/src/test/*') \
             $(git ls-files --others --exclude-standard -- '*/src/test/*'); do
        mkdir -p "$2/$(dirname "$f")" && cp "$f" "$2/$f"
    done
    if [ -f local.properties ]; then cp local.properties "$2/"; fi
}
WT="$(mktemp -d)/baseline-wt"
git worktree add "$WT" "$BASELINE_SHA"
copy_verifier_files "$BASELINE_SHA" "$WT"
# also copy test-only host files you added under src/debug (e.g. TestFragmentHostActivity + manifest)
rm -rf "$UIV/legacy"
(cd "$WT" && ./gradlew :app:<TestTask> --tests 'com.example.notes.NoteEditorUiCaptureTest*' \
    -Dui_verification.output_dir="$UIV/legacy" -Dui_verification.autotraces=explore \
    -Dui_verification.accessibility=true)
```

Do not weaken the check to get a pass. Each of these hides real differences:
- narrowing `migrationTargets` or the exploration scope;
- lowering budgets;
- removing input cases or state probes;
- adding exclusions or markers for Views you migrated.


---

## 5. Workflow B: Compose regression testing (local + CI)

The seam is the same kind as in Workflow A. For an already-Compose screen:
- `migrationTargets`: return `android.R.id.content` (for `setContent {}` and standalone
  composables), the fragment container, or the `ComposeView`. The gate then passes and guards
  against View code creeping in.
- Never use an always-empty implementation: the gate is UNVERIFIED and the diff fails.
- Legitimate `AndroidView` interop that is not default-excluded fails the gate even when the
  baseline has it too, because the baseline side is never judged. Declare it on both builds:
  `override fun excludedClasses() = Exclusions.DEFAULT_CLASSES + ExcludedClass("com.example.ChartView")`,
  or `Modifier.verifierSkip()` on the `AndroidView` (§8.5).
- For fast presubmits, use hand-written `traces()` (`autoTraces = false`). Use auto traces for
  nightly runs, or commit their `autotraces.json` (option 1) so PRs only replay.
- Every capture flag a PR diff depends on must be set on **both** the baseline and the candidate
  capture (§6): `accessibility`, `test_selectors`, `frames`. `held` needs no capture flag.

### Option 1: committed baselines (fast PR job)

Generate the baseline on `main`, one screen per invocation. Run this **in the same CI image or
container as the PR job** (for example as a manual "regenerate UI baselines" CI job). Then commit
the result, or upload it as a CI artifact. The `autotraces=explore` flag matters only for seams
with `autoTraces = true`.
```bash
ROOT="$(git rev-parse --show-toplevel)"
BASE="$ROOT/app/src/test/ui-baselines"
rc=0
for screen in NoteEditor Search; do
    rm -rf "$BASE/$screen"
    ./gradlew :app:<TestTask> --tests "*.${screen}UiCaptureTest*" \
        -Dui_verification.output_dir="$BASE/$screen" \
        -Dui_verification.autotraces=explore -Dui_verification.accessibility=true || rc=1
done
exit $rc
```
Commit every file under `$BASE/<screen>/<profile>/` except `screenshots/`, `.parallel/`, and
`timings.json`.

PR job:
```bash
ROOT="$(git rev-parse --show-toplevel)"
BASE="$ROOT/app/src/test/ui-baselines"
CAND="$ROOT/app/build/ui-candidate"
rm -rf "$CAND"
rc=0
for screen in NoteEditor Search; do
    ./gradlew :app:<TestTask> --tests "*.${screen}UiCaptureTest*" \
        -Dui_verification.output_dir="$CAND/$screen" -Dui_verification.baseline_dir="$BASE/$screen" \
        -Dui_verification.accessibility=true || rc=1
    ./gradlew :app:<TestTask> --tests "*.${screen}UiDiffTest*" \
        -Dui_verification.legacy_dir="$BASE/$screen" -Dui_verification.migrated_dir="$CAND/$screen" \
        -Dui_verification.report_file="$CAND/$screen/report.txt" -Dui.verifier.accessibility=strict || rc=1
done
exit $rc
```
- `baseline_dir` is the directory whose `<profile>/autotraces.json` holds the traces. Seams with
  hand traces only ignore it.
- `|| rc=1` keeps the loop going under `set -e` and fails the job if any screen failed. JUnit XML
  is in `app/build/test-results/<TestTask>/`; publish `$CAND/*/report.txt` as artifacts.
- Portability: captures are pixel-precise. Baselines must come from the same OS/CI image, JDK,
  Robolectric version, and Compose version as the PR job. Regenerate them when these change. If
  that is impractical, use option 2.

### Option 2: two-commit comparison (no stored baselines)

Main must already have the §1 Gradle setup; if it does not, land the setup on main first. Never
copy build files or version catalogs from the change into the base worktree. A dependency bump
(Compose BOM, Material, Coil) would then be built into the baseline too, and its regressions would
be hidden. Copy only the verifier test sources, and only when they are new in this change.
```bash
copy_seam_files() {   # $1 = base commit, $2 = worktree dir; run from the repository root
    local patterns=('*UiCaptureTest*.kt' '*UiDiffTest*.kt' '*Seam.kt' '*/PendingWork.kt')   # add other shared test helpers
    for f in $(git diff --name-only --diff-filter=d "$1" -- "${patterns[@]}") \
             $(git ls-files --others --exclude-standard -- "${patterns[@]}"); do
        mkdir -p "$2/$(dirname "$f")" && cp "$f" "$2/$f"
    done
    if [ -f local.properties ]; then cp local.properties "$2/"; fi
}
ROOT="$(git rev-parse --show-toplevel)"
UIV="$ROOT/.ui-verifier"                        # writable, gitignored
WT="$(mktemp -d)/base-wt"
git worktree add "$WT" origin/main
copy_seam_files origin/main "$WT"
rc=0
for screen in NoteEditor Search; do
    rm -rf "$UIV/base/$screen" "$UIV/cand/$screen"
    (cd "$WT" && ./gradlew :app:<TestTask> --tests "*.${screen}UiCaptureTest*" \
        -Dui_verification.output_dir="$UIV/base/$screen" -Dui_verification.autotraces=explore) || rc=1
    ./gradlew :app:<TestTask> --tests "*.${screen}UiCaptureTest*" \
        -Dui_verification.output_dir="$UIV/cand/$screen" -Dui_verification.baseline_dir="$UIV/base/$screen" || rc=1
    ./gradlew :app:<TestTask> --tests "*.${screen}UiDiffTest*" \
        -Dui_verification.legacy_dir="$UIV/base/$screen" -Dui_verification.migrated_dir="$UIV/cand/$screen" \
        -Dui_verification.report_file="$UIV/cand/$screen/report.txt" || rc=1
done
exit $rc
```

### Intentional UI changes: updating the baseline

1. Review the diff: read `report.txt`, and for a visual review render the HTML (§8.2). Committed
   baselines have no screenshots, so for HTML capture both sides again with screenshots, replaying
   the committed traces. Run one screen at a time:
   ```bash
   ROOT="$(git rev-parse --show-toplevel)"
   BASE="$ROOT/app/src/test/ui-baselines"
   screen=NoteEditor
   SHOTS="$(mktemp -d)"
   WT="$SHOTS/main-wt"
   git worktree add "$WT" origin/main
   if [ -f local.properties ]; then cp local.properties "$WT/"; fi
   (cd "$WT" && ./gradlew :app:<TestTask> --tests "*.${screen}UiCaptureTest*" \
       -Dui_verification.output_dir="$SHOTS/before" -Dui_verification.baseline_dir="$BASE/$screen" \
       -Dui_verification.screenshots=true)
   ./gradlew :app:<TestTask> --tests "*.${screen}UiCaptureTest*" \
       -Dui_verification.output_dir="$SHOTS/after" -Dui_verification.baseline_dir="$BASE/$screen" \
       -Dui_verification.screenshots=true
   ./gradlew :app:uiVerifierReport -PuiArgs="--reference $SHOTS/before --candidate $SHOTS/after --html $SHOTS/report.html --html-labels before,after" || true
   git worktree remove --force "$WT"
   ```
   `EquivalenceMatcherMain` writes the HTML before exiting. It exits 1 when there are differences, which an
   intentional change has, so the `|| true` keeps the shell going. Alternatively set
   `isIgnoreExitValue = true` on the task.
2. If the change renamed visible texts, labels, or descriptions, update the matching `UiTarget`s
   in hand-written `traces()` and `inputCases()` first.
3. Regenerate the baseline from the new code with the option-1 generation loop (in the CI image).
   - With auto traces, the explore finds new controls and states. A plain rerun without
     `autotraces` fails with "Stale autotraces" when the opening screen changed.
   - A replay capture with `baseline_dir` writes no `autotraces.json`, so it cannot serve as the
     next baseline for replays.
4. Commit the new baseline together with the change, so reviewers see both.

**A new seam or a new hand trace in a feature PR** has no baseline yet. Capture its baseline on
`main`, in a worktree with only the new verifier test sources copied in (`copy_seam_files` in
option 2), not on the PR branch: that would compare the PR against itself.


---

### 8.3 Display profiles

The default is `DisplayProfile.STANDARD`:
- `phone_compact`: 360×640 dp, xhdpi;
- `phone_tall`: 360×960 dp, xhdpi;
- `tablet`: 800×1280 dp, mdpi.

For orthogonal two-tier execution (avoiding `N × full traces` when adding dark mode and multiple
sizes), use `DisplayProfile.TWO_TIER`:
- `phone_compact` (`screenOnly = false`): Tier 1 — full multi-step traces and auto-exploration;
- `phone_compact_dark`, `phone_large_font`, `phone_tall`, `tablet` (`screenOnly = true`): Tier 2 — opening screen only.

Define your own (set `screenOnly = true` on orthogonal visual/theme profiles):
```kotlin
override fun profiles() = DisplayProfile.TWO_TIER + listOf(
    DisplayProfile("phone_rtl_large_font", 360, 640, "xhdpi", fontScale = 1.3f,
        layoutDirection = CaptureConditions.LayoutDirection.RTL, screenOnly = true),
    DisplayProfile("phone_landscape", 640, 360, "xxhdpi", screenOnly = true),
)
```
- Names match `[a-z0-9_]+`. Densities: `mdpi`, `hdpi`, `xhdpi`, `xxhdpi`, `xxxhdpi`.
- For other languages, override `locale()`.
- For a fast inner loop, add `-Dui_verification.profiles=phone_compact` to **both** captures.
  Explore captures should still cover all profiles in one command.

### 8.4 Parallel capture

- **Replay captures** (candidate, or hand traces): shard the traces.
  - Option 1: separate processes with `-Dui_verification.shard=0/4` … `3/4`, all writing to the
    same `output_dir`.
  - Option 2: nested shard classes in one Gradle run:
  ```kotlin
  @RunWith(AndroidJUnit4::class)
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  @Config(sdk = [34])
  open class NoteEditorUiCaptureTest : VerifierCaptureTest() {
      override fun seam() = NoteEditorSeam()
      override fun shardCount() = 4
      class Shard1 : NoteEditorUiCaptureTest() { override fun shardIndex() = 1 }
      class Shard2 : NoteEditorUiCaptureTest() { override fun shardIndex() = 2 }
      class Shard3 : NoteEditorUiCaptureTest() { override fun shardIndex() = 3 }
  }
  ```
  ```bash
  ./gradlew :app:<TestTask> --tests 'com.example.notes.NoteEditorUiCaptureTest*' \
      -Dui_verification.parallel_forks=4 -Dui_verification.output_dir=... -Dui_verification.baseline_dir=...
  ```
  - **The trailing `*` is required.** Without it, Gradle runs only the outer class (shard 0 of 4),
    and three quarters of the traces are never captured.
  - **`override fun shardCount() = 4` is required.** Without it, `shardCount()` defaults to `1`
    and nested shards with `shardIndex() >= 1` fail fast.
  - Gradle's `maxParallelForks` comes from the same property (§1.3).
  - The number of active shards is `min(parallel_forks, shardCount())`.
- **Explore captures** add `-Dui_verification.parallel_run=$(date +%s%N)`: shard 0 explores and
  every shard replays its part. Without the token, shard 0 does all the work and the others skip.
  Only use the token when all shards really run concurrently (`maxParallelForks` ≥ shards, and the
  trailing `*`). Otherwise shard 0 waits up to 4 h for the others.


---

### 8.6 SeamLint (`SeamLintMain`)

`SeamLintMain` (`com.google.uiverification.seamlint.SeamLintMain` in the `seamlint` module) statically
checks a `VerifierSeam` source file and validates its reference captures before migration or CI:
- From the UI Verifier repo:
  ```bash
  gradle :seamlint:seamLint --args="--seam path/to/ScreenSeam.kt --reference $UIV/legacy --reference-again $UIV/legacy2"
  ```
- `--seam <file>` runs static checks (S0–S4) on the seam source; `--reference <dir>` validates trace
  health and coverage of the reference capture; `--reference-again <dir>` runs a `Ref == Ref`
  determinism check; `--coverage <file>` checks JaCoCo XML or LCOV coverage against `--min-coverage`.
- Exit codes: 0 pass, 1 lint error, 64 usage error.

