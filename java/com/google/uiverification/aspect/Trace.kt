/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.uiverification.aspect

/**
 * Identifies a UI element on a screen by what a user sees or does with it, never by toolkit ids,
 * resource names, or class names.
 *
 * Every non-null selector narrows the candidates; at least one selector must be set. Text selectors
 * match the characters as the screen capture records them ([TextAspect.text], [HintAspect.hint]):
 * after all-caps, password masking, and other transformations, on both toolkits.
 *
 * A target must name one element. When several elements match and [index] is `null`, the target is
 * ambiguous and the step is not run, unless exactly one of the matches is uncovered or, for a click
 * or long click, exactly one uncovered match takes the action (`TargetResolver`). When [index] is
 * set, the matches are put in reading order (rows from top to bottom, left to right inside a row)
 * and [index] picks the `index`-th match (0-based). When [within] is set, candidates are restricted
 * to the row or container enclosing the element that [within] resolves to.
 *
 * @property text exact displayed text (`TextAspect.text`) that the element or its merged children
 *   must show, or `null`.
 * @property contentDescription exact accessibility content description that the element must carry,
 *   or `null`.
 * @property hint exact displayed hint (`HintAspect.hint`) of the element, or `null`.
 * @property imageFingerprint fingerprint of the image that the element must draw, or `null`.
 * @property hasImage when `true`, restricts matches to elements that draw an image.
 * @property checkable when `true`, restricts matches to checkable elements.
 * @property editable when `true`, restricts matches to editable text fields.
 * @property scrollable when `true`, restricts matches to scrollable containers (or content inside
 *   one).
 * @property index which match to pick when several elements match, or `null` when the target must
 *   match a single element.
 * @property within enclosing row or container target within which this target is resolved, or
 *   `null`.
 * @property link characters inside [text] that a touch goes to, for a link inside a longer text:
 *   the touch goes to the first occurrence of [link] in the matched text instead of the element's
 *   center. Requires [text], and [text] must contain [link].
 */
data class UiTarget(
  val text: String? = null,
  val contentDescription: String? = null,
  val hint: String? = null,
  val imageFingerprint: ImageFingerprint? = null,
  val hasImage: Boolean? = null,
  val checkable: Boolean? = null,
  val editable: Boolean? = null,
  val scrollable: Boolean? = null,
  val index: Int? = null,
  val within: UiTarget? = null,
  val link: String? = null,
) {
  init {
    require(index == null || index >= 0) { "Target index must not be negative: $index" }
    require(link == null || (link.isNotEmpty() && text != null && link in text)) {
      "A link target must name non-empty characters inside its text: '$link' in '$text'"
    }
    require(selectsBesidesScrollable || scrollable == true) {
      "A target must specify at least one selector"
    }
  }

  /**
   * Whether a selector other than [scrollable] is set. A target with none, `UiTarget(scrollable =
   * true)` (the explorer's scroll of a screen that has nothing named to scroll by), names whichever
   * scrollable element the screen (or the container of [within]) has; without [scrollable] it would
   * name nothing.
   */
  val selectsBesidesScrollable: Boolean
    get() =
      text != null ||
        contentDescription != null ||
        hint != null ||
        imageFingerprint != null ||
        hasImage == true ||
        checkable == true ||
        editable == true
}

/** Where inside a resolved target's bounds a touch gesture starts or taps. */
enum class Anchor {
  /** The horizontal and vertical center of the bounds. */
  CENTER,

  /** Inset from the left edge of the bounds, at the vertical center; not mirrored in RTL. */
  START,

  /** Inset from the right edge of the bounds, at the vertical center; not mirrored in RTL. */
  END,
}

/**
 * Which bounds the start of a gesture is taken in: the [Anchor] of a [DragSpec], or the start of a
 * [UiAction.Swipe].
 */
enum class DragOrigin {
  /** The bounds of the resolved target itself. */
  TARGET,

  /**
   * The bounds of the row, collection item, or scrollable container that encloses the target (the
   * resolved target's `containerBounds`), at the vertical center of the target. A list row is named
   * by a text inside it (its identity), but the finger may go elsewhere in the row (its anchor): a
   * reorder handle sits outside that text. [DragSpec.fx] places the anchor in the row.
   */
  CONTAINER,
}

/**
 * A drag vector in density-independent pixels starting at [from] inside the bounds that [origin]
 * names, or, with [DragOrigin.CONTAINER] and [fx], at the fraction [fx] of the width of the list
 * item that holds the target. [dyRows] moves down by that many heights of that item instead of
 * [dyDp]: a reorder is a move by rows, whatever the height of a row in each app.
 *
 * Positive [dxDp] moves right; positive [dyDp] and [dyRows] move down.
 */
data class DragSpec(
  val dxDp: Float = 0f,
  val dyDp: Float = 0f,
  val from: Anchor = Anchor.CENTER,
  val origin: DragOrigin = DragOrigin.TARGET,
  val fx: Float? = null,
  val dyRows: Float? = null,
) {
  init {
    require(dxDp.isFinite() && dyDp.isFinite()) { "Drag offsets must be finite: ($dxDp, $dyDp)" }
    require(dyRows == null || (dyRows.isFinite() && dyDp == 0f)) {
      "A drag moves by dyDp or by dyRows, not both: ($dyDp, $dyRows)"
    }
    require(fx == null || (fx in 0f..1f && origin == DragOrigin.CONTAINER)) {
      "fx is a fraction of the container's width: $fx ($origin)"
    }
  }
}

/** The direction in which a swipe gesture moves the finger across a target. */
enum class SwipeDirection {
  /** Moves the finger toward the start edge: left, or right in a right-to-left layout. */
  START,

  /** Moves the finger toward the end edge: right, or left in a right-to-left layout. */
  END,

  /** Moves the finger toward the top of the screen. */
  UP,

  /** Moves the finger toward the bottom of the screen. */
  DOWN,
}

/**
 * One toolkit-independent user interaction in an interaction trace.
 *
 * [Click], [LongClick], and [Toggle] are real touches: a sequence of `MotionEvent`s at one point of
 * the resolved target, delivered to the window a device would deliver it to. The point is the
 * target's center (or [Anchor] edge for [Click]), or the first characters of [UiTarget.link]. The
 * oracle never calls a click handler or a semantics action for them and never looks for another
 * node to act on: what the touch does is decided by the app and its toolkit, as on a device.
 * Tapping behind an overlay is therefore a [Click] on a target behind it; the touch goes to the
 * overlay when the overlay covers that point or takes touches outside itself. See
 * docs/touch_dispatch.md.
 */
sealed interface UiAction {
  /** The element that the action acts on, or `null` for [PressBack], which acts on no element. */
  val target: UiTarget?

  /**
   * Touches [target] at [anchor]: `ACTION_DOWN`, then `ACTION_UP` at the same point.
   *
   * @property fx `null` to touch the target itself; otherwise the touch goes to the fraction [fx]
   *   of the width of the list item that holds the target, at the target's vertical center: the
   *   point where a [DragSpec] with [DragOrigin.CONTAINER] and the same `fx` starts. A gesture
   *   probe taps a row there (docs/trace_explorer.md, "Gesture probes").
   */
  data class Click(
    override val target: UiTarget,
    val anchor: Anchor = Anchor.CENTER,
    val fx: Float? = null,
  ) : UiAction {
    init {
      require(fx == null || fx in 0f..1f) { "fx is a fraction of the item's width: $fx" }
    }
  }

  /**
   * Touches [target] at its center and holds it past the long-press timeout
   * (`ViewConfiguration.getLongPressTimeout()`) before `ACTION_UP`.
   *
   * @property fx `null` to touch the target's center; otherwise the point of a [Click] with the
   *   same `fx`.
   */
  data class LongClick(override val target: UiTarget, val fx: Float? = null) : UiAction {
    init {
      require(fx == null || fx in 0f..1f) { "fx is a fraction of the item's width: $fx" }
    }
  }

  /**
   * Touches a checkable [target] at its center like [Click]; whether its checked state flips is
   * decided by the toolkit.
   */
  data class Toggle(override val target: UiTarget) : UiAction

  /** Replaces the text of an editable [target] with [text]. */
  data class SetText(override val target: UiTarget, val text: String) : UiAction

  /** Triggers the IME action (such as Search or Done) of an editable [target]. */
  data class PerformImeAction(override val target: UiTarget) : UiAction

  /**
   * Swipes across [target]'s container in [direction], starting inside [target]'s bounds, or with
   * [DragOrigin.CONTAINER] anywhere in the container (a list row named by a narrow text is swiped
   * across the whole row).
   */
  data class Swipe(
    override val target: UiTarget,
    val direction: SwipeDirection = SwipeDirection.START,
    val origin: DragOrigin = DragOrigin.TARGET,
  ) : UiAction

  /** Drags [target] by [drag]. */
  data class Drag(override val target: UiTarget, val drag: DragSpec) : UiAction

  /** Sends a system back press to the topmost focusable window or back dispatcher. */
  data object PressBack : UiAction {
    override val target: UiTarget?
      get() = null
  }

  /**
   * Dispatches [action] mid-flight, exactly [afterMs] milliseconds after the preceding step's
   * action (or the opening screen's launch when this is step 0), without waiting for the preceding
   * animation to settle. Used to verify mid-flight animation interruption and retargeting.
   */
  data class Interrupt(val afterMs: Long, val action: UiAction) : UiAction {
    init {
      require(afterMs in 0L..MAX_AFTER_MS) { "afterMs must be in 0..$MAX_AFTER_MS: $afterMs" }
      require(action !is Interrupt) { "Interrupt cannot wrap another Interrupt" }
    }

    override val target: UiTarget?
      get() = action.target

    companion object {
      /** Maximum mid-flight delay accepted by [Interrupt], matching `ScreenSettle`. */
      const val MAX_AFTER_MS = 600_000L
    }
  }
}

/**
 * One observable side effect or app-state fact recorded after a step, such as a started `Intent`,
 * an activity result, a shown toast, clipboard text, a network connection, or an app state probe
 * entry.
 *
 * The value of a started or returned `Intent` is [IntentRecord.describe].
 */
data class Fact(val kind: String, val value: String) {
  init {
    require(kind.isNotEmpty()) { "A fact kind must not be empty" }
  }

  companion object {
    /**
     * Fact kind for each destination (`host:port`) that the app tried to connect to during a step,
     * once per destination. The diff reports these facts but does not decide on them.
     */
    const val CONNECTION = "connection"
  }
}

/**
 * A started or returned `Intent` as the side-effect [Fact]s record it.
 *
 * Each field is what the app put into the intent. The side-effect collector leaves out only the
 * metadata that equivalent toolkit helpers add on their own; everything else is recorded, so a
 * migration that changes any of it is reported.
 *
 * @property action the intent action, or `null`.
 * @property data the data URI (`Intent.getDataString`), or `null`.
 * @property type the MIME type, or `null`.
 * @property packageName the package the intent is limited to (`Intent.getPackage`), or `null`.
 * @property component the explicit component as `package/class`, or `null`.
 * @property categories the categories.
 * @property flags the intent flags (`Intent.getFlags`).
 * @property extras each extra by key, with its value in a canonical text form.
 * @property clipDataUris the URIs of the items of the intent's `ClipData`, in item order.
 * @property selector the selector intent (`Intent.getSelector`), or `null`.
 */
data class IntentRecord(
  val action: String? = null,
  val data: String? = null,
  val type: String? = null,
  val packageName: String? = null,
  val component: String? = null,
  val categories: Set<String> = emptySet(),
  val flags: Int = 0,
  val extras: Map<String, String> = emptyMap(),
  val clipDataUris: List<String> = emptyList(),
  val selector: IntentRecord? = null,
) {
  /**
   * Returns the text of this intent's [Fact]: every field that is set, with categories and extras
   * sorted, so equal records give the same text whatever order the app added them in.
   */
  fun describe(): String {
    val parts = ArrayList<String>()
    if (action != null) parts.add("action=$action")
    if (data != null) parts.add("data=$data")
    if (type != null) parts.add("type=$type")
    if (packageName != null) parts.add("package=$packageName")
    if (component != null) parts.add("component=$component")
    if (categories.isNotEmpty()) parts.add("categories=[${categories.sorted().joinToString(", ")}]")
    if (flags != 0) parts.add("flags=0x${Integer.toHexString(flags)}")
    if (extras.isNotEmpty()) {
      val entries = ArrayList<String>()
      for (key in extras.keys.sorted()) {
        entries.add("${escapeToken(key)}=${extras[key]}")
      }
      parts.add("extras={${entries.joinToString(", ")}}")
    }
    if (clipDataUris.isNotEmpty()) {
      parts.add("clipData=[${clipDataUris.joinToString(", ") { escapeToken(it) }}]")
    }
    if (selector != null) parts.add("selector=${selector.describe()}")
    return "Intent(${parts.joinToString(", ")})"
  }

  private companion object {
    /** Escapes structural delimiters so commas or braces inside a key or value cannot collide. */
    fun escapeToken(text: String): String {
      if (
        text.none {
          it == '\\' ||
            it == ',' ||
            it == '{' ||
            it == '}' ||
            it == '[' ||
            it == ']' ||
            it == '\n' ||
            it == '\r'
        }
      ) {
        return text
      }
      return buildString(text.length + 4) {
        for (ch in text) {
          when (ch) {
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            ',',
            '{',
            '}',
            '[',
            ']' -> {
              append('\\')
              append(ch)
            }
            else -> append(ch)
          }
        }
      }
    }
  }
}

/** Whether a step's target was found on the screen before the step ran, or the step did not run. */
enum class TargetResolution {
  /** Exactly one element matched, or the action has no target (such as [UiAction.PressBack]). */
  RESOLVED,

  /** No visible element matched, or [UiTarget.index] is past the last match. */
  UNRESOLVED,

  /** Several elements matched and the target has no [UiTarget.index]. */
  AMBIGUOUS,

  /**
   * The step does not apply to this screen, and no gesture was sent: a [UiAction.Swipe] whose
   * target asks for a scrollable element ([UiTarget.scrollable] `true`) where the content that
   * names it is shown but nothing that holds it scrolls (it fits, as on a taller display profile).
   * The screen is captured as it is, as the step's settled screen, and the later steps run. The
   * trace diff matches it only with the same outcome on the other side (`TraceDiff`).
   */
  NOT_APPLICABLE,

  /**
   * The step was not run, and its target not looked for, because an earlier step of the trace
   * stopped it (see `TraceDiff`).
   */
  NOT_RUN,
}

/**
 * Where the touch of a touch step ([UiAction.Click], [UiAction.LongClick], [UiAction.Toggle]) went.
 *
 * @property windowIndex the [CaptureWindow.index] of the window that received the touch.
 * @property inside whether the point was inside that window; `false` when a touch-modal window
 *   above the point received the touch as an outside touch.
 * @property x the touch point, in screen pixels.
 * @property y the touch point, in screen pixels.
 */
data class TouchDelivery(val windowIndex: Int, val inside: Boolean, val x: Float, val y: Float) {
  init {
    require(windowIndex >= 0) { "A window index must not be negative: $windowIndex" }
    require(x.isFinite() && y.isFinite()) { "A touch point must be finite: ($x, $y)" }
  }
}

/**
 * What the oracle captured for one [action] of an interaction trace.
 *
 * @property action the action that was run.
 * @property resolution whether [action]'s target was found on the screen; the step runs only when
 *   it is [TargetResolution.RESOLVED]. A step that does not apply to the screen
 *   ([TargetResolution.NOT_APPLICABLE]) sends nothing and has the screen as it is as [settled].
 * @property delivery where the touch of a touch step went, or `null` when the step does not touch
 *   the screen at one point or did not run.
 * @property linkIsLink for a target with a [UiTarget.link], whether its characters are a link (a
 *   `ClickableSpan` or a `LinkAnnotation` covers them), or `null` for other targets and when the
 *   characters were not found. On the legacy screen they must be a link, or the trace is wrong.
 * @property exception the exception the app threw while the step ran, as its class name and
 *   message, or `null` when it threw none. It includes the exceptions that did not reach the code
 *   that ran the step: those that a Compose root, a coroutine of a composition, or another thread
 *   handed to their uncaught exception handler meanwhile (`AppExceptions`).
 * @property held the screen captured while the finger was held down at the end of a drag or swipe
 *   before release, or `null` for actions that do not capture a held state and when [heldNote] says
 *   why it was not captured.
 * @property heldNote why the held screen of a drag or swipe was not captured, such as a screen that
 *   did not settle while the finger was held (`TraceRunner.HELD_DID_NOT_SETTLE`), or `null`. Held
 *   screens are report-only, so the note is report-only too: it never makes the step unverified,
 *   which its settled screen and facts decide.
 * @property settled the screen captured after the action finished and settled, or `null` if the
 *   target was not resolved, the activity finished, or the screen did not settle.
 * @property sideEffects the OS boundary side effects observed during the step.
 * @property stateProbes the app-state facts returned by the harness's state probe after the step.
 * @property unverifiedReason why the step could not be verified (for example when the screen did
 *   not settle after the action), or `null` when it was.
 * @property anchorFallback the gesture that ran instead of [action] when [action] got no response
 *   and another anchor of the same item did (the trace runner's gesture fallback), or `null`.
 * @property startMs the virtual clock (`SystemClock.uptimeMillis()`) when the step started, in
 *   milliseconds after the trace's opening screen settled (so a trace records the same values
 *   whatever ran before it), or `null` when the clock was not recorded. Each toolkit settles in its
 *   own time, so the clock of the same step differs between the legacy and the migrated app; the
 *   trace diff uses it only to tell whether a transient element that both apps showed outlived the
 *   other app's on one side because of that (`TraceDiff` "timed transient").
 * @property settledMs the same clock when [settled] was captured, or `null` when there is no
 *   [settled] capture or the clock was not recorded.
 * @property screenshot the path of the screenshot of the [settled] screen, relative to the
 *   profile's capture directory, or `null` when screenshots were not taken or there is no [settled]
 *   capture (docs/screenshots.md). For people only: the diff never reads it.
 * @property frames the screens sampled while the step's screen moved, after the action and before
 *   it settled, in clock order, or empty when frames were not sampled or nothing moved
 *   (docs/regression_motion.md). Report-only.
 * @property gestureFrames the screens sampled while the finger of a swipe or drag moved, in clock
 *   order since `ACTION_DOWN`, or empty for other actions or when frames were not sampled.
 * @property imeVisible whether the soft keyboard (`WindowInsets.Type.ime()`) remained visible after
 *   a [UiAction.Click] or [UiAction.SetText] on an editable field settled on API 30+, or `null` for
 *   other actions, when no `rootWindowInsets` is attached, or below API 30.
 */
data class StepCapture(
  val action: UiAction,
  val resolution: TargetResolution,
  val delivery: TouchDelivery? = null,
  val linkIsLink: Boolean? = null,
  val exception: String? = null,
  val held: CaptureResult? = null,
  val heldNote: String? = null,
  val settled: CaptureResult? = null,
  val sideEffects: List<Fact> = emptyList(),
  val stateProbes: List<Fact> = emptyList(),
  val unverifiedReason: String? = null,
  val anchorFallback: UiAction? = null,
  val startMs: Long? = null,
  val settledMs: Long? = null,
  val screenshot: String? = null,
  val frames: List<FrameCapture> = emptyList(),
  val gestureFrames: List<FrameCapture> = emptyList(),
  val imeVisible: Boolean? = null,
) {
  /** Whether [resolution] is [TargetResolution.RESOLVED]. */
  val targetResolved: Boolean
    get() = resolution == TargetResolution.RESOLVED

  /**
   * Whether the step ran as written: its target resolved, or it does not apply to the screen
   * ([TargetResolution.NOT_APPLICABLE]), which sends nothing and leaves the screen as it is.
   */
  val ranAsWritten: Boolean
    get() = resolution == TargetResolution.RESOLVED || resolution == TargetResolution.NOT_APPLICABLE
}

/**
 * One frame of a step's screen while it moved (docs/regression_motion.md).
 *
 * @property offsetMs the clock when the frame was captured, in milliseconds after the action was
 *   dispatched; the same on both sides of a regression check, which run on the same virtual clock.
 * @property capture the screen at that moment, captured like a settled screen.
 * @property screenshot the path of its screenshot, relative to the profile's capture directory, or
 *   `null` when screenshots were not taken.
 */
data class FrameCapture(
  val offsetMs: Long,
  val capture: CaptureResult,
  val screenshot: String? = null,
)

/**
 * The complete capture of one named interaction trace, starting from the [initial] screen before
 * any action is run and followed by the capture of each step in [steps].
 *
 * @property initialScreenshot the path of the screenshot of the screen on which the steps ran,
 *   before the first step, relative to the profile's capture directory, or `null` when screenshots
 *   were not taken or that screen did not settle (docs/screenshots.md). For people only.
 * @property initialFrames the frames of that screen from its launch until it first settled (an
 *   entry transition), or empty when frames were not sampled or nothing moved
 *   (docs/regression_motion.md).
 * @property openingException the exception the app threw before the first step, as its class name
 *   and message: while a screen of the trace was built, while its fields were probed, or while it
 *   first settled. An app that crashed takes no more input, so every step is then
 *   [TargetResolution.NOT_RUN], and [initial] is what could be captured of the screen (empty when
 *   nothing could). `null` when the screen opened.
 */
data class TraceCapture(
  val name: String,
  val initial: CaptureResult,
  val initialSideEffects: List<Fact> = emptyList(),
  val initialStateProbes: List<Fact> = emptyList(),
  val steps: List<StepCapture> = emptyList(),
  val initialScreenshot: String? = null,
  val initialFrames: List<FrameCapture> = emptyList(),
  val openingException: String? = null,
) {
  init {
    require(name.isNotEmpty()) { "A trace name must not be empty" }
  }
}

/**
 * Checks that no interaction trace in a suite is a prefix of another trace in the same suite.
 *
 * A trace whose action list is a prefix of a longer trace repeats the exact same steps and captures
 * and adds no coverage; traces that share a prefix and then branch into different actions are both
 * kept.
 */
object TracePrefixCheck {

  /**
   * Returns the index pair `(prefixIndex, longerIndex)` of the first trace in [traces] that is a
   * prefix of another trace in [traces] with the same key in [keys], or `null` if no trace is a
   * prefix of another within the same key.
   */
  fun findDuplicatePrefix(
    traces: List<List<UiAction>>,
    keys: List<Any?> = List(traces.size) { null },
  ): Pair<Int, Int>? {
    require(traces.size == keys.size) {
      "Expected one key per trace: ${traces.size} traces, ${keys.size} keys"
    }
    for ((i, candidate) in traces.withIndex()) {
      for ((j, other) in traces.withIndex()) {
        if (i == j || keys[i] != keys[j]) continue
        if (isPrefixOf(candidate, other, i, j)) return Pair(i, j)
      }
    }
    return null
  }

  /**
   * Returns the indices of [traces] that are not a prefix of another trace in [traces] with the
   * same key in [keys] (for example, the input case name whose seed opens the screen before the
   * trace runs); when two traces with the same key are identical, only the first index is kept.
   */
  fun unprunedIndices(
    traces: List<List<UiAction>>,
    keys: List<Any?> = List(traces.size) { null },
  ): Set<Int> {
    require(traces.size == keys.size) {
      "Expected one key per trace: ${traces.size} traces, ${keys.size} keys"
    }
    val kept = LinkedHashSet<Int>()
    for ((i, candidate) in traces.withIndex()) {
      var redundant = false
      for ((j, other) in traces.withIndex()) {
        if (i != j && keys[i] == keys[j] && isPrefixOf(candidate, other, i, j)) {
          redundant = true
          break
        }
      }
      if (!redundant) kept.add(i)
    }
    return kept
  }

  /**
   * Returns [traces] with every trace that is a prefix of another trace with the same key in [keys]
   * removed; when two traces with the same key are identical, only the first one is kept.
   */
  fun pruneDuplicatePrefixes(
    traces: List<List<UiAction>>,
    keys: List<Any?> = List(traces.size) { null },
  ): List<List<UiAction>> = unprunedIndices(traces, keys).map { traces[it] }

  private fun isPrefixOf(
    candidate: List<UiAction>,
    other: List<UiAction>,
    candidateIndex: Int,
    otherIndex: Int,
  ): Boolean {
    if (candidate.size > other.size) return false
    if (candidate.size == other.size && candidateIndex < otherIndex) return false
    for (k in candidate.indices) {
      if (candidate[k] != other[k]) return false
    }
    return true
  }
}

/**
 * The action that the target of this step must take, or `null` when the step narrows nothing: among
 * several matches that a finger can touch, a click names the one that takes clicks and a long click
 * the one that takes long clicks (`TargetResolver.resolve`). The runner, the explorer, and the
 * trace coverage all apply this one rule.
 */
fun UiAction.takenAction(): AffordanceAspect.Action? =
  when (this) {
    is UiAction.Click -> AffordanceAspect.Action.CLICK
    is UiAction.LongClick -> AffordanceAspect.Action.LONG_CLICK
    is UiAction.Interrupt -> action.takenAction()
    else -> null
  }
