# UI Verifier: Seams, Threading, Images, Side Effects, and Interaction Traces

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


---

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

