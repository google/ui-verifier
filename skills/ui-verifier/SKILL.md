---
name: ui-verifier
description: Prove that an Android screen still behaves and looks the same after a change, with UI Verifier (Robolectric capture + diff, optional automatic interaction-trace generation). Use it for (A) View -> Jetpack Compose migrations and (B) Compose -> Compose regression testing in day-to-day development and CI presubmit.
---

# UI Verifier

UI Verifier runs an Android screen headless on the JVM under Robolectric and records what a user
sees and what each interaction does: texts, images, toggles, enabled/focused states, started
intents, toasts, activity results, network destinations, and app state probes. It then diffs two
captures across four channels (behavior, component structure, TalkBack accessibility, and visual
style) and fails unless they match.

| Term in API / report | Workflow A (View → Compose migration) | Workflow B (Compose regression) |
| :-- | :-- | :-- |
| `legacy` (`legacy_dir`, `baseline_dir`) | legacy View code | baseline build (e.g. `main`) |
| `migrated` (`migrated_dir`) | migrated Compose code | candidate build (your PR / edit) |
| migration gate | only Compose under `migrationTargets` | sanity check that the screen is still Compose |

## Progressive Reference Index (read only what you need)

Keep context small: read the core workflow below first, and open a reference file only when needed:

- **Gradle setup (Groovy), Hilt/DI rules, Fragment/Dialog/Composable hosts, custom base classes, migration gate details:**
  [`references/setup_and_di.md`](references/setup_and_di.md)
- **Complete `VerifierSeam` API, lifecycle/timing, Room/SharedPreferences/MockWebServer, `awaitIdle()`/`PendingWork`, Glide/Coil, side effects, `UiTarget` & `UiAction` reference:**
  [`references/seam_and_traces.md`](references/seam_and_traces.md)
- **Full Workflow A/B scripts, git worktree baseline re-capture, CI presubmit (Option 1 & 2), display profiles, parallel sharding (`shardCount`), `SeamLintMain`:**
  [`references/ci_and_sharding.md`](references/ci_and_sharding.md)
- **Optional checks (accessibility, test selectors, held gestures, motion, style), reading diff reports & `coverage.txt`, full system property tables, CLI `EquivalenceMatcherMain` + HTML screenshots, exclusions/markers, troubleshooting, limitations:**
  [`references/options_and_troubleshooting.md`](references/options_and_troubleshooting.md)

---

## 1. Quick Setup (Kotlin DSL)

Toolchain: **JDK 17+**, **Kotlin Gradle plugin 2.3+**, **`compileSdk` ≥ 37**, Robolectric `@Config(sdk = [34])`.
When using a local snapshot built from the UI Verifier repo (`gradle publishToMavenLocal`), add
`mavenLocal()` to `settings.gradle.kts` → `dependencyResolutionManagement { repositories { ... } }`.

```kotlin
// app/build.gradle.kts (below plugins {})
val uiVerifierVersion = "0.1.0-SNAPSHOT" // or the published release version

dependencies {
    testImplementation("com.google.uiverification:testkit:$uiVerifierVersion")
    testImplementation("androidx.test.ext:junit:1.3.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.11.0")
    // Optional: capture-glide / testkit-glide / capture-coil / marker
}

android {
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                test.systemProperty("robolectric.graphicsMode", "NATIVE")
                test.systemProperty("robolectric.windowManager.useRequestedSize", "true")
                test.jvmArgs("-Duser.timezone=UTC")
                val forwarded = providers.systemPropertiesPrefixedBy("ui_verification.").get() +
                    providers.systemPropertiesPrefixedBy("ui.verifier.").get()
                for ((key, value) in forwarded) {
                    test.systemProperty(key, value)
                }
                if (!forwarded.containsKey("ui_verification.output_dir")) test.exclude("**/*UiCaptureTest*")
                if (!forwarded.containsKey("ui_verification.legacy_dir")) test.exclude("**/*UiDiffTest*")
                if (forwarded.isNotEmpty()) {
                    test.maxHeapSize = "2g"
                    test.maxParallelForks = (forwarded["ui_verification.parallel_forks"] ?: "1").toInt()
                    test.outputs.upToDateWhen { false }
                    test.testLogging { showStandardStreams = true }
                }
            }
        }
    }
}
```
- Pass **absolute paths** in `-Dui_verification.*_dir`.
- Always end `--tests` with `*` (e.g. `'*NoteEditorUiCaptureTest*'`) so nested shard classes run.
- For Groovy DSL, Compose enablement, Hilt, or custom base classes, see [`references/setup_and_di.md`](references/setup_and_di.md).

---

## 2. Minimal Seam & Test Classes

Create three files in unit-test sources in the screen's package (reused unchanged on both baseline and candidate):

```kotlin
// 1) NoteEditorSeam.kt
class NoteEditorSeam : VerifierSeam() {
    override val autoTraces: Boolean = true // false for fast hand-trace-only CI

    override fun seed() {
        // Reset ALL DBs, prefs, singletons, and fakes into one deterministic state.
    }
    override fun launchIntent(context: Context): Intent =
        Intent(context, NoteEditorActivity::class.java).putExtra("note_id", 7L)

    override fun migrationTargets(activity: Activity): List<View> =
        listOfNotNull(activity.findViewById<View>(R.id.note_form)) // must yield >= 1 attached View

    override fun stateProbe(): List<Fact> = listOf(
        // Deterministic app state (sorted collections, no timestamps/ports)
    )
}

// 2) NoteEditorUiCaptureTest.kt
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class NoteEditorUiCaptureTest : VerifierCaptureTest() {
    override fun seam() = NoteEditorSeam()
}

// 3) NoteEditorUiDiffTest.kt
@RunWith(JUnit4::class)
class NoteEditorUiDiffTest : VerifierDiffTest()
```

Key rules:
- `seed()`, `launchIntent()`, `onLaunched()`, `awaitIdle()`, `migrationTargets()`, and `stateProbe()` run on the Robolectric main thread; **one `Application` and one seam instance serve every launch**, so `seed()` must reset all state.
- `awaitIdle()` waits only for off-main-thread work (DB executors, IO dispatchers, Glide/Coil) and must **never** advance any clock.
- `UiTarget` names elements only by what a user perceives (`text`, `contentDescription`, `hint`, `scrollable`, `index`, `within`, `link`) — never resource ids or `testTag`.
- **Fragment host discovery & fidelity:** Before writing a seam for any `Fragment`, grep all call sites (`git grep <FragmentName>`) and list every host (`Activity`, `ViewPager2`, `BottomSheetDialogFragment`, quick actions) so no real host is missed. If the `Fragment` lives inside a `ViewPager2`, `BottomSheetDialogFragment`, or other parent container in the real app, do **not** verify it only in a standalone `FragmentActivity`. Standalone capture can pass while hiding parent-child lifecycle bugs (as seen in the Trail-Sense `SimpleConvertFragment` migration: `BottomSheet` failing to expand on tab switch and `ViewPager2` clearing `TextField` focus on first IME resize). Capture inside the real parent host (and use `DisplayProfile.TWO_TIER` for light + dark + 2.0× large-font coverage; see [`references/setup_and_di.md`](references/setup_and_di.md)).
- For Room/MockWebServer, `PendingWork`, Glide/Coil, `UiAction`, and `InputCase`, see [`references/seam_and_traces.md`](references/seam_and_traces.md).

---

## 3. Core Workflows

Keep captures outside `build/` (e.g. `UIV="$(git rev-parse --show-toplevel)/.ui-verifier/NoteEditor"`).

### Workflow A: View → Compose migration
1. **Before touching app code**, write the seam (`autoTraces = true`) and capture the View baseline once across all profiles:
   ```bash
   rm -rf "$UIV/legacy"
   ./gradlew :app:testDebugUnitTest --tests '*NoteEditorUiCaptureTest*' \
       -Dui_verification.output_dir="$UIV/legacy" -Dui_verification.autotraces=explore \
       -Dui_verification.accessibility=true
   ```
   Check `$UIV/legacy/phone_compact/nondeterminism.json` and `coverage.txt` before migrating.
2. **Migrate** the target container to Compose (keeping the target id or using `android.R.id.content`).
3. **Capture candidate & diff** in a loop until `overall: MATCHED`:
   ```bash
   rm -rf "$UIV/migrated"
   ./gradlew :app:testDebugUnitTest --tests '*NoteEditorUiCaptureTest*' \
       -Dui_verification.output_dir="$UIV/migrated" -Dui_verification.baseline_dir="$UIV/legacy" \
       -Dui_verification.accessibility=true
   ./gradlew :app:testDebugUnitTest --tests '*NoteEditorUiDiffTest*' \
       -Dui_verification.legacy_dir="$UIV/legacy" -Dui_verification.migrated_dir="$UIV/migrated" \
       -Dui_verification.report_file="$UIV/report.txt" -Dui.verifier.accessibility=strict
   ```
   Never weaken `migrationTargets`, budgets, `inputCases()`, or `stateProbe()` to force a pass.

### Workflow B: Compose regression testing (local + CI)
- Same seam and tests (`migrationTargets` returns `android.R.id.content` or the `ComposeView`).
- **Fast PR CI:** use `autoTraces = false` + hand-written `traces()`, or commit `<baseline>/<profile>/autotraces.json` and replay with `-Dui_verification.baseline_dir`.
- For full CI scripts (committed baselines vs two-commit `git worktree`), intentional UI updates, parallel sharding (`shardCount()`), and `SeamLintMain`, see [`references/ci_and_sharding.md`](references/ci_and_sharding.md).

---

## 4. Reading the Diff Report & Fixing in Order

Read the compact summary at the top of `report.txt` first:
- **`overall: MATCHED`** requires both **developer verdict** (behavior + component + strict a11y/selectors) and **migration gate** (`PASS`). **Style never decides `overall`.**
- **`UNVERIFIED`** is not a pass (e.g. step did not settle, missing profile on one side, strict-mode mismatch, detached target).
- Fix findings in priority order:
  1. **behavior** (`state probe`, `side effects`, unresolved steps, exceptions)
  2. **component** (`missing`/`unexpected`, text, image `fingerprint`, `enabled`/`checked`/`focused`/`selected`)
  3. **accessibility** (when `-Dui.verifier.accessibility=strict`)
  4. **migration gate** (`not compose:` leftover Views under the target)
  5. **style** last (optional; capture both sides with `-Dui_verification.screenshots=true` and inspect side-by-side HTML via `-Dui_verification.html_file=...` or `EquivalenceMatcherMain --html`).

For all optional checks, full property tables, CLI flags, exclusions/markers, troubleshooting, and limitations, see [`references/options_and_troubleshooting.md`](references/options_and_troubleshooting.md).
