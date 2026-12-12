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

package com.google.uiverification.capture

import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.TextView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProbedField
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextContentAspect
import com.google.uiverification.capture.compose.ComposeNode
import com.google.uiverification.capture.compose.LayoutNodeBridge
import com.google.uiverification.capture.view.ViewCaptureAdapter

/**
 * Captures a screen twice: as it is (state A), and with the emptiness of every text field flipped
 * (state B), so that the diff can check what a field draws depending on whether it is empty, such
 * as a hint, a placeholder, or a floating label.
 *
 * **Fields.** A field is selected by what the user can do with it, read from public contracts on
 * both toolkits, never from its class:
 * - A View whose accessibility node offers [AccessibilityNodeInfo.ACTION_SET_TEXT], is focusable,
 *   and has an input type other than [InputType.TYPE_NULL]. A disabled `EditText` does not offer
 *   the action; `focusable=false`, a `null` key listener, and `TYPE_NULL` (the View idioms for a
 *   read-only field) still offer it, so the two other conditions exclude them.
 * - A Compose node whose own semantics hold [SemanticsActions.SetText] and
 *   [SemanticsActions.RequestFocus]. Compose leaves `SetText` out for disabled and read-only
 *   fields.
 *
 * Only fields among the visible nodes of the capture are probed, in every window of the screen (a
 * field inside a dialog as well as one of the activity).
 *
 * **Probe.** An empty field gets the text `1`, a password field `11`, and a non-empty field is
 * cleared. The probe is short and made of digits so that common input filters act on it the same
 * way on both toolkits: a View `DigitsKeyListener` does not filter text set this way while a
 * Compose digits-only input transformation does, and a View `LengthFilter` truncates a long text
 * while Compose `maxLength` rejects it. A password field gets two characters because a state-based
 * Compose secure field shows the last typed character unmasked. The text is set as a user's
 * accessibility service would: on a View with `performAccessibilityAction(ACTION_SET_TEXT)`, which
 * applies the View's input filters, and on Compose with the `SetText` action, which applies the
 * field's input transformation or `onValueChange`. Neither focuses the field.
 *
 * **Accepted.** After setting, the length of the field's text is read back: on a View from
 * `TextView.getText` (the accessibility text can be the hint, masked, or changed by a library), on
 * Compose from [SemanticsProperties.EditableText]. A field that is still on the screen in state B
 * and did not take its probe exactly, or whose action returned `false`, is reported as not accepted
 * ([ProbedField.accepted]). A field is found in state B by its node, or, when its node is gone, by
 * a new node at its position: a field drawn again by another call site, such as an error branch, is
 * still on the screen. A field found neither way left the screen in state B because probing another
 * field hid or removed its section, and is accepted when its action succeeded.
 *
 * **Settling.** The caller supplies [settle], which must bring the screen to its latest drawn state
 * and return whether it did, for example `{ ScreenSettle.settle(root, idle) }`. It is called before
 * state A, after setting the texts, and after restoring them. When restoring one field brings a
 * Compose field that had left the composition in state B back onto the screen, a second restore
 * pass sets the re-attached field back to its state A text and settles again.
 */
object TextProbe {

  /**
   * Captures [root] in state A, with state B as [CaptureResult.probed], and then sets the fields
   * back to their state A texts.
   *
   * @param root the root View of the screen to capture.
   * @param adapters as in [ScreenCapture.capture].
   * @param imageCandidates as in [ScreenCapture.capture].
   * @param excluded the View classes not to verify, as in [ScreenCapture.capture], for both states:
   *   by default [Exclusions.DEFAULT_CLASSES] (`WebView`, `MapView`, `SurfaceView`, `TextureView`,
   *   `PreviewView`, `AdView`, `BaseAdView`, and their subclasses). Pass the same list for both
   *   screens; see [Exclusions].
   * @param migratedRoots the migrated roots of the screen for the migration gate, as in
   *   [ScreenCapture.capture], looked up again before each capture, so that both states are gated.
   * @param strict ignore every declared exclusion in both states, as in [ScreenCapture.capture].
   * @param extras as in [ScreenCapture.capture].
   * @param settle brings the screen to its latest drawn state and returns whether it did.
   */
  fun capture(
    root: View,
    adapters: List<ViewCaptureAdapter> = emptyList(),
    imageCandidates: List<Int> = emptyList(),
    excluded: List<ExcludedClass> = Exclusions.DEFAULT_CLASSES,
    migratedRoots: () -> List<View?> = { emptyList() },
    strict: Boolean = false,
    extras: CaptureExtras = CaptureExtras.NONE,
    settle: () -> Boolean,
  ): CaptureResult {
    val capture = {
      ScreenCapture.capture(
        root,
        adapters,
        imageCandidates,
        excluded,
        migratedRoots(),
        strict,
        extras,
      )
    }
    val settledA = settle()
    val stateA = capture()
    val fields = fields(root, excluded, strict)
    if (fields.isEmpty() && extras.settleDurationMs != null) {
      val unverified = if (!settledA) "the screen did not settle before the probe" else null
      return stateA.copy(
        probed =
          ProbedState(
            stateA.state,
            emptyList(),
            unverified,
            restored = settledA,
            restoreFailureReason = unverified,
          )
      )
    }
    val originals = fields.map { it.originalText() }
    val probes =
      fields.indices.map { index ->
        when {
          fields[index].textLength() != 0 -> ""
          fields[index].isPassword() -> "11"
          else -> "1"
        }
      }
    val setResults = fields.indices.map { fields[it].setText(probes[it]) }
    val settledB = settle()
    val activeInB = fields(root, excluded, strict)
    val probed =
      fields.indices.map { index ->
        val field = fields[index]
        // A field whose node is gone may have been drawn again at its position by another call
        // site; a node that was already a field in state A is another field that moved there.
        val active =
          activeInB.find { it.sameNode(field) }
            ?: activeInB.find { candidate ->
              candidate.id == field.id && fields.none { it.sameNode(candidate) }
            }
        val accepted =
          setResults[index] && (active == null || active.textLength() == probes[index].length)
        ProbedField(field.id, probes[index], accepted)
      }
    val stateBExtras =
      if (stateA.comparison == null && extras.comparison != null) {
        extras.copy(comparison = null)
      } else {
        extras
      }
    val stateB =
      ScreenCapture.capture(
        root,
        adapters,
        imageCandidates,
        excluded,
        migratedRoots(),
        strict,
        stateBExtras,
      )

    var restorable = true
    for ((index, field) in fields.withIndex()) {
      val original = originals[index]
      if (original == null) restorable = false else field.setText(original)
    }
    var settledRestore = restorable && settle()
    if (settledRestore) {
      val activeOnRestore = fields(root, excluded, strict)
      var needsSecondSettle = false
      // Visit every field without stopping early: each re-attached field still holds its text from
      // before it disappeared (or "") and needs its own setText(original) call before settling.
      for ((index, field) in fields.withIndex()) {
        val original = originals[index] ?: continue
        val current = activeOnRestore.find { it.sameNode(field) || it.id == field.id } ?: continue
        if (current.originalText()?.toString() != original.toString()) {
          val restoredField = current.setText(original)
          if (restoredField) {
            needsSecondSettle = true
          }
        }
      }
      if (needsSecondSettle) settledRestore = settle()
    }
    val restoreFailureReason: String? =
      when {
        !restorable -> "a field's original text could not be read"
        !settledRestore -> "the screen did not settle after restoring"
        extras.settleDurationMs != null -> {
          val afterRestore = fields(root, excluded, strict)
          var reason: String? = null
          for (index in fields.indices) {
            val original = originals[index]
            if (original == null) {
              reason = "a field's original text could not be read"
              break
            }
            val field = fields[index]
            val current =
              afterRestore.find { it.sameNode(field) }
                ?: afterRestore.find { candidate ->
                  candidate.id == field.id && fields.none { it.sameNode(candidate) }
                }
            if (current == null) {
              reason = "probed field ${field.id.value} was missing after restoring"
              break
            }
            val currentText = current.originalText()?.toString()
            if (currentText != original.toString()) {
              reason =
                "probed field ${field.id.value} text was not restored " +
                  "(expected ${quoteForReason(original.toString())}, " +
                  "got ${quoteForReason(currentText ?: "null")})"
              break
            }
          }
          reason
        }
        else -> {
          val afterRestore = capture()
          if (afterRestore == stateA) null else describeRestoreDifference(stateA, afterRestore)
        }
      }
    val restored = restoreFailureReason == null

    val unverified =
      when {
        !settledA -> "the screen did not settle before the probe"
        !settledB -> "the screen did not settle after the probe"
        probed.any { !it.accepted } -> "a field did not accept its probe text"
        else -> null
      }
    return stateA.copy(
      probed = ProbedState(stateB.state, probed, unverified, restored, restoreFailureReason)
    )
  }

  /** Summarizes what changed between [before] (state A) and [after] (the screen after restore). */
  internal fun describeRestoreDifference(before: CaptureResult, after: CaptureResult): String {
    val parts = mutableListOf<String>()

    val beforeWindows = before.state.windows.size
    val afterWindows = after.state.windows.size
    if (beforeWindows != afterWindows) {
      parts.add("window count changed ($beforeWindows -> $afterWindows)")
    }

    val textDiff = describeTextDifference(before.state.aspects, after.state.aspects)
    if (textDiff != null) {
      parts.add(textDiff)
    }

    val affordanceDiff = describeAffordanceDifference(before.state.aspects, after.state.aspects)
    if (affordanceDiff != null) {
      parts.add(affordanceDiff)
    }

    if (parts.isEmpty()) {
      if (before.state.nodes.size != after.state.nodes.size) {
        parts.add("node count changed (${before.state.nodes.size} -> ${after.state.nodes.size})")
      }
      if (before.state.aspects != after.state.aspects) {
        parts.add("screen aspects changed")
      } else if (before.state.accessibility != after.state.accessibility) {
        parts.add("accessibility tree changed")
      } else if (before.state.nodes != after.state.nodes) {
        parts.add("node tree changed")
      }
    }

    return if (parts.isEmpty()) {
      "the screen was left changed after the probe"
    } else {
      parts.joinToString("; ")
    }
  }

  private fun describeTextDifference(before: List<Aspect>, after: List<Aspect>): String? {
    val beforeTexts = extractTexts(before)
    val afterTexts = extractTexts(after)
    if (beforeTexts == afterTexts) return null

    val afterCounts = mutableMapOf<String, Int>()
    for (text in afterTexts) {
      afterCounts[text] = (afterCounts[text] ?: 0) + 1
    }
    val removed = mutableListOf<String>()
    for (text in beforeTexts) {
      val count = afterCounts[text] ?: 0
      if (count > 0) {
        afterCounts[text] = count - 1
      } else {
        removed.add(text)
      }
    }

    val beforeCounts = mutableMapOf<String, Int>()
    for (text in beforeTexts) {
      beforeCounts[text] = (beforeCounts[text] ?: 0) + 1
    }
    val added = mutableListOf<String>()
    for (text in afterTexts) {
      val count = beforeCounts[text] ?: 0
      if (count > 0) {
        beforeCounts[text] = count - 1
      } else {
        added.add(text)
      }
    }

    if (removed.isEmpty() && added.isEmpty()) return null

    val items = mutableListOf<String>()
    val limit = 3
    for (index in 0 until minOf(removed.size, limit)) {
      items.add("-${quoteForReason(removed[index])}")
    }
    if (removed.size > limit) {
      items.add("-${removed.size - limit} more")
    }
    for (index in 0 until minOf(added.size, limit)) {
      items.add("+${quoteForReason(added[index])}")
    }
    if (added.size > limit) {
      items.add("+${added.size - limit} more")
    }
    return "text changed (${items.joinToString(", ")})"
  }

  private fun extractTexts(aspects: List<Aspect>): List<String> {
    val result = mutableListOf<String>()
    for (aspect in aspects) {
      when (aspect) {
        is TextAspect -> result.add(aspect.text)
        is HintAspect -> result.add(aspect.hint)
        is TextContentAspect -> result.add(aspect.text)
        else -> Unit
      }
    }
    return result
  }

  private fun describeAffordanceDifference(before: List<Aspect>, after: List<Aspect>): String? {
    val beforeAffordances = before.filterIsInstance<AffordanceAspect>()
    val afterAffordances = after.filterIsInstance<AffordanceAspect>()
    if (beforeAffordances == afterAffordances) return null

    val byIdBefore = mutableMapOf<NodeId, AffordanceAspect>()
    for (a in beforeAffordances) {
      byIdBefore[a.nodeId] = a
    }
    val changes = LinkedHashSet<String>()
    for (a in afterAffordances) {
      val prev = byIdBefore[a.nodeId] ?: continue
      if (prev.focused != a.focused) changes.add("focus")
      if (prev.checked != a.checked || prev.indeterminate != a.indeterminate) {
        changes.add("toggle state")
      }
      if (prev.enabled != a.enabled) changes.add("enabled state")
      if (prev.actions != a.actions) changes.add("actions")
    }
    return if (changes.isNotEmpty()) {
      "affordance changed (${changes.joinToString(", ")})"
    } else if (beforeAffordances.size != afterAffordances.size) {
      "affordance count changed (${beforeAffordances.size} -> ${afterAffordances.size})"
    } else {
      null
    }
  }

  private fun quoteForReason(text: String): String {
    val singleLine = text.replace("\n", "\\n")
    val truncated = if (singleLine.length > 40) singleLine.take(37) + "..." else singleLine
    return "\"$truncated\""
  }

  /** A field to probe, with the contracts its toolkit offers. */
  private sealed class Field(val id: NodeId) {
    abstract fun isPassword(): Boolean

    /**
     * Reads the current length of the field's own text, 0 when the field shows no text. This is a
     * function rather than a cached property because the field's text is mutated during the probe
     * and read back in state B.
     */
    abstract fun textLength(): Int

    /** The text to restore the field with, or `null` if it cannot be read. */
    abstract fun originalText(): CharSequence?

    abstract fun setText(text: CharSequence): Boolean

    abstract fun sameNode(other: Field): Boolean
  }

  private class ViewField(id: NodeId, val view: View) : Field(id) {
    private fun info(): AccessibilityNodeInfo = view.createAccessibilityNodeInfo()

    private fun isEmpty(): Boolean = textLength() == 0

    override fun isPassword(): Boolean = info().isPassword

    // `TextView.getText` is the contract that holds the field's own text. The accessibility text
    // is not that text: it is the hint while the field is empty, a password field masks it, and a
    // library can change it (the field of a `TextInputLayout` holding `1` does not report a text
    // of length 1, `TextProbeTest` shows). A field that is not a `TextView` has only the
    // accessibility text, without its hint from API 26.
    override fun textLength(): Int {
      val textView = view as? TextView
      if (textView != null) return textView.text.length
      val info = info()
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && info.isShowingHintText) return 0
      return info.text?.length ?: 0
    }

    override fun originalText(): CharSequence? =
      if (isEmpty()) "" else (view as? TextView)?.text?.toString()

    override fun setText(text: CharSequence): Boolean {
      val arguments = Bundle()
      arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
      // The field's text listeners are the app's code (AppExceptions).
      return AppExceptions.app {
        view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
      }
    }

    override fun sameNode(other: Field): Boolean = other is ViewField && other.view === view
  }

  private class ComposeField(id: NodeId, val node: ComposeNode) : Field(id) {
    private fun config(): SemanticsConfiguration? =
      LayoutNodeBridge.semanticsConfiguration(node.layoutInfo)

    override fun isPassword(): Boolean = config()?.contains(SemanticsProperties.Password) == true

    override fun textLength(): Int =
      config()?.getOrNull(SemanticsProperties.EditableText)?.text?.length ?: 0

    override fun originalText(): String =
      config()?.getOrNull(SemanticsProperties.EditableText)?.text ?: ""

    override fun setText(text: CharSequence): Boolean {
      val action = config()?.getOrNull(SemanticsActions.SetText)?.action ?: return false
      // The field's value change is the app's code (AppExceptions).
      return AppExceptions.app { action.invoke(AnnotatedString(text.toString())) }
    }

    override fun sameNode(other: Field): Boolean =
      other is ComposeField && other.node.layoutInfo === node.layoutInfo
  }

  private fun fields(root: View, excluded: List<ExcludedClass>, strict: Boolean): List<Field> {
    val fields = mutableListOf<Field>()
    ScreenCapture.visitScreen(root, excluded, strict) { captured ->
      when (captured) {
        is ScreenCapture.Node.OfView ->
          if (isViewField(captured.viewNode.view)) {
            fields.add(ViewField(captured.viewNode.id, captured.viewNode.view))
          }
        is ScreenCapture.Node.OfCompose ->
          if (isComposeField(captured.composeNode)) {
            fields.add(ComposeField(captured.composeNode.id, captured.composeNode))
          }
      }
    }
    return fields
  }

  internal fun isViewField(view: View): Boolean {
    val info = view.createAccessibilityNodeInfo()
    return AccessibilityAction.ACTION_SET_TEXT in info.actionList &&
      info.isFocusable &&
      info.inputType != InputType.TYPE_NULL
  }

  internal fun isComposeField(node: ComposeNode): Boolean {
    val config = LayoutNodeBridge.semanticsConfiguration(node.layoutInfo) ?: return false
    return SemanticsActions.SetText in config && SemanticsActions.RequestFocus in config
  }
}
