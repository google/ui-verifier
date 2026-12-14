# UI Verifier: Setup, Test Classes, DI, and Screen Hosts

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


---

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

**Host fidelity & constrained-height / dark-theme checks:**
- **Discover every Fragment host before writing a seam:** Before writing a seam for any `Fragment`,
  run `git grep <FragmentName>` across the repository to inventory every call site and container
  (`Activity`, `ViewPager2`, `BottomSheetDialogFragment`, quick actions, or navigation graph
  destinations). Missing a secondary host (such as a bottom-sheet or quick-action entry point) is a
  common source of escaped regressions.
- **Always check embedded Fragments inside their real parent host:** When migrating a child
  `Fragment` that the app embeds inside a `ViewPager2`, `BottomSheetDialogFragment`, or parent
  container Fragment, verifying it *only* in a standalone `MATCH_PARENT` `FragmentActivity` can
  produce false passes. In real-world migration work (Trail-Sense `SimpleConvertFragment` hosted in
  `FragmentToolConvert` and `ConvertBottomSheetFragment`), standalone verification passed 100%,
  yet on-device testing revealed two parent-child bugs caused by `ComposeView` not propagating
  `requestLayout()` to `ViewPager2` on tab switch: (1) `ConvertBottomSheetFragment` stayed stuck at
  Tab 0's height and clipped Tab 1 instead of expanding, and (2) `ViewPager2`'s delayed
  `onPageSelected()` fired during the first IME `adjustResize` and called `clearFocus()` on the
  text field. Capture inside the actual parent host (including switching into the migrated tab)
  whenever possible, and run a quick `device_backend` / emulator smoke check when editable text
  fields live inside a `ViewPager2` or `BottomSheet`. Where a standalone host is unavoidable, add
  `ConstrainedHeightHost.PROFILE` (`phone_compact_wrap`, `screenOnly = true`) to `profiles()`,
  track `ConstrainedHeightHost.isConstrainedProfile(profile)` in `onProfileSetup`, and use
  `ConstrainedHeightHost.install(activity, maxHeightDp = ...)` in `onLaunched` when active so
  `AT_MOST` / `WRAP_CONTENT` sizing is verified in a single ~0.5 s static pass. When the
  constrained screen contains dropdowns, popups, or dialogs, use
  `ConstrainedHeightHost.POPUP_PROFILE` (`phone_compact_wrap_popups`, `popupTracesOnly = true`)
  instead (or `ConstrainedHeightHost.INTERACTIVE_PROFILE` for all traces): it selectively replays
  only secondary-window traces under `Gravity.BOTTOM` (`y > 0`), catching popup collapse bugs
  (`rootView.height - anchorTopPx` -> `0.dp` in a bottom sheet) that full-screen `y = 0` hides.
  The diff automatically flags `Modifier.fillMaxSize()` expansion (`root height`) and
  unexpected `Modifier.verticalScroll(...)` added when legacy had no `ScrollView` (`root scroll`).
- Prefer `override fun profiles() = DisplayProfile.TWO_TIER` (full multi-step traces and
  auto-exploration on `phone_compact`; initial-screen-only checks on `phone_compact_dark`,
  `phone_large_font`, `phone_tall`, and `tablet` via `screenOnly = true`) so light, dark, 2.0×
  font-scale, and size/density profiles are verified together without multiplying trace execution
  time. Use
  `DisplayProfile.STANDARD_WITH_DARK` if you want full traces on every profile, or add custom
  `DisplayProfile(..., screenOnly = true)` entries paired with `onProfileSetup(profile)` for
  app-specific themes (such as pure-black themes).
- Do not wrap a transparent legacy Fragment root in an opaque `Surface(color = ...)` or
  `Modifier.background(...)`; the diff flags this as `root background: transparent -> opaque`.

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

