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

import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Looper
import android.util.TypedValue
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.ExcludedRegionAspect
import com.google.uiverification.aspect.ExcludedRegionAspect.DeclaredBy
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.marker.Skip
import com.google.uiverification.marker.verifierSkip
import java.time.Duration
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the capture of declared exclusions: a View of a listed class or a subclass, and a View or
 * composable marked with `verifierSkip`, is recorded as an [ExcludedRegionAspect]; with [Skip.ALL]
 * nothing under it is captured, and with other categories everything is.
 *
 * Play services `MapView`, `AdView`, and `BaseAdView` are not visible to this package in the Bazel
 * build, so their default entries are checked by name only; the matching itself is checked with
 * platform classes and app subclasses of them, and with CameraX `PreviewView`. A `WebView` is laid
 * out at 0 x 0 under Robolectric, so the tests that need a visible listed View use a `SurfaceView`
 * or an app class listed by the test.
 */
@OptIn(ReportOnly::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExclusionCaptureTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun defaultListNamesTheClassesThatDrawNothingReadable() {
    assertThat(Exclusions.DEFAULT_CLASSES.map { it.className })
      .containsExactly(
        "android.webkit.WebView",
        "com.google.android.gms.maps.MapView",
        "android.view.SurfaceView",
        "android.view.TextureView",
        "androidx.camera.view.PreviewView",
        "com.google.android.gms.ads.AdView",
        "com.google.android.gms.ads.BaseAdView",
      )
    assertThat(Exclusions.DEFAULT_CLASSES.map { it.skip }.toSet()).containsExactly(Skip.ALL)
  }

  @Test
  fun listedViewIsARegionAndItsSubtreeIsNotCaptured() {
    val chart = LegacyChart(activity).apply { addView(redTextView("INSIDE CHART")) }
    show(column(redTextView("OUTSIDE"), chart))

    val result = capture(CHART)

    val region = result.aspectsOf<ExcludedRegionAspect>().single()
    assertThat(region.declaredBy).isEqualTo(DeclaredBy.CLASS)
    assertThat(region.skip).isEqualTo(Skip.ALL)
    assertThat(texts(result)).containsExactly("OUTSIDE")
    // The region's node is kept, without any other aspect, and nothing under it.
    assertThat(result.nodes.map { it.id }).contains(region.nodeId)
    assertThat(result.aspects.filter { it.nodeId == region.nodeId }).containsExactly(region)
    assertThat(result.nodes.none { it.parentId == region.nodeId }).isTrue()
  }

  @Test
  fun subclassOfAListedClassIsCovered() {
    val match = Exclusions.match(ArticleWebView(activity), Exclusions.DEFAULT_CLASSES)

    assertThat(match?.className).isEqualTo("android.webkit.WebView")
    assertThat(Exclusions.match(TextView(activity), Exclusions.DEFAULT_CLASSES)).isNull()
    // A name that only ends like a listed one is not covered: names match exactly.
    assertThat(Exclusions.match(ArticleWebView(activity), listOf(ExcludedClass("WebView"))))
      .isNull()
  }

  /** Under Robolectric a `WebView` is laid out at 0 x 0, so it is never visible nor captured. */
  @Test
  fun webViewIsNotVisibleUnderRobolectric() {
    val web = sized(ArticleWebView(activity))
    show(column(redTextView("OUTSIDE"), web))

    assertThat(web.width).isEqualTo(0)
    assertThat(capture().aspectsOf<ExcludedRegionAspect>()).isEmpty()
  }

  @Test
  fun surfacesAndCameraPreviewAreExcludedByDefault() {
    show(
      column(
        sized(SurfaceView(activity)),
        sized(AppTextureView(activity)),
        sized(PreviewView(activity)),
      )
    )

    val regions = capture().aspectsOf<ExcludedRegionAspect>().map { regionClass(it) }

    assertThat(regions)
      .containsExactly(
        "android.view.SurfaceView",
        "android.view.TextureView",
        "androidx.camera.view.PreviewView",
      )
  }

  @Test
  fun embeddedViewOfAListedClassIsARegionUnderCompose() {
    show(
      compose {
        Column {
          RedText("COMPOSE")
          AndroidView({ SurfaceView(it) }, Modifier.fixedSize())
        }
      }
    )

    val result = capture()

    val region = result.aspectsOf<ExcludedRegionAspect>().single()
    assertThat(result.nodes.single { it.id == region.nodeId }.origin)
      .isEqualTo(NodeOrigin.EMBEDDED_VIEW)
    assertThat(region.className).isEqualTo("android.view.SurfaceView")
    assertThat(texts(result)).containsExactly("COMPOSE")
  }

  @Test
  fun listCanBeReplaced() {
    val chart = LegacyChart(activity).apply { addView(redTextView("AXIS")) }
    show(column(redTextView("OUTSIDE"), chart, sized(SurfaceView(activity))))

    val none = capture(excluded = emptyList())
    val custom = capture(excluded = CHART)

    assertThat(none.aspectsOf<ExcludedRegionAspect>()).isEmpty()
    assertThat(texts(none)).containsExactly("OUTSIDE", "AXIS")
    // The custom list replaces the default one: the SurfaceView is no longer excluded.
    assertThat(custom.aspectsOf<ExcludedRegionAspect>().map { it.className })
      .containsExactly(LegacyChart::class.java.name)
    assertThat(texts(custom)).containsExactly("OUTSIDE")
  }

  @Test
  fun probeCapturesBothStatesWithTheGivenList() {
    val chart = LegacyChart(activity).apply { addView(redTextView("AXIS")) }
    show(column(EditText(activity).apply { hint = "NAME" }, chart))

    val result =
      TextProbe.capture(activity.window.decorView, excluded = CHART) {
        ScreenSettle.settle(activity.window.decorView, ::idle)
      }

    assertThat(result.aspectsOf<ExcludedRegionAspect>().map { it.className })
      .containsExactly(LegacyChart::class.java.name)
    val probed = checkNotNull(result.probed).state
    assertThat(probed.aspectsOf<ExcludedRegionAspect>()).hasSize(1)
    assertThat(probed.aspectsOf<TextAspect>().map { it.text }).doesNotContain("AXIS")
  }

  @Test
  fun traceTargetIsResolvedWithTheGivenList() {
    val chart = LegacyChart(activity).apply { addView(redTextView("AXIS")) }
    show(column(redTextView("OUTSIDE"), chart))
    val decor = activity.window.decorView
    val axis = UiTarget(text = "AXIS")

    assertThat(TargetResolver.resolve(decor, axis).resolution).isEqualTo(TargetResolution.RESOLVED)
    assertThat(TargetResolver.resolve(decor, axis, excluded = CHART).resolution)
      .isEqualTo(TargetResolution.UNRESOLVED)
    assertThat(TargetResolver.proposeTargets(decor, excluded = CHART).map { it.target.text })
      .doesNotContain("AXIS")
    val clock =
      TraceClock(
        advance = { ms -> shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)) },
        idleAtCurrentTime = ::idle,
        drivesComposeTimers = false,
        deliverWindowFocus = null,
      )
    val result =
      ActionExecutor.execute(decor, UiAction.Click(axis), clock = clock, excluded = CHART)
    assertThat(result.resolution).isEqualTo(TargetResolution.UNRESOLVED)
  }

  @Test
  fun traceTargetUnderAListedClassIsResolvedInStrictMode() {
    val chart = LegacyChart(activity).apply { addView(redTextView("AXIS")) }
    show(column(redTextView("OUTSIDE"), chart))
    val decor = activity.window.decorView
    val axis = UiTarget(text = "AXIS")

    assertThat(TargetResolver.resolve(decor, axis, excluded = CHART, strict = true).resolution)
      .isEqualTo(TargetResolution.RESOLVED)
    assertThat(
        TargetResolver.proposeTargets(decor, excluded = CHART, strict = true).map { it.target.text }
      )
      .contains("AXIS")
    val clock =
      TraceClock(
        advance = { ms -> shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)) },
        idleAtCurrentTime = ::idle,
        drivesComposeTimers = false,
        deliverWindowFocus = null,
      )
    val result =
      ActionExecutor.execute(
        decor,
        UiAction.Click(axis),
        clock = clock,
        excluded = CHART,
        strict = true,
      )
    assertThat(result.resolution).isEqualTo(TargetResolution.RESOLVED)
  }

  @Test
  fun strictProbeCapturesBothStatesInStrictMode() {
    val chart = LegacyChart(activity).apply { addView(redTextView("AXIS")) }
    show(column(EditText(activity).apply { hint = "NAME" }, chart))

    val result =
      TextProbe.capture(activity.window.decorView, excluded = CHART, strict = true) {
        ScreenSettle.settle(activity.window.decorView, ::idle)
      }

    assertThat(result.conditions.strict).isTrue()
    val probed = checkNotNull(result.probed) { "Text probe result is missing" }
    assertThat(probed.restored).isTrue()
    assertThat(probed.state.aspectsOf<TextAspect>().map { it.text }).contains("AXIS")
  }

  @Test
  fun listedClassWithStyleOnlyIsCapturedAsUsual() {
    val chart = LegacyChart(activity).apply { addView(redTextView("AXIS")) }
    show(column(redTextView("OUTSIDE"), chart))

    val result = capture(excluded = listOf(ExcludedClass(LegacyChart::class.java.name, Skip.STYLE)))

    val region = result.aspectsOf<ExcludedRegionAspect>().single()
    assertThat(region.skip).isEqualTo(Skip.STYLE)
    assertThat(texts(result)).containsExactly("OUTSIDE", "AXIS")
  }

  @Test
  fun markedViewSkipsItsSubtree() {
    val marked = column(redTextView("HIDDEN")).apply { verifierSkip() }
    show(column(redTextView("OUTSIDE"), marked))

    val result = capture()

    val region = result.aspectsOf<ExcludedRegionAspect>().single()
    assertThat(region.declaredBy).isEqualTo(DeclaredBy.MARKER)
    assertThat(texts(result)).containsExactly("OUTSIDE")
  }

  @Test
  fun classListWinsOverAMarkerOnTheSameView() {
    val chart = LegacyChart(activity).apply { verifierSkip(Skip.STYLE) }
    show(column(redTextView("OUTSIDE"), sized(chart)))

    val region = capture(CHART).aspectsOf<ExcludedRegionAspect>().single()

    assertThat(region.declaredBy).isEqualTo(DeclaredBy.CLASS)
    assertThat(region.skip).isEqualTo(Skip.ALL)
  }

  @Test
  fun markedComposableSkipsItsContentAndEmbeddedViews() {
    show(
      compose {
        Column {
          RedText("OUTSIDE")
          Box(Modifier.verifierSkip()) {
            Column {
              RedText("HIDDEN")
              AndroidView({ redTextView("HIDDEN VIEW") })
            }
          }
        }
      }
    )

    val result = capture()

    val region = result.aspectsOf<ExcludedRegionAspect>().single()
    assertThat(region.declaredBy).isEqualTo(DeclaredBy.MARKER)
    assertThat(result.nodes.single { it.id == region.nodeId }.origin).isEqualTo(NodeOrigin.COMPOSE)
    assertThat(texts(result)).containsExactly("OUTSIDE")
    assertThat(result.aspects.none { it is AffordanceAspect && it.nodeId == region.nodeId })
      .isTrue()
  }

  @Test
  fun strictCaptureCapturesEverySubtreeAndStillRecordsTheRegions() {
    val chart = LegacyChart(activity).apply { addView(redTextView("INSIDE CHART")) }
    show(
      column(redTextView("OUTSIDE"), chart, column(redTextView("MARKED")).apply { verifierSkip() })
    )

    val result = ScreenCapture.capture(activity.window.decorView, excluded = CHART, strict = true)

    assertThat(texts(result)).containsExactly("OUTSIDE", "INSIDE CHART", "MARKED")
    assertThat(result.aspectsOf<ExcludedRegionAspect>().map { it.declaredBy })
      .containsExactly(DeclaredBy.CLASS, DeclaredBy.MARKER)
      .inOrder()
    assertThat(result.conditions.strict).isTrue()
    assertThat(capture(CHART).conditions.strict).isFalse()
  }

  @Test
  fun strictCaptureEntersAMarkedComposable() {
    show(
      compose {
        Column {
          RedText("OUTSIDE")
          Box(Modifier.verifierSkip()) { RedText("HIDDEN") }
        }
      }
    )

    val result = ScreenCapture.capture(activity.window.decorView, strict = true)

    assertThat(texts(result)).containsExactly("OUTSIDE", "HIDDEN")
    assertThat(result.aspectsOf<ExcludedRegionAspect>()).hasSize(1)
  }

  @Test
  fun markedComposableWithSomeCategoriesIsCapturedAsUsual() {
    show(
      compose {
        Column {
          RedText("OUTSIDE")
          Box(Modifier.verifierSkip(Skip.GEOMETRY or Skip.CONTENT)) { RedText("INSIDE") }
        }
      }
    )

    val result = capture()

    assertThat(result.aspectsOf<ExcludedRegionAspect>().single().skip)
      .isEqualTo(Skip.GEOMETRY or Skip.CONTENT)
    assertThat(texts(result)).containsExactly("OUTSIDE", "INSIDE")
  }

  @Test
  fun regionsRoundTripThroughJson() {
    show(
      compose {
        Column {
          Box(Modifier.verifierSkip(Skip.STYLE)) { RedText("INSIDE") }
          AndroidView({ SurfaceView(it) }, Modifier.fixedSize())
        }
      }
    )
    val result = capture()

    val json = CaptureJson.write(result)

    assertThat(CaptureJson.read(json)).isEqualTo(result)
    assertThat(json).contains(""""kind":"excluded"""")
    assertThat(json).contains(""""className":"android.view.SurfaceView"""")
    assertThat(json).contains(""""skip":["STYLE"]""")
  }

  private fun regionClass(region: ExcludedRegionAspect): String? = region.className

  private fun texts(result: CaptureResult): List<String> =
    result.aspectsOf<TextAspect>().map { it.text }

  private fun capture(excluded: List<ExcludedClass> = Exclusions.DEFAULT_CLASSES): CaptureResult =
    ScreenCapture.capture(activity.window.decorView, excluded = excluded)

  private fun show(view: View) {
    activity.setContentView(view)
    assertThat(ScreenSettle.settle(activity.window.decorView, ::idle)).isTrue()
  }

  private fun column(vararg children: View): LinearLayout =
    LinearLayout(activity).apply {
      orientation = LinearLayout.VERTICAL
      for (child in children) addView(child)
    }

  private fun sized(view: View): View = view.apply {
    layoutParams = ViewGroup.LayoutParams(px(120), px(80))
  }

  private fun Modifier.fixedSize(): Modifier = size(120.dp, 80.dp)

  private fun compose(content: @Composable () -> Unit): ComposeView =
    ComposeView(activity).apply {
      layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
      setContent(content)
    }

  @Composable
  private fun RedText(text: String) {
    BasicText(text, style = TextStyle(color = Color.Red, fontSize = 16.sp))
  }

  private fun redTextView(text: String): TextView =
    TextView(activity).apply {
      this.text = text
      setTextColor(AndroidColor.RED)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
    }

  private fun px(dp: Int): Int = (dp * activity.resources.displayMetrics.density).toInt()

  private fun idle() = shadowOf(Looper.getMainLooper()).idle()

  private companion object {
    val CHART = listOf(ExcludedClass(LegacyChart::class.java.name))
  }
}

/** An app's own `WebView`, which the default entry covers through its superclass. */
class ArticleWebView(context: Context) : WebView(context)

/** An app's own `TextureView`. */
class AppTextureView(context: Context) : TextureView(context)

/** An app's own chart, which no default entry names. */
class LegacyChart(context: Context) : FrameLayout(context)
