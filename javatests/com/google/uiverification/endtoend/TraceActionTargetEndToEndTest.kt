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

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color as AndroidColor
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.ActionKind
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.ScreenAnalysis
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.Verdict
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A click whose target matches several elements that a finger can touch names the one that takes
 * the click, on both toolkits and in the explorer (docs/diff.md, "Interaction traces"). The scene
 * is a row of an allow list: a decorative image, a domain, and an overflow image that opens the
 * row's menu. `UiTarget(hasImage = true, within = domain)` matches both images; only the overflow
 * takes a click.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceActionTargetEndToEndTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val harness = TraceHarness(rule)

  @Before
  fun setUp() {
    harness.setUp()
  }

  @After
  fun tearDown() {
    harness.tearDown()
  }

  /**
   * The overflow opens the menu on both toolkits. Mutants: a migrated overflow that opens nothing
   * is a difference; a migrated image that takes a click too leaves the target ambiguous.
   */
  @Test
  fun imageTargetInARow_clicksTheOneImageThatTakesTheClick_andMutantsAreCaught() {
    val actions = listOf(UiAction.Click(MENU))

    val report = harness.runAndDiff("menu", actions, { viewRow(it) }, { composeRow(it) })
    val silent =
      harness.runAndDiff("menu", actions, { viewRow(it) }, { composeRow(it, opens = false) })
    val clickableImage =
      harness.runAndDiff(
        "menu",
        actions,
        { viewRow(it) },
        { composeRow(it, clickableImage = true) },
      )

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.stop).isNull()
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    val menu = report.steps.single().checks.single { it.dimension == "menu" }
    assertWithMessage(summary).that(menu.legacy).isEqualTo("open")

    val silentSummary = ReportText.summary(silent)
    assertWithMessage(silentSummary).that(silent.verdict).isEqualTo(Verdict.UNMATCHED)
    val silentMenu = silent.steps.single().checks.single { it.dimension == "menu" }
    assertWithMessage(silentSummary).that(silentMenu.verdict).isEqualTo(Verdict.UNMATCHED)

    val ambiguousSummary = ReportText.summary(clickableImage)
    assertWithMessage(ambiguousSummary).that(clickableImage.verdict).isEqualTo(Verdict.UNVERIFIED)
    val target = clickableImage.steps.single().checks.single()
    assertWithMessage(ambiguousSummary).that(target.dimension).isEqualTo(TraceDiff.ACTION_TARGET)
    assertWithMessage(ambiguousSummary)
      .that(target.migrated)
      .isEqualTo(TargetResolution.AMBIGUOUS.name.lowercase())
  }

  /**
   * The overflow opens the menu, and the menu's [DELETE] deletes. In the mutant whose star takes a
   * click too, the migrated overflow click is ambiguous and not run, so the migrated [DELETE] is
   * not there. That loss follows from the step that did not run: it is reported, report-only, and
   * the trace is unverified, not unmatched. The equivalent pair matches.
   */
  @Test
  fun aStepAfterAMigratedStepThatDidNotRun_isReportOnly() {
    val actions = listOf(UiAction.Click(MENU), UiAction.Click(UiTarget(text = DELETE)))

    val report = harness.runAndDiff("delete", actions, { viewRow(it) }, { composeRow(it) })
    val mutant =
      harness.runAndDiff(
        "delete",
        actions,
        { viewRow(it) },
        { composeRow(it, clickableImage = true) },
      )

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    val deleted = report.steps[1].checks.single { it.dimension == "deleted" }
    assertWithMessage(summary).that(deleted.legacy).isEqualTo("true")

    val mutantSummary = ReportText.summary(mutant)
    assertWithMessage(mutantSummary).that(mutant.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertWithMessage(mutantSummary)
      .that(mutant.steps[0].checks.single().migrated)
      .isEqualTo(TargetResolution.AMBIGUOUS.name.lowercase())
    val lost = mutant.steps[1]
    assertWithMessage(mutantSummary).that(lost.afterUnrunStep).isEqualTo(0)
    assertWithMessage(mutantSummary).that(lost.comparedVerdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(mutantSummary)
      .that(lost.checks.single().migrated)
      .isEqualTo(TargetResolution.UNRESOLVED.name.lowercase())
  }

  /**
   * A heading and a button draw the same text. The explorer names the button by its text alone,
   * without an index, because only the button takes a click; the trace runner resolves that target
   * to the button on both toolkits.
   */
  @Test
  fun explorer_namesTheMatchThatTakesTheClick_withoutAnIndex_andBothToolkitsRunIt() {
    val opened = harness.run("open", emptyList()) { viewHeadingAndButton(it) }
    val offered = ScreenAnalysis(opened.initial).actions().filter { it.kind == ActionKind.CLICK }

    val click = offered.single().action
    assertWithMessage(offered.toString())
      .that(click)
      .isEqualTo(UiAction.Click(UiTarget(text = ARCHIVE)))

    val report =
      harness.runAndDiff(
        "archive",
        listOf(click),
        { viewHeadingAndButton(it) },
        { composeHeadingAndButton(it) },
      )
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    val archived = report.steps.single().checks.single { it.dimension == "archived" }
    assertWithMessage(summary).that(archived.legacy).isEqualTo("true")
  }

  /**
   * A row: a red star, the domain, and a red heart (the overflow) that opens the menu, which shows
   * [DELETE] at the end of the row; [DELETE] deletes the row's entry.
   */
  private fun viewRow(activity: ComponentActivity): TraceScenario {
    var open = false
    var deleted = false
    val delete =
      harness.text(activity, DELETE).apply {
        visibility = View.GONE
        setOnClickListener { deleted = true }
      }
    val row =
      LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        addView(icon(activity, R.drawable.ic_star))
        addView(harness.text(activity, DOMAIN))
        addView(
          icon(activity, R.drawable.ic_heart).apply {
            contentDescription = MORE
            setOnClickListener {
              open = true
              delete.visibility = View.VISIBLE
            }
          }
        )
        addView(delete)
      }
    return TraceScenario(
      root = harness.mountView(activity, row),
      stateProbe = { probes(open, deleted) },
    )
  }

  /**
   * The same row in Compose; [opens] makes the overflow open the menu, and [clickableImage] gives
   * the star a click of its own.
   */
  private fun composeRow(
    activity: ComponentActivity,
    opens: Boolean = true,
    clickableImage: Boolean = false,
  ): TraceScenario {
    var open = false
    var deleted = false
    val root =
      harness.mountCompose(activity) {
        var shown by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
          val star = if (clickableImage) Modifier.clickable {} else Modifier
          Icon(painterResource(R.drawable.ic_star), null, star.size(24.dp), tint = Color.Red)
          Text(DOMAIN, style = harness.redStyle)
          Box(
            Modifier.size(24.dp).clickable {
              if (opens) {
                open = true
                shown = true
              }
            }
          ) {
            Icon(painterResource(R.drawable.ic_heart), MORE, tint = Color.Red)
          }
          if (shown) {
            Text(DELETE, Modifier.clickable { deleted = true }, style = harness.redStyle)
          }
        }
      }
    return TraceScenario(root = root, stateProbe = { probes(open, deleted) })
  }

  private fun probes(open: Boolean, deleted: Boolean): List<Fact> =
    listOf(Fact("menu", if (open) "open" else "closed"), Fact("deleted", deleted.toString()))

  /** A heading and a button below it that draw [ARCHIVE]; the button archives. */
  private fun viewHeadingAndButton(activity: ComponentActivity): TraceScenario {
    var archived = false
    val column =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        addView(harness.text(activity, ARCHIVE))
        addView(
          harness.text(activity, ARCHIVE).apply {
            setPadding(0, harness.px(activity, 24), 0, 0)
            setOnClickListener { archived = true }
          }
        )
      }
    return TraceScenario(
      root = harness.mountView(activity, column),
      stateProbe = { listOf(Fact("archived", archived.toString())) },
    )
  }

  private fun composeHeadingAndButton(activity: ComponentActivity): TraceScenario {
    var archived = false
    val root =
      harness.mountCompose(activity) {
        Column {
          Text(ARCHIVE, style = harness.redStyle)
          Text(
            ARCHIVE,
            style = harness.redStyle,
            modifier = Modifier.clickable { archived = true }.padding(top = 24.dp),
          )
        }
      }
    return TraceScenario(
      root = root,
      stateProbe = { listOf(Fact("archived", archived.toString())) },
    )
  }

  /** A 24 dp red [drawable]. */
  private fun icon(context: Context, drawable: Int): View =
    ImageView(context).apply {
      setImageResource(drawable)
      imageTintList = ColorStateList.valueOf(AndroidColor.RED)
      layoutParams = LinearLayout.LayoutParams(harness.px(context, 24), harness.px(context, 24))
    }

  private companion object {
    const val DOMAIN = "alpha.example.com"
    const val MORE = "More options"
    const val ARCHIVE = "Archive"
    const val DELETE = "Delete"
    val MENU = UiTarget(hasImage = true, within = UiTarget(text = DOMAIN))
  }
}
