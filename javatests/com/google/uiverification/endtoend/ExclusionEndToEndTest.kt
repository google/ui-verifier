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
import android.graphics.Color as AndroidColor
import android.util.TypedValue
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.diff.Verdict
import com.google.uiverification.marker.Skip
import com.google.uiverification.marker.verifierSkip
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Declared exclusions end to end: a `SurfaceView` (excluded by default) against `AndroidView` of
 * the same class, a `STYLE` marker on both screens with a mutant inside of each category, and a
 * marker on the migrated screen only. Each screen is a column of fixed-size boxes, the text of each
 * at its box's top left.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExclusionEndToEndTest {

  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    e2e = EndToEnd(Robolectric.buildActivity(ComponentActivity::class.java).setup().get())
  }

  @Test
  fun surfaceViewAgainstAndroidViewIsExcludedOnBothScreensAndListed() {
    e2e.assertMatched(
      legacy = { context ->
        column(context, box(context, red(context, "TITLE")), sized(context, SurfaceView(context)))
      },
      migrated = {
        Column {
          Box(Modifier.size(BOX_W.dp, BOX_H.dp)) { Red("TITLE") }
          AndroidView({ SurfaceView(it) }, Modifier.size(BOX_W.dp, BOX_H.dp))
        }
      },
      also = { result ->
        val pair = result.report.exclusions.single()
        assertWithMessage(result.summary).that(pair.skipped).isEqualTo(Skip.ALL)
        assertThat(result.summary)
          .contains("excluded (ALL): legacy class android.view.SurfaceView [")
      },
    )
  }

  @Test
  fun styleMarkerIgnoresAColorInsideAndCatchesTheTextInside() {
    val legacy = { context: Context ->
      column(
        context,
        box(context, red(context, "TITLE")),
        box(context, red(context, "INSIDE")).apply { verifierSkip(Skip.STYLE) },
      )
    }

    val recolored = e2e.diff(legacy, { MarkedColumn(Skip.STYLE, "INSIDE", Color(0xFF880000)) })
    val retexted = e2e.diff(legacy, { MarkedColumn(Skip.STYLE, "INSIDE!", Color.Red) })

    assertWithMessage(recolored.summary).that(recolored.report.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(retexted.summary).that(retexted.report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(retexted.summary)
      .that(retexted.dimensions(Verdict.UNMATCHED))
      .containsExactly("text", "right")
  }

  @Test
  fun recolorOutsideTheRegionIsCaught() {
    val result =
      e2e.diff(
        { context ->
          column(
            context,
            box(context, red(context, "TITLE")),
            box(context, red(context, "INSIDE")).apply { verifierSkip(Skip.STYLE) },
          )
        },
        { MarkedColumn(Skip.STYLE, "INSIDE", Color.Red, titleColor = Color(0xFF880000)) },
      )

    assertWithMessage(result.summary).that(result.report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(result.summary)
      .that(result.dimensions(Verdict.UNMATCHED))
      .containsExactly("color")
    assertThat(result.report.exclusions.single().honored).isTrue()
  }

  /** A candidate cannot hide content with a marker of its own: the legacy text is missing. */
  @Test
  fun markerOnTheMigratedScreenOnlyIsNotHonored() {
    val result =
      e2e.diff(
        { context ->
          column(context, box(context, red(context, "TITLE")), box(context, red(context, "INSIDE")))
        },
        { MarkedColumn(Skip.ALL, "INSIDE", Color.Red) },
      )

    assertWithMessage(result.summary).that(result.report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(result.summary)
      .that(result.dimensions(Verdict.UNMATCHED))
      .containsExactly("missing", "unpaired exclusion")
    assertThat(result.summary)
      .contains("warning: exclusion not honored (declared on one screen only): migrated marker [")
  }

  /** Symmetric: a marker declared on the legacy screen only is also rejected as UNMATCHED. */
  @Test
  fun markerOnTheLegacyScreenOnlyIsNotHonored() {
    val result =
      e2e.diff(
        { context ->
          column(
            context,
            box(context, red(context, "TITLE")),
            box(context, red(context, "INSIDE")).apply { verifierSkip(Skip.ALL) },
          )
        },
        {
          Column {
            Box(Modifier.size(BOX_W.dp, BOX_H.dp)) { Red("TITLE") }
            Box(Modifier.size(BOX_W.dp, BOX_H.dp)) { Red("INSIDE") }
          }
        },
      )

    assertWithMessage(result.summary).that(result.report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(result.summary)
      .that(result.dimensions(Verdict.UNMATCHED))
      .containsExactly("unexpected", "unpaired exclusion")
    assertThat(result.summary)
      .contains("warning: exclusion not honored (declared on one screen only): legacy marker [")
  }

  @Composable
  private fun MarkedColumn(skip: Skip, text: String, color: Color, titleColor: Color = Color.Red) {
    Column {
      Box(Modifier.size(BOX_W.dp, BOX_H.dp)) {
        BasicText("TITLE", style = TextStyle(color = titleColor, fontSize = 16.sp))
      }
      Box(Modifier.size(BOX_W.dp, BOX_H.dp).verifierSkip(skip)) {
        BasicText(text, style = TextStyle(color = color, fontSize = 16.sp))
      }
    }
  }

  @Composable
  private fun Red(text: String) {
    BasicText(text, style = TextStyle(color = Color.Red, fontSize = 16.sp))
  }

  private fun column(context: Context, vararg children: View): View =
    LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL
      for (child in children) addView(child)
    }

  private fun box(context: Context, child: View): FrameLayout =
    FrameLayout(context).apply {
      layoutParams = LinearLayout.LayoutParams(e2e.px(BOX_W), e2e.px(BOX_H))
      addView(child)
    }

  private fun sized(context: Context, view: View): View = view.apply {
    layoutParams = LinearLayout.LayoutParams(e2e.px(BOX_W), e2e.px(BOX_H))
  }

  private fun red(context: Context, text: String): TextView =
    TextView(context).apply {
      this.text = text
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  private companion object {
    const val BOX_W = 300
    const val BOX_H = 60
  }
}
