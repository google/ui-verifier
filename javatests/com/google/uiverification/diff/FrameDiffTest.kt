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
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.FrameCapture
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.SemanticsAspect
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import org.junit.Test

/**
 * Tests of [FrameDiff] report details, content-description node labels, and backward-jump fault
 * detection (1 px in Compose-to-Compose and `SemanticsAspect.progress` reversals).
 */
class FrameDiffTest {

  @Test
  fun strictMotionCheckIncludesConcreteFirstDifferenceDetails() {
    val before =
      traceWithFrames(listOf(frame(0L, text("PANEL", 400f)), frame(48L, text("PANEL", 200f))))
    val after =
      traceWithFrames(listOf(frame(0L, text("PANEL", 400f)), frame(48L, text("PANEL", 150f))))
    val ref = mapOf(PROFILE to ProfileCaptures(screen(text("PANEL", 0f)), listOf(before)))
    val cand = mapOf(PROFILE to ProfileCaptures(screen(text("PANEL", 0f)), listOf(after)))

    val report =
      EquivalenceMatcher.match(ref, cand, config = DiffConfig(frames = DiffConfig.Mode.STRICT))

    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    val motionCheck = report.checks.single { it.dimension.startsWith(EquivalenceMatcher.MOTION) }
    assertThat(motionCheck.migrated).contains("first difference at +48 ms")
    assertThat(motionCheck.migrated).contains("'PANEL'")
    assertThat(motionCheck.migrated).contains("200.0 -> 150.0 (-50)")
    val summary = FrameDiff.summary(report.motion, mode = DiffConfig.Mode.STRICT)
    assertThat(summary).contains("at +48 ms: 'PANEL' left: 200.0 -> 150.0 (-50)")
  }

  @Test
  fun semanticsDifferenceUsesContentDescriptionLabel() {
    val before =
      traceWithFrames(
        listOf(
          frame(0L, slider(0.1f), desc("Playback position"), c2c = true),
          frame(48L, slider(0.2f), desc("Playback position"), c2c = true),
        )
      )
    val after =
      traceWithFrames(
        listOf(
          frame(0L, slider(0.1f), desc("Playback position"), c2c = true),
          frame(48L, slider(0.25f), desc("Playback position"), c2c = true),
        )
      )

    val step = FrameDiff.diff(listOf(before), listOf(after)).single()
    val first = checkNotNull(step.firstDifference)
    val lines = FrameDiff.differences(first)

    assertThat(lines.joinToString()).contains("semantics 'Playback position' progress")
    assertThat(lines.joinToString()).contains("0.2 in 0.0..1.0 -> 0.25 in 0.0..1.0")
  }

  @Test
  fun onePxBackwardJumpIsFlaggedInComposeToComposeButToleratedInMigrations() {
    val smooth = listOf(10f, 20f, 25f, 30f)
    val onePxBack = listOf(10f, 20f, 19f, 30f)

    val migrationStep =
      FrameDiff.diff(
          listOf(traceWithFrames(smooth.mapIndexed { i, x -> frame(i * 48L, text("Thumb", x)) })),
          listOf(traceWithFrames(onePxBack.mapIndexed { i, x -> frame(i * 48L, text("Thumb", x)) })),
        )
        .single()
    assertThat(FrameDiff.invariantFaults(migrationStep)).isEmpty()

    val c2cStep =
      FrameDiff.diff(
          listOf(
            traceWithFrames(
              smooth.mapIndexed { i, x -> frame(i * 48L, text("Thumb", x), c2c = true) }
            )
          ),
          listOf(
            traceWithFrames(
              onePxBack.mapIndexed { i, x -> frame(i * 48L, text("Thumb", x), c2c = true) }
            )
          ),
        )
        .single()
    assertThat(FrameDiff.invariantFaults(c2cStep))
      .containsExactly("'Thumb' moves back and forth along x on the right side only")
  }

  @Test
  fun progressReversalIsFlaggedAsAMotionFault() {
    val smooth = listOf(0.10f, 0.20f, 0.25f, 0.30f)
    val overshoot = listOf(0.10f, 0.20f, 0.19f, 0.30f)
    val step =
      FrameDiff.diff(
          listOf(
            traceWithFrames(
              smooth.mapIndexed { i, p ->
                frame(i * 48L, slider(p), desc("Playback position"), c2c = true)
              }
            )
          ),
          listOf(
            traceWithFrames(
              overshoot.mapIndexed { i, p ->
                frame(i * 48L, slider(p), desc("Playback position"), c2c = true)
              }
            )
          ),
        )
        .single()

    assertThat(FrameDiff.invariantFaults(step))
      .containsExactly(
        "semantics 'Playback position' progress reverses direction on the right side only"
      )
  }

  private fun traceWithFrames(frames: List<FrameCapture>): TraceCapture {
    val settled = frames.last().capture
    return TraceCapture(
      name = "play",
      initial = settled,
      steps =
        listOf(
          StepCapture(
            action = UiAction.Click(UiTarget(text = "Play")),
            resolution = TargetResolution.RESOLVED,
            settled = settled,
            frames = frames,
          )
        ),
    )
  }

  @Test
  fun repeatedContentDescriptionsAreTrackedSeparatelyWithoutCollision() {
    fun rowIcon(id: String, top: Float) =
      ContentDescriptionAspect(
        nodeId = NodeId(id),
        bounds = PxRect(10f, top, 58f, top + 48f),
        provenance = "compose $id",
        description = "Delete",
      )
    val left =
      traceWithFrames(
        listOf(
          frame(0, rowIcon("c/1", 10f), rowIcon("c/2", 100f), c2c = true),
          frame(48, rowIcon("c/1", 20f), rowIcon("c/2", 110f), c2c = true),
          frame(96, rowIcon("c/1", 30f), rowIcon("c/2", 120f), c2c = true),
        )
      )
    // Second Delete icon reverses direction on the right side only.
    val right =
      traceWithFrames(
        listOf(
          frame(0, rowIcon("c/1", 10f), rowIcon("c/2", 100f), c2c = true),
          frame(48, rowIcon("c/1", 20f), rowIcon("c/2", 110f), c2c = true),
          frame(96, rowIcon("c/1", 30f), rowIcon("c/2", 105f), c2c = true),
        )
      )

    val step = FrameDiff.diff(listOf(left), listOf(right)).single()
    val faults = FrameDiff.invariantFaults(step)
    assertThat(faults).hasSize(1)
    assertThat(faults.single()).contains("description 'Delete' #2")
    assertThat(faults.single()).contains("moves back and forth along y")
  }

  @Test
  fun progressReversalIgnoresSubEpsilonFloatNoise() {
    val left =
      traceWithFrames(
        listOf(
          frame(0, slider(0.1f), c2c = true),
          frame(48, slider(0.5f), c2c = true),
          frame(96, slider(0.5f), c2c = true),
        )
      )
    val right =
      traceWithFrames(
        listOf(
          frame(0, slider(0.1f), c2c = true),
          frame(48, slider(0.5000001f), c2c = true),
          frame(96, slider(0.5f), c2c = true),
        )
      )

    val step = FrameDiff.diff(listOf(left), listOf(right)).single()
    assertThat(FrameDiff.invariantFaults(step)).isEmpty()
  }

  @Test
  fun removingFirstRepeatedIconDoesNotTeleportSecondIconOrCauseFalseReversal() {
    fun rowIcon(id: String, top: Float) =
      ContentDescriptionAspect(
        nodeId = NodeId(id),
        bounds = PxRect(10f, top, 58f, top + 48f),
        provenance = "compose $id",
        description = "Delete",
      )
    val left =
      traceWithFrames(
        listOf(
          frame(0, rowIcon("c/1", 50f), rowIcon("c/2", 176f), c2c = true),
          frame(48, rowIcon("c/1", 50f), rowIcon("c/2", 160f), c2c = true),
          frame(96, rowIcon("c/1", 50f), rowIcon("c/2", 144f), c2c = true),
          frame(144, rowIcon("c/1", 50f), rowIcon("c/2", 128f), c2c = true),
        )
      )
    // First Delete icon disappears at +96 ms while second Delete icon continues moving smoothly up.
    val right =
      traceWithFrames(
        listOf(
          frame(0, rowIcon("c/1", 50f), rowIcon("c/2", 176f), c2c = true),
          frame(48, rowIcon("c/1", 50f), rowIcon("c/2", 160f), c2c = true),
          frame(96, rowIcon("c/2", 144f), c2c = true),
          frame(144, rowIcon("c/2", 128f), c2c = true),
        )
      )

    val step = FrameDiff.diff(listOf(left), listOf(right)).single()
    assertThat(FrameDiff.invariantFaults(step)).isEmpty()
    val trajectories = FrameDiff.trajectories(step, limit = Int.MAX_VALUE)
    val second = trajectories.single { it.element == "description 'Delete' #2" }
    assertThat(second.migrated.map { it?.top }).containsExactly(176, 160, 144, 128).inOrder()
  }

  @Test
  fun dynamicContentDescriptionStaysOneTrajectoryAndCatchesReversal() {
    fun progressNode(leftPx: Float, pct: Int) =
      ContentDescriptionAspect(
        nodeId = NodeId("c/progress"),
        bounds = PxRect(leftPx, 100f, leftPx + 48f, 148f),
        provenance = "compose progress",
        description = "Progress $pct%",
      )
    val smooth =
      traceWithFrames(
        listOf(
          frame(0, progressNode(0f, 0), c2c = true),
          frame(48, progressNode(40f, 33), c2c = true),
          frame(96, progressNode(80f, 66), c2c = true),
          frame(144, progressNode(120f, 100), c2c = true),
        )
      )
    val reversing =
      traceWithFrames(
        listOf(
          frame(0, progressNode(0f, 0), c2c = true),
          frame(48, progressNode(40f, 33), c2c = true),
          frame(96, progressNode(30f, 66), c2c = true),
          frame(144, progressNode(120f, 100), c2c = true),
        )
      )

    val matchedStep = FrameDiff.diff(listOf(smooth), listOf(smooth)).single()
    val matchedTrajectories = FrameDiff.trajectories(matchedStep, limit = Int.MAX_VALUE)
    assertThat(matchedTrajectories).hasSize(1)
    assertThat(matchedTrajectories.single().legacy.map { it?.left })
      .containsExactly(0, 40, 80, 120)
      .inOrder()
    assertThat(FrameDiff.invariantFaults(matchedStep)).isEmpty()

    val mutantStep = FrameDiff.diff(listOf(smooth), listOf(reversing)).single()
    val mutantTrajectories = FrameDiff.trajectories(mutantStep, limit = Int.MAX_VALUE)
    assertThat(mutantTrajectories).hasSize(1)
    assertThat(FrameDiff.invariantFaults(mutantStep))
      .containsExactly(
        "description 'Progress 0%' moves back and forth along x on the right side only"
      )
  }

  @Test
  fun wrappedNodeWithDifferentNodeIdStillPairsAcrossSides() {
    fun icon(id: String, leftPx: Float) =
      ContentDescriptionAspect(
        nodeId = NodeId(id),
        bounds = PxRect(leftPx, 100f, leftPx + 48f, 148f),
        provenance = "compose $id",
        description = "Avatar",
      )
    // Both sides bounce intentionally (spring overshoot), but the right side wraps both the text
    // and the icon in an extra Box, changing their NodeIds. They must still pair so no false
    // one-sided reversal fault is emitted.
    val bouncyXs = listOf(0f, 60f, 130f, 115f, 120f)
    val left =
      traceWithFrames(
        bouncyXs.mapIndexed { i, x ->
          frame(i * 48L, text("PANEL", x, id = "c/0/1"), icon("c/0/2", x), c2c = true)
        }
      )
    val rightWrapped =
      traceWithFrames(
        bouncyXs.mapIndexed { i, x ->
          frame(i * 48L, text("PANEL", x, id = "c/0/0/1"), icon("c/0/0/2", x), c2c = true)
        }
      )

    val step = FrameDiff.diff(listOf(left), listOf(rightWrapped)).single()
    assertThat(FrameDiff.invariantFaults(step)).isEmpty()
    val trajectories = FrameDiff.trajectories(step, limit = Int.MAX_VALUE)
    assertThat(trajectories.map { it.element }).containsExactly("'PANEL'", "description 'Avatar'")
  }

  private fun frame(offsetMs: Long, vararg aspects: Aspect, c2c: Boolean = false): FrameCapture =
    FrameCapture(offsetMs, screen(*aspects, c2c = c2c))

  private fun screen(vararg aspects: Aspect, c2c: Boolean = false): CaptureResult {
    val state = ScreenState(aspects = aspects.toList())
    return CaptureResult(
      density = 2f,
      conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
      state = state,
      probed = ProbedState(state, emptyList(), null, restored = true),
      comparison = if (c2c) Comparison.COMPOSE_TO_COMPOSE else null,
    )
  }

  private fun text(value: String, left: Float, id: String = "c/$value"): TextAspect =
    TextAspect(
      nodeId = NodeId(id),
      bounds = PxRect(left, 100f, left + 80f, 140f),
      provenance = "compose $value",
      text = value,
      firstBaseline = 130f,
      lastBaseline = 130f,
      lineCount = 1,
      style =
        TextStyle(
          color = Argb(0xFF000000.toInt()),
          fontSize = 28f,
          fontWeight = 400,
          italic = false,
        ),
    )

  private fun slider(current: Float): SemanticsAspect =
    SemanticsAspect(
      nodeId = NodeId("c/slider"),
      bounds = PxRect(20f, 200f, 340f, 248f),
      provenance = "compose slider",
      progress = SemanticsAspect.ProgressRange(current, 0f, 1f, steps = 0),
      actions = listOf("SetProgress"),
    )

  private fun desc(label: String): ContentDescriptionAspect =
    ContentDescriptionAspect(
      nodeId = NodeId("c/slider"),
      bounds = PxRect(20f, 200f, 340f, 248f),
      provenance = "compose slider",
      description = label,
    )

  private companion object {
    val PROFILE = DisplayProfile.PHONE_COMPACT
  }
}
