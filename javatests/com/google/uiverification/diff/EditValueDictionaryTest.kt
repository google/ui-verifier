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

import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.AffordanceAspect.InputConstraint
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.CaptureWindow
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class EditValueDictionaryTest {

  @Test
  fun canonicalEntriesContainAllRequiredClasses() {
    val tags = EditValueDictionary.CANONICAL_ENTRIES.map { it.tag }
    assertThat(tags)
      .containsAtLeast(
        "empty",
        "valid",
        "special",
        "spaces",
        "short",
        "digits",
        "unicode",
        "email",
        "long",
      )

    assertThat(EditValueDictionary.tagFor("")).isEqualTo("empty")
    assertThat(EditValueDictionary.tagFor("Alice123")).isEqualTo("valid")
    assertThat(EditValueDictionary.tagFor("!@#$")).isEqualTo("special")
    assertThat(EditValueDictionary.tagFor("   ")).isEqualTo("spaces")
    assertThat(EditValueDictionary.tagFor("a")).isEqualTo("short")
    assertThat(EditValueDictionary.tagFor("1234567890")).isEqualTo("digits")
    assertThat(EditValueDictionary.tagFor("こんにちは")).isEqualTo("unicode")
    assertThat(EditValueDictionary.tagFor("alice@example.com")).isEqualTo("email")
    assertThat(EditValueDictionary.tagFor("custom_val")).isEqualTo("custom")
  }

  @Test
  fun actionKindClassifiesEditValuesCorrectly() {
    val target = UiTarget(hint = "Username")
    assertThat(ActionKind.of(UiAction.SetText(target, ""))).isEqualTo(ActionKind.SET_TEXT_EMPTY)
    assertThat(ActionKind.of(UiAction.SetText(target, "Alice123")))
      .isEqualTo(ActionKind.SET_TEXT_VALID)
    assertThat(ActionKind.of(UiAction.SetText(target, "!@#$")))
      .isEqualTo(ActionKind.SET_TEXT_SPECIAL)
    assertThat(ActionKind.of(UiAction.SetText(target, "   "))).isEqualTo(ActionKind.SET_TEXT_SPACES)
    assertThat(ActionKind.of(UiAction.SetText(target, "a"))).isEqualTo(ActionKind.SET_TEXT_SHORT)
    assertThat(ActionKind.of(UiAction.SetText(target, "1234567890")))
      .isEqualTo(ActionKind.SET_TEXT_DIGITS)
    assertThat(ActionKind.of(UiAction.SetText(target, "こんにちは")))
      .isEqualTo(ActionKind.SET_TEXT_UNICODE)
    assertThat(ActionKind.of(UiAction.SetText(target, "alice@example.com")))
      .isEqualTo(ActionKind.SET_TEXT_EMAIL)
    assertThat(ActionKind.of(UiAction.SetText(target, "custom_string")))
      .isEqualTo(ActionKind.SET_TEXT_CUSTOM)
  }

  @Test
  fun actionsOffersDictionaryValuesWhenProvided() {
    val screen = makeScreenWithField()
    val analysis = ScreenAnalysis(screen)

    // Default without editValues only offers empty and valid
    val defaultOffered = analysis.actions()
    val defaultKinds = defaultOffered.map { it.kind }
    assertThat(defaultKinds).contains(ActionKind.SET_TEXT_EMPTY)
    assertThat(defaultKinds).contains(ActionKind.SET_TEXT_VALID)
    assertThat(defaultKinds).doesNotContain(ActionKind.SET_TEXT_SPECIAL)

    // With candidate values, offers special/spaces/etc
    val fullOffered =
      analysis.actions(editValues = { EditValueDictionary.DEFAULT_VALUES + listOf("custom_seed") })
    val fullKinds = fullOffered.map { it.kind }
    assertThat(fullKinds).contains(ActionKind.SET_TEXT_EMPTY)
    assertThat(fullKinds).contains(ActionKind.SET_TEXT_VALID)
    assertThat(fullKinds).contains(ActionKind.SET_TEXT_SPECIAL)
    assertThat(fullKinds).contains(ActionKind.SET_TEXT_SPACES)
    assertThat(fullKinds).contains(ActionKind.SET_TEXT_CUSTOM)
  }

  @Test
  fun everySeamValueHasItsOwnClass() {
    val analysis = ScreenAnalysis(makeScreenWithField())
    val offered = analysis.actions(editValues = { listOf("", "invalid##user", "admin@corp") })
    val sets = offered.filter { it.action is UiAction.SetText }

    assertThat(sets.map { (it.action as UiAction.SetText).text })
      .containsExactly("", "invalid##user", "admin@corp")
      .inOrder()
    assertThat(sets.map { it.cls }.toSet()).hasSize(3)
    for (a in sets) {
      assertThat(a.field).isEqualTo("{\"hint\": \"Username\"}")
    }
    assertThat(sets[1].cls).startsWith("{\"hint\": \"Username\"} set_text:custom:")
  }

  @Test
  fun everySetTextKindTargetsTheFieldByHint() {
    // Every set-text kind, not only empty and valid, names the field by its hint.
    val analysis = ScreenAnalysis(makeScreenWithField())
    val field = analysis.order.first { it.editable }
    for (kind in ActionKind.entries) {
      if (!kind.isSetText) continue
      assertThat(analysis.nameFor(field, kind)).isEqualTo(UiTarget(hint = "Username"))
    }
    // Coverage maps a set-text step of any non-empty value onto the field's edit class.
    assertThat(analysis.classifyStep(UiAction.SetText(UiTarget(hint = "Username"), "!@#$")))
      .isEqualTo("{\"hint\": \"Username\"} set_text:valid")
    assertThat(analysis.classifyStep(UiAction.SetText(UiTarget(hint = "Username"), "")))
      .isEqualTo("{\"hint\": \"Username\"} set_text:empty")
  }

  @Test
  fun forField_typesAOneCharacterValueTwiceIntoAPasswordFieldOnly() {
    assertThat(EditValueDictionary.forField("a", password = true)).isEqualTo("aa")
    assertThat(EditValueDictionary.forField("a", password = false)).isEqualTo("a")
    assertThat(EditValueDictionary.forField("", password = true)).isEqualTo("")
    assertThat(EditValueDictionary.forField("Alice123", password = true)).isEqualTo("Alice123")
    // One code point outside the basic plane is one character too.
    assertThat(EditValueDictionary.forField("\uD83D\uDE00", password = true))
      .isEqualTo("\uD83D\uDE00\uD83D\uDE00")
  }

  @Test
  fun actionsNeverSetOneCharacterIntoAPasswordField() {
    val plain = ScreenAnalysis(makeScreenWithField())
    val password = ScreenAnalysis(makeScreenWithField(password = true))
    val values = { _: String -> EditValueDictionary.DEFAULT_VALUES }

    fun typed(analysis: ScreenAnalysis): List<String> =
      analysis.actions(editValues = values).mapNotNull { (it.action as? UiAction.SetText)?.text }

    assertThat(typed(plain)).contains(EditValueDictionary.SHORT)
    assertThat(typed(password)).doesNotContain(EditValueDictionary.SHORT)
    assertThat(typed(password)).contains("aa")
    assertThat(typed(password)).contains(EditValueDictionary.VALID)
  }

  @Test
  fun constraintValues_areConciseAndTailoredToInputConstraint() {
    assertThat(EditValueDictionary.constraintValues(null)).isEmpty()
    assertThat(EditValueDictionary.constraintValues(InputConstraint.NUMBER)).containsExactly("-1.5a")
    assertThat(EditValueDictionary.constraintValues(InputConstraint.NUMBER_SIGNED))
      .containsExactly("--5", "1-5.a")
      .inOrder()
    assertThat(EditValueDictionary.constraintValues(InputConstraint.NUMBER_DECIMAL))
      .containsExactly("1..5", "-1,5a")
      .inOrder()
    assertThat(EditValueDictionary.constraintValues(InputConstraint.NUMBER_SIGNED_DECIMAL))
      .containsExactly("a1,5..2", "1-5", "--5")
      .inOrder()
    assertThat(EditValueDictionary.constraintValues(InputConstraint.PHONE)).containsExactly("z15")
  }

  @Test
  fun inputConstraint_roundTripsThroughCaptureJsonAndScreenAnalysis() {
    val constrained = makeScreenWithField(inputConstraint = InputConstraint.NUMBER_SIGNED_DECIMAL)
    val roundTripped = CaptureJson.read(CaptureJson.write(constrained))
    val aff = roundTripped.state.aspects.filterIsInstance<AffordanceAspect>().single()
    assertThat(aff.inputConstraint).isEqualTo(InputConstraint.NUMBER_SIGNED_DECIMAL)
    val analysis = ScreenAnalysis(roundTripped)
    assertThat(analysis.inputConstraintOf("{\"hint\": \"Username\"}"))
      .isEqualTo(InputConstraint.NUMBER_SIGNED_DECIMAL)

    val unconstrained = makeScreenWithField(inputConstraint = null)
    val unconstrainedJson = CaptureJson.write(unconstrained)
    assertThat(unconstrainedJson).doesNotContain("inputConstraint")
    assertThat(ScreenAnalysis(CaptureJson.read(unconstrainedJson)).inputConstraintOf("{\"hint\": \"Username\"}"))
      .isNull()
  }

  private fun makeScreenWithField(
    password: Boolean = false,
    inputConstraint: InputConstraint? = null,
  ): CaptureResult {
    val window = CaptureWindow(0, PxRect(0f, 0f, 400f, 800f), null, null)
    val rootId = NodeId("0")
    val containerId = NodeId("0/1")
    val fieldId = NodeId("0/1/0")
    val nodes =
      listOf(
        CaptureNode(rootId, null, PxRect(0f, 0f, 400f, 800f)),
        CaptureNode(containerId, rootId, PxRect(10f, 10f, 300f, 60f)),
        CaptureNode(fieldId, containerId, PxRect(10f, 10f, 300f, 60f)),
      )
    val aspects =
      listOf(
        HintAspect(containerId, PxRect(10f, 10f, 300f, 60f), "p", "Username", 1, 30f, 30f, null),
        AffordanceAspect(
          fieldId,
          PxRect(10f, 10f, 300f, 60f),
          "aff",
          setOf(AffordanceAspect.Action.CLICK, AffordanceAspect.Action.EDIT),
          enabled = true,
          checked = null,
          focused = true,
          password = password,
          inputConstraint = inputConstraint,
        ),
      )
    return CaptureResult(
      density = 1f,
      conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
      state = ScreenState(aspects = aspects, nodes = nodes, windows = listOf(window)),
    )
  }
}
