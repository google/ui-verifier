# Test kit

The test kit (`java/.../testkit/`) runs a migration check in two steps, so that
the legacy app can be captured before the migration and the migrated app after
it, and so that the comparison needs neither app.

## Dependencies

A test depends on `java/com/google/uiverification/testkit` (test only). It
exports the libraries that seams and tests use: `aspect`, `capture:screen`,
`capture/view`, `capture/view/material`, `diff`, and `marker`. Each of them is
public, so that a test can also depend directly on the libraries it imports
(strict deps). An app that loads images with Coil adds `capture/coil`; one that
loads them with Glide adds `capture/glide` and `testkit/glide`
([Images loaded by Glide](#images-loaded-by-glide)).

## The seam

A project writes one `VerifierSeam` per screen, used unchanged for both apps:

```kotlin
class ArticleSeam : VerifierSeam() {
  override fun seed() = ArticleRepository.reset(SAMPLE_ARTICLE)
  override fun launchIntent(context: Context) =
    Intent(context, ArticleActivity::class.java)
  override fun migrationTargets(activity: Activity) =
    listOf(activity.findViewById<View>(R.id.article_container))
  override fun traces() =
    listOf(UiTrace("expand", listOf(UiAction.Click(UiTarget(text = "More")))))
}
```

*   `seed()` (required): puts the app's data in the screen's start state; it
    runs before each launch.
*   `onProfileSetup(profile)`: runs right after `seed()` and before
    `launchIntent(context)` for each display profile; nothing by default. Use
    it to configure app-specific theme preferences (for example, dark or
    pure-black themes) per profile.
*   `launchIntent(context)` (required): the intent that opens the screen's
    activity.
*   `onLaunched(activity)`: runs after each launch, before the screen is
    captured or a trace runs on it; nothing by default. A screen that its
    activity does not show by itself, such as a fragment or a dialog in a shell
    activity, is shown here.
*   `awaitIdle()`: runs while the screen settles (as it opens, in each probe
    state, after each step), before every idle of the main looper; nothing by
    default. It waits for the app's work off the main thread, such as its
    background executors, so that the results reach the screen before it is
    captured; it runs many times per settle, so it returns quickly when there
    is no work. It must not move a clock (the looper, `mainClock`, or a fake
    clock of the app): the capture moves the clock itself, the same way for both
    apps.
*   `migrationTargets(activity)` (required): the Views whose content the
    migration replaces, for the migration gate.
*   `traces()`: named interaction traces, each run on a fresh screen; none by
    default. A trace's optional `stepsOn` (profile name to a number of steps)
    runs only its first steps under that profile, for both apps; a coverage
    exploration writes it
    ([trace coverage](trace_coverage.md#checking-the-suggested-traces)).
*   `autoTraces`, `explorationScope`, `traceSynthesis`, `maxAutoTraces`, and
    `edgeTopUpTraces`: automatic trace exploration and synthesis settings
    ([Trace explorer](trace_explorer.md#turning-it-on),
    [Trace synthesis](trace_synthesis.md#coverage-modes)).
*   `editValues()` and `inputCases()`: domain edit values and form input cases
    for automatic exploration ([Edit values](edit_values.md)).
*   `sideEffects(activity)`: intents, finish and result, toasts, and the
    clipboard, by default as Robolectric's shadows record them.
*   `stateProbe()`: facts about the app's state after each step.
*   `excludedClasses()`: the View classes not verified, by default
    `Exclusions.DEFAULT_CLASSES`
    ([diff: Declared exclusions](diff.md#declared-exclusions)).
*   `imageCandidates()`: drawables that images are named after in reports.
*   `profiles()`: the display profiles to capture under, by default
    `DisplayProfile.STANDARD` (`phone_compact`, `phone_tall`, `tablet`). Use
    `DisplayProfile.TWO_TIER` for orthogonal two-tier execution (full traces
    and auto-exploration on `phone_compact`, opening-screen-only checks on
    `phone_compact_dark`, `phone_large_font`, `phone_tall`, and `tablet` via
    `screenOnly = true`),
    `DisplayProfile.STANDARD_WITH_DARK` (which adds
    `DisplayProfile.PHONE_COMPACT_DARK` with `UI_MODE_NIGHT_YES` and full
    traces on every profile), or custom `DisplayProfile` instances (paired with
    `onProfileSetup(profile)` and optional `screenOnly = true`) to verify dark
    and custom app themes without multiplying trace execution time. For
    fragments reused inside a `BottomSheetDialogFragment` or `ViewPager2`, add
    `ConstrainedHeightHost.PROFILE` (`phone_compact_wrap`, `screenOnly = true`)
    and install `ConstrainedHeightHost.install(...)` in `onLaunched` when
    `ConstrainedHeightHost.isConstrainedProfile(profile)` is active to check
    `AT_MOST` / `WRAP_CONTENT` sizing (`root height` and `root scroll`) in a
    single static pass. When the constrained screen also opens popups,
    dropdowns, or dialogs, use `ConstrainedHeightHost.POPUP_PROFILE`
    (`phone_compact_wrap_popups`, `popupTracesOnly = true`) instead so only
    hand-written traces plus explored traces that open a secondary window
    (`windows.size > 1`) replay under `Gravity.BOTTOM` (`y > 0` in window
    coordinates)—catching popup height-collapse bugs caused by mixing local
    `ComposeView` height with window coordinates (`rootView.height -
    anchorTopPx`) without replaying every trace. Use
    `ConstrainedHeightHost.INTERACTIVE_PROFILE` (`phone_compact_wrap_interactive`)
    to replay the full trace suite under the constrained host.
*   `adapters()`: capture adapters of libraries, by default
    `MaterialAdapters.ALL`.
*   `timeZone()` and `locale()`: the default time zone and the locale of the
    app during the capture, by default UTC and `Locale.US`
    ([Time zone and locale](#time-zone-and-locale)).

The KDoc of `VerifierSeam` lists the default excluded classes, why they are
excluded, how subclasses match, the symmetry rule, the report, the `Skip`
flags (`STYLE`, `GEOMETRY`, `CONTENT`, `FRAME`), strict mode, and how to
override the list.

### Images loaded by Glide

Glide decodes images on its own threads and posts the results to the main
looper. While it decodes, no View is dirty and no recomposition is pending, so
the settle cannot see the work: a load slower than the settle is captured as
its placeholder, without a warning. `GlideIdling` (`testkit/glide`, test only)
lets `awaitIdle()` wait for it:

```kotlin
class ArticleSeam : VerifierSeam() {
  private val app = RuntimeEnvironment.getApplication()
  private val glide = GlideAdapter(app.resources)

  override fun seed() {
    GlideIdling.install(
      app,
      GlideBuilder().addGlobalRequestListener(glide.listener),
    )
    ArticleRepository.reset(SAMPLE_ARTICLE)
  }
  override fun awaitIdle() = GlideIdling.awaitIdle()
  override fun adapters() = MaterialAdapters.ALL + glide
  // ...
}
```

*   `install(context, builder)` initializes Glide with executors that count
    the tasks they accepted and have not finished, and replaces any Glide
    instance; each launch starts with empty caches. The builder carries the
    rest of the app's Glide test setup; its executors are replaced.
*   `awaitIdle()` repeats an idle of the main looper, which does not move its
    clock, and a wait until no task is left, until an idle starts no new task:
    a load often starts only once its View or composable has a size. A load
    that waits for data that never comes holds no task, and is captured with
    its placeholder.
*   It fails, rather than letting a stale image be captured, when a task still
    runs after the timeout (10 s by default), and when Glide was initialized
    again after `install`, for example by the app's test setup. It cannot see
    an `AppGlideModule` that sets executors in `applyOptions`, which Glide
    applies after the builder: such a module must not set executors in tests.

The count uses `GlideExecutor.Builder.experimentalSetOnExecuteDecorator`,
public API that Glide marks as experimental. The source, disk cache, and
animation executors are counted; the unlimited source executor, which only
requests with `useUnlimitedSourceGeneratorsPool(true)` use, is not, since
released Glide has no builder for it. Queued loads run in no set order: a
counted task compares equal to every other in Glide's priority queue.
`GlideAdapter` (`capture/glide`) names the images' sources in reports
([Image capture: Glide](image_capture.md#glide)).

## Step 1 and step 2: capture

`VerifierCaptureTest` is the capture step. A subclass only returns its seam:

```kotlin
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArticleCaptureTest : VerifierCaptureTest() {
  override fun seam() = ArticleSeam()
}
```

It runs under a v2 `createAndroidComposeRule`, whose `mainClock` moves with
Robolectric's looper ([Touch dispatch](touch_dispatch.md)), and needs
`-Drobolectric.windowManager.useRequestedSize=true` (in the test's
`jvm_flags`) and Robolectric's native graphics (`@GraphicsMode(NATIVE)` or
`-Drobolectric.graphicsMode=NATIVE` in `jvm_flags`); it fails without either,
with a message that says what to set. Under legacy graphics text is measured by
a fake and nothing is drawn, so nothing could be captured.

Under each profile it captures the screen as it opens (with its probed state
and the gate facts of the migration targets) and runs every trace, and writes
the files with `CaptureFiles`
([diff: Comparing capture files](diff.md#comparing-capture-files)) to
`-Dui_verification.output_dir=<dir>`, or else to `ui_verification` in the
test's undeclared outputs. If every captured trace in a profile threw an exception while opening
(`TraceCapture.openingException`), or a screen-only capture with no traces
threw while opening (`ProfileCaptures.screenOpeningException`),
`VerifierCaptureTest.capture()` fails with an `AssertionError` after writing
the files so a broken harness or classpath does not look green (override
`failWhenAllTracesFailToOpen()` to disable when deliberately capturing a
crashing build). `VerifierCapture` does the same capture from any test, and
direct callers (such as Hilt tests) can call `VerifierCapture.checkOpened(captures)`
for the same check. Such a
test calls `VerifierConfigFile.install()` first, so that the
`VerifierCaptureTest.default*` options it passes read the configuration file,
and passes `extras = VerifierCaptureTest.defaultExtras()`, so that the
accessibility, test selector, screenshot, and frame options apply too (see
[Rules](#rules)).

Run the same test on the legacy app (step 1) and, after the migration, on the
migrated app (step 2), and keep each app's files in its own directory:

```
bazel test //java/com/example/article:ArticleCaptureTest
unzip bazel-testlogs/java/com/example/article/ArticleCaptureTest/test.outputs/outputs.zip \
    -d /tmp/article/legacy-outputs   # the files are under ui_verification/
```

Where the test can write to a directory of the host, as in a local run,
`--jvmopt=-Dui_verification.output_dir=/tmp/article/legacy` writes there
directly.

Every `-Dui_verification.*` option (except `shard`, `parallel_run`, and
`parallel_forks`), and every diff option, can also come from one configuration
file named by `-Dui.verifier.config=<absolute path>`
([Configuration](config.md#run-options); `config/example.config` lists every
option with its default). A Gradle build forwards both prefixes from its
command line to the test JVM, in the module's
`testOptions { unitTests { all { test -> ... } } }`:

```kotlin
for ((key, value) in System.getProperties()) {
  val name = key.toString()
  if (name.startsWith("ui_verification.") || name.startsWith("ui.verifier.")) {
    test.systemProperty(name, value.toString())
  }
}
```

### Parallel capture: profiles and trace sharding

A suite of display profiles and interaction traces can run concurrently to
dramatically reduce capture wall time (for example, on apps with tens of
traces).

#### 1. Display profile subsets

The `ui_verification.profiles` system property selects a subset of profiles by
name (comma-separated, e.g. `-Dui_verification.profiles=phone_compact,tablet`).
When unset, all profiles declared by `seam.profiles()` are captured. Unknown
names fail fast with an error.

Each profile writes solely into its own subdirectory (`<out>/<profile>/`), so
parallel processes writing different profiles into the same output directory
never clobber each other's files.

#### 2. Trace sharding

The `ui_verification.shard` system property shards interaction traces into
`total` partitions using `index/total` notation (0-based, e.g.
`-Dui_verification.shard=0/4`).

Every trace starts from a fresh activity launch, making traces completely
independent. Before distributing kept traces round-robin across shards, the
runner evaluates duplicate prefix pruning (`TracePrefixCheck`) across the
entire suite, so all shards agree on which traces are pruned.

Each shard captures the initial screen state and writes its traces to
`traces.shard_<i>_of_<n>.json`. Initial screen and profile files are written
atomically; all shards verify identical initial screen state.

#### 3. Merging shard outputs

Shard captures can be written directly to the same output directory or into
separate directories. They are merged into the standard layout:

*   **In-place merge:** `CaptureFiles.mergeShards(dir)` merges all
    `traces.shard_*.json` files in each profile directory into `traces.json` and
    removes the shard files; the merged `traces.json` preserves the suite's
    original trace order and is byte-identical to a serial capture run:
    ```
    gradle :core:mergeCaptures --args="<dir>"
    ```
*   **Multi-directory merge:** `CaptureFiles.merge(sourceDirs, targetDir)`
    combines captures from multiple directories into `targetDir`, writing
    `profile.json`, `screen.json`, `nondeterminism.json`, and `traces.json`
    (keeping the first trace when a trace name repeats across directories). It
    copies the `screenshots/` of every directory (the first file of a path
    wins) and the `autotraces.json`, `exploration.json`, and `probes.json` of
    the directory that wrote them; `coverage.*` is not copied:
    ```
    gradle :core:mergeCaptures --args="<dir1> <dir2> ... <targetDir>"
    ```
*   **Automatic read:** `CaptureFiles.read(dir)` automatically recognizes and
    merges shard files in memory if `traces.json` is not yet materialized, so
    `VerifierDiffTest` and `equivalence_matcher` work directly on unmerged shard
    outputs.

#### 4. Bazel execution

When a capture test runs in Bazel with `shard_count = N`, `VerifierCaptureTest`
automatically reads Bazel's `TEST_SHARD_INDEX` and `TEST_TOTAL_SHARDS`, and
touches `TEST_SHARD_STATUS_FILE` to confirm native sharding support.

Bazel places each shard's undeclared outputs in a separate directory
(`TEST_UNDECLARED_OUTPUTS_DIR`). Merge the shard outputs after `bazel test`
completes:
```bash
unzip bazel-testlogs/my/pkg/MyCaptureTest/shard_1_of_2/test.outputs/outputs.zip -d /tmp/shards/0
unzip bazel-testlogs/my/pkg/MyCaptureTest/shard_2_of_2/test.outputs/outputs.zip -d /tmp/shards/1
gradle :core:mergeCaptures --args="/tmp/shards/0/ui_verification /tmp/shards/1/ui_verification /tmp/capture"
```

#### 5. Gradle recipe: shard classes (the default way to capture in parallel)

Robolectric runs one activity at a time per JVM, so a capture runs in parallel
as several test JVMs of one Gradle invocation (`maxParallelForks`), one per
shard class. Declare the shard classes inside the capture test; the capture test
itself is shard 0:

```kotlin
open class ArticleCaptureTest : VerifierCaptureTest() {
  override fun seam() = ArticleSeam()

  class Shard1 : ArticleCaptureTest() { override fun shardIndex() = 1 }
  class Shard2 : ArticleCaptureTest() { override fun shardIndex() = 2 }
  // ... up to Shard7
}
```

and in the module's unit test configuration
(`testOptions { unitTests { all { ... } } }`):

```groovy
maxParallelForks = Integer.getInteger('ui_verification.parallel_forks', 4)
maxHeapSize = maxParallelForks > 1 ? '2g' : '4g'
systemProperty 'ui_verification.parallel_forks', maxParallelForks
doFirst { systemProperty 'ui_verification.parallel_run', System.nanoTime().toString() }
```

The build also forwards the other `ui_verification.*` properties of the command
line to the test JVMs, as for a serial capture. Run the capture test and its
shard classes with one command (the `*` selects the nested classes):

```bash
./gradlew :app:testDevDebugUnitTest --tests 'com.example.ArticleCaptureTest*' \
    -Dui_verification.output_dir=/tmp/article/legacy -Dui_verification.autotraces=explore
```

The number of shards is `ui_verification.parallel_forks` (default 4), at most
the number of shard classes plus one; classes past it capture nothing. With
`-Dui_verification.parallel_forks=1` the capture is serial. A test without shard
classes captures serially as before, and `ui_verification.shard` and Bazel
sharding take precedence: the capture test then captures the shard they name and
its shard classes capture nothing. No merge step is needed: `CaptureFiles.read`
merges shard files. It merges them only when every shard of the capture wrote
its file (`traces.shard_<i>_of_<n>.json` for every `i` below `n`): a run that
leaves out shard classes (`--tests 'com.example.ArticleCaptureTest'` without
the `*`, an IDE run of the capture test alone, a Bazel target whose
`test_class` is the capture test) fails the read with the missing shards named,
instead of comparing some of the traces only. `CaptureFiles.mergeShards` and
`CaptureFiles.merge` check the same. With a run token
(`ui_verification.parallel_run`, the `doFirst` above), every shard file records
it, and the shard files are merged only when they record the same one: the file
of a shard that did not run this time, left by an earlier capture with the same
number of shards, fails the read instead of being merged with the fresh ones.

An **explore capture** is sharded too when the shards share a run token,
`ui_verification.parallel_run`: the same in every shard of one capture and new
for every capture (the `doFirst` above). Shard 0 explores and synthesizes the
auto traces and writes a plan into `<profile>/.parallel/`; every shard replays
its part of the traces twice (the baseline and the nondeterminism replay) and
writes a part; shard 0 merges the parts and writes the profile's files exactly
as a serial capture does (`traces.json`, `autotraces.json`,
`nondeterminism.json`, coverage); the other profiles replay the explored traces
the same way. Exploration itself stays serial. The output is byte-identical to a
serial capture apart from `coverage.txt`'s directory name and `timings.json`
(and the `.parallel/` directory, which keeps one small file per phase).
Screenshots (`ui_verification.screenshots`) are taken in the first replay of
each shard, into the same `screenshots/` directory, as in a serial capture.

The shards of a sharded explore capture wait for each other's files, so every
shard must run at the same time, in the same output directory: give Gradle as
many forks as there are shards (the `systemProperty` line above keeps them
equal). Without a run token, as under Bazel sharding, whose shards write
separate directories, shard 0 explores and replays every trace alone and the
other shards skip the explored profiles.

### Rules

The compose rule launches an activity when it starts, so the rules that an app
needs before a launch, such as dependency-injection or feature-flag rules, must
run around it. JUnit runs a rule of a lower `order` around a rule of a higher
one, and `VerifierCaptureTest` runs the compose rule at
`COMPOSE_RULE_ORDER` (1000). The rules of a subclass with a lower order, the
default `-1` included, therefore run around it:

```kotlin
class ArticleCaptureTest : VerifierCaptureTest() {
  @get:Rule val injection = InjectionRule(this)   // starts first
  override fun seam() = ArticleSeam()
}
```

A subclass that needs another order, or a rule inside the compose rule,
returns its own chain, which must contain `composeRule` once:

```kotlin
override fun ruleChain(): TestRule =
  RuleChain.outerRule(flagRule).around(composeRule).around(screenshotRule)
```

A test class that cannot extend `VerifierCaptureTest`, for example because it
extends a base class of the app, owns its rules and calls `VerifierCapture`
with its compose rule, which must be a v2 `createAndroidComposeRule`. Create it
with `effectContext = AppExceptions.coroutineHandler`, as `VerifierCaptureTest`
does, so that an exception of a coroutine of a composition (a `LaunchedEffect`)
is recorded in the trace where it happened
([Capture timing: App exceptions](capture_timing.md#app-exceptions)); without
it the rule keeps the exception until the end of the test, which then fails:

```kotlin
@RunWith(AndroidJUnit4::class)
class ArticleCaptureTest : AppTestBase() {
  private val composeRule =
    createAndroidComposeRule<ComponentActivity>(effectContext = AppExceptions.coroutineHandler)
  @get:Rule val rules = RuleChain.outerRule(injectionRule).around(composeRule)

  @Test
  fun capture() {
    // The configuration file sets the options that the defaults below read.
    val unusedOptions = VerifierConfigFile.install()
    val unused =
      VerifierCapture(composeRule).capture(
        ArticleSeam(),
        VerifierCaptureTest.defaultOutputDirectory(),
        VerifierCaptureTest.defaultStrict(),
        extras = VerifierCaptureTest.defaultExtras(),
      )
  }
}
```

## Step 2: compare

Compare the two directories with the diff test, a JVM test:

```kotlin
@RunWith(JUnit4::class)
class ArticleDiffTest : VerifierDiffTest()
```

```
bazel test //java/com/example/article:ArticleDiffTest --test_strategy=local \
    --jvmopt=-Dui_verification.legacy_dir=/tmp/article/legacy \
    --jvmopt=-Dui_verification.migrated_dir=/tmp/article/migrated
```

or with the command line tool, which needs nothing but the files (with Bazel,
`bazel run :equivalence_matcher -- ...` in
`java/com/google/uiverification/diff`):

```shell
gradle :core:equivalenceMatcher \
    --args="--legacy /tmp/article/legacy --migrated /tmp/article/migrated"
```

Both run the screen diff, the trace diff, and the migration gate
(`EquivalenceMatcher`), print the report, and pass only when the diffs match and
the gate passes.

## Checking the seam

Before comparing a candidate, check the seam and the captures of the reference
screen with `seam_lint`: the seam must read no UI internals, idle without
moving a clock, anchor on a host that the migration keeps, and probe the
storage the screen writes, and two captures of the reference screen in a row
must match and show seeded content ([SeamLint](seam_lint.md); with Bazel,
`bazel run :seam_lint -- ...` in `java/com/google/uiverification/seamlint`):

```shell
gradle :seamlint:seamLint --args="\
    --seam java/com/example/article/ArticleSeam.kt \
    --reference /tmp/article/legacy --reference-again /tmp/article/legacy_again"
```

## Clocks

A capture runs on Robolectric's virtual clock, which moves only when the
capture moves it. Every scenario, that is every launch of the screen (the
screen as it opens, its probe, and each trace, under each profile), starts at
the next multiple of one hour of that clock (`SCENARIO_PERIOD_MS`), so that it
starts at the same virtual time in both apps however long the earlier
scenarios ran. The move runs what the apps scheduled until then, as any move
of the clock does. A scenario that runs for a whole hour fails the capture,
since the next one could then start at another time in the other app; a step
settles within 9.6 s of the clock.

The aligned clock is what Robolectric fakes:

*   `SystemClock.uptimeMillis()`, `elapsedRealtime()`, and what is timed by
    them: messages, animations, and the times of touch events.
*   `System.currentTimeMillis()` and `System.nanoTime()` where the Android
    framework calls them, for example in `TextClock`. Robolectric replaces
    these calls only in the classes it instruments, the framework's.
*   The compose rule's `mainClock`, which the capture moves together with the
    looper.

The host's wall clock cannot be aligned with public APIs. It is what the app's
own code and the JDK read: `System.currentTimeMillis()` called from the app or
a library, `Date()`, `Calendar.getInstance()`, and `Instant.now()`. Robolectric
instruments neither the app's classes nor the JDK's, which the JVM loads
itself, and nothing public sets the JVM's clock. A value read
from it differs between the two captures, and between two runs of one app.
Such a value does not reach the screen comparison unless it is drawn; where it
reaches a side effect or a probed fact, the seam replaces it in
`sideEffects()` or `stateProbe()`, or the app reads the time from a
`java.time.Clock` that its test fixes. A `sideEffects()` that delegates to the
default source should change the started intents in place (`putExtra` on the
intent it was given): the default source tells by identity whether each intent
was started for a result (`SideEffectSource.startedForResult`), so a copy is
recorded as started without one, unless the seam answers for it too.

Within a scenario both apps read the same virtual time at a step only when
their earlier steps settled after the same number of frames. An animation that
runs longer in one app moves the later steps of that scenario, so a virtual
time with millisecond precision in a side effect can still differ; a time
rounded to the minute, such as the one a `TextClock` shows, differs only when
the difference crosses a minute.

## Time zone and locale

Before every scenario the capture sets the default time zone
(`TimeZone.setDefault`) to the seam's `timeZone()`, and the locale of the
configuration and the default locale to its `locale()`, so that the dates,
times, numbers, and resources a screen shows do not depend on the host, nor on
what an earlier scenario changed. Robolectric sets the locale from its
qualifiers, but leaves the time zone at the host's. The capture records both
in its conditions, and the diff compares only captures taken under the same
ones ([diff: Capture conditions](diff.md#capture-conditions)). It sets the
host's zone back when it ends.

Android's ICU classes (`android.icu.text`, `android.icu.util`) read the default
zone once, usually before the capture runs, and no public API sets it again.
The capture then records the zone as, for example, `UTC, ICU
America/Los_Angeles`. A screen that formats with ICU directly needs the test
to run with `-Duser.timezone=<zone>`, the seam's zone, in its `jvm_flags`;
`java.text`, `java.time`, `android.text.format.DateFormat`, and `DateUtils`
follow the default zone.

## Touch mode

A device that the user touches is in touch mode: a window gives no View the
focus at launch unless the app requests it. Before every scenario the capture
puts the process in touch mode (`Instrumentation.setInTouchMode(true)`).
Robolectric is already in touch mode under the native graphics that the capture
needs, so the call only keeps it there if an earlier test changed it.

On API 34, Robolectric still opened every window with its first focusable View
focused: there, `ViewRootImpl` asks the window manager service whether it is in
touch mode (`IWindowManager.isInTouchMode`), which Robolectric's null proxy
answers with `false`. Before every scenario the capture wraps Robolectric's
window manager service (`WindowManagerGlobal.sWindowManagerService`) in a
dynamic proxy that answers `isInTouchMode` from Robolectric's touch mode and
passes every other call on (`TouchModeWindowManager.ensureInstalled`, shared by
`VerifierCapture` and `TraceHarness`). It needs no custom shadow, so it works
in every build, and in every test that calls `VerifierCapture`, whether or not
it extends `VerifierCaptureTest`. It is the sole place in the repository that
uses `java.lang.reflect`, an explicit test-environment exception to
[R4 of overview.md][overview-r4] documented in
[maintenance.md](maintenance.md): it calls the hidden
`WindowManagerGlobal.getWindowManagerService()` and replaces the private static
`sWindowManagerService` on API 34 only. Focus that the app requests at launch
(in `onCreate`, from a layout listener, with `<requestFocus/>`, from Compose)
is kept, in every window (`TouchModeCaptureTest`, on API 33, 34, and 35).

## Popup references

Robolectric keeps some of its state in static fields for the whole JVM, and
that state holds the windows of a scenario after its activity is closed. Every
scenario, as it opens, resets the window shadows (`ShadowAlertDialog`,
`ShadowDialog`, `ShadowPendingIntent`, and `ShadowToast`) through their public
`reset()`, and so does the last open scenario as it closes (the gesture
fallback's retry can keep a second one open). `ShadowApplication` also retains
the latest popup window, list popup window, and popup menu; when the last open
scenario closes, `VerifierCapture.clearSharedShadows` clears `ShadowPopupMenu`
via `ShadowPopupMenu.setLatestPopupMenu(null)` and replaces any retained
`PopupWindow` or `ListPopupWindow` with a dismissed application-context shell
using public APIs, releasing closed activities and their windows with zero
reflection.

## View animations

On a device a legacy View animation (`View.startAnimation`) runs in the View's
draw, which calls `View.onAnimationStart` and `View.onAnimationEnd`; Views act
there (`SwipeRefreshLayout` calls its `OnRefreshListener` when its spinner's
animation ends). Robolectric by default steps such an animation on its own
Choreographer callbacks and calls neither method, so by default a pull to
refresh never refreshes under the capture
([limitation](limitation.md#callbacks-at-the-end-of-a-view-animation)).

`-Dui_verification.real_view_animations=true` (off by default) runs them as a
device does. For every scenario the capture turns on Robolectric's real draw
traversals, with Robolectric's own system property
`robolectric.useRealDrawTraversals` (read by
`ShadowView.areRealDrawTraversalsEnabled()` in Robolectric 4.17 and later), and
its real View animations (`ShadowView.setUseRealViewAnimations`, a public
API); no custom shadow. They draw every window on each frame and run the
animation in the draw. The capture turns both off when the scenario closes
(`VerifierCapture.REAL_VIEW_ANIMATIONS_PROPERTY`). Capture both apps with the
same setting.

*   **Requirements.** API 33 or later and native graphics; below API 33 or
    under legacy graphics the property changes nothing. Robolectric 4.17 or
    later: an older Robolectric does not know its property and does not run
    Android's own draw, and the capture then fails at the end of the first
    scenario and says so (it counts the window's
    `ViewTreeObserver.OnDrawListener` calls, which only Android's own draw
    makes). The oracle's Gradle build stays on Robolectric 4.15, so the tests
    that need the property are skipped there and run in Bazel.
*   **Animation clock.** Before every scenario's first frame the capture reads
    the animation clock (`AnimationUtils.currentAnimationTimeMillis`) outside
    a frame. Inside a frame that clock never runs back: it returns the later
    of the frame's time and its last reading outside a frame, which a
    thread-local keeps. Robolectric moves the clock back to its start for each
    test but keeps that thread-local, so without the reading a ripple drawn in
    a later test of the same class starts at the end time of an earlier test
    and keeps frames coming until the clock gets there, which moved a
    scenario's clock by an hour
    (`ClockAlignmentRealViewAnimationsCaptureTest`).
*   **Tests.** `LaunchedHookCaptureTest` (the View's callbacks are called with
    the property, not without it), `TracePullToRefreshEndToEndTest` (a
    `SwipeRefreshLayout` that loads a row on refresh matches a Compose
    `PullToRefreshBox`; one that loads nothing is caught; the harness turns it
    on with `TraceHarness.runViewAnimationsInDraw`).

## Network connections

During a capture, `RefusingProxy` refuses every network connection of the app
and records where it was going, without a change to the app. The capture makes
it the JVM's default `ProxySelector`, which `HttpURLConnection`, OkHttp (unless
the app gives its client a proxy or a selector of its own), and plain sockets
ask before they connect. A client built before the capture, such as an OkHttp
client that the app built when it started, keeps the JDK's default selector;
that one reads the JDK's proxy properties on every connection, and the capture
points them at the proxy too (`http.proxyHost`, `https.proxyHost`,
`socksProxyHost`, and their ports), and sets them back when it ends.
`http` and `https` connections go to it as to an HTTP
proxy, so that the host name reaches it unresolved (`CONNECT host:443`, or the
absolute URL of a plain request); every other connection goes to it as to a
SOCKS proxy (SOCKS 5, 4, or 4a). It answers that the connection was refused: a
SOCKS refusal, or `502 Bad Gateway`, which fails a `CONNECT` tunnel and is the
response that a plain `http` request gets. Nothing leaves the host.
Connections to the loopback interface go direct and are not recorded, so that
a fake server of the test, such as a `MockWebServer`, still works. The capture
restores the previous selector when it ends.

Each step records the destinations it connected to as `connection` facts
(`host:port`, once each, sorted), and so does the screen as it opens; the
default `sideEffects()` drains them, and a source that delegates to it keeps
them. The diff reports a different set but does not decide on it
([diff: Interaction traces](diff.md#interaction-traces)). A connection made
from the app's threads is recorded for the step only if it is made before the
step's facts are collected: a seam whose app connects in the background waits
for those threads in `awaitIdle()`, as for any work off the main thread.

What is not seen: a client with its own proxy or `Proxy.NO_PROXY`, a native
network stack (Cronet, a WebView), and what a request asks for beyond its
destination ([TODO](TODO.md#capture-the-requests-not-only-their-destinations)).
A name lookup that the app makes before it connects goes to the host's
resolver.

## Strict mode

For automated grading where markers must not count, run both captures with
`-Dui_verification.strict=true`, and the comparison with the same property or
`--strict`. Every marker and every class-list entry is then ignored: everything
is captured and checked, no View passes the gate by a declaration, and the
report lists each ignored declaration as a violation. A strict comparison of
captures not taken in strict mode compares nothing and is `UNVERIFIED`
([diff: Strict mode](diff.md#strict-mode)).

## Accessibility and test selector capture

To capture accessibility snapshots for strict accessibility verification:
`-Dui_verification.accessibility=true`

To capture test selectors (View resource IDs and Compose test tags):
`-Dui_verification.test_selectors=true`

Without these properties, captures record neither snapshot (see
[Accessibility](accessibility.md)).

## Screenshots

To take a screenshot of each trace's initial screen and of every settled step:
`-Dui_verification.screenshots=true` (in a Bazel test, in the target's
`jvm_flags`). The screenshots go to `<profile>/screenshots/`, and
`equivalence_matcher --html <file>` shows both sides' screenshots side by side
as a tree of the traces' steps. They decide nothing
([Screenshots](screenshots.md)).

## Tests

`SampleEndToEndTest` runs both steps on a small View screen and its Compose
migration (`SampleActivity`): the migration matches under every standard
profile, and wrong migrations fail (a wrong text fails the trace diff, an
embedded legacy View fails the gate at the step, the legacy app captured as
migrated fails the gate).

`ClockAlignmentCaptureTest` checks that every scenario starts at a multiple
of the period, also when the capture starts later, and that a time read from
`SystemClock` at a step matches between two apps whose earlier trace ran for
different times.

`TimeZoneAndLocaleCaptureTest` shows a date formatted by the framework: in
UTC and English by default, whatever the host's zone, in the seam's zone and
locale when it chooses them, and again in the seam's after a trace changed
them.

`RefusingProxyTest` connects with `HttpURLConnection` and plain sockets and
sends SOCKS 4, 4a, and 5 and HTTP requests to the proxy: each is refused and
recorded as `host:port`, by host name where the client gave one, and loopback
connections go direct. `NetworkCaptureTest` records the connections of a screen
that connects from its own threads as it opens and when a button is tapped, and
reports, without deciding, a migrated screen that connects elsewhere.

`GlideIdlingCaptureTest` captures an image that Glide loads slower than the
settle, on an `ImageView` and in a `GlideImage`: loaded with `GlideIdling` in
`awaitIdle()`, and as its placeholder without it.

[overview-r4]: ../overview.md#r4-no-reflection-avoid-case-by-case-hacks
