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

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.compose.ComposeTraversal
import com.google.uiverification.capture.compose.LayoutNodeBridge
import com.google.uiverification.capture.view.ViewCapture
import com.google.uiverification.capture.view.ViewNode
import com.google.uiverification.capture.view.ViewTraversal
import com.google.uiverification.testing.TestMainLooper
import kotlin.math.abs
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the capture of whole screens that mix Views and Compose: every node is captured once, with
 * unique ids in one tree, and what the capture reports as visible is what is drawn (red ink in a
 * hardware rendering of the window).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenCaptureTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun composeTextIsCapturedUnderItsHost() {
    show(compose { RedText("HELLO") })

    val result = capture()

    val text = result.aspectsOf<TextAspect>().single()
    assertThat(text.text).isEqualTo("HELLO")
    assertTree(result)
    assertThat(ancestors(result, text.nodeId)).contains(host().id)
  }

  @Test
  fun viewsAroundAndInsideComposeAreCapturedOnce() {
    lateinit var embedded: TextView
    val column =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(redTextView("TOOLBAR"))
        addView(
          compose {
            Column {
              RedText("COMPOSE")
              AndroidView({ redTextView("EMBEDDED").also { embedded = it } })
            }
          }
        )
      }
    show(column)

    val result = capture()

    assertThat(result.aspectsOf<TextAspect>().map { it.text })
      .containsExactly("TOOLBAR", "COMPOSE", "EMBEDDED")
      .inOrder()
    assertTree(result)
    // The embedded View is the child of the Compose node that places it.
    val placing =
      ComposeTraversal.visibleNodes(host()).single {
        LayoutNodeBridge.interopView(it.layoutInfo) === embedded
      }
    val embeddedText = result.aspectsOf<TextAspect>().single { it.text == "EMBEDDED" }
    assertThat(parentOf(result, embeddedText.nodeId)).isEqualTo(placing.id)
    // Compose's own Views between the host and the embedded View are not nodes.
    val viewTreeIds = ViewTraversal.visibleNodes(activity.window.decorView).map { it.id }
    val underHost = viewTreeIds.filter { it.value.startsWith(host().id.value + "/") }
    assertThat(underHost).isNotEmpty()
    assertThat(result.nodes.map { it.id }).containsNoneIn(underHost)
  }

  /**
   * Compose inside a View that Compose embeds: the inner host's Compose nodes and the View it
   * embeds in turn are each captured once, under the outer Compose node that places them, and the
   * outer Compose clip cuts them. The captured texts are the red ink drawn, one band of rows each.
   */
  @Test
  fun composeInsideAnEmbeddedViewIsCapturedOnceUnderItsPlacingNode() {
    show(
      compose {
        Column {
          RedText("OUTER")
          Box(Modifier.size(200.dp, 60.dp).clipToBounds()) {
            AndroidView(
              { context ->
                ComposeView(context).apply {
                  setContent {
                    Column {
                      RedText("INNER")
                      AndroidView({ redTextView("DEEP") })
                      Spacer(Modifier.height(60.dp))
                      RedText("CUT")
                    }
                  }
                }
              },
              // Taller than the clip, so that only Compose, not the View tree, cuts off "CUT".
              Modifier.wrapContentHeight(Alignment.Top, unbounded = true).height(120.dp),
            )
          }
        }
      }
    )

    val result = capture()

    assertThat(result.aspectsOf<TextAspect>().map { it.text })
      .containsExactly("OUTER", "INNER", "DEEP")
      .inOrder()
    assertTree(result)
    val outerHost = hosts().first()
    val placing =
      ComposeTraversal.visibleNodes(outerHost).single {
        LayoutNodeBridge.interopView(it.layoutInfo) != null
      }
    for (text in listOf("INNER", "DEEP")) {
      val aspect = result.aspectsOf<TextAspect>().single { it.text == text }
      assertThat(ancestors(result, aspect.nodeId)).contains(placing.id)
    }
    // One band of red rows per drawn text, so no ink of "CUT" is drawn; each text's baseline is
    // the bottom of its band, since the texts have no descenders.
    val bands = redInkBands()
    assertThat(bands).hasSize(3)
    for ((index, aspect) in result.aspectsOf<TextAspect>().withIndex()) {
      val inkBottom = (bands[index].last + 1).toFloat()
      assertWithMessage("${aspect.text}: ink $bands")
        .that(abs(inkBottom - aspect.lastBaseline))
        .isAtMost(TOLERANCE_PX)
    }
  }

  @Test
  fun embeddedViewIsClippedByCompose() {
    show(
      compose {
        // Tall enough that the View tree does not clip the embedded View.
        Column(Modifier.height(300.dp)) {
          RedText("ABOVE")
          Box(Modifier.size(200.dp, 40.dp).clipToBounds()) {
            AndroidView({ redTextView("CLIPPED") }, Modifier.offset(y = 60.dp))
          }
        }
      }
    )

    // The View tree alone does not know the Compose clip.
    assertThat(viewCaptureTexts()).contains("CLIPPED")
    assertDrawnTextIs("ABOVE")
  }

  @Test
  fun embeddedViewUnderTransparentComposeIsNotCaptured() {
    show(
      compose {
        Column {
          RedText("SHOWN")
          Box(Modifier.alpha(0f)) { AndroidView({ redTextView("HIDDEN") }) }
        }
      }
    )

    // The View tree alone does not know the Compose alpha.
    assertThat(viewCaptureTexts()).contains("HIDDEN")
    assertDrawnTextIs("SHOWN")
  }

  @Test
  fun embeddedViewWithUncertainVisibilityIsUnverified() {
    lateinit var embedded: TextView
    show(
      compose {
        Box(Modifier.size(100.dp)) {
          PlaceWithLayer(Modifier.size(50.dp)) {
            Box(Modifier.size(50.dp)) {
              AndroidView(
                { redTextView("EMBEDDED").also { embedded = it } },
                Modifier.offset(x = 40.dp).wrapContentSize(unbounded = true),
              )
            }
          }
        }
      }
    )

    val result = capture()

    val placing =
      ComposeTraversal.visibleNodes(host()).single {
        LayoutNodeBridge.interopView(it.layoutInfo) === embedded
      }
    assertThat(placing.visibilityUnverified).isNotNull()
    // The window background is a drawable, which only pairs images.
    val nonDrawable = result.aspects.filter { it !is DrawableAspect }
    assertThat(nonDrawable).hasSize(1)
    val only = nonDrawable.single()
    assertThat(only).isInstanceOf(UnverifiedAspect::class.java)
    val aspect = only as UnverifiedAspect
    assertThat(aspect.reason).isEqualTo(placing.visibilityUnverified)
    assertThat(parentOf(result, aspect.nodeId)).isEqualTo(placing.id)
  }

  @Test
  fun invisibleOrGoneHostIsNotCaptured() {
    for (visibility in listOf(View.INVISIBLE, View.GONE)) {
      val composeView = compose { RedText("COMPOSE") }
      composeView.visibility = visibility
      val column =
        LinearLayout(activity).apply {
          orientation = LinearLayout.VERTICAL
          addView(redTextView("VIEW"))
          addView(composeView)
        }
      show(column)

      val result = capture()

      assertThat(result.aspectsOf<TextAspect>().map { it.text }).containsExactly("VIEW")
      assertTree(result)
    }
  }

  @Test
  fun composeInsideScrollViewIsClippedAndFollowsTheScroll() {
    val scroll = ScrollView(activity)
    val content =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(View(activity), MATCH_PARENT, px(200))
        addView(
          compose {
            Column {
              RedText("FIRST")
              Spacer(Modifier.height(300.dp))
              RedText("SECOND")
            }
          }
        )
        addView(View(activity), MATCH_PARENT, px(400))
      }
    scroll.addView(content)
    val root = FrameLayout(activity)
    root.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, px(300)))
    show(root)

    assertDrawnTextIs("FIRST")

    scroll.scrollTo(0, px(300))
    settle()

    assertDrawnTextIs("SECOND")
  }

  @Test
  fun twoComposeHostsHaveSeparateSubtrees() {
    val column =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(compose { RedText("SAME") })
        addView(compose { RedText("SAME") })
      }
    show(column)

    val result = capture()

    val texts = result.aspectsOf<TextAspect>()
    assertThat(texts.map { it.text }).containsExactly("SAME", "SAME")
    assertTree(result)
    val hosts = hosts()
    assertThat(hosts).hasSize(2)
    assertThat(ancestors(result, texts[0].nodeId)).contains(hosts[0].id)
    assertThat(ancestors(result, texts[1].nodeId)).contains(hosts[1].id)
    assertThat(ancestors(result, texts[1].nodeId)).doesNotContain(hosts[0].id)
  }

  /** The drawn aspects are those of [ViewCapture.capture], followed by the affordances. */
  @Test
  fun screenWithoutComposeIsCapturedAsByViewCapture() {
    val column =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(redTextView("TITLE"))
        addView(EditText(activity).apply { hint = "Search" })
      }
    show(column)

    val result = capture()
    val drawn = result.aspects.filter { it !is AffordanceAspect }
    val views = ViewCapture.capture(activity.window.decorView)

    assertThat(drawn.map { it::class.java }).contains(HintAspect::class.java)
    assertThat(drawn).isEqualTo(views.aspects)
    // ViewCapture knows nothing of Compose, so it records no origin.
    assertThat(result.nodes.map { it.copy(origin = null) }).isEqualTo(views.nodes)
    assertThat(result.nodes.map { it.origin }.toSet()).containsExactly(NodeOrigin.VIEW)
    assertThat(result.aspects.drop(drawn.size).map { it.nodeId })
      .containsExactly(views.aspectsOf<HintAspect>().single().nodeId)
  }

  @Test
  fun mixedCaptureRoundTripsThroughJson() {
    val column =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(EditText(activity).apply { hint = "Search" })
        addView(
          compose {
            Column {
              RedText("COMPOSE")
              AndroidView({ redTextView("EMBEDDED") })
            }
          }
        )
      }
    show(column)

    val result = capture()
    val json = CaptureJson.write(result)

    assertThat(result.aspects.map { it::class.java })
      .containsAtLeast(HintAspect::class.java, TextAspect::class.java)
    assertThat(CaptureJson.read(json)).isEqualTo(result)
    assertThat(CaptureJson.write(capture())).isEqualTo(json)
  }

  /** Exactly one text is captured, it is [text], and its baseline is the bottom of the red ink. */
  private fun assertDrawnTextIs(text: String) {
    val aspect = capture().aspectsOf<TextAspect>().single()
    assertThat(aspect.text).isEqualTo(text)
    // The texts have no descenders, so their ink ends on the baseline.
    val inkBottom = (redInkRows().last + 1).toFloat()
    assertThat(abs(inkBottom - aspect.lastBaseline)).isAtMost(TOLERANCE_PX)
  }

  /** Every node id is unique and every parent is a node of the same capture. */
  private fun assertTree(result: CaptureResult) {
    val ids = result.nodes.map { it.id }
    assertThat(ids).containsNoDuplicates()
    for (node in result.nodes) {
      val parent = node.parentId ?: continue
      assertThat(ids.indexOf(parent)).isIn(0 until ids.indexOf(node.id))
    }
    for (aspect in result.aspects) {
      assertThat(ids).contains(aspect.nodeId)
    }
  }

  private fun parentOf(result: CaptureResult, id: NodeId): NodeId? =
    result.nodes.single { it.id == id }.parentId

  private fun ancestors(result: CaptureResult, id: NodeId): List<NodeId> {
    val out = mutableListOf<NodeId>()
    var current = parentOf(result, id)
    while (current != null) {
      out.add(current)
      current = parentOf(result, current)
    }
    return out
  }

  private fun hosts(): List<ViewNode> =
    ViewTraversal.visibleNodes(activity.window.decorView).filter {
      LayoutNodeBridge.root(it.view) != null
    }

  private fun host(): ViewNode = hosts().single()

  private fun viewCaptureTexts(): List<String> =
    ViewCapture.capture(activity.window.decorView).aspectsOf<TextAspect>().map { it.text }

  private fun capture(): CaptureResult = ScreenCapture.capture(activity.window.decorView)

  private fun show(view: View) {
    activity.setContentView(view)
    settle()
  }

  private fun settle() {
    assertThat(ScreenSettle.settle(activity.window.decorView, TestMainLooper::idle)).isTrue()
  }

  private fun compose(content: @Composable () -> Unit): ComposeView =
    ComposeView(activity).apply {
      layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
      setContent(content)
    }

  @Composable
  private fun RedText(text: String) {
    BasicText(text, style = TextStyle(color = Color.Red, fontSize = 16.sp))
  }

  /** Places its single child at the origin with a layer whose settings cannot be read. */
  @Composable
  private fun PlaceWithLayer(modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
      val placeable = measurables.single().measure(constraints)
      layout(constraints.maxWidth, constraints.maxHeight) {
        placeable.placeWithLayer(0, 0) { alpha = 0.5f }
      }
    }
  }

  private fun redTextView(text: String): TextView =
    TextView(activity).apply {
      this.text = text
      setTextColor(AndroidColor.RED)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
    }

  /** The runs of consecutive rows, in window pixels, that have red ink, from top to bottom. */
  private fun redInkBands(): List<IntRange> {
    val rows = redRows()
    val bands = mutableListOf<IntRange>()
    var start = -1
    for ((y, red) in rows.withIndex()) {
      if (red && start < 0) start = y
      if (!red && start >= 0) {
        bands += start until y
        start = -1
      }
    }
    if (start >= 0) bands += start until rows.size
    return bands
  }

  /** Whether each row of a hardware rendering of the window has red ink. */
  private fun redRows(): BooleanArray {
    val window = activity.window
    val decor = window.decorView
    val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
    PixelCopy.request(window, bitmap, {}, Handler(Looper.getMainLooper()))
    TestMainLooper.idle()
    val rows = BooleanArray(bitmap.height)
    for (y in 0 until bitmap.height) {
      for (x in 0 until bitmap.width) {
        if (Argb(bitmap.getPixel(x, y)).isRed()) {
          rows[y] = true
          break
        }
      }
    }
    return rows
  }

  /** The rows, in window pixels, that have red ink in a hardware rendering of the window. */
  private fun redInkRows(): IntRange {
    val bands = redInkBands()
    check(bands.isNotEmpty()) { "no red ink drawn" }
    return bands.first().first..bands.last().last
  }

  private fun density(): Float = activity.resources.displayMetrics.density

  private fun px(dp: Int): Int = (dp * density()).toInt()

  private companion object {
    /** One pixel. */
    const val TOLERANCE_PX = 1f
  }
}
