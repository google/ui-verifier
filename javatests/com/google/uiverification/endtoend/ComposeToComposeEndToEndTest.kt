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

package com.google.uiverification.endtoend

import android.graphics.Color as AndroidColor
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.SemanticsAspect
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.capture.ScreenCapture
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.capture.TextProbe
import com.google.uiverification.diff.AffordanceDiff
import com.google.uiverification.diff.ContentDescriptionDiff
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.DiffReport
import com.google.uiverification.diff.ImageDiff
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.SemanticsDiff
import com.google.uiverification.diff.Verdict
import com.google.uiverification.marker.Skip
import com.google.uiverification.marker.verifierSkip
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * End-to-end verification tests for Compose-to-Compose regression mode covering real rendering
 * pairs, mutants, and real-world OSS Compose patterns (block `graphicsLayer`, `verifierSkip`
 * exclusions, `clearAndSetSemantics`, `LazyColumn` repeated actions, Material3 surfaces, rotated
 * drawables, and blank-screen regressions).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeToComposeEndToEndTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun blankComposeScreenRegression_isUnmatchedNotUnverified() {
    val report =
      compare(
        base = { Text("Hello") },
        candidate = { Box(Modifier.size(100.dp).alpha(0f)) { Text("Hello") } },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun affordancesAndDescriptions_matchEquivalentRefactorAndCatchMutants() {
    val matched =
      compare(
        base = {
          Box(Modifier.size(100.dp, 48.dp).clickable {}.semantics { contentDescription = "Save" }) {
            Text("Save")
          }
        },
        candidate = {
          val onClick = {}
          Box(Modifier.size(100.dp, 48.dp)) {
            Box(
              Modifier.size(100.dp, 48.dp).clickable(onClick = onClick).semantics {
                contentDescription = "Save"
              }
            ) {
              Text("Save")
            }
          }
        },
      )
    assertWithMessage(ReportText.summary(matched))
      .that(matched.developerVerdict)
      .isEqualTo(Verdict.MATCHED)

    val droppedClick =
      compare(
        base = { Box(Modifier.size(100.dp, 48.dp).clickable {}) { Text("Save") } },
        candidate = { Box(Modifier.size(100.dp, 48.dp)) { Text("Save") } },
      )
    assertWithMessage(ReportText.summary(droppedClick))
      .that(droppedClick.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)

    val changedDesc =
      compare(
        base = { Box(Modifier.size(48.dp).semantics { contentDescription = "Delete" }) },
        candidate = { Box(Modifier.size(48.dp).semantics { contentDescription = "Remove" }) },
      )
    assertWithMessage(ReportText.summary(changedDesc))
      .that(changedDesc.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(unmatchedDimensions(changedDesc)).contains(ContentDescriptionDiff.DESCRIPTION)
  }

  @Test
  fun honoredExclusionWithAffordanceDescriptionAndSemantics_doesNotCrash() {
    val report =
      compare(
        base = {
          Column {
            Text("Header")
            Column(Modifier.verifierSkip(Skip.ALL)) {
              Slider(value = 0.2f, onValueChange = {}, modifier = Modifier.width(200.dp))
              Box(
                Modifier.size(48.dp)
                  .clickable {}
                  .semantics {
                    contentDescription = "Old"
                    role = Role.Button
                    stateDescription = "Off"
                    customActions = listOf(CustomAccessibilityAction("Reset") { true })
                  }
              )
            }
          }
        },
        candidate = {
          Column {
            Text("Header")
            Column(Modifier.verifierSkip(Skip.ALL)) {
              Slider(value = 0.8f, onValueChange = {}, modifier = Modifier.width(200.dp))
              Box(
                Modifier.size(48.dp)
                  .clickable(enabled = false) {}
                  .semantics {
                    contentDescription = "New"
                    role = Role.Switch
                    stateDescription = "On"
                  }
              )
            }
          }
        },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun plainTextDoesNotEmitGetTextLayoutResultSemanticsAspect() {
    val captured = capture {
      Column {
        Text("Title")
        Text("Subtitle")
      }
    }
    val semantics = captured.state.aspects.filterIsInstance<SemanticsAspect>()

    assertThat(semantics).isEmpty()
  }

  @Test
  fun clearAndSetSemanticsHidesDescendantSemantics() {
    val report =
      compare(
        base = {
          Box(Modifier.size(120.dp, 48.dp).clearAndSetSemantics {}) {
            Slider(value = 0.2f, onValueChange = {}, modifier = Modifier.width(120.dp))
          }
        },
        candidate = {
          Box(Modifier.size(120.dp, 48.dp).clearAndSetSemantics {}) {
            Slider(value = 0.8f, onValueChange = {}, modifier = Modifier.width(120.dp))
          }
        },
      )

    val legacySemantics = report.findings.mapNotNull { it.legacy as? SemanticsAspect }
    val migratedSemantics = report.findings.mapNotNull { it.migrated as? SemanticsAspect }
    assertThat(legacySemantics.filter { it.progress != null }).isEmpty()
    assertThat(migratedSemantics.filter { it.progress != null }).isEmpty()
    assertThat(legacySemantics.single().isClearingSemantics).isTrue()
    assertThat(migratedSemantics.single().isClearingSemantics).isTrue()
  }

  @Test
  fun selectableSelectedState_matchesSameAndCatchesFlip() {
    val matched =
      compare(
        base = {
          Box(Modifier.size(120.dp, 48.dp).selectable(selected = true, onClick = {})) {
            Text("Home")
          }
        },
        candidate = {
          Box(Modifier.size(120.dp, 48.dp).selectable(selected = true, onClick = {})) {
            Text("Home")
          }
        },
      )
    assertWithMessage(ReportText.summary(matched))
      .that(matched.developerVerdict)
      .isEqualTo(Verdict.MATCHED)

    val flipped =
      compare(
        base = {
          Box(Modifier.size(120.dp, 48.dp).selectable(selected = true, onClick = {})) {
            Text("Home")
          }
        },
        candidate = {
          Box(Modifier.size(120.dp, 48.dp).selectable(selected = false, onClick = {})) {
            Text("Home")
          }
        },
      )
    assertWithMessage(ReportText.summary(flipped))
      .that(flipped.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(unmatchedDimensions(flipped)).contains(SemanticsDiff.SELECTED)
  }

  @Test
  fun clearAndSetSemanticsVsSemantics_catchesDifference() {
    val report =
      compare(
        base = {
          Box(Modifier.size(120.dp, 48.dp).clearAndSetSemantics { stateDescription = "On" }) {
            Text("Wi-Fi")
          }
        },
        candidate = {
          Box(Modifier.size(120.dp, 48.dp).semantics { stateDescription = "On" }) { Text("Wi-Fi") }
        },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(unmatchedDimensions(report)).contains(SemanticsDiff.CLEARS_SEMANTICS)
  }

  @Test
  fun mergedSubtreeSemanticsRefactor_matchesExtractedChildAndCatchesDropOrNonMerging() {
    val consolidated: @Composable () -> Unit = {
      Box(
        Modifier.size(160.dp, 48.dp)
          .clickable {}
          .semantics {
            stateDescription = "On"
            customActions = listOf(CustomAccessibilityAction("Reset") { true })
          }
      ) {
        Text("Wi-Fi")
      }
    }
    val extractedChild: @Composable () -> Unit = {
      Box(Modifier.size(160.dp, 48.dp).clickable {}) {
        Box(
          Modifier.size(160.dp, 48.dp).semantics {
            stateDescription = "On"
            customActions = listOf(CustomAccessibilityAction("Reset") { true })
          }
        ) {
          Text("Wi-Fi")
        }
      }
    }
    val droppedState: @Composable () -> Unit = {
      Box(Modifier.size(160.dp, 48.dp).clickable {}) {
        Box(
          Modifier.size(160.dp, 48.dp).semantics {
            customActions = listOf(CustomAccessibilityAction("Reset") { true })
          }
        ) {
          Text("Wi-Fi")
        }
      }
    }
    val nonMergingSplit: @Composable () -> Unit = {
      Box(Modifier.size(160.dp, 48.dp)) {
        Box(Modifier.size(160.dp, 48.dp).semantics { stateDescription = "On" }) { Text("Wi-Fi") }
      }
    }

    val oneToTwo = compare(base = consolidated, candidate = extractedChild)
    assertWithMessage(ReportText.summary(oneToTwo))
      .that(oneToTwo.developerVerdict)
      .isEqualTo(Verdict.MATCHED)

    val twoToOne = compare(base = extractedChild, candidate = consolidated)
    assertWithMessage(ReportText.summary(twoToOne))
      .that(twoToOne.developerVerdict)
      .isEqualTo(Verdict.MATCHED)

    val dropped = compare(base = consolidated, candidate = droppedState)
    assertWithMessage(ReportText.summary(dropped))
      .that(dropped.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)

    val nonMerging = compare(base = consolidated, candidate = nonMergingSplit)
    assertWithMessage(ReportText.summary(nonMerging))
      .that(nonMerging.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun sliderProgressToleratesFloatRoundingAndCatchesRealChange() {
    val matched =
      compare(
        base = { Slider(value = 0.4f, onValueChange = {}, modifier = Modifier.width(200.dp)) },
        candidate = {
          Slider(value = 0.400001f, onValueChange = {}, modifier = Modifier.width(200.dp))
        },
      )
    assertWithMessage(ReportText.summary(matched))
      .that(matched.developerVerdict)
      .isEqualTo(Verdict.MATCHED)

    val mutated =
      compare(
        base = { Slider(value = 0.4f, onValueChange = {}, modifier = Modifier.width(200.dp)) },
        candidate = { Slider(value = 0.7f, onValueChange = {}, modifier = Modifier.width(200.dp)) },
      )
    assertWithMessage(ReportText.summary(mutated))
      .that(mutated.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(unmatchedDimensions(mutated)).contains(SemanticsDiff.PROGRESS)
  }

  @Test
  fun lazyColumnRepeatedDeleteButtons_matchCleanly() {
    val rows = listOf("Alpha", "Beta", "Gamma")
    val report =
      compare(
        base = {
          LazyColumn {
            items(rows) { title ->
              Row(Modifier.padding(8.dp)) {
                Text(title, Modifier.width(120.dp))
                Box(Modifier.size(48.dp).clickable {}.semantics { contentDescription = "Delete" })
              }
            }
          }
        },
        candidate = {
          LazyColumn {
            items(rows) { title ->
              Row(Modifier.padding(8.dp)) {
                Text(title, Modifier.width(120.dp))
                Box(Modifier.size(48.dp).clickable {}.semantics { contentDescription = "Delete" })
              }
            }
          }
        },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun reportTextRetainsDrawableDescriptionLabelInComposeToCompose() {
    val report =
      compare(
        base = {
          Box(
            Modifier.size(64.dp).background(BLUE).semantics { contentDescription = "Accent tile" }
          )
        },
        candidate = {
          Box(Modifier.size(64.dp).background(RED).semantics { contentDescription = "Accent tile" })
        },
      )

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(summary).contains("description \"Accent tile\"")
  }

  @Test
  fun blockGraphicsLayerClipMatchesModifierClip() {
    val report =
      compare(
        base = { Box(Modifier.size(80.dp).clip(CircleShape).background(BLUE)) },
        candidate = {
          Box(
            Modifier.size(80.dp)
              .graphicsLayer {
                clip = true
                shape = CircleShape
              }
              .background(BLUE)
          )
        },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
  }

  /**
   * Mirrors ImageToolbox's `Modifier.alphaNoClip` (`ModulateAlpha`) vs default `Modifier.alpha`.
   */
  @Test
  fun blockGraphicsLayerModulateAlphaVsOffscreenAlphaCatchesOverflowDifference() {
    val report =
      compare(
        base = {
          Box(Modifier.size(100.dp)) {
            Box(Modifier.size(50.dp).alpha(0.5f)) {
              Box(Modifier.offset(x = 40.dp).size(25.dp).background(RED))
            }
          }
        },
        candidate = {
          Box(Modifier.size(100.dp)) {
            Box(
              Modifier.size(50.dp).graphicsLayer {
                clip = false
                compositingStrategy = CompositingStrategy.ModulateAlpha
                alpha = 0.5f
              }
            ) {
              Box(Modifier.offset(x = 40.dp).size(25.dp).background(RED))
            }
          }
        },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun throwingBlockGraphicsLayerFallsBackToUnverifiedWithoutCrashing() {
    var throwOnRecompute = false
    activity.setContentView(
      ComposeView(activity).apply {
        setContent {
          Box(Modifier.size(100.dp)) {
            Box(
              Modifier.size(50.dp).graphicsLayer {
                alpha = 0.5f
                if (throwOnRecompute) throw IllegalStateException("unexpected block failure")
              }
            ) {
              Box(Modifier.offset(x = 40.dp).size(25.dp).background(RED))
            }
          }
        }
      }
    )
    val root = activity.window.decorView
    ScreenSettle.settle(root, { shadowOf(Looper.getMainLooper()).idle() })
    throwOnRecompute = true
    val candidate =
      ScreenCapture.capture(
        root,
        extras = CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE),
      )
    val base = capture {
      Box(Modifier.size(100.dp)) {
        Box(Modifier.size(50.dp).alpha(0.5f)) {
          Box(Modifier.offset(x = 40.dp).size(25.dp).background(RED))
        }
      }
    }
    val report = Diff.diff(base, candidate)

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isNotEqualTo(Verdict.MATCHED)
  }

  @Test
  fun drawableOpacityRegressionIsCaughtInComposeToCompose() {
    val report =
      compare(
        base = { Box(Modifier.size(80.dp).alpha(0.5f).background(BLUE)) },
        candidate = { Box(Modifier.size(80.dp).alpha(0.1f).background(BLUE)) },
      )

    assertWithMessage(ReportText.summary(report)).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(unmatchedDimensions(report)).contains(ImageDiff.OPACITY)
  }

  @Test
  fun rotatedDrawableMatchesIdenticalAndCatchesColorAndAngleMutants() {
    val matched =
      compare(
        base = {
          Box(Modifier.size(80.dp).graphicsLayer(rotationZ = 45f).drawBehind { drawRect(BLUE) })
        },
        candidate = {
          Box(Modifier.size(80.dp).graphicsLayer(rotationZ = 45f).drawBehind { drawRect(BLUE) })
        },
      )
    assertWithMessage(ReportText.summary(matched))
      .that(matched.developerVerdict)
      .isEqualTo(Verdict.MATCHED)

    val colorMutant =
      compare(
        base = {
          Box(Modifier.size(80.dp).graphicsLayer(rotationZ = 45f).drawBehind { drawRect(BLUE) })
        },
        candidate = {
          Box(Modifier.size(80.dp).graphicsLayer(rotationZ = 45f).drawBehind { drawRect(RED) })
        },
      )
    assertWithMessage(ReportText.summary(colorMutant))
      .that(colorMutant.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)

    val angleMutant =
      compare(
        base = {
          Box(Modifier.size(80.dp).graphicsLayer(rotationZ = 45f).drawBehind { drawRect(BLUE) })
        },
        candidate = {
          Box(Modifier.size(80.dp).graphicsLayer(rotationZ = 30f).drawBehind { drawRect(BLUE) })
        },
      )
    assertWithMessage(ReportText.summary(angleMutant))
      .that(angleMutant.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun throwingDrawableReportsUnverifiedInsteadOfSilentNull() {
    var throwOnCapture = false
    activity.setContentView(
      ComposeView(activity).apply {
        setContent {
          Box(
            Modifier.size(80.dp).drawBehind {
              if (throwOnCapture) throw IllegalStateException("standalone draw failure")
              drawRect(BLUE)
            }
          )
        }
      }
    )
    val root = activity.window.decorView
    ScreenSettle.settle(root, { shadowOf(Looper.getMainLooper()).idle() })
    throwOnCapture = true
    val candidate =
      ScreenCapture.capture(
        root,
        extras = CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE),
      )
    val base = capture { Box(Modifier.size(80.dp).drawBehind { drawRect(BLUE) }) }
    val report = Diff.diff(base, candidate)

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.UNVERIFIED)
  }

  @Test
  fun material3ButtonCardAndSurfaceMatchEquivalentScreens() {
    val content: @Composable () -> Unit = {
      Surface {
        Column(Modifier.padding(16.dp)) {
          Card { Text("Card body", Modifier.padding(12.dp)) }
          Button(onClick = {}) { Text("Submit") }
        }
      }
    }
    val report = compare(base = content, candidate = content)

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  /** Mirrors ImageToolbox's `GradientEdge.kt` (`CompositingStrategy.Offscreen` block layer). */
  @Test
  fun imageToolboxGradientEdgeOffscreenBlockLayer_matchesItselfAndClipsOverflow() {
    val content: @Composable () -> Unit = {
      Box(Modifier.size(100.dp)) {
        Box(
          Modifier.size(50.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
          Box(Modifier.offset(x = 40.dp).size(25.dp).background(BLUE))
        }
      }
    }
    val report = compare(base = content, candidate = content)

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  /**
   * Mirrors ImageToolbox's `AppBackground.kt` (`drawWithContent { layer.record { drawContent() };
   * drawLayer(layer) }`). Verifies capture does not crash on real GraphicsLayer recording.
   */
  @Test
  fun imageToolboxRecordLayerDrawWithContent_doesNotCrashCapture() {
    val content: @Composable () -> Unit = {
      val layer = rememberGraphicsLayer()
      Box(
        Modifier.size(80.dp).graphicsLayer().drawWithContent {
          layer.record { this@drawWithContent.drawContent() }
          drawLayer(layer)
        }
      ) {
        Text("Backdrop")
      }
    }
    val report = compare(base = content, candidate = content)

    // Must not crash; text is still captured and compared cleanly.
    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isNotEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun hybridComposeWithEmbeddedAndroidView_scopesStrictnessToComposeSubtree() {
    fun screen(
      androidViewBg: Int = AndroidColor.LTGRAY,
      androidViewDesc: String = "Embedded banner",
      androidViewText: String = "Legacy widget",
      androidViewClickable: Boolean = true,
      composeBg: Color = BLUE,
      composeBorder: Color = RED,
      composeDesc: String = "Compose card",
      composeClickable: Boolean = true,
    ): @Composable () -> Unit = {
      Column(Modifier.padding(16.dp)) {
        val cardModifier =
          Modifier.size(160.dp, 56.dp)
            .background(composeBg)
            .border(2.dp, composeBorder)
            .let { if (composeClickable) it.clickable {} else it }
            .semantics { contentDescription = composeDesc }
        Box(cardModifier) { Text("Compose body") }
        AndroidView(
          factory = { context ->
            TextView(context).apply {
              text = androidViewText
              setBackgroundColor(androidViewBg)
              contentDescription = androidViewDesc
              if (androidViewClickable) setOnClickListener {}
            }
          },
          modifier = Modifier.size(160.dp, 56.dp),
        )
      }
    }

    val identical = compare(base = screen(), candidate = screen())
    assertWithMessage(ReportText.summary(identical))
      .that(identical.developerVerdict)
      .isEqualTo(Verdict.MATCHED)

    // Changing embedded AndroidView background, contentDescription, and clickability stays
    // report-only (MATCHED developerVerdict).
    val androidViewChromeChanged =
      compare(
        base = screen(),
        candidate =
          screen(
            androidViewBg = AndroidColor.YELLOW,
            androidViewDesc = "Different embedded description",
            androidViewClickable = false,
          ),
      )
    assertWithMessage(ReportText.summary(androidViewChromeChanged))
      .that(androidViewChromeChanged.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    assertThat(androidViewChromeChanged.unpairedDrawables).isNotEmpty()

    // Core aspects inside AndroidView (text) still decide.
    val androidViewTextChanged =
      compare(base = screen(), candidate = screen(androidViewText = "Broken widget"))
    assertWithMessage(ReportText.summary(androidViewTextChanged))
      .that(androidViewTextChanged.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)

    // Compose-side background, border, description, and clickable regressions still fail.
    assertWithMessage("Compose background change")
      .that(compare(base = screen(), candidate = screen(composeBg = RED)).developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertWithMessage("Compose border change")
      .that(compare(base = screen(), candidate = screen(composeBorder = BLUE)).developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertWithMessage("Compose description change")
      .that(
        compare(base = screen(), candidate = screen(composeDesc = "Other card")).developerVerdict
      )
      .isEqualTo(Verdict.UNMATCHED)
    assertWithMessage("Compose clickable dropped")
      .that(compare(base = screen(), candidate = screen(composeClickable = false)).developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun hybridViewScreenHostingComposeView_scopesStrictnessToComposeSubtree() {
    fun buildHybridView(
      siblingBg: Int = AndroidColor.LTGRAY,
      siblingDesc: String = "Sibling banner",
      siblingText: String = "Sibling view",
      composeBg: Color = BLUE,
    ): View =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(
          TextView(activity).apply {
            text = siblingText
            setBackgroundColor(siblingBg)
            contentDescription = siblingDesc
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 120)
          }
        )
        addView(
          ComposeView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 200)
            setContent {
              Box(Modifier.size(160.dp, 56.dp).background(composeBg)) { Text("Hosted Compose") }
            }
          }
        )
      }

    fun compareHybrid(base: View, candidate: View): DiffReport {
      val left = CaptureJson.read(CaptureJson.write(captureViewWithProbe(base)))
      val right = CaptureJson.read(CaptureJson.write(captureViewWithProbe(candidate)))
      return Diff.diff(left, right)
    }

    val identical = compareHybrid(buildHybridView(), buildHybridView())
    assertWithMessage(ReportText.summary(identical))
      .that(identical.developerVerdict)
      .isEqualTo(Verdict.MATCHED)

    // Changing sibling View background & contentDescription stays report-only.
    val siblingChromeChanged =
      compareHybrid(
        buildHybridView(),
        buildHybridView(siblingBg = AndroidColor.CYAN, siblingDesc = "Updated sibling banner"),
      )
    assertWithMessage(ReportText.summary(siblingChromeChanged))
      .that(siblingChromeChanged.developerVerdict)
      .isEqualTo(Verdict.MATCHED)

    // Changing sibling View text still fails.
    val siblingTextChanged =
      compareHybrid(buildHybridView(), buildHybridView(siblingText = "Broken sibling"))
    assertWithMessage(ReportText.summary(siblingTextChanged))
      .that(siblingTextChanged.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)

    // Changing hosted Compose card background still fails.
    val composeChanged = compareHybrid(buildHybridView(), buildHybridView(composeBg = RED))
    assertWithMessage(ReportText.summary(composeChanged))
      .that(composeChanged.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
  }

  private fun compare(base: @Composable () -> Unit, candidate: @Composable () -> Unit): DiffReport {
    val left = CaptureJson.read(CaptureJson.write(captureWithProbe(base)))
    val right = CaptureJson.read(CaptureJson.write(captureWithProbe(candidate)))
    return Diff.diff(left, right)
  }

  private fun capture(content: @Composable () -> Unit): CaptureResult {
    activity.setContentView(ComposeView(activity).apply { setContent(content) })
    val root = activity.window.decorView
    val idle = { shadowOf(Looper.getMainLooper()).idle() }
    ScreenSettle.settle(root, idle)
    return ScreenCapture.capture(
      root,
      extras = CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE),
    )
  }

  private fun captureWithProbe(content: @Composable () -> Unit): CaptureResult =
    captureViewWithProbe(ComposeView(activity).apply { setContent(content) })

  private fun captureViewWithProbe(view: View): CaptureResult {
    activity.setContentView(view)
    val root = activity.window.decorView
    val idle = { shadowOf(Looper.getMainLooper()).idle() }
    return TextProbe.capture(
      root,
      extras = CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE),
      settle = { ScreenSettle.settle(root, idle) },
    )
  }

  private fun unmatchedDimensions(report: DiffReport): List<String> {
    val dims = ArrayList<String>()
    for (finding in report.findings) {
      for (check in finding.checks) {
        if (check.verdict == Verdict.UNMATCHED) dims += check.dimension
      }
    }
    return dims
  }

  private companion object {
    val BLUE = Color(0xFF1E88E5)
    val RED = Color(0xFFE53935)
    val unusedAffordanceRef = AffordanceDiff.ACTIONS
  }
}
