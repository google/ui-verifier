---
name: ui-verifier
description: Prove that an Android screen still behaves and looks the same after a change, with UI Verifier (Robolectric capture + diff, optional automatic interaction-trace generation). Use it for (A) View -> Jetpack Compose migrations and (B) Compose -> Compose regression testing in day-to-day development and CI presubmit.
---

# UI Verifier

UI Verifier runs a screen headless under Robolectric and records what a user sees and what each
interaction does: texts, images, toggles, enabled and focused states, started intents, toasts,
activity results, network destinations, and the app state you choose to probe. It then compares
two such recordings and reports every difference.

It works in two steps:

1. **Capture**: a Robolectric unit test opens the screen, runs interaction traces, and writes JSON
   captures to a directory. You run it twice: once on the **baseline** code and once on the
   **candidate** code.
2. **Diff**: a plain JVM test (or a CLI) compares the two directories and fails unless they match.

| Term in the API / report | Workflow A (migration) | Workflow B (regression) |
| :-- | :-- | :-- |
| `legacy` (`legacy_dir`, `baseline_dir`) | the View code before migration | the baseline build (e.g. `main`) |
| `migrated` (`migrated_dir`) | your Compose code | the candidate build (your change / PR) |
| migration gate | only Compose under the migrated root | a sanity check that the screen is still Compose |

## Table of contents

1. [Setup](#1-setup)
2. [Seam and test classes](#2-seam-and-test-classes)
3. [Interaction traces](#3-interaction-traces)
4. [Workflow A: View -> Compose migration](#4-workflow-a-view---compose-migration)
5. [Workflow B: Compose regression testing (local + CI)](#5-workflow-b-compose-regression-testing-local--ci)
6. [Optional checks: accessibility, test selectors, held gestures, motion, style](#6-optional-checks-accessibility-test-selectors-held-gestures-motion-style)
7. [Reading the results](#7-reading-the-results)
8. [Reference: properties, CLI, profiles, parallel capture, exclusions](#8-reference)
9. [Troubleshooting](#9-troubleshooting)
10. [Known limitations](#10-known-limitations)

---

## 1. Setup

### 1.1 Dependencies and toolchain

Group `com.google.uiverification`. The `testkit` artifact pulls in `capture`, `core`, `marker`,
`marker-skip`, and also `robolectric` 4.17, Compose `ui-test-junit4` 1.11.0, and `junit` 4.13.2.

Kotlin DSL (`app/build.gradle.kts`; put the `val` **below** the `plugins {}` block):
```kotlin
val uiVerifierVersion = "0.1.0-SNAPSHOT" // or the published release version

dependencies {
    testImplementation("com.google.uiverification:testkit:$uiVerifierVersion")
    testImplementation("androidx.test.ext:junit:1.3.0")                    // AndroidJUnit4 runner
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")        // only if you fake a server (2.6); match your app's OkHttp major version
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.11.0")     // registers ComponentActivity for the compose test rule
    // Optional:
    // testImplementation("com.google.uiverification:capture-glide:$uiVerifierVersion")  // app uses Glide
    // testImplementation("com.google.uiverification:testkit-glide:$uiVerifierVersion")  // app uses Glide
    // testImplementation("com.google.uiverification:capture-coil:$uiVerifierVersion")   // app uses Coil 3
    // implementation("com.google.uiverification:marker:$uiVerifierVersion")             // only if app code calls verifierSkip()
}
```
Groovy (`app/build.gradle`, below `plugins {}`):
```groovy
def uiVerifierVersion = '0.1.0-SNAPSHOT' // or the published release version
dependencies {
    testImplementation "com.google.uiverification:testkit:$uiVerifierVersion"
    testImplementation 'androidx.test.ext:junit:1.3.0'
    testImplementation 'com.squareup.okhttp3:mockwebserver:4.12.0'    // match your app's OkHttp major version
    debugImplementation 'androidx.compose.ui:ui-test-manifest:1.11.0'
}
```
Repository: when using a local snapshot built from the UI Verifier repo (`gradle publishToMavenLocal`),
add `mavenLocal()` in `settings.gradle(.kts)` → `dependencyResolutionManagement { repositories { ... } }`
(or add your release Maven repository URL if not on `google()` / `mavenCentral()`):
- Kotlin DSL: `mavenLocal()`
- Groovy: `mavenLocal()`

Toolchain requirements, as declared by the published artifacts:
- **JDK 17+** for the test JVM. The classes target Java 17.
- **Kotlin Gradle plugin 2.3+** in the app. The verifier is compiled with Kotlin 2.4.20, and a
  Kotlin compiler reads metadata at most one minor version newer than itself.
- **compileSdk**: the `testkit` and `capture` AARs declare `minCompileSdk=37` in their AAR
  metadata, and `marker` declares 35. If Gradle's AAR-metadata check rejects your compileSdk,
  raise compileSdk; this does not change your minSdk or targetSdk.
- **Robolectric** native graphics, which the capture requires, need `@Config(sdk >= 26)`.
  `sdk = [34]` is the tested value. Gradle picks the highest version on the unit-test classpath,
  so you get at least Robolectric 4.17 and Compose 1.11.0 there.

### 1.2 Enabling Compose in a View-only module (Workflow A)

```kotlin
// root build.gradle.kts (if not already declared, e.g. in the version catalog):
plugins { id("org.jetbrains.kotlin.plugin.compose") version "<your Kotlin version>" apply false }

// app/build.gradle.kts
plugins { id("org.jetbrains.kotlin.plugin.compose") }
android { buildFeatures { compose = true } }
dependencies {
    val composeBom = platform("androidx.compose:compose-bom:<BOM version>")
    implementation(composeBom); testImplementation(composeBom); debugImplementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")   // or material, matching the app's theme
    implementation("androidx.activity:activity-compose")
}
```

### 1.3 Unit-test configuration (required)

The capture fails fast without NATIVE graphics, `robolectric.windowManager.useRequestedSize=true`,
or Android resources. The block below also forwards two property families from the Gradle command
line to the test JVM:
- `ui_verification.*`: capture switches and the diff test's directories;
- `ui.verifier.*`: diff tolerances and modes.

The verifier-only settings apply only when such a property is present. A plain
`./gradlew testDebugUnitTest` keeps its caching and speed, and skips the verifier tests, which
must be named `*UiCaptureTest` and `*UiDiffTest`.

Kotlin DSL. Edit the existing `android { testOptions { unitTests { } } }` block if there is one;
otherwise put this directly in `android { }`:
```kotlin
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
Groovy:
```groovy
android {
    testOptions {
        unitTests {
            includeAndroidResources = true
            all { test ->
                test.systemProperty 'robolectric.graphicsMode', 'NATIVE'
                test.systemProperty 'robolectric.windowManager.useRequestedSize', 'true'
                test.jvmArgs '-Duser.timezone=UTC'
                def forwarded = [:]
                forwarded.putAll(providers.systemPropertiesPrefixedBy('ui_verification.').get())
                forwarded.putAll(providers.systemPropertiesPrefixedBy('ui.verifier.').get())
                for (entry in forwarded) {
                    test.systemProperty entry.key, entry.value
                }
                if (!forwarded.containsKey('ui_verification.output_dir')) test.exclude '**/*UiCaptureTest*'
                if (!forwarded.containsKey('ui_verification.legacy_dir')) test.exclude '**/*UiDiffTest*'
                if (!forwarded.isEmpty()) {
                    test.maxHeapSize = '2g'
                    test.maxParallelForks = (forwarded['ui_verification.parallel_forks'] ?: '1').toInteger()
                    test.outputs.upToDateWhen { false }
                    test.testLogging { showStandardStreams = true }
                }
            }
        }
    }
}
```
- `providers.systemPropertiesPrefixedBy` needs Gradle 7.5+, and it is configuration-cache safe.
- Find the unit-test task with `./gradlew :app:tasks --all | grep UnitTest`. It is
  `testDebugUnitTest`, or `test<Flavor>DebugUnitTest` with flavors; it is written `<TestTask>`
  below.
- Check the setup: `./gradlew :app:compileDebugUnitTestKotlin`.
- **Pass absolute paths** in `-Dui_verification.*_dir`. The test JVM's working directory is the
  module directory, not the repository root.
- **End every `--tests` pattern with `*`** (e.g. `'*NoteEditorUiCaptureTest*'`). Without it,
  Gradle skips the nested shard classes of a parallel capture (8.4).

---

## 2. Seam and test classes

Write three files in the module's unit-test sources, in the screen's package:
- a seam, which describes how to open and drive the screen;
- a capture test;
- a diff test.

The same files serve the baseline and the candidate unchanged.

### 2.1 Test classes

```kotlin
// NoteEditorUiCaptureTest.kt
package com.example.notes

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.uiverification.testkit.VerifierCaptureTest
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])                       // add application = ... if the app's Robolectric tests use one
class NoteEditorUiCaptureTest : VerifierCaptureTest() {
    override fun seam() = NoteEditorSeam()
}
```
```kotlin
// NoteEditorUiDiffTest.kt
package com.example.notes

import com.google.uiverification.testkit.VerifierDiffTest
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class NoteEditorUiDiffTest : VerifierDiffTest()
```

`VerifierCaptureTest` has one `@Test fun capture()`. It runs every scenario (each launch of the
screen, under every display profile) inside that one test. Overridable members:

| Member | Default |
| :-- | :-- |
| `abstract fun seam(): VerifierSeam` | — |
| `open fun outputDirectory(): File` | `defaultOutputDirectory()`: `-Dui_verification.output_dir`, or Bazel's `TEST_UNDECLARED_OUTPUTS_DIR/ui_verification` |
| `open fun strict(): Boolean` | `-Dui_verification.strict` |
| `open fun profiles(): List<DisplayProfile>` | the seam's profiles, filtered by `-Dui_verification.profiles` |
| `open fun shard(): TraceShard?` | `-Dui_verification.shard`, or the nested shard class (8.4) |
| `open fun shardCount(): Int` | `1` (override to `N` when declaring nested shard classes, 8.4) |
| `open fun shardIndex(): Int` | `0` (8.4) |
| `open fun extras(): CaptureExtras` | `defaultExtras()`: the a11y, selector, screenshot, and frame properties |
| `protected open fun ruleChain(): TestRule` | `composeRule` |

`VerifierDiffTest` has `@Test fun diff()`, which prints the report and asserts
`overall == MATCHED`. Overridable members:

| Member | Default |
| :-- | :-- |
| `open fun legacyDirectory(): File` | `-Dui_verification.legacy_dir` (required) |
| `open fun migratedDirectory(): File` | `-Dui_verification.migrated_dir` (required) |
| `open fun strict(): Boolean` | `-Dui_verification.strict` |
| `open fun gateWindows(): Boolean` | `false`: dialogs and popups do not decide the gate |
| `open fun config(): DiffConfig` | `DiffConfig.load(System.getProperties())`, which reads `ui.verifier.*` |
| `open fun reportFile(): File?` | `-Dui_verification.report_file` |
| `open fun htmlFile(): File?` | `-Dui_verification.html_file` |
| `fun compare(): EquivalenceReport` | Runs the diff, prints and writes the report (and HTML page if `htmlFile()` is set), and returns it (§6). |

To pin diff settings in code instead of on the command line:
```kotlin
import com.google.uiverification.diff.DiffConfig
import com.google.uiverification.diff.Tolerance

override fun config(): DiffConfig = DiffConfig.load(System.getProperties()).copy(
    accessibility = DiffConfig.Mode.STRICT,               // also: testSelectors, held, frames (Mode.OFF / REPORT / STRICT)
    positionTolerance = Tolerance.parse("3px or 1dp"),    // also: fontSizeTolerance
)
```

**Several screens in one module.** Every capture test shares `-Dui_verification.output_dir`, and
the diff test shares `legacy_dir` / `migrated_dir`.
- Simplest: run **one screen per Gradle invocation** (`--tests '*NoteEditorUiCaptureTest*'`),
  with per-screen directories on the command line (`.../NoteEditor`).
- `baseline_dir` is read as-is, with no screen suffix. Seams with `autoTraces = true` must
  therefore be captured one screen per invocation.
- For hand-trace-only seams, you may instead add a subdirectory in code and run all screens at
  once:
  ```kotlin
  // in NoteEditorUiCaptureTest (defaultOutputDirectory() is a VerifierCaptureTest companion function)
  override fun outputDirectory() = java.io.File(defaultOutputDirectory(), "NoteEditor")
  // in NoteEditorUiDiffTest (the super implementations read the properties)
  override fun legacyDirectory() = java.io.File(super.legacyDirectory(), "NoteEditor")
  override fun migratedDirectory() = java.io.File(super.migratedDirectory(), "NoteEditor")
  ```

**Rules (DI, feature flags, Hilt).**
- The compose rule runs at `@get:Rule(order = 1000)` (`COMPOSE_RULE_ORDER`). Your rules with a lower
  order, including the default −1, run **around** it and so before the activity launches.
- To nest rules differently, override `ruleChain()`. It must contain `composeRule` exactly once,
  for example `RuleChain.outerRule(flagRule).around(composeRule)`.
- Hilt pattern:
  - annotate the test with `@HiltAndroidTest` and
    `@Config(application = HiltTestApplication::class, sdk = [34])`;
  - add `@get:Rule(order = 0) val hilt = HiltAndroidRule(this)`;
  - call `hilt.inject()` in `seam()` before passing injected objects to the seam.

**If the test class cannot extend `VerifierCaptureTest`** (it already extends an app base
class), drive the capture yourself. `autotraces`, `baseline_dir`, `profiles`, and `shard` are
still read from the system properties.
```kotlin
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.uiverification.capture.AppExceptions
import com.google.uiverification.testkit.VerifierCapture
import com.google.uiverification.testkit.VerifierCaptureTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class NoteEditorUiCaptureTest : AppTestBase() {
    @get:Rule(order = 1000)
    val composeRule = createAndroidComposeRule<ComponentActivity>(effectContext = AppExceptions.coroutineHandler)

    @Test
    fun capture() {
        VerifierCapture(composeRule).capture(
            seam = NoteEditorSeam(),
            dir = VerifierCaptureTest.defaultOutputDirectory(),          // java.io.File
            strict = VerifierCaptureTest.defaultStrict(),                // Boolean
            extras = VerifierCaptureTest.defaultExtras(),                // without this, a11y/selectors/screenshots/frames are off
        )
    }
}
```

### 2.2 `VerifierSeam` reference (`com.google.uiverification.testkit.VerifierSeam`)

| Member (exact signature) | Default | Purpose |
| :-- | :-- | :-- |
| `abstract fun seed()` | — | Put **all** data the screen reads into one fixed state. Runs before every launch. |
| `abstract fun launchIntent(context: Context): Intent` | — | The intent that opens the screen's activity. |
| `abstract fun migrationTargets(activity: Activity): List<View>` | — | The container(s) the change owns. Must return ≥1 attached View on the opening screen (see 2.5). |
| `open fun onLaunched(activity: Activity)` | no-op | After each launch, before settle/capture: show a fragment, dialog, or composable. |
| `open fun awaitIdle()` | no-op | Wait for the app's off-main-thread work. Called many times per settle; return fast; never move a clock. |
| `open fun traces(): List<UiTrace>` | `emptyList()` | Hand-written traces. |
| `open val autoTraces: Boolean` | `false` | Generate traces by exploring the baseline screen. |
| `open val explorationScope: ExplorationScope` | `ExplorationScope.MIGRATION_TARGETS` | `ExplorationScope.SCREEN` also explores the toolbar and navigation outside the targets. |
| `open val traceSynthesis: SynthesisMode` | `SynthesisMode.DEPTH` | `DEPTH`, `EDGES`, or `PATHS` (see 3.2). |
| `open val maxAutoTraces: Int?` | `null` (80) | Trace cap per profile. |
| `open val edgeTopUpTraces: Int?` | `null` (20) | Extra traces for untaken state transitions (DEPTH). |
| `open fun editValues(): List<String>` | `emptyList()` | Domain values for exploration to type into fields. |
| `open fun inputCases(): List<InputCase>` | `emptyList()` | Form outcomes that depend on data or a server (see 3.2). |
| `open fun sideEffects(activity: Activity): SideEffectSource` | Robolectric shadows | Started intents, finish/result, toasts, clipboard, network destinations (2.9). |
| `open fun stateProbe(): List<Fact>` | `emptyList()` | App state recorded after every step. |
| `open fun excludedClasses(): List<ExcludedClass>` | `Exclusions.DEFAULT_CLASSES` | View classes not verified (see 8.5). |
| `open fun imageCandidates(): List<Int>` | `emptyList()` | Drawable ids that images are *named* after in reports. |
| `open fun profiles(): List<DisplayProfile>` | `DisplayProfile.STANDARD` | Display profiles (see 8.3). |
| `open fun timeZone(): TimeZone` | UTC | Default time zone, set before every launch. |
| `open fun locale(): Locale` | `Locale.US` | Configuration and default locale, set before every launch. |
| `open fun adapters(): List<ViewCaptureAdapter>` | `MaterialAdapters.ALL` | Add `GlideAdapter` / `CoilAdapter` here (2.8). |

Verifier imports:
- `com.google.uiverification.testkit.{VerifierSeam, UiTrace, InputCase, ExplorationScope, SynthesisMode}`
- `com.google.uiverification.aspect.{UiTarget, UiAction, Fact, DragSpec, DragOrigin, Anchor, SwipeDirection, DisplayProfile, CaptureConditions}`
- `com.google.uiverification.capture.{ExcludedClass, Exclusions, SideEffectSource}`
- `com.google.uiverification.capture.view.ViewCaptureAdapter`
- `com.google.uiverification.capture.view.material.MaterialAdapters`
- `com.google.uiverification.marker.Skip`

### 2.3 What happens in one capture (threading, lifecycle, timing)

- Everything runs on the Robolectric main thread: `seed`, `launchIntent`, `onLaunched`,
  `awaitIdle`, `migrationTargets`, and `stateProbe`. Room's main-thread check applies.
- **One `Application` and one seam instance serve every launch of the capture.** Singletons, DB
  instances, and fake servers persist across launches, so `seed()` must reset them all. There is
  no teardown hook; JUnit `@After` on the capture test works.
- For the whole capture, every non-loopback network connection is refused and its destination
  recorded. Loopback (MockWebServer) works.
- For each scenario (the opening screen, each trace, under each profile), in order:
  1. The clock moves to the next whole hour of Robolectric's virtual clock. Every scenario starts
     at the same virtual time on both sides.
  2. The default time zone and locale are set from the seam.
  3. `seed()`, then the input case's `seed`, if any.
  4. `ActivityScenario.launch(launchIntent(ctx))`, then `onLaunched(activity)`.
  5. Settle: idle the looper and draw frames until nothing is pending (at most 9.6 s of virtual
     clock), calling `awaitIdle()` before every idle.
  6. Capture. `migrationTargets(activity)` is looked up for every captured state.
  7. For each step: dispatch real touches, settle, capture, then record side effects and
     `stateProbe()`.
- Each trace's opening screen is also probed once with every text field's emptiness flipped, to
  record validation reactions. This happens on a separate launch.
- **Timing rules:**
  - Virtual time moves only while frames or recompositions are pending. Finite animations of up
    to 9.6 s are waited for.
  - A task the app delays **without requesting a frame** (a debounce, `postDelayed`, a 5-second
    snackbar timeout) is **not** waited for.
  - **Infinite animations:**
    - Compose infinite animations (`rememberInfiniteTransition`, `infiniteRepeatable`,
      indeterminate progress indicators) are paused by the Compose test rule, so the screen
      settles with them where they stopped.
    - A View animation that repeats forever, or a hand-written `while (true)` animation loop in a
      `LaunchedEffect`, keeps the screen from settling. The step is then UNVERIFIED ("did not
      settle"); stop such animations in tests.
  - App or JDK wall-clock reads (`System.currentTimeMillis()` in app code, `Date()`,
    `Instant.now()`) are not aligned between runs. Keep them out of facts, or inject a fixed
    `java.time.Clock`.
- `startActivity()` to another activity is recorded as a side effect. Robolectric does not open
  the new activity, so the screen under test stays.

### 2.4 Opening the screen

| Screen | `launchIntent` | `onLaunched` | `migrationTargets` |
| :-- | :-- | :-- | :-- |
| Activity with XML layout | `Intent(ctx, NoteEditorActivity::class.java).putExtra(...)` | — | `listOfNotNull(activity.findViewById<View>(R.id.note_form))` |
| Activity with `setContent {}` | same | — | `listOfNotNull(activity.findViewById<View>(android.R.id.content))` |
| Fragment | the app's host activity, or a test host (below) | commit the fragment with `commitNow()` | `android.R.id.content` or the container id |
| DialogFragment | host activity | `show(fm, "dialog")` + `fm.executePendingTransactions()` | the dialog window's `android.R.id.content` (below) |
| Standalone `@Composable` (Workflow B) | `Intent(ctx, ComponentActivity::class.java)` | `setContent` (below) | `android.R.id.content` |
| Navigation destination | the app's activity with a deep-link `Uri`, or a start-destination extra | — | `android.R.id.content` or the NavHost container |

- `Activity.findViewById` is nullable in Kotlin. Wrap it in `listOfNotNull(...)` and declare the
  return type `List<View>`.
- A Compose `Dialog`, `ModalBottomSheet`, `DropdownMenu`, or `Popup` is its own window. It is
  captured and explored with the screen; keep the targets at the screen's container.

Standalone composable:
```kotlin
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

override fun launchIntent(context: Context): Intent = Intent(context, ComponentActivity::class.java)
override fun onLaunched(activity: Activity) {
    (activity as ComponentActivity).setContent { AppTheme { SearchScreen(viewModel = SearchViewModel(FakeSearchRepository)) } }
}
override fun migrationTargets(activity: Activity): List<View> =
    listOfNotNull(activity.findViewById<View>(android.R.id.content))
```
Fragment host for tests: if the app has no activity that hosts the fragment alone, declare one in
`src/debug/`. Its manifest is merged for unit tests.
```xml
<!-- src/debug/AndroidManifest.xml -->
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application>
        <activity android:name="com.example.notes.TestFragmentHostActivity" android:theme="@style/Theme.App" />
    </application>
</manifest>
```
```kotlin
// src/debug/java/com/example/notes/TestFragmentHostActivity.kt
package com.example.notes
class TestFragmentHostActivity : androidx.appcompat.app.AppCompatActivity()
```
```kotlin
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity

override fun launchIntent(context: Context): Intent = Intent(context, TestFragmentHostActivity::class.java)
override fun onLaunched(activity: Activity) {
    (activity as FragmentActivity).supportFragmentManager.beginTransaction()
        .replace(android.R.id.content, NoteFragment.newInstance(noteId = 7L))
        .commitNow()
}
override fun migrationTargets(activity: Activity): List<View> =
    listOfNotNull(activity.findViewById<View>(android.R.id.content))
```
DialogFragment target:
```kotlin
override fun migrationTargets(activity: Activity): List<View> {
    val fm = (activity as FragmentActivity).supportFragmentManager
    val dialog = fm.findFragmentByTag("dialog") as? DialogFragment
    return listOfNotNull(dialog?.dialog?.window?.decorView?.findViewById<View>(android.R.id.content))
}
```
For a dialog migration, keep the `DialogFragment` shell and return a `ComposeView` from
`onCreateView`.

### 2.5 `migrationTargets(activity)` and the migration gate

How the gate works:
- In every captured state, the capture walks each returned View's subtree. The returned View
  itself is not judged. Below it, a child passes if it hosts Compose (a `ComposeView` or Compose
  root), or if all of its children host Compose. Inside Compose, every View embedded through
  `AndroidView`, `AndroidViewBinding`, or `AndroidFragment` is judged.
- Any other View under the root fails the gate. That includes a GONE or 0×0 leftover View.
  The exception is a View declared excluded by `excludedClasses()` or `verifierSkip` with **any**
  `Skip` value (8.5): it is allowed and listed.
- **Only the candidate (`migrated`) side is judged.** The baseline side is recorded, never judged.
- The checks are, per root: `migrated root on screen` (UNVERIFIED if detached), `compose host`
  (needs ≥1), and `only compose`.
- Dialogs and popups are listed only; they decide too with `gateWindows()` / `--gate-windows`.
- `overall = MATCHED` requires the gate to pass in every gated state. **No flag disables it.**

Rules for what to return:
- Return a View that exists in **both** versions, located the same way: an id kept in both
  layouts, or `android.R.id.content`.
- **The opening screen must yield ≥1 attached View.** An implementation that always returns
  `emptyList()` gives "no gate facts", so the gate is UNVERIFIED and `overall` is not MATCHED.
- `listOfNotNull(...)` may become empty **in a later state**, after a dialog closes or another
  tab replaces the fragment. That state is simply not gated, which is fine.
- With `android.R.id.content`, View chrome inside it fails `only compose` in the candidate: a View
  `Toolbar`, a View `Snackbar`, or a `CoordinatorLayout`. Return the narrower container the change
  actually owns.
- Exploration (with `autoTraces`) acts only inside the targets, plus in dialogs and menus above the
  window, unless `explorationScope = ExplorationScope.SCREEN`.
- Migration trap: when a Fragment's XML root becomes `ComposeView(requireContext())`, give it the
  old root id (`id = R.id.note_form`), or target `android.R.id.content` / the fragment container.
  Otherwise the candidate's lookup returns nothing.

### 2.6 A complete seam: Room, SharedPreferences, MockWebServer

`NoteEditorActivity`, `NotesDatabase`, `Note`, `NotesDatabase.setInstanceForTesting`, and
`ApiConfig` stand for your app's own classes and test hooks. `PendingWork` is defined in 2.7.
```kotlin
// NoteEditorSeam.kt
package com.example.notes

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.View
import androidx.room.Room
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.testkit.InputCase
import com.google.uiverification.testkit.VerifierSeam
import java.util.Collections
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.robolectric.RuntimeEnvironment

/** Canned server answers plus a request log; a fresh one per launch. */
class FakeApiDispatcher : Dispatcher() {
    private val log = Collections.synchronizedList(ArrayList<String>())
    var saveStatus = 200
    override fun dispatch(request: RecordedRequest): MockResponse {
        log.add("${request.method} ${request.path}")          // never the port: it differs between JVMs
        if (request.method == "PUT" && request.path == "/notes/7") return MockResponse().setResponseCode(saveStatus)
        return MockResponse().setResponseCode(404)
    }
    fun requests(): String = synchronized(log) { log.joinToString("|") }
}

class NoteEditorSeam : VerifierSeam() {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("notes", Context.MODE_PRIVATE)
    private var db: NotesDatabase? = null
    private var api = FakeApiDispatcher()

    override val autoTraces: Boolean = true

    override fun seed() {
        prefs.edit().clear().commit()                       // commit(), not apply(): synchronous
        db?.close()
        val fresh = Room.inMemoryDatabaseBuilder(app, NotesDatabase::class.java)
            .allowMainThreadQueries()                       // seed/stateProbe run on the main thread
            .setQueryExecutor(PendingWork.executor)         // so awaitIdle() can wait for Room
            .setTransactionExecutor(PendingWork.executor)
            .build()
        db = fresh
        NotesDatabase.setInstanceForTesting(fresh)          // your app's DI / test hook
        runBlocking {                                       // suspend DAOs are fine: Room runs them on its executor
            fresh.noteDao().insert(Note(id = 7, title = "Groceries", body = "Milk, eggs", pinned = false))
            fresh.noteDao().insert(Note(id = 8, title = "Trip", body = "", pinned = true))
        }
        api = FakeApiDispatcher()
        server.dispatcher = api
        ApiConfig.baseUrl = server.url("/").toString()      // point the app at the fake server
    }

    override fun launchIntent(context: Context): Intent =
        Intent(context, NoteEditorActivity::class.java).putExtra(NoteEditorActivity.EXTRA_NOTE_ID, 7L)

    override fun migrationTargets(activity: Activity): List<View> =
        listOfNotNull(activity.findViewById<View>(R.id.note_form))

    override fun awaitIdle() = PendingWork.await()

    override fun stateProbe(): List<Fact> {
        val rows = ArrayList<String>()
        for (n in runBlocking { db!!.noteDao().all() }.sortedBy { it.id }) {
            rows.add("${n.id}:${n.title}:${n.body}:${n.pinned}")
        }
        val prefLines = ArrayList<String>()
        for ((key, value) in prefs.all.toSortedMap()) {
            val shown = if (value is Set<*>) value.map { it.toString() }.sorted() else value
            prefLines.add("$key=$shown")                     // sort string sets too
        }
        return listOf(
            Fact("notes", rows.joinToString("|")),
            Fact("prefs", prefLines.joinToString(",")),
            Fact("api_requests", api.requests()),
        )
    }

    override fun inputCases() = listOf(
        InputCase("save-ok", mapOf(UiTarget(hint = "Title") to "Shopping", UiTarget(hint = "Body") to "Bread")),
        InputCase("save-conflict", mapOf(UiTarget(hint = "Title") to "Shopping", UiTarget(hint = "Body") to "Bread"),
            seed = { api.saveStatus = 409 }),
    )

    companion object {
        val server = MockWebServer().apply { start() }      // loopback is allowed; lives for the whole capture
    }
}
```
- `Fact(kind: String, value: String)`; `kind` must not be empty.
- Facts must be deterministic: sort collections; no timestamps, random ids, or server ports.
- Explore captures detect values that vary between two baseline replays (database ids, for
  example) and stop holding them against the candidate. Hand-written-only seams do not get this
  check: normalize such values yourself.
- **Hilt or DI singleton database.** If DI caches one `@Singleton` `RoomDatabase` per test, do
  not close or rebuild it in `seed()`: that breaks later launches. Instead:
  - build it once in a `@TestInstallIn` module, with `allowMainThreadQueries()` and the
    `PendingWork` executors;
  - clear it in `seed()`: `PendingWork.executor.execute { db.clearAllTables() }; PendingWork.await()`,
    then insert the rows.
- Do not call `withContext(Dispatchers.Main)` / `runBlocking(Dispatchers.Main)` from `seed()` or
  `stateProbe()`. The main looper is paused there, so this deadlocks.
- Any connection to a non-loopback host is refused, with a refused SOCKS handshake or `502` for
  HTTP. Its `host:port` is recorded as a `connection` fact, which is reported and never decides.

### 2.7 `awaitIdle()`: waiting for background work

The verifier already idles the main looper and Compose recomposition, drives the Compose
`mainClock`, and draws frames. `awaitIdle()` only has to wait for **your background threads**, so
that their results are posted before the screen is captured. It must not advance any clock: not
`advanceUntilIdle()`, not `mainClock.advanceTimeBy`, not `ShadowLooper.idleFor`.

Robust pattern: route the app's executors and IO dispatcher through a counting executor in tests.
```kotlin
// PendingWork.kt (unit-test sources)
package com.example.notes

import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher

object PendingWork {
    private val lock = Object()
    private var running = 0
    private val pool = Executors.newFixedThreadPool(4)
    val executor = Executor { task ->
        synchronized(lock) { running++ }
        pool.execute {
            try { task.run() } finally { synchronized(lock) { running--; lock.notifyAll() } }
        }
    }
    val dispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()  // inject as the app's IO dispatcher

    fun await(timeoutMs: Long = 10_000) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000   // wall clock; Robolectric's clock stands still
        synchronized(lock) {
            while (running > 0) {
                val leftMs = (deadline - System.nanoTime()) / 1_000_000
                check(leftMs > 0) { "Background work still running after $timeoutMs ms" }
                lock.wait(leftMs)
            }
        }
    }
}
```
Other sources of work, checked in `awaitIdle()` without moving a clock:
- An OkHttp client not routed through `PendingWork`: wait while
  `client.dispatcher.runningCallsCount() + client.dispatcher.queuedCallsCount() > 0`.
- An Espresso `IdlingResource`: poll `isIdleNow`.

Results posted back to the main thread (`LiveData.postValue`, `withContext(Main)`) run in the idle
that follows. A background task that blocks waiting for the main thread deadlocks, and the timeout
reports it.

### 2.8 Images (Glide / Coil)

Image loads are asynchronous and the network is refused. Serve images from resources, from local
files, or from MockWebServer.
- **Glide**: `GlideIdling` (artifact `testkit-glide`) makes settling wait for Glide's decode
  threads, for `ImageView` and for Compose `GlideImage`. `GlideAdapter` (artifact `capture-glide`)
  names image sources in reports.
  ```kotlin
  import com.bumptech.glide.GlideBuilder
  import com.google.uiverification.capture.glide.GlideAdapter
  import com.google.uiverification.capture.view.ViewCaptureAdapter
  import com.google.uiverification.capture.view.material.MaterialAdapters
  import com.google.uiverification.testkit.glide.GlideIdling

  private val glide = GlideAdapter(RuntimeEnvironment.getApplication().resources)
  override fun seed() {
      GlideIdling.install(RuntimeEnvironment.getApplication(), GlideBuilder().addGlobalRequestListener(glide.listener))
      // ... data
  }
  override fun awaitIdle() = GlideIdling.awaitIdle()       // default timeout 10 s; combine with PendingWork.await() if needed
  override fun adapters(): List<ViewCaptureAdapter> = MaterialAdapters.ALL + glide
  ```
  `awaitIdle()` fails if the app re-initializes Glide after `install`. An `AppGlideModule` must
  not set executors in tests.
- **Coil 3**:
  - `override fun adapters(): List<ViewCaptureAdapter> = MaterialAdapters.ALL + CoilAdapter`,
    with `import com.google.uiverification.capture.coil.CoilAdapter`.
  - Route Coil's work through `PendingWork` in `seed()` so that `awaitIdle()` covers it. In Coil
    3.x, for example:
    `SingletonImageLoader.setUnsafe(ImageLoader.Builder(app).coroutineContext(PendingWork.dispatcher).build())`.
    Check the builder method names against your Coil version.
- Images are compared by fingerprint. The same drawable at the same size and tint matches across
  Glide → Coil or `ImageView` → `Image`.

### 2.9 Side effects recorded without code

| Recorded | How it is compared |
| :-- | :-- |
| Started intents | action, data, type, package, component, categories, flags, extras (canonical text), ClipData URIs, selector, started-for-result. Helper-only metadata (chooser title, `EXTRA_APPLICATION_ID`) is ignored. |
| `finish()`, `setResult` | finishing flag, result code, result intent |
| Toasts, clipboard text | text |
| Network destinations | `host:port`, reported only |
| Snackbars, dialogs, bottom sheets, menus | captured as part of the screen (they are windows or views), not as facts |

Not recorded automatically: notifications, WorkManager, broadcasts, services, haptics, analytics.
Add them to `stateProbe()`, e.g. from `ShadowNotificationManager` or your fake analytics.

To customize, override `sideEffects(activity)`, delegate to `super.sideEffects(activity)`, and
change intents **in place** (for example, remove a timestamp extra). The started-for-result flag
is tracked by object identity. `SideEffectSource`
(`com.google.uiverification.capture.SideEffectSource`) has these members, each with a default:
```kotlin
fun drainStartedIntents(): List<Intent>
fun startedForResult(intent: Intent): Boolean
val isFinishing: Boolean
val resultCode: Int
val resultIntent: Intent?
fun drainToasts(): List<String>
val context: Context?          // for the clipboard
fun drainConnections(): List<String>
```

---

## 3. Interaction traces

### 3.1 Choosing auto, manual, or hybrid

| Situation | Use |
| :-- | :-- |
| Migration, or a first baseline of a complex screen | `override val autoTraces: Boolean = true`. Exploration finds paths (taps, long taps, toggles, typing, IME actions, scrolls, row swipes and drags, back), replays them twice on the baseline, and saves them. |
| Fast PR / presubmit checks, or gestures exploration cannot produce | `autoTraces = false` (the default) + hand-written `traces()`. Seconds to minutes; no exploration. |
| Both | `autoTraces = true` plus `traces()`. Hand traces run first; they may not be named `auto_*`. |
| Check how well your hand traces cover the screen | `-Dui_verification.coverage_explore=true` on a capture with `autoTraces = false`. It writes `<profile>/suggested_traces.kt` with traces you may paste in. |

### 3.2 Auto traces

- **Mode** is chosen by system properties, and applies only to seams with `autoTraces = true`.
  Seams with `autoTraces = false` ignore both properties and run their `traces()`.
  - Explore (baseline): `-Dui_verification.autotraces=explore`. It explores the first profile, and
    the other profiles replay what was found. It writes `<profile>/autotraces.json`,
    `exploration.json`, and `nondeterminism.json`.
  - Replay (candidate): `-Dui_verification.baseline_dir=<baseline dir>`. It replays
    `<baseline>/<profile>/autotraces.json` and never re-explores.
  - With neither property, it reruns the traces in its own `output_dir`. It fails with "Stale
    autotraces" if the opening screen changed.
  - Setting both properties is an error.
- **Duration**: minutes up to about 20–30 min for large screens. Bounds:
  `-Dui_verification.explore_max_probes` (default 1500) and `-Dui_verification.explore_max_seconds`
  (default 1200). If a bound is hit, `coverage.txt` starts with `INCOMPLETE:`.
- **Synthesis** (`traceSynthesis`, or `-Dui_verification.synthesis=depth|edges|paths`):
  - `DEPTH` (default): every action prefix up to 3 steps, half of the 4-step ones, ≤80 traces per
    profile including hand and case traces, plus ≤20 top-ups.
  - `EDGES`: each required transition once.
  - `PATHS`: adds round trips and gesture pairs within `maxAutoTraces`.
  - Overrides: `-Dui_verification.max_traces`, `-Dui_verification.edge_top_up`.
- **`editValues(): List<String>`**: domain values, tried in every field in addition to the built-in
  dictionary `""`, `"Alice123"`, `"!@#$"`, `"   "`, `"a"`, `"1234567890"`, `"こんにちは"`,
  `"alice@example.com"`, and a 300-char string. A value is kept only if the app reacts
  differently to it.
- **`InputCase(name: String, values: Map<UiTarget, String>, seed: (() -> Unit)? = null)`**
  (example in 2.6):
  - `name` matches `[A-Za-z0-9-]+`.
  - For each case, the capture types all values on a fresh screen and then presses each commit
    control (buttons, the IME action of the focused field), one trace per control:
    `auto_case_<name>_<k>`.
  - The **first** case's values are also the "valid" values used while exploring client-side
    validation.
  - `seed` runs after `seed()`, before the launch, e.g. to set a server answer.
  - Fields must be on the opening screen, since there are no pre-steps. A case whose fields do not
    all resolve gets no trace.
  - Text fields only: use hand traces for chips, spinners, and date pickers.
  - Keep the same cases on the candidate; replay looks up case seeds by name.

### 3.3 `UiTarget` (`com.google.uiverification.aspect.UiTarget`)

```kotlin
UiTarget(text: String? = null, contentDescription: String? = null, hint: String? = null,
         imageFingerprint: ImageFingerprint? = null, hasImage: Boolean? = null,
         checkable: Boolean? = null, editable: Boolean? = null, scrollable: Boolean? = null,
         index: Int? = null, within: UiTarget? = null, link: String? = null)
```
- Elements are named only by what a user perceives. **No resource ids, test tags, roles, or class
  names.** Every non-null selector must match. At least one selector other than `scrollable` is
  required, unless `scrollable = true`.
- Matching is **exact, case-sensitive**, on the text **as drawn**: after all-caps, password
  masking, and other transforms. An ellipsized text also matches its full text.
  - A Material2 View button with all-caps draws `SAVE`. A Compose `Button { Text("Save") }` draws
    `Save`, which is a different text: the step is unresolved and a component difference is
    reported. Draw the same characters (`Text("Save".uppercase())`, or the same string resource).
- `hint` matches an editable field by:
  - a View `EditText` hint, or the `TextInputLayout` hint/label;
  - any text drawn inside a Compose field's decoration: `TextField`/`OutlinedTextField` `label`
    (shown while composed), `placeholder` (shown only while the field is empty), or a placeholder
    `Text` drawn over a `BasicTextField`.

  Prefer the label. A placeholder disappears once the field has a value.
- Duplicates: if several elements match, the step is **AMBIGUOUS** and does not run.
  - `index` is **0-based**, in reading order (rows top→bottom, then left→right).
    `UiTarget(contentDescription = "Delete", index = 1)` is the second "Delete" on the screen.
  - `within = UiTarget(text = "Trip")` restricts the search to the row/container of that element,
    e.g. `UiTarget(contentDescription = "Delete", within = UiTarget(text = "Trip"))`.
  - A click target that matches several elements resolves to the only one that takes a click,
    if there is exactly one.
- `scrollable = true`: `UiTarget(text = "Milk", scrollable = true)` is the scrollable that holds
  "Milk". `UiTarget(scrollable = true)` is "the" scrollable of the screen.
- `link = "Terms"` touches those characters inside `text` (a `ClickableSpan` / `LinkAnnotation`).
  It requires `text` containing `link`.
- Only visible elements (VISIBLE, non-zero size and alpha) match.

### 3.4 `UiAction` (`com.google.uiverification.aspect.UiAction`) — the complete set

Enums:
- `Anchor { CENTER, START, END }`
- `SwipeDirection { START, END, UP, DOWN }`
- `DragOrigin { TARGET, CONTAINER }`

| Action | Constructor | What is sent |
| :-- | :-- | :-- |
| Click | `UiAction.Click(target, anchor = Anchor.CENTER, fx: Float? = null)` | A real DOWN/UP at the center, or at `START`/`END` (15% inset), or at fraction `fx` (0..1) of the list row's width. No click handler is called directly. |
| Long click | `UiAction.LongClick(target, fx: Float? = null)` | Held past the long-press timeout. |
| Toggle | `UiAction.Toggle(target)` | A tap on a checkable element; the toolkit decides whether it flips. |
| Set text | `UiAction.SetText(target, text: String)` | Replaces the field's text, as an accessibility service does (no keystrokes). |
| IME action | `UiAction.PerformImeAction(target)` | The field's IME action (Search, Done, ...). |
| Swipe / **scroll** | `UiAction.Swipe(target, direction = SwipeDirection.START, origin = DragOrigin.TARGET)` | `START`/`END` swipe a row; `origin = DragOrigin.CONTAINER` swipes across the whole row. **Scrolling**: `UiAction.Swipe(UiTarget(text = "Milk", scrollable = true), SwipeDirection.UP)`. The finger moves up, which reveals content below; `DOWN` goes back. If nothing scrolls, the step is NOT_APPLICABLE and the trace goes on. |
| Drag | `UiAction.Drag(target, DragSpec(dxDp = 0f, dyDp = 0f, from = Anchor.CENTER, origin = DragOrigin.TARGET, fx = null, dyRows = null))` | Drag by dp, or by `dyRows` row heights (reorder; not together with `dyDp`). `fx` (needs `origin = CONTAINER`) places the finger in the row. If the app ignores the drag, the other anchors of the row are tried. |
| Back | `UiAction.PressBack` | System back to the top window or back dispatcher. |

Example:
```kotlin
import com.google.uiverification.aspect.DragOrigin
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.testkit.UiTrace

override fun traces() = listOf(
    UiTrace("edit_title_and_save", listOf(
        UiAction.SetText(UiTarget(hint = "Title"), "Shopping list"),
        UiAction.PerformImeAction(UiTarget(hint = "Title")),
        UiAction.Click(UiTarget(text = "Save")),
    )),
    UiTrace("pin_second_note", listOf(
        UiAction.Toggle(UiTarget(contentDescription = "Pin", within = UiTarget(text = "Trip"))),
    )),
    UiTrace("scroll_then_open_last", listOf(
        UiAction.Swipe(UiTarget(text = "Groceries", scrollable = true), SwipeDirection.UP),
        UiAction.Click(UiTarget(text = "Archive")),
    )),
    UiTrace("reorder_first_row_down", listOf(
        UiAction.Drag(UiTarget(text = "Groceries"), DragSpec(origin = DragOrigin.CONTAINER, fx = 0.95f, dyRows = 1.25f)),
    )),
    UiTrace("dismiss_row", listOf(UiAction.Swipe(UiTarget(text = "Trip"), SwipeDirection.START, DragOrigin.CONTAINER))),
    UiTrace("back_out", listOf(UiAction.LongClick(UiTarget(text = "Trip")), UiAction.PressBack)),
)
```
Trace rules:
- `UiTrace(name: String, actions: List<UiAction>, stepsOn: Map<String, Int> = emptyMap())`.
  `stepsOn = mapOf("tablet" to 1)` runs only the first step on that profile; `0` skips the trace
  there.
- Every trace starts from a fresh launch. Names must be unique.
- A trace whose actions are a prefix of another trace's actions is not run; it is listed as
  "Not run (a prefix of another trace)".
- There is no Wait action, no double-tap, and no multi-finger gesture. Steps settle automatically
  (2.3).
- A step after an app exception is NOT_RUN. An unresolved step does not stop the trace; the later
  steps still run.

---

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

## 8. Reference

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

### 8.3 Display profiles

The default is `DisplayProfile.STANDARD`:
- `phone_compact`: 360×640 dp, xhdpi;
- `phone_tall`: 360×960 dp, xhdpi;
- `tablet`: 800×1280 dp, mdpi.

Define your own:
```kotlin
override fun profiles() = DisplayProfile.STANDARD + listOf(
    DisplayProfile("phone_dark", 360, 640, "xhdpi", night = true),
    DisplayProfile("phone_rtl_large_font", 360, 640, "xhdpi", fontScale = 1.3f,
        layoutDirection = CaptureConditions.LayoutDirection.RTL),
    DisplayProfile("phone_landscape", 640, 360, "xxhdpi"),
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
  delivered unless your fake does it.
- No per-trace filter property: speed up with profile subsets, sharding, or hand traces.
