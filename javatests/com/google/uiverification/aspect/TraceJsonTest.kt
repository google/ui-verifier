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

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class TraceJsonTest {

  private val fingerprint = ImageFingerprint("f00f".repeat(18) + "0000".repeat(18))
  private val rect = PxRect(0f, 0f, 100f, 40f)
  private val conditions =
    CaptureConditions(
      screenWidthDp = 400,
      screenHeightDp = 800,
      fontScale = 1f,
      layoutDirection = CaptureConditions.LayoutDirection.LTR,
      night = false,
    )
  private val capture =
    CaptureResult(
      2f,
      conditions,
      listOf(
        TextAspect(
          NodeId("0/1"),
          rect,
          "view 0/1",
          text = "Rome",
          lineCount = 1,
          firstBaseline = 20f,
          lastBaseline = 20f,
          style = null,
        )
      ),
    )

  @Test
  fun roundTripsEveryUiActionAndStepCapture() {
    val nestedTarget =
      UiTarget(
        text = "Delete",
        contentDescription = "Remove item",
        hint = "Search",
        imageFingerprint = fingerprint,
        hasImage = true,
        checkable = false,
        editable = false,
        scrollable = false,
        index = 2,
        within = UiTarget(text = "Row 1"),
      )
    val steps =
      listOf(
        StepCapture(
          action = UiAction.Click(nestedTarget, Anchor.END),
          resolution = TargetResolution.RESOLVED,
          delivery = TouchDelivery(windowIndex = 1, inside = false, x = 120.5f, y = 48f),
          settled = capture,
          sideEffects = listOf(Fact("started_activity[0]", "Intent(action=VIEW)")),
          stateProbes = listOf(Fact("count", "1")),
        ),
        StepCapture(
          action = UiAction.LongClick(UiTarget(text = "Row 1")),
          resolution = TargetResolution.RESOLVED,
          delivery = TouchDelivery(windowIndex = 0, inside = true, x = 0f, y = 1599.75f),
          exception = "java.lang.IllegalStateException: no row",
        ),
        StepCapture(
          action = UiAction.Toggle(UiTarget(checkable = true)),
          resolution = TargetResolution.AMBIGUOUS,
        ),
        StepCapture(
          action = UiAction.Click(UiTarget(text = "Read the terms", link = "terms")),
          resolution = TargetResolution.RESOLVED,
          linkIsLink = false,
        ),
        StepCapture(
          action = UiAction.SetText(UiTarget(editable = true, hint = "Search"), "Rome"),
          resolution = TargetResolution.RESOLVED,
          settled = capture,
          startMs = 7_200_203L,
          settledMs = 7_201_083L,
        ),
        StepCapture(
          action = UiAction.PerformImeAction(UiTarget(editable = true, index = 0)),
          resolution = TargetResolution.RESOLVED,
        ),
        StepCapture(
          action = UiAction.Swipe(UiTarget(scrollable = true), SwipeDirection.UP),
          resolution = TargetResolution.RESOLVED,
          held = capture,
          settled = capture,
        ),
        StepCapture(
          action = UiAction.Swipe(UiTarget(scrollable = true), SwipeDirection.DOWN),
          resolution = TargetResolution.RESOLVED,
          heldNote = "the screen did not settle during the held gesture",
          settled = capture,
        ),
        StepCapture(
          action =
            UiAction.Drag(
              UiTarget(hasImage = true),
              DragSpec(dxDp = -48.5f, dyDp = 12.25f, from = Anchor.START),
            ),
          resolution = TargetResolution.UNRESOLVED,
          unverifiedReason = "the screen did not settle",
        ),
        StepCapture(action = UiAction.PressBack, resolution = TargetResolution.RESOLVED),
        StepCapture(action = UiAction.PressBack, resolution = TargetResolution.NOT_RUN),
        StepCapture(
          action = UiAction.Interrupt(120L, UiAction.Click(UiTarget(text = "Toggle"))),
          resolution = TargetResolution.RESOLVED,
          settled = capture,
        ),
      )
    val trace =
      TraceCapture(
        name = "full_trace",
        initial = capture,
        initialSideEffects = listOf(Fact("toast.latest", "Welcome")),
        initialStateProbes = listOf(Fact("query", "")),
        steps = steps,
      )

    val json = TraceJson.write(trace)

    assertThat(TraceJson.read(json)).isEqualTo(trace)
  }

  @Test
  fun interruptRejectsInvalidDelayAndNesting() {
    assertThrows(IllegalArgumentException::class.java) {
      UiAction.Interrupt(-1L, UiAction.PressBack)
    }
    assertThrows(IllegalArgumentException::class.java) {
      UiAction.Interrupt(UiAction.Interrupt.MAX_AFTER_MS + 1L, UiAction.PressBack)
    }
    assertThrows(IllegalArgumentException::class.java) {
      UiAction.Interrupt(10L, UiAction.Interrupt(10L, UiAction.PressBack))
    }
  }

  @Test
  fun stepClockIsOptionalAndOldFilesReadWithoutIt() {
    val step = StepCapture(action = UiAction.PressBack, resolution = TargetResolution.RESOLVED)
    val json = TraceJson.write(TraceCapture("t", capture, steps = listOf(step)))

    assertThat(json).doesNotContain("startMs")
    assertThat(json).doesNotContain("settledMs")
    val read = TraceJson.read(json).steps.single()
    assertThat(read.startMs).isNull()
    assertThat(read.settledMs).isNull()
  }

  @Test
  fun imeVisibleRoundTripsAndIsLeftOutWhenNull() {
    val open =
      StepCapture(
        action = UiAction.Click(UiTarget(editable = true)),
        resolution = TargetResolution.RESOLVED,
        settled = capture,
        imeVisible = true,
      )
    val closed = open.copy(imeVisible = false)
    val absent = open.copy(imeVisible = null)

    assertThat(
        TraceJson.read(TraceJson.write(TraceCapture("t", capture, steps = listOf(open, closed))))
          .steps
          .map { it.imeVisible }
      )
      .containsExactly(true, false)
      .inOrder()
    val withoutIme = TraceJson.write(TraceCapture("t", capture, steps = listOf(absent)))
    assertThat(withoutIme).doesNotContain("imeVisible")
    assertThat(TraceJson.read(withoutIme).steps.single().imeVisible).isNull()
  }

  @Test
  fun openingExceptionRoundTripsAndIsLeftOutWhenTheScreenOpened() {
    val notRun = StepCapture(action = UiAction.PressBack, resolution = TargetResolution.NOT_RUN)
    val crashed =
      TraceCapture(
        "t",
        capture,
        steps = listOf(notRun),
        openingException = "java.lang.IllegalArgumentException: key",
      )

    assertThat(TraceJson.read(TraceJson.write(crashed))).isEqualTo(crashed)
    // A trace whose screen opened is written as before the field existed, and such a file reads
    // without it.
    val opened = TraceJson.write(crashed.copy(openingException = null))
    assertThat(opened).doesNotContain("openingException")
    assertThat(TraceJson.read(opened).openingException).isNull()
  }

  @Test
  fun screenshotPathsRoundTripAndAreLeftOutWhenNotTaken() {
    val shot =
      StepCapture(
        action = UiAction.PressBack,
        resolution = TargetResolution.RESOLVED,
        settled = capture,
        screenshot = "screenshots/t/0.png",
      )
    val trace =
      TraceCapture(
        "t",
        capture,
        steps = listOf(shot),
        initialScreenshot = "screenshots/t/initial.png",
      )

    val read = TraceJson.read(TraceJson.write(trace))

    assertThat(read.initialScreenshot).isEqualTo("screenshots/t/initial.png")
    assertThat(read.steps.single().screenshot).isEqualTo("screenshots/t/0.png")
    // A capture without screenshots is written as before they existed.
    val none =
      TraceJson.write(TraceCapture("t", capture, steps = listOf(shot.copy(screenshot = null))))
    assertThat(none).doesNotContain("screenshot")
    assertThat(none).doesNotContain("Screenshot")
    assertThat(TraceJson.read(none).initialScreenshot).isNull()
  }

  @Test
  fun framesRoundTripAndAreLeftOutWhenNotSampled() {
    val step =
      StepCapture(
        action = UiAction.PressBack,
        resolution = TargetResolution.RESOLVED,
        settled = capture,
        frames =
          listOf(FrameCapture(0L, capture, "screenshots/t/0_f00.png"), FrameCapture(48L, capture)),
      )

    val read = TraceJson.read(TraceJson.write(TraceCapture("t", capture, steps = listOf(step))))

    assertThat(read.steps.single().frames).isEqualTo(step.frames)
    val none =
      TraceJson.write(TraceCapture("t", capture, steps = listOf(step.copy(frames = emptyList()))))
    assertThat(none).doesNotContain("frames")
    assertThat(TraceJson.read(none).steps.single().frames).isEmpty()
  }

  @Test
  fun writesOptionalTargetFieldsOnlyWhenSet() {
    val json = TraceJson.targetToJson(UiTarget(text = "Save")).toString()

    assertThat(json).isEqualTo("""{"text":"Save"}""")
    assertThat(TraceJson.targetFromJson(TraceJson.targetToJson(UiTarget(text = "Save"))).index)
      .isNull()
  }

  @Test
  fun dragOriginIsWrittenOnlyWhenNotTheTargetAndReadBack() {
    val onTarget = UiAction.Drag(UiTarget(text = "1"), DragSpec(dyDp = 40f, from = Anchor.END))
    val onRow =
      UiAction.Drag(
        UiTarget(text = "1"),
        DragSpec(dyDp = 40f, origin = DragOrigin.CONTAINER, fx = 0.93f),
      )

    val targetJson = TraceJson.actionToJson(onTarget).toString()
    val rowJson = TraceJson.actionToJson(onRow).toString()

    // Files written before the origin existed read as drags on the target.
    assertThat(targetJson).doesNotContain("origin")
    assertThat(rowJson).contains(""""origin":"CONTAINER"""")
    assertThat(rowJson).contains(""""fx":0.93""")
    val byRows =
      UiAction.Drag(UiTarget(text = "1"), DragSpec(origin = DragOrigin.CONTAINER, dyRows = 1.25f))
    assertThat(TraceJson.actionFromJson(TraceJson.actionToJson(byRows))).isEqualTo(byRows)
    assertThrows(IllegalArgumentException::class.java) { DragSpec(dyDp = 10f, dyRows = 1f) }
    assertThat(TraceJson.actionFromJson(TraceJson.actionToJson(onTarget))).isEqualTo(onTarget)
    assertThat(TraceJson.actionFromJson(TraceJson.actionToJson(onRow))).isEqualTo(onRow)
    val swipe = UiAction.Swipe(UiTarget(text = "1"), SwipeDirection.END, DragOrigin.CONTAINER)
    assertThat(TraceJson.actionFromJson(TraceJson.actionToJson(swipe))).isEqualTo(swipe)
    assertThat(TraceJson.actionToJson(UiAction.Swipe(UiTarget(text = "1"))).toString())
      .doesNotContain("origin")
    assertThrows(IllegalArgumentException::class.java) { DragSpec(fx = 0.5f) }
  }

  /**
   * A tap or long press at a point of the row (a gesture probe) keeps it; others read as before.
   */
  @Test
  fun touchPointInTheRowIsWrittenOnlyWhenSetAndReadBack() {
    val target = UiTarget(text = "Alpha")
    val click = UiAction.Click(target, fx = 0.88f)
    val longClick = UiAction.LongClick(target, 0.88f)

    assertThat(TraceJson.actionToJson(UiAction.Click(target)).toString())
      .isEqualTo("""{"kind":"click","target":{"text":"Alpha"},"anchor":"CENTER"}""")
    assertThat(TraceJson.actionToJson(UiAction.LongClick(target)).toString())
      .isEqualTo("""{"kind":"longClick","target":{"text":"Alpha"}}""")
    assertThat(TraceJson.actionToJson(click).toString()).contains(""""fx":0.88""")
    assertThat(TraceJson.actionFromJson(TraceJson.actionToJson(click))).isEqualTo(click)
    assertThat(TraceJson.actionFromJson(TraceJson.actionToJson(longClick))).isEqualTo(longClick)
    assertThrows(IllegalArgumentException::class.java) { UiAction.Click(target, fx = 1.5f) }
  }

  @Test
  fun rejectsEmptyTargetAndInvalidValues() {
    assertThrows(IllegalArgumentException::class.java) { UiTarget() }
    assertThrows(IllegalArgumentException::class.java) { UiTarget(text = "OK", index = -1) }
    assertThrows(IllegalArgumentException::class.java) { UiTarget(hasImage = true, link = "OK") }
    assertThrows(IllegalArgumentException::class.java) { UiTarget(text = "Read", link = "terms") }
    assertThrows(IllegalArgumentException::class.java) { UiTarget(text = "Read", link = "") }
    assertThrows(IllegalArgumentException::class.java) { TouchDelivery(-1, true, 0f, 0f) }
    assertThrows(IllegalArgumentException::class.java) { TouchDelivery(0, true, Float.NaN, 0f) }
    assertThrows(IllegalArgumentException::class.java) { DragSpec(dxDp = Float.NaN) }
    assertThrows(IllegalArgumentException::class.java) { Fact("", "v") }
    assertThrows(IllegalArgumentException::class.java) { TraceCapture("", capture) }
  }

  @Test
  fun rejectsMalformedJsonAndUnsupportedVersion() {
    assertThrows(IllegalArgumentException::class.java) { TraceJson.read("{bad") }
    val valid = TraceJson.write(TraceCapture("t", capture))
    val badVersion = valid.replace(""""version":1""", """"version":2""")
    assertThrows(IllegalArgumentException::class.java) { TraceJson.read(badVersion) }
    val badAction =
      TraceJson.write(
          TraceCapture(
            "t",
            capture,
            steps = listOf(StepCapture(UiAction.PressBack, TargetResolution.RESOLVED)),
          )
        )
        .replace(""""kind":"pressBack"""", """"kind":"doubleTap"""")
    assertThrows(IllegalArgumentException::class.java) { TraceJson.read(badAction) }
  }

  @Test
  fun intentRecordDescribesEveryFieldInAStableOrder() {
    val record =
      IntentRecord(
        action = "android.intent.action.SEND",
        data = "content://notes/1",
        type = "text/plain",
        packageName = "com.example.mail",
        component = "com.example.mail/.Compose",
        categories = setOf("b", "a"),
        flags = 0x10000000,
        extras = linkedMapOf("z" to "int:1", "a" to "string:hi"),
        clipDataUris = listOf("content://notes/1", "content://notes/2"),
        selector = IntentRecord(action = "android.intent.action.MAIN"),
      )

    assertThat(record.describe())
      .isEqualTo(
        "Intent(action=android.intent.action.SEND, data=content://notes/1, type=text/plain, " +
          "package=com.example.mail, component=com.example.mail/.Compose, categories=[a, b], " +
          "flags=0x10000000, extras={a=string:hi, z=int:1}, " +
          "clipData=[content://notes/1, content://notes/2], " +
          "selector=Intent(action=android.intent.action.MAIN))"
      )
    assertThat(record.copy(extras = linkedMapOf("a" to "string:hi", "z" to "int:1")).describe())
      .isEqualTo(record.describe())
    assertThat(IntentRecord().describe()).isEqualTo("Intent()")
  }

  @Test
  fun intentRecordDescriptionChangesWithEachRecordedField() {
    val base = IntentRecord(action = "android.intent.action.VIEW")
    val variants =
      listOf(
        base.copy(flags = 0x00008000),
        base.copy(packageName = "com.example"),
        base.copy(component = "com.example/.Main"),
        base.copy(selector = IntentRecord(action = "android.intent.action.MAIN")),
        base.copy(clipDataUris = listOf("content://a")),
        base.copy(extras = mapOf("android.intent.extra.TITLE" to "string:report.pdf")),
      )

    for (variant in variants) {
      assertThat(variant.describe()).isNotEqualTo(base.describe())
    }
  }

  @Test
  fun tracePrefixCheckDetectsAndPrunesDuplicatePrefixes() {
    val clickItem = UiAction.Click(UiTarget(text = "Item 1"))
    val swipeNext = UiAction.Swipe(UiTarget(scrollable = true), SwipeDirection.START)
    val longClickItem = UiAction.LongClick(UiTarget(text = "Item 1"))

    val tracesWithPrefix =
      listOf(listOf(clickItem), listOf(clickItem, swipeNext), listOf(clickItem, longClickItem))

    assertThat(TracePrefixCheck.findDuplicatePrefix(tracesWithPrefix)).isEqualTo(Pair(0, 1))
    assertThat(TracePrefixCheck.pruneDuplicatePrefixes(tracesWithPrefix))
      .containsExactly(listOf(clickItem, swipeNext), listOf(clickItem, longClickItem))
      .inOrder()
    assertThat(
        TracePrefixCheck.findDuplicatePrefix(
          TracePrefixCheck.pruneDuplicatePrefixes(tracesWithPrefix)
        )
      )
      .isNull()
  }

  @Test
  fun tracePrefixCheckDeduplicatesIdenticalTracesKeepingFirst() {
    val a = listOf(UiAction.Click(UiTarget(text = "A")))
    val b = listOf(UiAction.Click(UiTarget(text = "B")))

    assertThat(TracePrefixCheck.findDuplicatePrefix(listOf(a, b, a))).isEqualTo(Pair(2, 0))
    assertThat(TracePrefixCheck.pruneDuplicatePrefixes(listOf(a, b, a)))
      .containsExactly(a, b)
      .inOrder()
  }

  @Test
  fun tracePrefixCheckScopesPruningByKey() {
    val fill = UiAction.SetText(UiTarget(hint = "Username"), "alice")
    val submit = UiAction.Click(UiTarget(text = "Log in"))
    val traces = listOf(listOf(fill), listOf(fill), listOf(fill, submit), listOf(fill, submit))
    val keys = listOf(null, "caseA", "caseA", "caseB")

    // Index 1 ("caseA" prefix) is covered by index 2 ("caseA" full trace); index 0 (unseeded) and
    // index 3 ("caseB" with a distinct seed) are kept.
    assertThat(TracePrefixCheck.findDuplicatePrefix(traces, keys)).isEqualTo(Pair(1, 2))
    assertThat(TracePrefixCheck.unprunedIndices(traces, keys)).containsExactly(0, 2, 3).inOrder()
    assertThat(TracePrefixCheck.pruneDuplicatePrefixes(traces, keys))
      .containsExactly(listOf(fill), listOf(fill, submit), listOf(fill, submit))
      .inOrder()
    assertThrows(IllegalArgumentException::class.java) {
      TracePrefixCheck.unprunedIndices(traces, listOf("onlyOne"))
    }
  }
}
