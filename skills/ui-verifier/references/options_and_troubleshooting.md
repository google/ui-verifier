# UI Verifier: Optional Checks, Reports, CLI, Exclusions, and Troubleshooting

## 6. Optional checks: accessibility, test selectors, held gestures, motion, style

All of these are off by default and work in both workflows. A capture flag must be set on
**both** the baseline and the candidate captures.

- **Accessibility (TalkBack semantics)**:
  - capture both sides with `-Dui_verification.accessibility=true`;
  - diff with `-Dui.verifier.accessibility=strict` to fail on differences, or `report` to only
    list them.

  Compared: label, role, state, enabled, actions, click/long-click labels, custom actions, heading,
  live region, editable, field name and value, password, content invalid, error, focus grouping,
  merged-into. Touch-target size is report-only. Traversal order is not compared. Without the
  strict diff, content-description-only differences are report-only.
- **Test selectors** (View resource ids, Compose `testTag`):
  - capture with `-Dui_verification.test_selectors=true`;
  - diff with `-Dui.verifier.test_selectors=strict`. Optional:
    `-Dui.verifier.test_selectors_uiautomator=true` (requires `testTagsAsResourceId`) and
    `-Dui.verifier.test_selector_ids=<file of names>`.
- **Held gesture screens**: `-Dui.verifier.held=strict`. No capture flag is needed. The screen
  held mid-swipe or mid-drag then decides like a settled screen. Two toolkits differ mid-gesture,
  so keep this off for migrations.
- **Motion**:
  - capture both sides with `-Dui_verification.frames=true`. A frame is sampled every 48 ms
    (`frames.interval_ms`), up to 20 per step (`frames.max`). Infinite Compose animations run
    while sampling unless `-Dui_verification.frames.infinite=false`.
  - diff with `-Dui.verifier.frames=strict`. A step whose motion changed adds a component
    `motion <profile> <trace> <step>` UNMATCHED. In the default `report` mode it is only reported
    (`motion changed at +48 ms`).

  Meant for regressions; a migration changes motion by design.
- **Style** (positions, sizes, baselines, colors, font size and weight) never decides `overall`,
  and no flag changes that. The only tunable tolerances are `ui.verifier.position_tolerance`
  (edges and baselines) and `ui.verifier.font_size_tolerance` (8.1). To fail on style
  regressions, assert it yourself:
  ```kotlin
  import com.google.uiverification.diff.Category
  import com.google.uiverification.diff.Verdict
  import com.google.uiverification.testkit.VerifierDiffTest
  import org.junit.Assert.assertEquals
  import org.junit.Test
  import org.junit.runner.RunWith
  import org.junit.runners.JUnit4

  @RunWith(JUnit4::class)
  class SearchUiDiffTest : VerifierDiffTest() {
      @Test fun styleUnchanged() {
          val report = compare()                                  // EquivalenceReport
          assertEquals(Verdict.MATCHED, report.styleVerdict)      // same as report.verdict(Category.STYLE)
      }
  }
  ```
  `EquivalenceReport` (`com.google.uiverification.diff`) also has `verdict` (developer),
  `gateVerdict`, `overall`, and `verdict(Category.BEHAVIOR | COMPONENT | STYLE | ACCESSIBILITY | TEST_SELECTOR)`.


---

## 7. Reading the results

### 7.1 Diff report

The report starts with a compact summary. Read it first:
```
==== summary (read this first; the full report follows) ====
developer verdict: UNMATCHED (behavior: UNMATCHED; component: UNMATCHED; migration gate: PASS; overall: UNMATCHED)
behavior (1):
- UNMATCHED step: state probe notes 7:Groceries:Milk:false -> 7:Groceries:Milk:true [all profiles] [auto_03 step 1]
component (1):
- UNMATCHED legacy view 0/0/1/0/2 @id/delete_button: missing [all profiles] [screen, auto_00 initial, +12]
style: UNMATCHED (does not decide): 9 distinct findings in 120 places
==== end of summary ====
```
- **developer verdict** combines behavior and component, plus accessibility and test selectors
  when they are strict. **migration gate** is PASS, FAIL, or UNVERIFIED. **overall** is MATCHED
  only if both are. Style never decides.
- The verdict values:

  | Verdict | Meaning |
  | :-- | :-- |
  | MATCHED | Equivalent within tolerance. |
  | UNMATCHED | A real difference. |
  | UNVERIFIED | Could not be compared, so the result is not a pass. Causes: a step that did not settle, a target not found on the baseline, a profile captured on one side only, a missing a11y snapshot, strict-mode mismatch, a gate with no root. |
  | UNOBSERVABLE | Something neither capture can observe. Never fails by itself. |

- Each line is one distinct difference, with its profiles and places (`screen`,
  `<trace> initial`, `<trace> step <i>`). `legacy view 0/0/1/0/2 @id/name` is the node's
  child-index path from the window root (`c` marks entry into a Compose host) plus the View id
  name, if any. Use it to locate the element, not as a target.
- If the summary ends with `(N more lines not shown; see <report_file>)`, grep the report file,
  e.g. `grep -n "=== trace: auto_03" -A40 report.txt`. To see what a trace does:
  `grep -n '"name": "auto_03"' -A30 <baseline>/phone_compact/autotraces.json`.
- The last line of the report is
  `diff: ... ; style: ... (does not decide); migration gate: ...; overall: ...`.
- `report-only:` lines and `style details` never decide.

| Finding | Meaning | Typical fix |
| :-- | :-- | :-- |
| `... missing` / `... unexpected` | element on one side only | add or remove it; show it in the same state |
| `text A -> B` | different characters | same string, formatting, all-caps |
| `fingerprint ...` | image differs | same drawable, size, tint |
| `enabled` / `checked` / `focused` / `selected` | state differs | same state logic |
| `step: state probe ...` / `side effects ...` | business logic differs | wire the same calls, extras, flags |
| `action target ...` / `stopped at step ...` | candidate has no element the trace names | same visible text, hint/label, or description on a clickable element |
| `trace pair: ... -> (none)` | trace ran on one side | capture the candidate with `baseline_dir` |
| gate `not compose: ...` | View under the migrated root | rewrite in Compose, or declare it (§8.5) |
| `root background transparent -> opaque` | opaque root `Surface` / `background` added over transparent legacy root | remove opaque root fill so host/theme background shines through |
| `root height <L>dp -> <M>dp` | migrated root height diverged under `AT_MOST` / `WRAP_CONTENT` | replace `Modifier.fillMaxSize()` with `fillMaxWidth()` / natural height |
| `root scroll not scrollable -> scrollable` | unexpected `verticalScroll` / scroll container added | remove `Modifier.verticalScroll(...)` when legacy had no `ScrollView` |
| `a11y ...` | accessibility semantics differ | same `contentDescription`/`Role`/`stateDescription`/`heading`/merge |

### 7.2 Capture files (`<output_dir>/<profile>/`)

| File | Content |
| :-- | :-- |
| `profile.json`, `screen.json`, `traces.json` | the captures the diff reads (`traces.shard_<i>_of_<n>.json` when sharded; merged automatically on read) |
| `autotraces.json` | generated traces + opening-screen hash; replay input for candidates |
| `exploration.json`, `autotraces_tree.json` | exploration graph, budgets, decisions |
| `nondeterminism.json` | facts or screens that differed between two baseline replays; these are compared only on their stable parts |
| `coverage.txt`, `coverage.json` | trace coverage |
| `timings.json` | wall times of explore and replays |
| `screenshots/<trace>/{initial,<step>}.png` | with `-Dui_verification.screenshots=true` |
| `probes.json`, `suggested_traces.kt`, ... | optional features (§8.1) |

### 7.3 `coverage.txt`

It contains:
- coverage percentages: `(state, action)`, action class, and gesture. These are not targets.
- headline gaps: gestures never exercised.
- controls never exercised.
- state-specific gaps.
- never offered: elements with no text, hint, or description, which nothing can target.
- unmapped steps.
- input cases and the commit controls each was tried with.

An `INCOMPLETE:` first line means a budget ran out. That is acceptable; read the gaps.


---

### 8.1 System properties

Capture (`-Dui_verification.<name>`, read by `*UiCaptureTest`):

| Property | Values (default) | Effect |
| :-- | :-- | :-- |
| `output_dir` | abs path (required) | Where captures go. |
| `autotraces` | `explore` | Explore the baseline. Seams with `autoTraces = false` ignore it. |
| `baseline_dir` | abs path | Replay the auto traces and gesture probes of this baseline. |
| `profiles` | comma list, e.g. `phone_compact,tablet` (default: all of the seam's profiles) | Profile subset. Use the **same subset on both sides**, or the diff is UNVERIFIED. |
| `shard` | `i/n` | Capture one trace shard; the diff merges shard files. |
| `parallel_forks` | int (4 in the test kit) | Number of nested shard classes used (§8.4). |
| `parallel_run` | unique token per run | Lets the shards of an explore capture share work (§8.4). |
| `explore_every_profile` | `true` | Explore each profile instead of only the first. |
| `explore_max_probes` | int (1500) | Exploration probe budget. |
| `explore_max_seconds` | int (1200) | Exploration wall-time budget. |
| `synthesis` | `depth`/`edges`/`paths` | Overrides `traceSynthesis`. |
| `max_traces` | int | Overrides `maxAutoTraces`. |
| `edge_top_up` | int | Overrides `edgeTopUpTraces`. |
| `coverage_explore` | `true` | Score hand traces and write `suggested_traces.kt` (needs `autoTraces = false`, unsharded). |
| `check_suggested` | `false` | Skip the replay check of suggested traces. |
| `gesture_probes` | `true` | Extra `probe_*` traces derived from the baseline's traces. Set on both sides; unsharded only. |
| `strict` | `true` | Ignore every exclusion and marker. Set on both captures and the diff. |
| `accessibility` | `true` | Record accessibility snapshots. |
| `test_selectors` | `true` | Record View ids and Compose test tags. |
| `screenshots` | `true` | PNG per settled state, for people and `--html`. |
| `frames` | `true` | Sample frames while a step moves. |
| `frames.interval_ms` / `frames.max` / `frames.infinite` | 48 / 20 / `true` | Frame sampling settings. |
| `real_view_animations` | `true` | Run legacy `View.startAnimation` in the real draw, so `onAnimationEnd` is called (e.g. `SwipeRefreshLayout`). Needs API ≥ 33 and Robolectric ≥ 4.17. Same value on both sides. |

Diff (read by `*UiDiffTest`):

| Property | Values (default) | Effect |
| :-- | :-- | :-- |
| `ui_verification.legacy_dir` / `ui_verification.migrated_dir` | abs paths (required) | Baseline / candidate captures. |
| `ui_verification.report_file` | path | Also write the full report there. |
| `ui_verification.html_file` | path | Also write the side-by-side screenshot HTML page there (requires `screenshots=true`). |
| `ui_verification.strict` | `true` | Strict diff and gate (captures must be strict too). |
| `ui_verification.hide_ungraded` | `true` | Hide style, report-only, and non-strict a11y/selector findings. |
| `ui.verifier.position_tolerance` | `2px or 1dp` | Edges and baselines. Terms `<n>px`, `<n>dp`, `<n>%` joined by ` or `; a bare number means px. |
| `ui.verifier.font_size_tolerance` | `3px or 8%` | Font size. |
| `ui.verifier.accessibility` | `off`/`report`/`strict` | Accessibility diff. |
| `ui.verifier.test_selectors` | `off`/`report`/`strict` | Test-selector diff. |
| `ui.verifier.test_selectors_uiautomator` | `false` | Require `testTagsAsResourceId`. |
| `ui.verifier.test_selector_ids` | path | Compare only the listed selector names. |
| `ui.verifier.held` | `report`/`strict`/`off` | Held gesture screens. |
| `ui.verifier.frames` | `report`/`strict`/`off` | Motion frames. |
| `ui.verifier.config` | path | File of `key = value` lines (`#` comments). |

Precedence: `-Dui.verifier.<key>` overrides the config file, which overrides the default. An
unknown `ui.verifier.*` key is an error. `VerifierDiffTest.config()` can pin values in code
(2.1).

Environment fallbacks: `UI_VERIFICATION_SYNTHESIS`, `UI_VERIFICATION_MAX_TRACES`,
`UI_VERIFICATION_EDGE_TOP_UP`, `UI_VERIFICATION_HIDE_UNGRADED=1`. Bazel `TEST_SHARD_INDEX` /
`TEST_TOTAL_SHARDS` and `TEST_UNDECLARED_OUTPUTS_DIR` are also used.

### 8.2 CLI diff and side-by-side HTML (`EquivalenceMatcherMain`)

`EquivalenceMatcherMain` lives in the `core` jar and needs no app. Add a Gradle task.

Kotlin DSL:
```kotlin
val uiVerifierCli by configurations.creating {
    attributes { attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME)) }
}
dependencies { uiVerifierCli("com.google.uiverification:core:$uiVerifierVersion") }
tasks.register<JavaExec>("uiVerifierReport") {
    classpath = uiVerifierCli
    mainClass.set("com.google.uiverification.diff.EquivalenceMatcherMain")
    systemProperties(providers.systemPropertiesPrefixedBy("ui.verifier.").get())
    val raw = providers.gradleProperty("uiArgs").orNull.orEmpty().trim()
    args(if (raw.isEmpty()) emptyList() else raw.split(Regex("\\s+")))
}
```
Groovy:
```groovy
configurations {
    uiVerifierCli {
        attributes { attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage, Usage.JAVA_RUNTIME)) }
    }
}
dependencies { uiVerifierCli "com.google.uiverification:core:$uiVerifierVersion" }
tasks.register('uiVerifierReport', JavaExec) {
    classpath = configurations.uiVerifierCli
    mainClass.set('com.google.uiverification.diff.EquivalenceMatcherMain')
    systemProperties(providers.systemPropertiesPrefixedBy('ui.verifier.').get())
    def raw = (providers.gradleProperty('uiArgs').getOrNull() ?: '').trim()
    args(raw.isEmpty() ? [] : raw.split(/\s+/).toList())
}
```
```bash
./gradlew :app:uiVerifierReport -PuiArgs="--reference $UIV/legacy --candidate $UIV/migrated \
    --report-file $UIV/report.txt --html $UIV/report.html --html-labels legacy,migrated"
```
- `--legacy <dir>` and `--migrated <dir>` are accepted as aliases for `--reference <dir>` and
  `--candidate <dir>`.
- Options: `--strict`, `--gate-windows`, `--accessibility <m>`, `--test-selectors <m>`,
  `--held <m>`, `--frames <m>`, `--hide-ungraded`, `--coverage-json <f>`,
  `--html <f>`, `--html-labels <l>,<r>`.
- Exit codes: 0 MATCHED, 1 UNMATCHED, 2 UNVERIFIED, 64 usage error. A non-zero code fails the
  task; set `isIgnoreExitValue = true` (Groovy: `ignoreExitValue = true`) to only render.
- The HTML page shows the screenshots of both sides per trace step. Capture both sides with
  `-Dui_verification.screenshots=true`. Screenshots render every window, Compose included.
- Paths must not contain spaces, since `uiArgs` is split on whitespace.


---

### 8.5 Exclusions, markers, strict mode

- **Class list**: `excludedClasses()`. The default `Exclusions.DEFAULT_CLASSES` is WebView, Play
  services MapView, SurfaceView, TextureView, CameraX PreviewView, Play services AdView and
  BaseAdView, plus their subclasses. To extend:
  `Exclusions.DEFAULT_CLASSES + ExcludedClass("com.example.ChartView")`.
  `ExcludedClass(className: String, skip: Skip = Skip.ALL)` matches the exact class name
  (`Class.getName`) or a superclass.
- **Markers** (artifact `marker`, used in app code):
  `Modifier.verifierSkip(skip: Skip = Skip.ALL)` and `View.verifierSkip(skip: Skip = Skip.ALL)`.
  Import `com.google.uiverification.marker.verifierSkip` and `com.google.uiverification.marker.Skip`.
- **`Skip`** values are `STYLE`, `GEOMETRY`, `CONTENT`, and `FRAME`, combined with `or`, e.g.
  `Skip.STYLE or Skip.GEOMETRY`. `Skip.ALL` skips all four and also drops the subtree from the
  capture.
- A declaration is honored in the diff only where **both** sides declare overlapping regions, and
  only for the categories both share. A one-sided declaration is compared as usual and reported as
  a warning.
- **Migration gate**: any declaration lets the View through, whatever its `Skip` value. Every
  declared region is listed in the report.
- **Strict mode**: `-Dui_verification.strict=true` on both captures and the diff. It ignores every
  declaration, including the defaults; declared Views fail the gate and are listed as violations.
  A strict diff of non-strict captures is UNVERIFIED.


---

## 9. Troubleshooting

| Symptom / message | Fix |
| :-- | :-- |
| `Run the capture with -Drobolectric.windowManager.useRequestedSize=true` | §1.3 test options |
| `Robolectric runs with LEGACY graphics, which measure no text...` | `@GraphicsMode(NATIVE)` or `robolectric.graphicsMode=NATIVE` |
| `Robolectric's native graphics need API 26` | `@Config(sdk = [34])` |
| `Set -Dui_verification.output_dir=<dir>` / `...legacy_dir=<dir>` | pass the property (and forward it, §1.3) |
| Gradle: `No tests found for given includes` | the §1.3 exclusion: pass `output_dir` (capture) or `legacy_dir` (diff) |
| AAR metadata check: `requires ... compile against version 37` | raise `compileSdk` (§1.1) |
| `incompatible ... metadata` / Kotlin version errors compiling tests | Kotlin Gradle plugin 2.3+ (§1.1) |
| Activity `ComponentActivity` cannot be resolved / launched | `debugImplementation("androidx.compose.ui:ui-test-manifest")` |
| `autoTraces requires baseline traces from a legacy capture. Expected persisted traces at ...` | explore the baseline first, and pass `baseline_dir=<that screen's baseline dir>`; capture auto-trace screens one per invocation (§2.1) |
| `Cannot explore ... when a baseline directory is specified` | remove one of the two properties |
| `Stale autotraces: initial screen hash changed` | the opening screen changed since exploration: re-explore |
| Only shard 0 ran, or explore hangs waiting for shards | add the trailing `*` to `--tests`; see §8.4 |
| `The seam's activity did not open` | wrong `launchIntent`, an activity missing from the manifest, or a crash in `onCreate` |
| `A scenario ran for N ms of the clock...` | a step or animation loop moved the clock for an hour; look for endless timers |
| step `the screen did not settle after the action` (UNVERIFIED) | an endless View animation or a hand-written animation loop (§2.3); stop it in tests |
| `migrated root on screen ... not attached` / `the capture has no gate facts` | `migrationTargets` returns a detached or no View on that screen (§2.5) |
| `strict mode` UNVERIFIED | captures and diff disagree on `ui_verification.strict` |
| `profile traces <name>` UNVERIFIED | a profile captured on one side only (`profiles` subset, or a stale directory: `rm -rf` before capturing) |
| `accessibility capture` UNVERIFIED | capture **both** sides with `-Dui_verification.accessibility=true` |
| `Unknown key 'x' in property ui.verifier.x` | misspelled diff key (§8.1) |
| `Unknown profile(s) ... in ui_verification.profiles` | use the seam's profile names |
| `Two traces are named X` / `... may not be named auto_*` | rename hand traces |
| `Glide was initialized after GlideIdling.install` | the app's test setup re-inits Glide: remove that, or install after it |
| Room: `connection pool has been closed` on a later launch | a DI singleton DB was closed in `seed()`: clear it instead (§2.6) |
| Data sometimes present, sometimes missing; `nondeterminism.json` lists seam values | `awaitIdle()` misses a thread (§2.7), or the seed is not deterministic |
| Debounced search results missing | delayed tasks without frames are not waited for (§2.3): inject a zero debounce in tests |
| `EquivalenceMatcherMain` exits 64 | a bad argument; check `uiArgs` (§8.2) |
| OutOfMemoryError during explore | raise `maxHeapSize` in §1.3 |

---

## 10. Known limitations

- Content drawn directly on a canvas (custom `onDraw` text, charts) is not captured, except for
  Material `TextInputLayout`, `Chip`, and switch icons, which have built-in adapters.
- Accessibility traversal order is not compared. Affordance lists (e.g. an extra `LONG_CLICK`)
  and content descriptions alone are report-only unless the accessibility diff is strict.
- Views added to a Compose host with `addView` are neither drawn nor seen by the gate.
- A clip set by an ancestor or a `graphicsLayer`, translucent colors, and images turned by
  arbitrary angles have partial support. Expect `UNOBSERVABLE` / report-only findings there.
- Robolectric differences: a `WebView` is laid out at 0×0. Activities started with
  `startActivity` are recorded, not opened. Results from `ActivityResultLauncher` are not
  delivered unless your fake does it. Real Android soft-keyboard (`InputMethodManager`)
  `adjustResize` focus-loss cycles (e.g. `OutlinedTextField` inside `ViewPager2` or
  `BottomSheetDialogFragment`) are not simulated by Robolectric; run a quick device/emulator
  focus smoke check when migrating editable text fields inside those hosts.
- No per-trace filter property: speed up with `DisplayProfile.TWO_TIER` (or `screenOnly = true`
  on secondary profiles), profile subsets (`-Dui_verification.profiles=phone_compact`), sharding,
  or hand traces.

---

## 11. Optional emulator smoke check (graceful fallback)

When migrating screens with editable fields inside `ViewPager2` / `BottomSheetDialogFragment`,
popups, or complex configuration changes, run an optional on-device/emulator smoke check to verify
real IME focus, dark mode, 2.0× font scale, rotation, and zero crashes (`logcat -b crash`). Resolve
`adb` from `$ANDROID_HOME`, `$ANDROID_SDK_ROOT`, or `PATH`, and **skip gracefully** when no Android
SDK or running emulator/device is available:

```bash
ADB="${ANDROID_HOME:+$ANDROID_HOME/platform-tools/adb}"
[ -x "$ADB" ] || ADB="${ANDROID_SDK_ROOT:+$ANDROID_SDK_ROOT/platform-tools/adb}"
[ -x "$ADB" ] || ADB="$(command -v adb 2>/dev/null || true)"

SERIAL="${ANDROID_SERIAL:-}"
if [ -n "$ADB" ] && [ -z "$SERIAL" ]; then
    SERIAL="$("$ADB" devices | awk 'NR>1 && $2=="device" { print $1; exit }')"
fi

if [ -z "$ADB" ] || [ -z "$SERIAL" ]; then
    echo "emulator smoke check skipped: no adb/device"
    exit 0
fi

# Clear crash buffer, launch migrated screen, toggle dark mode / font scale / rotation, then restore:
"$ADB" -s "$SERIAL" logcat -b crash -c
trap '"$ADB" -s "$SERIAL" shell cmd uimode night no >/dev/null 2>&1; "$ADB" -s "$SERIAL" shell settings put system font_scale 1.0 >/dev/null 2>&1; "$ADB" -s "$SERIAL" shell settings put system user_rotation 0 >/dev/null 2>&1; "$ADB" -s "$SERIAL" shell settings put system accelerometer_rotation 1 >/dev/null 2>&1' EXIT

# "$ADB" -s "$SERIAL" shell am start -n <pkg>/<activity>
"$ADB" -s "$SERIAL" shell cmd uimode night yes
"$ADB" -s "$SERIAL" shell settings put system font_scale 2.0
"$ADB" -s "$SERIAL" shell settings put system accelerometer_rotation 0
"$ADB" -s "$SERIAL" shell settings put system user_rotation 1
sleep 1
"$ADB" -s "$SERIAL" shell settings put system user_rotation 0

CRASHES="$("$ADB" -s "$SERIAL" logcat -b crash -d)"
if echo "$CRASHES" | grep -qE "FATAL EXCEPTION|Fatal signal"; then
    echo "$CRASHES"
    exit 1
fi
echo "emulator smoke check passed"
```
