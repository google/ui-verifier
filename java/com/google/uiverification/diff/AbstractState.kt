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

package com.google.uiverification.diff

import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Anchor
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.CaptureWindow
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.aspect.CoveredNodes
import com.google.uiverification.aspect.DragOrigin
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextContentAspect
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.aspect.takenAction
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Strongly typed action kind supported by automatic exploration and coverage analysis.
 *
 * [DRAG] is offered on list rows as a probe (from each candidate anchor of the row, down by
 * [ScreenAnalysis.DRAG_ROWS] rows, [ScreenAnalysis.dragAnchors]); exploration keeps it only if the
 * app responds (docs/trace_explorer.md, "Action model"). No accessibility affordance tells a drag
 * handle apart, so [ScreenAnalysis.toAction] cannot build a drag.
 */
enum class ActionKind(val wireName: String) {
  CLICK("click"),
  TOGGLE("toggle"),
  LONG_CLICK("long_click"),
  SET_TEXT_EMPTY("set_text:empty"),
  SET_TEXT_VALID("set_text:valid"),
  SET_TEXT_SPECIAL("set_text:special"),
  SET_TEXT_SPACES("set_text:spaces"),
  SET_TEXT_SHORT("set_text:short"),
  SET_TEXT_DIGITS("set_text:digits"),
  SET_TEXT_UNICODE("set_text:unicode"),
  SET_TEXT_EMAIL("set_text:email"),
  SET_TEXT_LONG("set_text:long"),
  SET_TEXT_CUSTOM("set_text:custom"),
  IME("ime"),
  SCROLL_UP("scroll_up"),
  SCROLL_DOWN("scroll_down"),
  SWIPE_START("swipe:START"),
  SWIPE_END("swipe:END"),
  SWIPE_UP("swipe:UP"),
  SWIPE_DOWN("swipe:DOWN"),
  BACK("back"),
  DRAG("drag");

  /**
   * Whether this action is a directional swipe ([SWIPE_START], [SWIPE_END], [SWIPE_UP],
   * [SWIPE_DOWN]).
   */
  val isSwipe: Boolean
    get() = this == SWIPE_START || this == SWIPE_END || this == SWIPE_UP || this == SWIPE_DOWN

  /** Whether this action scrolls a container vertically ([SCROLL_UP] or [SCROLL_DOWN]). */
  val isScroll: Boolean
    get() = this == SCROLL_UP || this == SCROLL_DOWN

  /** Whether this action enters text into an editable field (`set_text:*`). */
  val isSetText: Boolean
    get() = baseName == "set_text"

  /** The wire name prefix before `:` (for example `"set_text"` or `"swipe"`). */
  val baseName: String
    get() = wireName.substringBefore(':')

  /**
   * The action that the target of an action of this kind must take: [takenAction] of the [UiAction]
   * that [ScreenAnalysis.toAction] builds for it (`AbstractStateTest` keeps the two equal), so that
   * the explorer names targets by the rule the runner resolves them with.
   */
  val takenAction: AffordanceAspect.Action?
    get() =
      when (this) {
        CLICK -> AffordanceAspect.Action.CLICK
        LONG_CLICK -> AffordanceAspect.Action.LONG_CLICK
        else -> null
      }

  companion object {
    /** Returns the [ActionKind] with the given [wireName], or `null` if unknown. */
    fun fromWireName(name: String): ActionKind? {
      for (k in entries) {
        if (k.wireName == name) return k
      }
      return null
    }

    /** Returns the `SET_TEXT_*` [ActionKind] corresponding to [text] in [EditValueDictionary]. */
    fun forEditValue(text: String): ActionKind =
      when (text) {
        EditValueDictionary.EMPTY -> SET_TEXT_EMPTY
        EditValueDictionary.VALID -> SET_TEXT_VALID
        EditValueDictionary.SPECIAL -> SET_TEXT_SPECIAL
        EditValueDictionary.SPACES -> SET_TEXT_SPACES
        EditValueDictionary.SHORT -> SET_TEXT_SHORT
        EditValueDictionary.DIGITS -> SET_TEXT_DIGITS
        EditValueDictionary.UNICODE -> SET_TEXT_UNICODE
        EditValueDictionary.EMAIL -> SET_TEXT_EMAIL
        EditValueDictionary.LONG -> SET_TEXT_LONG
        else -> SET_TEXT_CUSTOM
      }

    /** Maps a concrete [UiAction] to its [ActionKind]. */
    fun of(action: UiAction): ActionKind =
      when (action) {
        is UiAction.Click -> CLICK
        is UiAction.LongClick -> LONG_CLICK
        is UiAction.Toggle -> TOGGLE
        is UiAction.PerformImeAction -> IME
        is UiAction.Drag -> DRAG
        is UiAction.PressBack -> BACK
        is UiAction.Interrupt -> of(action.action)
        is UiAction.SetText -> forEditValue(action.text)
        is UiAction.Swipe ->
          when (action.direction) {
            SwipeDirection.START -> SWIPE_START
            SwipeDirection.END -> SWIPE_END
            SwipeDirection.UP -> if (action.target.scrollable == true) SCROLL_UP else SWIPE_UP
            SwipeDirection.DOWN -> if (action.target.scrollable == true) SCROLL_DOWN else SWIPE_DOWN
          }
      }
  }
}

/** Strongly typed token representing one invariant of an [AbstractState]. */
sealed interface AbstractStateToken : Comparable<AbstractStateToken> {
  /** Canonical serialized representation of this token for sorting and hashing. */
  fun toTokenString(): String

  /** Orders tokens by [toTokenString]. */
  override fun compareTo(other: AbstractStateToken): Int =
    toTokenString().compareTo(other.toTokenString())

  /** The number of open windows on the screen. */
  data class Windows(val count: Int) : AbstractStateToken {
    override fun toTokenString(): String = "windows=$count"
  }

  /** Count of list rows sharing a structural [signature]. */
  data class RowMultiset(val signature: String, val count: Int) : AbstractStateToken {
    override fun toTokenString(): String = "row $signature x$count"
  }

  /** Visible non-row text (or editable field hint/fill marker) in window [windowIndex]. */
  data class VisibleText(val windowIndex: Int, val text: String) : AbstractStateToken {
    override fun toTokenString(): String = "w$windowIndex t:$text"
  }

  /** Visible non-row content description in window [windowIndex]. */
  data class VisibleDesc(val windowIndex: Int, val description: String) : AbstractStateToken {
    override fun toTokenString(): String = "w$windowIndex d:$description"
  }

  /** Actionable control state and associated labels in window [windowIndex]. */
  data class Affordance(
    val windowIndex: Int,
    val actions: Set<AffordanceAspect.Action>,
    val enabled: Boolean,
    val checked: Boolean?,
    val focused: Boolean,
    val associations: String,
  ) : AbstractStateToken {
    override fun toTokenString(): String {
      val acts = actions.map { it.name }.sorted().joinToString(",")
      val enabledStr = if (enabled) "True" else "False"
      val checkedStr =
        when (checked) {
          true -> "True"
          false -> "False"
          null -> "None"
        }
      val focusedStr = if (focused) "True" else "False"
      return "w$windowIndex a:$acts e$enabledStr c$checkedStr f$focusedStr|$associations"
    }
  }
}

/**
 * An abstract screen state representing the structural, affordance, and content invariants of a
 * captured screen.
 *
 * Two screens have the same [hash] if they offer identical interaction affordances, open windows,
 * controls (enabled, checked, focused), visible non-row content, and multiset of row structures.
 * Data differences inside list rows (article titles, descriptions) are abstracted away so that list
 * data variations do not inflate the state space: neither row tokens nor the tokens of the list
 * container carry texts drawn inside the rows. Digits in hashed texts are masked
 * ([ScreenAnalysis.stable]) so that counters, dates, and times do not split states.
 *
 * @property hash 12-character SHA-1 hex digest over sorted [tokens].
 * @property stateTokens strongly typed structural tokens describing the abstract state.
 * @property tokens canonical serialized strings of [stateTokens].
 */
data class AbstractState(
  val hash: String,
  val stateTokens: List<AbstractStateToken>,
  val tokens: List<String> = stateTokens.map { it.toTokenString() },
) {
  /** The number of open windows ([AbstractStateToken.Windows]). */
  val windowsCount: Int by lazy {
    stateTokens.filterIsInstance<AbstractStateToken.Windows>().firstOrNull()?.count ?: 0
  }

  /** The number of list rows, over all row signatures ([AbstractStateToken.RowMultiset]). */
  val totalRows: Int by lazy {
    stateTokens.filterIsInstance<AbstractStateToken.RowMultiset>().sumOf { it.count }
  }
}

/**
 * An action that a screen offers ([ScreenAnalysis.actions]).
 *
 * @property cls the action class: the actions of one class count as one in exploration and coverage
 *   (for example the same gesture on every row of a list row group).
 * @property kind the kind of the action.
 * @property action the action to execute, with its target.
 * @property label the label of the action in reports.
 * @property field for a `set_text` action, the key of its field ([ScreenAnalysis.fieldKey]).
 * @property value for a `set_text` action, the value it types.
 */
data class OfferedAction(
  val cls: String,
  val kind: ActionKind,
  val action: UiAction,
  val label: String,
  val field: String? = null,
  val value: String? = null,
)

/**
 * Structural analysis of a captured screen: decomposes nodes into windows, list rows, affordances,
 * and targets.
 *
 * Implements structural row grouping without inspecting class names or reflection (overview.md R4,
 * P4).
 *
 * @property capture the screen capture being analyzed.
 * @property editTags edit values that exploration found to behave differently from the other values
 *   of their field (docs/edit_values.md), keyed by [editTagKey] of the field and the value: the
 *   field that shows such a value gets the fill token `<filled:TAG>` instead of `<filled>`. Empty
 *   outside exploration.
 * @property scopeToMigrationTargets whether [actions] offers only actions inside the migration
 *   targets of the capture ([inScope]); exploration sets it, coverage does not.
 */
class ScreenAnalysis(
  val capture: CaptureResult,
  val editTags: Map<String, String> = emptyMap(),
  val scopeToMigrationTargets: Boolean = false,
) {

  /** The windows of [capture] in z-order. */
  val windows: List<CaptureWindow> = capture.state.windows

  /** Analyzed nodes of the screen keyed by [NodeId] in capture order. */
  val nodes = LinkedHashMap<NodeId, AnalyzedNode>()

  /** Analyzed nodes of the screen in capture pre-order. */
  val order = mutableListOf<AnalyzedNode>()

  /** Node IDs identified as list row items (declared or grouped structurally). */
  val itemIds = LinkedHashSet<NodeId>()

  /** Declared collection child IDs that stand alone in their structural signature group. */
  val singleItems = LinkedHashSet<NodeId>()
  private val posMap = LinkedHashMap<NodeId, Int>()

  /**
   * [rowGroupSignature] and [rowSignature] of each node asked for. Declared before `init`, which
   * groups the rows by the former; the nodes and their affordances do not change after `init`.
   */
  private val groupSignatures = HashMap<NodeId, String>()
  private val rowSignatures = HashMap<NodeId, String>()
  private val cover: CoveredNodes by lazy {
    CoveredNodes(capture.state.nodes, capture.state.aspects)
  }

  init {
    for (d in capture.state.nodes) {
      val first = d.id.value.substringBefore('/')
      val windowIndex = if (first.startsWith('w')) first.substring(1).toIntOrNull() ?: 0 else 0
      val n = AnalyzedNode(d.id, d.parentId, d.bounds, d.collection, d.collectionItem, windowIndex)
      nodes[n.id] = n
      order.add(n)
    }
    for (n in order) {
      val parent = n.parentId?.let { nodes[it] } ?: continue
      parent.children.add(n.id)
    }
    for (a in capture.state.aspects) {
      val n = nodes[a.nodeId] ?: continue
      when (a) {
        is TextAspect -> {
          n.texts.add(a.text)
          n.drawn.add(a.text)
          n.names.add(a.fullText ?: a.text)
          a.fullText?.let { n.fullTexts.add(it) }
        }
        is HintAspect -> {
          n.texts.add(a.hint)
          n.hints.add(a.hint)
        }
        is TextContentAspect -> {
          n.texts.add(a.text)
          n.hints.add(a.text)
        }
        is ContentDescriptionAspect -> {
          n.descs.add(a.description)
        }
        is ImageAspect -> {
          n.images.add(a.fingerprint.hex)
        }
        is AffordanceAspect -> {
          n.aff = a
        }
        is DrawableAspect -> {}
      }
    }
    for ((i, n) in order.withIndex()) {
      posMap[n.id] = i
    }
    computeAssociations()
    computeRowItems()
  }

  private val scopeRects: List<PxRect> by lazy {
    capture.state.gate?.roots.orEmpty().mapNotNull { it.bounds }
  }

  /**
   * Whether [n] is in the part of the screen under test: when [scopeToMigrationTargets] is set and
   * the capture shows migration targets, a node of the main window is in scope if its center lies
   * in a migration target (the seam's `migrationTargets`); a node of a window above the main one (a
   * dialog, menu, or popup) is always in scope. Otherwise every node is.
   */
  fun inScope(n: AnalyzedNode): Boolean {
    if (!scopeToMigrationTargets || scopeRects.isEmpty() || n.windowIndex != 0) return true
    for (r in scopeRects) {
      if (r.left <= n.cx && n.cx <= r.right && r.top <= n.cy && n.cy <= r.bottom) return true
    }
    return false
  }

  /**
   * The fill state of an editable node [n] without [editTags]: `empty`, `obfuscated` (a password
   * field), or `filled`. The typed text itself never enters the state.
   */
  fun genericFillState(n: AnalyzedNode): String {
    if (n.drawn.isEmpty() || n.drawn.all { it.isEmpty() }) return "empty"
    if (n.drawn.all { s -> s.isNotEmpty() && s.all { it == PASSWORD_MASK } }) return "obfuscated"
    return "filled"
  }

  /**
   * The fill state of an editable node [n]: [genericFillState], except that a field that shows a
   * value of [editTags] is `filled:TAG`.
   */
  fun editableFillState(n: AnalyzedNode): String {
    val generic = genericFillState(n)
    if (generic != "filled" || editTags.isEmpty()) return generic
    val field = fieldKey(n)
    for (s in n.drawn) {
      val tag = editTags[editTagKey(field, s)]
      if (tag != null) return "filled:$tag"
    }
    return generic
  }

  /** Computes the [AbstractState] of this screen using strongly typed tokens. */
  fun abstractState(): AbstractState {
    val tokenList = stateTokens(fill = ::editableFillState, mask = ::stable)
    val serializedTokens = tokenList.map { it.toTokenString() }
    val hash = sha1(serializedTokens.joinToString("\n"), 12)
    return AbstractState(hash, tokenList, serializedTokens)
  }

  /**
   * The observable response of the app after the [typed] values were entered into fields, as a
   * hash: the abstract state without [editTags] (every field is only `empty`, `obfuscated`, or
   * `filled`), in which the typed values are also masked inside other texts ([maskTyped]: an echo
   * of the input, such as "Results for 'x'", is not a response). Two edit values with the same
   * response key are indistinguishable on this screen (docs/edit_values.md).
   */
  fun responseKey(typed: List<String>): String {
    val tokenList = stateTokens(fill = ::genericFillState, mask = { s -> maskTyped(s, typed) })
    return sha1(tokenList.joinToString("\n") { it.toTokenString() }, 12)
  }

  /**
   * [responseKey] without what typing into the field [field] changes by itself: that field's fill
   * state, and the input focus of every field (typing focuses the field typed into). Two screens
   * with the same key differ at most in the edited field's own text: an edit that leads from one to
   * the other gets no response from the app beyond its own text.
   */
  fun responseKeyBeyondField(typed: List<String>, field: String): String {
    val tokenList =
      stateTokens(
        fill = { n -> if (n.editable && fieldKey(n) == field) "edited" else genericFillState(n) },
        mask = { s -> maskTyped(s, typed) },
        ignoreFocus = true,
      )
    return sha1(tokenList.joinToString("\n") { it.toTokenString() }, 12)
  }

  private fun stateTokens(
    fill: (AnalyzedNode) -> String,
    mask: (String) -> String,
    ignoreFocus: Boolean = false,
  ): List<AbstractStateToken> {
    val tokenList = mutableListOf<AbstractStateToken>()
    tokenList.add(AbstractStateToken.Windows(windows.size))
    val rows = LinkedHashMap<String, Int>()
    for (n in order) {
      val item = inItem(n)
      if (item != null && item.id !in singleItems) {
        if (n.id == item.id) {
          val sig = rowSignature(item)
          rows[sig] = (rows[sig] ?: 0) + 1
        }
        continue
      }
      if (n.editable) {
        for (x in n.hints) {
          tokenList.add(AbstractStateToken.VisibleText(n.windowIndex, mask(x)))
        }
        val f = fill(n)
        if (f != "empty") {
          tokenList.add(AbstractStateToken.VisibleText(n.windowIndex, "<$f>"))
        }
      } else {
        for (x in n.texts) {
          tokenList.add(AbstractStateToken.VisibleText(n.windowIndex, mask(x)))
        }
      }
      for (x in n.descs) {
        tokenList.add(AbstractStateToken.VisibleDesc(n.windowIndex, mask(x)))
      }
      val a = n.aff
      if (a != null) {
        val assoc = LinkedHashSet<String>()
        for (x in ownAssociations(n)) assoc.add(mask(x))
        tokenList.add(
          AbstractStateToken.Affordance(
            windowIndex = n.windowIndex,
            actions = a.actions,
            enabled = a.enabled,
            checked = a.checked,
            focused = a.focused && !ignoreFocus,
            associations = assoc.sorted().joinToString("/"),
          )
        )
      }
    }
    for ((sig, count) in rows.toSortedMap()) {
      tokenList.add(AbstractStateToken.RowMultiset(sig, count))
    }
    tokenList.sort()
    return tokenList
  }

  /**
   * The texts and content descriptions associated with [n] for its state token and novelty key:
   * those of its descendants, except descendants inside a list row other than [n]'s own row (a list
   * container is not identified by the data of its rows). An editable field keeps its labels and
   * the texts of its labelled ancestor ([computeAssociations]).
   */
  fun ownAssociations(n: AnalyzedNode): Iterable<String> {
    if (n.editable) return n.assocTexts + n.assocDescs
    val own = inItem(n)
    val out = LinkedHashSet<String>()
    for (d in subtree(n.id).drop(1)) {
      val dn = nodes.getValue(d)
      val di = inItem(dn)
      if (di != null && di !== own && di.id !in singleItems) continue
      if (dn.editable) out.addAll(dn.hints) else out.addAll(dn.texts)
      out.addAll(dn.descs)
    }
    return out
  }

  /**
   * Describes the screen relative to [base] in human-readable terms (e.g. windows count, rows
   * changed, texts shown or gone), or returns an empty string when [base] is `null`.
   */
  fun describe(base: AbstractState?): String {
    if (base == null) return ""
    val state = abstractState()

    fun shown(s: AbstractState): List<String> {
      val out = mutableListOf<String>()
      for (t in s.stateTokens) {
        when (t) {
          is AbstractStateToken.VisibleText -> out.add(t.text)
          is AbstractStateToken.VisibleDesc -> out.add(t.description)
          else -> {}
        }
      }
      return out
    }

    val out = mutableListOf<String>()
    if (state.windowsCount != base.windowsCount) {
      out.add("${state.windowsCount} windows")
    }
    if (state.totalRows != base.totalRows) {
      out.add("rows ${base.totalRows}->${state.totalRows}")
    }
    val baseSet = base.tokens.toSet()
    val curSet = state.tokens.toSet()
    val baseShown = shown(base).toSet()
    val curShown = shown(state)
    val added = mutableListOf<String>()
    for (t in curShown) {
      if (t !in baseShown) added.add(t)
    }
    val removed = mutableListOf<String>()
    val curShownSet = curShown.toSet()
    for (t in shown(base)) {
      if (t !in curShownSet) removed.add(t)
    }
    if (added.isNotEmpty()) {
      val shown =
        added.take(MAX_DESCRIBED_SHOWN).joinToString(", ") {
          "\"${it.take(MAX_DESCRIBED_TEXT_CHARS)}\""
        }
      val more =
        if (added.size > MAX_DESCRIBED_SHOWN) " +${added.size - MAX_DESCRIBED_SHOWN}" else ""
      out.add("shows $shown$more")
    }
    if (removed.isNotEmpty()) {
      val gone =
        removed.take(MAX_DESCRIBED_GONE).joinToString(", ") {
          "\"${it.take(MAX_DESCRIBED_TEXT_CHARS)}\""
        }
      val more =
        if (removed.size > MAX_DESCRIBED_GONE) " +${removed.size - MAX_DESCRIBED_GONE}" else ""
      out.add("gone $gone$more")
    }
    if (out.isEmpty()) {
      val changed = (curSet - baseSet).size + (baseSet - curSet).size
      return if (changed == 0) "opened screen"
      else "opened screen, $changed affordance states changed"
    }
    return out.joinToString("; ")
  }

  /**
   * Keys defining whether this state offers something novel to exploration: action classes offered
   * plus the exact state (enabled, checked, focused, filled) of each offered control outside list
   * rows, plus, when an editable field shows associated text beyond its labels (an error or helper
   * text), that text with the states of the fields and buttons of the window.
   */
  fun noveltyKeys(repsPerGroup: Int = 1): Set<String> {
    val keys = LinkedHashSet<String>()
    for (act in actions(repsPerGroup)) {
      keys.add(act.cls)
    }
    val top = topWindow()
    val editableSummary = mutableListOf<String>()
    val enabledSummary = mutableListOf<String>()
    val extraSummary = mutableListOf<String>()
    for (n in order) {
      val a = n.aff
      if (a == null || n.windowIndex != top || occluded(n) || inItem(n) != null || !inScope(n)) {
        continue
      }
      val acts = a.actions.map { it.name }.sorted().joinToString(",")
      val textCandidates =
        if (n.editable) {
          n.assocHints + n.hints + n.assocDescs + n.descs
        } else {
          ownAssociations(n) + n.descs + n.texts
        }
      val idSet = LinkedHashSet<String>()
      for (x in textCandidates) idSet.add(stable(x))
      val idStr = idSet.sorted().joinToString("/")
      val filled = if (n.editable) editableFillState(n) else "None"
      val checkedStr =
        when (a.checked) {
          true -> "True"
          false -> "False"
          null -> "None"
        }
      val enabledStr = if (a.enabled) "True" else "False"
      val focusedStr = if (a.focused) "True" else "False"
      keys.add("state $acts|$idStr e$enabledStr c$checkedStr f$focusedStr filled$filled")
      when {
        n.editable -> {
          val extraTexts = n.assocTexts - n.assocHints - n.hints.toSet()
          if (extraTexts.isNotEmpty()) {
            val extra = LinkedHashSet<String>()
            for (x in extraTexts) extra.add(stable(x))
            extraSummary.add("$idStr|${extra.sorted().joinToString("/")}")
          }
          editableSummary.add("$idStr:$filled")
        }
        AffordanceAspect.Action.CLICK in a.actions -> {
          enabledSummary.add("$idStr:e$enabledStr")
        }
      }
    }
    if (extraSummary.isNotEmpty()) {
      keys.add(
        "extra ${extraSummary.joinToString(";")} | ${editableSummary.joinToString(";")} |" +
          " ${enabledSummary.joinToString(";")}"
      )
    }
    return keys
  }

  /**
   * The structural signature of the list row [itemId]: a hash of the sorted affordance action sets
   * of the nodes in its subtree, each marked when the node is checkable. Texts and images do not
   * enter it ([rowSignature] adds the images).
   */
  fun rowGroupSignature(itemId: NodeId): String =
    groupSignatures.getOrPut(itemId) { computeRowGroupSignature(itemId) }

  private fun computeRowGroupSignature(itemId: NodeId): String {
    val parts = mutableListOf<String>()
    for (d in subtree(itemId)) {
      val dn = nodes.getValue(d)
      val a = dn.aff
      if (a != null) {
        val acts = a.actions.map { it.name }.sorted().joinToString(",")
        val c = if (a.checked != null) "c" else ""
        parts.add(acts + c)
      }
    }
    parts.sort()
    return sha1(parts.joinToString(";"), 6)
  }

  /**
   * [rowGroupSignature] of [item] plus a hash of the distinct image fingerprints drawn in it, so
   * that rows that show different state icons (downloaded or not) are separate representatives.
   */
  fun rowSignature(item: AnalyzedNode): String =
    rowSignatures.getOrPut(item.id) { computeRowSignature(item) }

  private fun computeRowSignature(item: AnalyzedNode): String {
    val imgs = LinkedHashSet<String>()
    for (d in subtree(item.id)) {
      for (fp in nodes.getValue(d).images) imgs.add(fp)
    }
    val sortedImgs = imgs.sorted()
    val imgSuffix = if (sortedImgs.isNotEmpty()) "i" + sha1(sortedImgs.joinToString("|"), 4) else ""
    return rowGroupSignature(item.id) + imgSuffix
  }

  /** The list row that holds [n] ([n] itself or its nearest ancestor that is a row), or `null`. */
  fun inItem(n: AnalyzedNode): AnalyzedNode? {
    var x: AnalyzedNode? = n
    while (x != null) {
      if (x.id in itemIds) return x
      x = x.parentId?.let { nodes[it] }
    }
    return null
  }

  /** The index of the topmost window of the capture, or 0 (the base window) if it has none. */
  fun topWindow(): Int {
    if (windows.isEmpty()) return 0
    var maxWin = 0
    for (w in windows) {
      if (w.index > maxWin) maxWin = w.index
    }
    return maxWin
  }

  /** [nid] and all its descendants, in depth-first order starting with [nid]. */
  fun subtree(nid: NodeId): List<NodeId> {
    val out = mutableListOf<NodeId>()
    val stack = ArrayDeque<NodeId>()
    stack.addLast(nid)
    while (stack.isNotEmpty()) {
      val x = stack.removeLast()
      out.add(x)
      val children = nodes[x]?.children.orEmpty()
      for (c in children) {
        stack.addLast(c)
      }
    }
    return out
  }

  /**
   * [list] in reading order: lines of nodes whose vertical centers overlap, top to bottom, and the
   * nodes of each line left to right by their centers.
   */
  fun readingOrder(list: List<AnalyzedNode>): List<AnalyzedNode> {
    val byTop =
      list.sortedWith(
        Comparator { a, b ->
          val topCmp = a.bounds.top.compareTo(b.bounds.top)
          if (topCmp != 0) {
            topCmp
          } else {
            val leftCmp = a.bounds.left.compareTo(b.bounds.left)
            if (leftCmp != 0) leftCmp else a.id.value.compareTo(b.id.value)
          }
        }
      )
    val rows = mutableListOf<MutableList<AnalyzedNode>>()
    for (n in byTop) {
      val lastRow = rows.lastOrNull()
      if (lastRow != null && sameRow(lastRow[0], n)) {
        lastRow.add(n)
      } else {
        rows.add(mutableListOf(n))
      }
    }
    val out = mutableListOf<AnalyzedNode>()
    for (r in rows) {
      val sortedRow =
        r.sortedWith(
          Comparator { a, b ->
            val cxCmp = a.cx.compareTo(b.cx)
            if (cxCmp != 0) {
              cxCmp
            } else {
              val topCmp = a.bounds.top.compareTo(b.bounds.top)
              if (topCmp != 0) topCmp else a.id.value.compareTo(b.id.value)
            }
          }
        )
      out.addAll(sortedRow)
    }
    return out
  }

  private fun sameRow(a: AnalyzedNode, b: AnalyzedNode): Boolean {
    return a.bounds.top <= b.cy &&
      b.cy <= a.bounds.bottom &&
      b.bounds.top <= a.cy &&
      a.cy <= b.bounds.bottom
  }

  /** Whether a node drawn later covers the center of [n] ([CoveredNodes]). */
  fun occluded(n: AnalyzedNode): Boolean =
    cover.covered(n.id, n.cx, n.cy, n.bounds.width * n.bounds.height)

  /**
   * The matches of a target without an index that a finger can reach: [ms] without the covered ones
   * ([occluded]), when more than one matches. A target resolves when exactly one is left, as in
   * `TargetResolver`.
   */
  private fun reachable(ms: List<AnalyzedNode>): List<AnalyzedNode> =
    if (ms.size > 1) ms.filter { !occluded(it) } else ms

  /**
   * The one node that the matches [ms] of a target without an index name, as in `TargetResolver`:
   * the one match a finger can reach ([reachable]); otherwise, for a step that takes the action
   * [takes] (a click or a long click), the one reachable match that takes it, itself or through an
   * ancestor ([takesAction]); otherwise none.
   */
  private fun pickOne(ms: List<AnalyzedNode>, takes: AffordanceAspect.Action?): AnalyzedNode? {
    val reachable = reachable(ms)
    reachable.singleOrNull()?.let {
      return it
    }
    if (takes == null) return null
    return reachable.filter { takesAction(it, takes) }.singleOrNull()
  }

  /** Whether [n] or one of its ancestors has [action] among its affordance's actions. */
  private fun takesAction(n: AnalyzedNode, action: AffordanceAspect.Action): Boolean {
    var x: AnalyzedNode? = n
    while (x != null) {
      if (x.aff?.actions?.contains(action) == true) return true
      x = x.parentId?.let { nodes[it] }
    }
    return false
  }

  /**
   * The nodes that [t] matches, without its `index` and `within`, in reading order: the nodes whose
   * roles (checkable, editable, scrollable) are those [t] asks for and whose texts, hints, and
   * content descriptions (their own, or those associated with them) include [t]'s. A hint target
   * keeps only editable matches when there are any, and of a match and a matching descendant only
   * one is kept.
   */
  fun matches(t: UiTarget): List<AnalyzedNode> {
    val res = mutableListOf<AnalyzedNode>()
    for (n in order) {
      if (t.checkable != null && n.checkable != t.checkable) continue
      if (t.editable != null && n.editable != t.editable) continue
      if (t.scrollable != null && n.scrollable != t.scrollable) continue
      val text = t.text
      if (text != null) {
        val role = (t.checkable != null || t.editable != null || t.scrollable != null)
        val ok =
          text in n.texts ||
            text in n.fullTexts ||
            (role && (text in n.assocTexts || text in n.assocFullTexts))
        if (!ok) continue
      }
      val hint = t.hint
      if (hint != null && hint !in n.hints && hint !in n.assocHints) continue
      val desc = t.contentDescription
      if (desc != null && desc !in n.descs && desc !in n.assocDescs) continue
      res.add(n)
    }
    var filtered: List<AnalyzedNode> = res
    if (t.hint != null && t.editable != false) {
      var hasEditable = false
      for (n in filtered) {
        if (n.editable) {
          hasEditable = true
          break
        }
      }
      if (hasEditable) {
        filtered = filtered.filter { it.editable }
      }
    }
    if (filtered.size > 1) {
      val ids = filtered.map { it.id }.toSet()
      val dropped = LinkedHashSet<NodeId>()
      for (m in filtered) {
        for (d in subtree(m.id).drop(1)) {
          if (d !in ids) continue
          val dn = nodes.getValue(d)
          val own =
            (t.text == null || t.text in m.texts || t.text in m.fullTexts) &&
              (t.hint == null || t.hint in m.hints) &&
              (t.contentDescription == null || t.contentDescription in m.descs)
          if (m.editable && !dn.editable && t.editable != false && own) {
            dropped.add(d)
          } else {
            dropped.add(m.id)
          }
        }
      }
      filtered = filtered.filter { it.id !in dropped }
    }
    return readingOrder(filtered)
  }

  /**
   * The node that [t] names, or `null`. [takes] is the action of the step (a click or a long
   * click), which names the one match that takes it when several are reachable ([pickOne]).
   */
  fun resolve(t: UiTarget, takes: AffordanceAspect.Action? = null): AnalyzedNode? {
    if (t.within != null) return resolveWithin(t, takes)
    val ms = matches(t)
    val index = t.index
    return if (index != null) {
      ms.getOrNull(index)
    } else {
      pickOne(ms, takes)
    }
  }

  /**
   * The node that [t] names inside a list row, or `null`: [t]'s `within` target names a node, and
   * [t] without `within` then names a node in that node's list row, by its `index` among the
   * matches in the row or as [resolve] picks one. `null` also if [t] has no `within`, the `within`
   * target names no node, or that node is in no list row.
   *
   * [resolve] and [resolveWithin] call each other only through `within`: each call resolves the
   * `within` target of the target before, which is nested in it, so the calls end at the innermost
   * target, which has no `within`.
   */
  fun resolveWithin(t: UiTarget, takes: AffordanceAspect.Action? = null): AnalyzedNode? {
    val withinTarget = t.within ?: return null
    val w = resolve(withinTarget) ?: return null
    val item = inItem(w) ?: return null
    val sub = subtree(item.id).toSet()
    val base = t.copy(within = null)
    val ms = matches(base).filter { it.id in sub }
    val index = t.index
    return if (index != null) {
      ms.getOrNull(index)
    } else {
      pickOne(ms, takes)
    }
  }

  /** The targets that name [n] by one of its own texts, content descriptions, or hints. */
  fun selectors(n: AnalyzedNode): List<UiTarget> {
    val out = mutableListOf<UiTarget>()
    for (x in n.names) out.add(UiTarget(text = x))
    for (x in n.descs) out.add(UiTarget(contentDescription = x))
    for (x in n.hints) out.add(UiTarget(hint = x))
    return out
  }

  /**
   * A scrollable target that names the scrollable node [n] by a text of one of its descendants, in
   * reading order, that resolves inside [n], or `null`.
   */
  fun scrollName(n: AnalyzedNode): UiTarget? {
    val sub = subtree(n.id).toSet()
    val cands = mutableListOf<AnalyzedNode>()
    for (x in sub) {
      if (x != n.id) nodes[x]?.let { cands.add(it) }
    }
    for (d in readingOrder(cands)) {
      for (x in d.names) {
        val t = UiTarget(text = x, scrollable = true)
        val r = resolve(t)
        if (r != null && r.id in sub) return t
      }
    }
    return null
  }

  /**
   * A target that names [n] alone for an action of [kind], or `null`: a hint for a field,
   * [scrollName] for a scroll; otherwise a selector of [n] or of a descendant that does not take
   * the same actions, then such a selector `within` the text that names [n]'s list row, and last
   * such a selector with an `index`.
   */
  fun nameFor(n: AnalyzedNode, kind: ActionKind): UiTarget? {
    // The action that the replayed step takes, with which `TargetResolver` names a target among
    // several reachable matches (as [resolve] does here).
    val takes = kind.takenAction
    if (kind.isSetText || kind == ActionKind.IME || (kind == ActionKind.CLICK && n.editable)) {
      val cands = (n.assocHints.sorted() + n.hints)
      for (x in cands) {
        val t = UiTarget(hint = x)
        if (resolve(t, takes)?.id == n.id) return t
      }
    }
    if (kind == ActionKind.SCROLL_UP || kind == ActionKind.SCROLL_DOWN) {
      return scrollName(n)
    }
    val cands = mutableListOf<AnalyzedNode>()
    cands.add(n)
    for (d in subtree(n.id).drop(1)) {
      val dn = nodes.getValue(d)
      val dnActs = dn.aff?.actions.orEmpty()
      val nActs = n.aff?.actions.orEmpty()
      if (dn.aff == null || (dnActs.intersect(nActs)).isEmpty()) {
        cands.add(dn)
      }
    }
    val ordered = mutableListOf<AnalyzedNode>()
    ordered.add(n)
    if (cands.size > 1) {
      ordered.addAll(readingOrder(cands.drop(1)))
    }
    for (c in ordered) {
      for (s in selectors(c)) {
        if (resolve(s, takes)?.id == c.id) return s
      }
    }
    val item = inItem(n)
    if (item != null) {
      var anchor: UiTarget? = null
      val itemSubtree = subtree(item.id).mapNotNull { nodes[it] }
      for (d in readingOrder(itemSubtree)) {
        for (x in d.names) {
          val s = UiTarget(text = x)
          if (resolve(s)?.id == d.id) {
            anchor = s
            break
          }
        }
        if (anchor != null) break
      }
      if (anchor != null) {
        for (c in ordered) {
          for (sel in selectors(c)) {
            val t = sel.copy(within = anchor)
            if (resolveWithin(t, takes)?.id == c.id) return t
          }
        }
      }
    }
    for (c in ordered) {
      for (s in selectors(c)) {
        val ms = matches(s)
        val idx = ms.indexOfFirst { it.id == c.id }
        if (idx >= 0) {
          return s.copy(index = idx)
        }
      }
    }
    return null
  }

  /**
   * The action kinds that the affordance of [n] allows, with the edit value of each `set_text` kind
   * ([editValues] of the field), in the order [actions] offers them.
   */
  private fun kindsOf(
    n: AnalyzedNode,
    editValues: (String) -> List<String>,
  ): List<Pair<ActionKind, String?>> {
    val aff = checkNotNull(n.aff) { "Only a node with an affordance has action kinds" }
    val acts = aff.actions
    val kinds = mutableListOf<Pair<ActionKind, String?>>()
    if (AffordanceAspect.Action.CLICK in acts) {
      kinds.add(Pair(if (n.checkable) ActionKind.TOGGLE else ActionKind.CLICK, null))
    }
    if (!aff.enabled) {
      if (kinds.isNotEmpty()) {
        val first = kinds[0]
        kinds.clear()
        kinds.add(first)
      }
    } else {
      if (AffordanceAspect.Action.LONG_CLICK in acts && AffordanceAspect.Action.EDIT !in acts) {
        kinds.add(Pair(ActionKind.LONG_CLICK, null))
      }
      if (AffordanceAspect.Action.EDIT in acts) {
        val values = editValues(fieldKey(n))
        for (v in values) {
          val typed = EditValueDictionary.forField(v, aff.password)
          kinds.add(Pair(ActionKind.forEditValue(typed), typed))
        }
        // The IME action of a field that has no focus cannot be pressed by a user.
        if (aff.focused) {
          kinds.add(Pair(ActionKind.IME, null))
        }
      }
      if (AffordanceAspect.Action.SCROLL in acts && !n.editable) {
        kinds.add(Pair(ActionKind.SCROLL_UP, null))
        kinds.add(Pair(ActionKind.SCROLL_DOWN, null))
      }
    }
    return kinds
  }

  /**
   * The affordances of the top window that [actions] cannot offer because no selector names them
   * (no text, content description, or hint of their own or of a descendant that does not act the
   * same way): each as its action kind and where it is, one per list row group. Exploration never
   * reaches them, and the coverage report lists them, so that a gap is never silent.
   */
  fun unnamedAffordances(): List<String> {
    val out = LinkedHashSet<String>()
    val top = topWindow()
    val affNodes = mutableListOf<AnalyzedNode>()
    for (n in order) {
      if (n.aff != null) affNodes.add(n)
    }
    for (n in readingOrder(affNodes)) {
      if (n.windowIndex != top || occluded(n) || !inScope(n)) continue
      for ((k, _) in kindsOf(n) { listOf(EditValueDictionary.VALID) }) {
        if (nameFor(n, k) != null) continue
        val item = inItem(n)
        val where =
          if (item != null) "in list row${rowSignature(item)}"
          else {
            val b = n.bounds
            "at [${b.left.toInt()},${b.top.toInt()},${b.right.toInt()},${b.bottom.toInt()}]"
          }
        out.add("${k.wireName} on an unnamed control $where")
      }
    }
    return out.toList()
  }

  /**
   * The actions this screen offers in its top window, one per action class (and up to
   * [repsPerGroup] per class inside list rows), in reading order, ending with `back`.
   *
   * An editable field gets one `set_text` action per value of [editValues] (called with the field's
   * [fieldKey]); each value has its own class (`set_text:TAG`, see [editValueTag]), so no value
   * hides another. By default every field gets [EditValueDictionary.EMPTY] and
   * [EditValueDictionary.VALID]. A list row with a sibling of its group below it also gets drag
   * probes, one per candidate anchor ([dragAnchors], [ActionKind.DRAG]).
   */
  fun actions(
    repsPerGroup: Int = 1,
    editValues: (String) -> List<String> = { DEFAULT_EDIT_VALUES },
  ): List<OfferedAction> {
    val top = topWindow()
    val out = mutableListOf<OfferedAction>()
    val seenClass = LinkedHashMap<String, Int>()
    // Two classes whose targets resolve to the same action (a row nested in a row, two names of one
    // control) are one action: it is offered once, under the first class.
    val seenActions = LinkedHashSet<UiAction>()
    val affNodes = mutableListOf<AnalyzedNode>()
    for (n in order) {
      if (n.aff != null) affNodes.add(n)
    }
    val itemNodes = itemIds.mapNotNull { nodes[it] }
    for (n in readingOrder(affNodes)) {
      if (n.windowIndex != top || occluded(n) || !inScope(n)) continue
      val kinds = kindsOf(n, editValues)
      val item = inItem(n)
      for ((k, value) in kinds) {
        val tgt = nameFor(n, k) ?: continue
        val cls =
          if (value != null) {
            "${targetKey(n, tgt)} set_text:${editValueTag(value)}"
          } else {
            actionClass(n, k, tgt)
          }
        val cnt = seenClass[cls] ?: 0
        val limit = if (item != null) repsPerGroup else 1
        if (cnt >= limit) continue
        val action = if (value != null) UiAction.SetText(tgt, value) else toAction(k, tgt)
        if (!seenActions.add(action)) continue
        seenClass[cls] = cnt + 1
        val label =
          if (value != null) "${formatLabel(k, tgt)} = ${jsonEscape(value.take(24))}"
          else formatLabel(k, tgt)
        out.add(
          OfferedAction(
            cls,
            k,
            action,
            label,
            field = if (value != null) fieldKey(n) else null,
            value = value,
          )
        )
      }
    }
    for (it in readingOrder(itemNodes)) {
      if (it.windowIndex != top || it.windowIndex != 0 || !inScope(it)) continue
      val tgt = rowName(it) ?: continue
      for (k in listOf(ActionKind.SWIPE_START, ActionKind.SWIPE_END)) {
        val cls = "row${rowSignature(it)} ${k.wireName}"
        val cnt = seenClass[cls] ?: 0
        if (cnt >= repsPerGroup) continue
        // The row is the identity, the whole row the anchor: a finger swipes a row across, from
        // wherever the sweep starts, not from inside the text that names it.
        val direction =
          if (k == ActionKind.SWIPE_START) SwipeDirection.START else SwipeDirection.END
        val action = UiAction.Swipe(tgt, direction, DragOrigin.CONTAINER)
        if (!seenActions.add(action)) continue
        seenClass[cls] = cnt + 1
        out.add(OfferedAction(cls, k, action, formatLabel(k, tgt)))
      }
      // Reordering: a row with a sibling of its group below it is dragged down by DRAG_ROWS rows.
      // The row is the identity (named by its text); the anchor, where the finger goes, is each
      // candidate of the row (dragAnchors): a reorder handle is one of the row's regions, and no
      // class name tells which. Exploration keeps a drag only if the app responds to it
      // (TraceExplorer).
      if (!hasSiblingBelow(it)) continue
      // By rows of the item it acts on, not by pixels: the rows of the migrated list may be taller
      // or shorter. Past the next row's far edge (a list that swaps when the dragged row passes its
      // neighbor's edge, as ItemTouchHelper does, needs more than one row), and short of one and a
      // half rows (a list that snaps to the nearest slot would move it by two).
      for (anchor in dragAnchors(it, tgt, DRAG_ROWS)) {
        val cls = dragClass(it, anchor.fx)
        val cnt = seenClass[cls] ?: 0
        if (cnt >= repsPerGroup) continue
        if (!seenActions.add(anchor.action)) continue
        seenClass[cls] = cnt + 1
        out.add(OfferedAction(cls, ActionKind.DRAG, anchor.action, anchor.label))
      }
    }
    out.add(OfferedAction("back", ActionKind.BACK, UiAction.PressBack, "back"))
    return out
  }

  /**
   * The class of a drag of a row of [item]'s group that starts at the fraction [fx] of the row's
   * width: one class per region of the row, on a grid of 5% so that the same region of every row of
   * the group has the same class.
   */
  private fun dragClass(item: AnalyzedNode, fx: Float): String =
    "row${rowSignature(item)} drag:x${(fx.coerceIn(0f, 1f) * 20f).roundToInt() * 5}"

  /** The name of the list row [item]: the first text in it that names its own node alone. */
  fun rowName(item: AnalyzedNode): UiTarget? {
    val subtreeNodes = subtree(item.id).mapNotNull { nodes[it] }
    for (d in readingOrder(subtreeNodes)) {
      for (s in selectors(d)) {
        if (s.text != null && resolve(s)?.id == d.id) return s
      }
    }
    return null
  }

  /**
   * The same drag as [action] from each other candidate anchor of its list row ([dragAnchors]), for
   * a drag that got no response: none if its target is not in a list row.
   */
  fun otherDragAnchors(action: UiAction.Drag): List<UiAction.Drag> {
    val n = resolve(action.target) ?: return emptyList()
    val item = inItem(n) ?: return emptyList()
    val tgt = rowName(item) ?: return emptyList()
    val used = dragFraction(item, n, action)
    val out = mutableListOf<UiAction.Drag>()
    for (a in dragAnchors(item, tgt, action.drag.dyRows ?: 1f)) {
      if (abs(a.fx - used) < MIN_ANCHOR_SPACING) continue
      // The same move as the drag that got no response, from the other anchor.
      val d = action.drag
      val spec = a.action.drag.copy(dxDp = d.dxDp, dyDp = d.dyDp, dyRows = d.dyRows)
      out.add(UiAction.Drag(a.action.target, spec))
    }
    return out
  }

  /** One candidate anchor of a row drag: where it starts in the row, the action, and its label. */
  class DragAnchor(val fx: Float, val action: UiAction.Drag, val label: String)

  /**
   * The candidate anchors of a drag of the list row [item] (named by [tgt]) down by [dyRows] rows:
   * the center of every distinct leaf region of the row (a node without children: a text, an image,
   * a handle, a check box), in reading order, at most [MAX_DRAG_ANCHORS], and the row's center if
   * no region is there. A region that a selector names alone is the drag's target (a semantic
   * sub-target, at its center); any other is a position in the row ([DragOrigin.CONTAINER] at the
   * fraction [DragSpec.fx] of the row's width).
   */
  fun dragAnchors(item: AnalyzedNode, tgt: UiTarget, dyRows: Float): List<DragAnchor> {
    val regions = mutableListOf<AnalyzedNode>()
    for (x in subtree(item.id).drop(1)) {
      val n = nodes[x] ?: continue
      if (n.children.isNotEmpty() || n.bounds.width <= 0f || n.bounds.height <= 0f) continue
      regions.add(n)
    }
    val out = mutableListOf<DragAnchor>()
    val w = item.bounds.width
    if (w <= 0f) return out
    for (n in readingOrder(regions)) {
      if (out.size >= MAX_DRAG_ANCHORS) break
      val fx = ((n.cx - item.bounds.left) / w).coerceIn(0f, 1f)
      if (out.any { abs(it.fx - fx) < MIN_ANCHOR_SPACING }) continue
      var own: UiTarget? = null
      for (sel in selectors(n)) {
        if (sel.index == null && resolve(sel)?.id == n.id) {
          own = sel
          break
        }
      }
      val rounded = (fx * 100f).roundToInt() / 100f
      val action =
        if (own != null) UiAction.Drag(own, DragSpec(dyRows = dyRows))
        else {
          val spec = DragSpec(origin = DragOrigin.CONTAINER, fx = rounded, dyRows = dyRows)
          UiAction.Drag(tgt, spec)
        }
      val label =
        if (own != null) "${formatLabel(ActionKind.DRAG, own)} (row '${tgt.text}')"
        else "drag row '${tgt.text}' at x=$rounded"
      out.add(DragAnchor(fx, action, label))
    }
    if (out.isEmpty()) {
      val center = DragSpec(origin = DragOrigin.CONTAINER, fx = 0.5f, dyRows = dyRows)
      val action = UiAction.Drag(tgt, center)
      out.add(DragAnchor(0.5f, action, "drag row '${tgt.text}' at x=0.5"))
    }
    return out
  }

  /**
   * The fraction of [item]'s width at which [action] starts: the point the touch simulator uses,
   * from the resolved target node [n].
   */
  fun dragFraction(item: AnalyzedNode, n: AnalyzedNode, action: UiAction.Drag): Float {
    val w = item.bounds.width
    if (w <= 0f) return 0.5f
    val spec = action.drag
    if (spec.origin == DragOrigin.CONTAINER) {
      return spec.fx
        ?: when (spec.from) {
          Anchor.CENTER -> 0.5f
          Anchor.START -> 0.15f
          Anchor.END -> 0.85f
        }
    }
    val x =
      when (spec.from) {
        Anchor.CENTER -> n.cx
        Anchor.START -> n.bounds.left + n.bounds.width * 0.15f
        Anchor.END -> n.bounds.right - n.bounds.width * 0.15f
      }
    return ((x - item.bounds.left) / w).coerceIn(0f, 1f)
  }

  /** Whether the list row [item] has a row of the same group after it under the same parent. */
  private fun hasSiblingBelow(item: AnalyzedNode): Boolean {
    val parent = item.parentId?.let { nodes[it] } ?: return false
    val sig = rowGroupSignature(item.id)
    var seen = false
    for (c in parent.children) {
      if (c == item.id) {
        seen = true
        continue
      }
      if (seen && c in itemIds && rowGroupSignature(c) == sig) return true
    }
    return false
  }

  /**
   * The list rows in reading order, each as the texts drawn in it in reading order: what a
   * reordering changes and [abstractState] does not see.
   */
  fun rowContents(): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    val items = itemIds.mapNotNull { nodes[it] }
    for (it in readingOrder(items)) {
      val sub = subtree(it.id).mapNotNull { id -> nodes[id] }
      val texts = mutableListOf<String>()
      for (d in readingOrder(sub)) texts.addAll(d.drawn)
      rows.add(texts)
    }
    return rows
  }

  /**
   * The identity of the control [n] in action classes: its row signature and relative node path
   * inside a list row of the base window, else its target [tgt]. An editable field that has no hint
   * is named by its text, which edits change, so it is keyed as the k-th hint-less editable field
   * of its window instead.
   *
   * The rows of a list in a window above the base window (a popup menu, a dialog's list of choices,
   * a spinner's drop-down) are commands, each its own: "Open", "Save", and "Share" have one
   * structure and different effects, so each row is its own class, as the items of a Compose menu,
   * which are no collection items, are. The rows of a list of the base window show data, and one
   * row stands for its group.
   */
  fun targetKey(n: AnalyzedNode, tgt: UiTarget): String {
    val item = inItem(n)
    if (item != null && item.windowIndex == 0) {
      val rel = n.id.value.removePrefix(item.id.value)
      return "row${rowSignature(item)}$rel"
    }
    if (n.editable && tgt.hint == null) {
      var k = 0
      for (m in order) {
        if (m === n) break
        if (
          m.editable &&
            m.windowIndex == n.windowIndex &&
            m.hints.isEmpty() &&
            m.assocHints.isEmpty()
        ) {
          k++
        }
      }
      return "{\"editable\": true, \"ordinal\": $k, \"window\": ${n.windowIndex}}"
    }
    return targetJson(tgt)
  }

  /**
   * The key of the editable field [n] for [actions]' `editValues`: [targetKey] of its edit target.
   */
  fun fieldKey(n: AnalyzedNode): String {
    val tgt = nameFor(n, ActionKind.SET_TEXT_VALID) ?: return "node ${n.id.value}"
    return targetKey(n, tgt)
  }

  /**
   * The [AffordanceAspect.InputConstraint] declared on the editable field whose [fieldKey] is
   * [field] in the top non-occluded window, or `null` if unconstrained or not found.
   */
  fun inputConstraintOf(field: String): AffordanceAspect.InputConstraint? {
    val top = topWindow()
    for (n in order) {
      if (n.editable && n.windowIndex == top && !occluded(n) && fieldKey(n) == field) {
        return n.aff?.inputConstraint
      }
    }
    return null
  }

  /** Whether the editable field whose [fieldKey] is [field] is currently empty. */
  fun isFieldEmpty(field: String): Boolean {
    val top = topWindow()
    for (n in order) {
      if (n.editable && n.windowIndex == top && !occluded(n) && fieldKey(n) == field) {
        return genericFillState(n) == "empty"
      }
    }
    return false
  }

  /** The action class of an action of [kind] on [n], named by [tgt]: [targetKey] and the kind. */
  fun actionClass(n: AnalyzedNode, kind: ActionKind, tgt: UiTarget): String =
    "${targetKey(n, tgt)} ${kind.wireName}"

  /**
   * The action class that the trace step [action] exercises on this screen, as [actions] names the
   * classes it offers: `back`, the class of a row swipe or drag, a scroll of the nearest scrollable
   * node, or the action on the nearest node that takes it (`unbound ...` if none does). `null` if
   * the target names no node or no target names the node that takes the action.
   */
  fun classifyStep(action: UiAction): String? {
    if (action is UiAction.PressBack) return "back"
    val t = targetOf(action) ?: return null
    val takes = action.takenAction()
    val n = resolve(t, takes) ?: return null
    var kind = normKind(action)
    if (kind == ActionKind.SWIPE_START || kind == ActionKind.SWIPE_END) {
      val it = inItem(n)
      if (it != null) {
        return "row${rowSignature(it)} ${kind.wireName}"
      }
    }
    if (action is UiAction.Drag) {
      val it = inItem(n)
      if (it != null) return dragClass(it, dragFraction(it, n, action))
    }
    if (kind == ActionKind.SWIPE_UP) kind = ActionKind.SCROLL_UP
    if (kind == ActionKind.SWIPE_DOWN) kind = ActionKind.SCROLL_DOWN
    if (kind == ActionKind.SCROLL_UP || kind == ActionKind.SCROLL_DOWN) {
      var x: AnalyzedNode? = n
      while (x != null && !x.scrollable) {
        x = x.parentId?.let { nodes[it] }
      }
      if (x == null) return null
      val tg = scrollName(x) ?: UiTarget(scrollable = true)
      return actionClass(x, kind, tg)
    }
    val want =
      when {
        kind == ActionKind.CLICK || kind == ActionKind.TOGGLE -> AffordanceAspect.Action.CLICK
        kind == ActionKind.LONG_CLICK -> AffordanceAspect.Action.LONG_CLICK
        kind.isSetText || kind == ActionKind.IME -> AffordanceAspect.Action.EDIT
        else -> null
      }
    var x: AnalyzedNode? = n
    while (x != null && !(want != null && x.aff?.actions?.contains(want) == true)) {
      x = x.parentId?.let { nodes[it] }
    }
    if (x == null) {
      return "unbound ${targetJson(t)} ${kind.wireName}"
    }
    if (kind == ActionKind.CLICK || kind == ActionKind.TOGGLE) {
      kind = if (x.checkable) ActionKind.TOGGLE else ActionKind.CLICK
    }
    val tg = nameFor(x, kind) ?: return null
    return actionClass(x, kind, tg)
  }

  private fun computeAssociations() {
    for (n in order) {
      val sub = subtree(n.id)
      for (d in sub.drop(1)) {
        val dn = nodes.getValue(d)
        if (dn.editable) {
          n.assocTexts.addAll(dn.hints)
        } else {
          n.assocTexts.addAll(dn.texts)
          n.assocFullTexts.addAll(dn.fullTexts)
        }
        n.assocDescs.addAll(dn.descs)
        if (n.editable) {
          n.assocHints.addAll(dn.texts)
          n.assocHints.addAll(dn.hints)
        }
      }
    }
    // A single-field container names its field by its own texts and by the texts of its other
    // nodes drawn inside the field's bounds (a placeholder drawn over a field), as in
    // TargetResolver.
    for (anc in order) {
      if (anc.editable) continue
      val eds = mutableListOf<AnalyzedNode>()
      for (d in subtree(anc.id)) {
        val dn = nodes.getValue(d)
        if (dn.editable) eds.add(dn)
      }
      if (eds.size != 1) continue
      val field = eds[0]
      if (anc.hints.isNotEmpty() || anc.texts.isNotEmpty()) {
        field.assocHints.addAll(anc.hints)
        field.assocHints.addAll(anc.texts)
        field.assocTexts.addAll(anc.hints)
        field.assocTexts.addAll(anc.texts)
        field.assocTexts.addAll(anc.assocTexts)
      }
      val fieldSub = subtree(field.id).toSet()
      for (d in subtree(anc.id)) {
        if (d == anc.id || d in fieldSub) continue
        val dn = nodes.getValue(d)
        if (dn.texts.isEmpty() || dn.bounds !in field.bounds) continue
        field.assocHints.addAll(dn.texts)
        field.assocTexts.addAll(dn.texts)
      }
    }
  }

  private fun computeRowItems() {
    for (n in order) {
      if (n.item) itemIds.add(n.id)
    }
    for (p in order) {
      if (p.collection) {
        for (c in p.children) itemIds.add(c)
      }
      if (!p.scrollable || p.children.isEmpty()) continue
      // The children grouped by their group signature, in the order of each group's first child.
      val groups = p.children.groupBy { rowGroupSignature(it) }
      for (group in groups.values) {
        when {
          group.size >= 2 -> {
            for (g in group) itemIds.add(g)
          }
          p.collection -> {
            for (g in group) singleItems.add(g)
          }
        }
      }
    }
  }

  companion object {
    /**
     * Whether the list rows [now] show the rows [was] in another order: the rows differ, and the
     * texts of all rows together are the same. A scroll shows other rows (other texts); a reorder
     * moves the same texts, also when each row shows its position (renumbered after the move, so
     * the position texts stay in place while the rest moves).
     */
    fun reordered(was: List<List<String>>, now: List<List<String>>): Boolean {
      // The same number of rows: rows that merge or split are no reorder, even with the same texts.
      if (now == was || now.size != was.size) return false
      return was.flatten().sorted() == now.flatten().sorted()
    }

    /**
     * The key of [ScreenAnalysis.editTags] for [value] typed into the field [field] ([fieldKey]).
     */
    fun editTagKey(field: String, value: String): String = "$field\u0000$value"

    /** At most this many texts that a screen newly shows are named by [describe]. */
    const val MAX_DESCRIBED_SHOWN = 4

    /** At most this many texts that a screen no longer shows are named by [describe]. */
    const val MAX_DESCRIBED_GONE = 3

    /** At most this many characters of each text named by [describe]. */
    const val MAX_DESCRIBED_TEXT_CHARS = 40

    /** The edit values every editable field gets by default: empty and a valid-looking value. */
    val DEFAULT_EDIT_VALUES: List<String> =
      listOf(EditValueDictionary.EMPTY, EditValueDictionary.VALID)

    /** How far a row drag moves, in rows: past the neighbor's far edge, short of 1.5 rows. */
    const val DRAG_ROWS = 1.25f

    /** At most this many candidate anchors of a row drag ([dragAnchors]). */
    const val MAX_DRAG_ANCHORS = 6

    /** Candidate anchors closer than this fraction of the row's width are one. */
    const val MIN_ANCHOR_SPACING = 0.05f

    /** The character a password field draws for each character typed into it. */
    const val PASSWORD_MASK = '\u2022'

    /** What an echoed typed value is replaced with in [responseKey]. */
    const val ECHO_MARK = "\u2039input\u203a"

    /**
     * [s] with every occurrence of a non-blank value of [typed] that stands as a word (not inside a
     * longer run of letters and digits) replaced by [ECHO_MARK], longest value first, then
     * [stable].
     */
    fun maskTyped(s: String, typed: List<String>): String {
      var out = s
      for (v in typed.filter { it.isNotBlank() }.distinct().sortedByDescending { it.length }) {
        val word = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(v) + "(?![\\p{L}\\p{N}])")
        out = word.replace(out, Regex.escapeReplacement(ECHO_MARK))
      }
      return stable(out)
    }

    private val DIGITS = Regex("""\p{Nd}+""")

    /**
     * [s] with every run of digits replaced by `#`, for hashed texts: counters, dates, times, and
     * other numbers are data, not structure, and would otherwise split states or make two runs
     * differ.
     */
    fun stable(s: String): String = DIGITS.replace(s, "#")

    /**
     * The tag of an edit value in action classes: its [EditValueDictionary] tag, or `custom:` and a
     * hash of the value for a value of the seam (`VerifierSeam.editValues`), so that every value
     * has its own class.
     */
    fun editValueTag(value: String): String {
      val tag = EditValueDictionary.tagFor(value)
      return if (tag == "custom") "custom:" + sha1(value, 8) else tag
    }

    /** Returns the [UiTarget] of [action], or `null` when [action] targets nothing (e.g. back). */
    fun targetOf(action: UiAction): UiTarget? = action.target

    /**
     * The kind of [action] for coverage, which abstracts edit values to empty and non-empty
     * (`set_text:valid`): a set-text step of any non-empty value exercises the class the coverage
     * report offers for a field.
     */
    fun normKind(action: UiAction): ActionKind =
      if (action is UiAction.SetText) {
        if (action.text.isEmpty()) ActionKind.SET_TEXT_EMPTY else ActionKind.SET_TEXT_VALID
      } else {
        ActionKind.of(action)
      }

    /** Formats [tgt]'s non-null selector fields as a canonical JSON object string. */
    fun targetJson(tgt: UiTarget): String {
      val parts = mutableListOf<String>()
      if (tgt.checkable != null) parts.add("\"checkable\": ${tgt.checkable}")
      val contentDescription = tgt.contentDescription
      if (contentDescription != null) {
        parts.add("\"contentDescription\": ${jsonEscape(contentDescription)}")
      }
      if (tgt.editable != null) parts.add("\"editable\": ${tgt.editable}")
      if (tgt.hasImage != null) parts.add("\"hasImage\": ${tgt.hasImage}")
      val hint = tgt.hint
      if (hint != null) parts.add("\"hint\": ${jsonEscape(hint)}")
      val imageFingerprint = tgt.imageFingerprint
      if (imageFingerprint != null) {
        parts.add("\"imageFingerprint\": ${jsonEscape(imageFingerprint.hex)}")
      }
      if (tgt.index != null) parts.add("\"index\": ${tgt.index}")
      val link = tgt.link
      if (link != null) parts.add("\"link\": ${jsonEscape(link)}")
      if (tgt.scrollable != null) parts.add("\"scrollable\": ${tgt.scrollable}")
      val text = tgt.text
      if (text != null) parts.add("\"text\": ${jsonEscape(text)}")
      val within = tgt.within
      if (within != null) parts.add("\"within\": ${targetJson(within)}")
      return "{${parts.joinToString(", ")}}"
    }

    /** Returns [s] quoted and escaped as a JSON string literal. */
    fun jsonEscape(s: String): String {
      val sb = StringBuilder("\"")
      for (c in s) {
        when (c) {
          '"' -> sb.append("\\\"")
          '\\' -> sb.append("\\\\")
          '\b' -> sb.append("\\b")
          '\u000c' -> sb.append("\\f")
          '\n' -> sb.append("\\n")
          '\r' -> sb.append("\\r")
          '\t' -> sb.append("\\t")
          else -> {
            if (c.code in 0x00..0x1f) {
              sb.append("\\u%04x".format(Locale.ROOT, c.code))
            } else {
              sb.append(c)
            }
          }
        }
      }
      sb.append('"')
      return sb.toString()
    }

    /** Builds the [UiAction] for [kind] on [tgt] (using [customText] for `SET_TEXT_CUSTOM`). */
    fun toAction(kind: ActionKind, tgt: UiTarget, customText: String? = null): UiAction {
      return when (kind) {
        ActionKind.SET_TEXT_EMPTY -> UiAction.SetText(tgt, EditValueDictionary.EMPTY)
        ActionKind.SET_TEXT_VALID -> UiAction.SetText(tgt, EditValueDictionary.VALID)
        ActionKind.SET_TEXT_SPECIAL -> UiAction.SetText(tgt, EditValueDictionary.SPECIAL)
        ActionKind.SET_TEXT_SPACES -> UiAction.SetText(tgt, EditValueDictionary.SPACES)
        ActionKind.SET_TEXT_SHORT -> UiAction.SetText(tgt, EditValueDictionary.SHORT)
        ActionKind.SET_TEXT_DIGITS -> UiAction.SetText(tgt, EditValueDictionary.DIGITS)
        ActionKind.SET_TEXT_UNICODE -> UiAction.SetText(tgt, EditValueDictionary.UNICODE)
        ActionKind.SET_TEXT_EMAIL -> UiAction.SetText(tgt, EditValueDictionary.EMAIL)
        ActionKind.SET_TEXT_LONG -> UiAction.SetText(tgt, EditValueDictionary.LONG)
        ActionKind.SET_TEXT_CUSTOM ->
          UiAction.SetText(tgt, requireNotNull(customText) { "A custom edit value needs its text" })
        ActionKind.SWIPE_START -> UiAction.Swipe(tgt, SwipeDirection.START)
        ActionKind.SWIPE_END -> UiAction.Swipe(tgt, SwipeDirection.END)
        ActionKind.SWIPE_UP,
        ActionKind.SCROLL_UP -> UiAction.Swipe(tgt, SwipeDirection.UP)
        ActionKind.SWIPE_DOWN,
        ActionKind.SCROLL_DOWN -> UiAction.Swipe(tgt, SwipeDirection.DOWN)
        ActionKind.CLICK -> UiAction.Click(tgt)
        ActionKind.TOGGLE -> UiAction.Toggle(tgt)
        ActionKind.LONG_CLICK -> UiAction.LongClick(tgt)
        ActionKind.IME -> UiAction.PerformImeAction(tgt)
        ActionKind.BACK -> UiAction.PressBack
        ActionKind.DRAG ->
          throw IllegalArgumentException(
            "A drag needs a DragSpec; ScreenAnalysis.actions builds it"
          )
      }
    }

    /** Formats a concise human-readable label for [kind] targeting [tgt]. */
    fun formatLabel(kind: ActionKind, tgt: UiTarget): String {
      val name = tgt.text ?: tgt.contentDescription ?: tgt.hint ?: ""
      val idx = if (tgt.index != null) " #${tgt.index}" else ""
      return "${kind.wireName} '$name'$idx"
    }

    /** Returns the first [len] lowercase hex characters of the SHA-1 digest of [s]. */
    fun sha1(s: String, len: Int): String {
      val digest = MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8))
      return digest.joinToString("") { "%02x".format(Locale.ROOT, it) }.take(len)
    }
  }
}

/**
 * A node of a captured screen with what [ScreenAnalysis] reads from its aspects.
 *
 * @property id the node's identifier in the capture tree.
 * @property parentId the parent node's identifier, or `null` for a window root.
 * @property bounds the node's visible bounds in screen pixels.
 * @property collection whether the node declares itself as a collection.
 * @property item whether the node declares itself as a collection item.
 * @property windowIndex the index of the window that the node is in (0 for the base window).
 */
class AnalyzedNode(
  val id: NodeId,
  val parentId: NodeId?,
  val bounds: PxRect,
  val collection: Boolean,
  val item: Boolean,
  val windowIndex: Int,
) {
  /** Direct child node IDs in capture order. */
  val children = mutableListOf<NodeId>()

  /** The texts of the node: the drawn texts, the hints, and the text contents. */
  val texts = mutableListOf<String>()

  /** The texts drawn in the node ([TextAspect]), as drawn (ellipsized). */
  val drawn = mutableListOf<String>()

  /**
   * The whole texts of the drawn texts that are ellipsized (TextAspect.fullText): targets match
   * them as well as the drawn ones, and never enter the state.
   */
  val fullTexts = mutableListOf<String>()

  /**
   * The texts that a target names, in drawing order: each whole text when ellipsized, else drawn.
   */
  val names = mutableListOf<String>()

  /** The hints ([HintAspect]) and text contents ([TextContentAspect]) of the node. */
  val hints = mutableListOf<String>()

  /** The content descriptions of the node. */
  val descs = mutableListOf<String>()

  /** The fingerprints of the images drawn in the node. */
  val images = mutableListOf<String>()

  /** The affordance of the node, or `null` if it takes no action. */
  var aff: AffordanceAspect? = null

  /**
   * The texts of the descendants (the hints of an editable one), and for the one field of a
   * container, the texts, hints, and associated texts of that container and the texts drawn over
   * the field.
   */
  val assocTexts = LinkedHashSet<String>()

  /** The [fullTexts] of the descendants, for targets only, as [assocTexts] holds their texts. */
  val assocFullTexts = LinkedHashSet<String>()

  /** The content descriptions of the descendants. */
  val assocDescs = LinkedHashSet<String>()

  /**
   * For an editable node, the texts and hints that label it: those of its descendants, and those of
   * the container that holds it as its one field, including the texts drawn over it.
   */
  val assocHints = LinkedHashSet<String>()

  /** Whether the node accepts text edits ([AffordanceAspect.Action.EDIT]). */
  val editable: Boolean
    get() = aff?.actions?.contains(AffordanceAspect.Action.EDIT) == true

  /**
   * Whether the node is a collection or accepts scroll actions ([AffordanceAspect.Action.SCROLL]).
   */
  val scrollable: Boolean
    get() = collection || aff?.actions?.contains(AffordanceAspect.Action.SCROLL) == true

  /** Whether the node reports a checked state ([AffordanceAspect.checked] is non-null). */
  val checkable: Boolean
    get() = aff?.checked != null

  /** Horizontal center of [bounds] in screen pixels. */
  val cx: Float
    get() = (bounds.left + bounds.right) / 2f

  /** Vertical center of [bounds] in screen pixels. */
  val cy: Float
    get() = (bounds.top + bounds.bottom) / 2f
}
