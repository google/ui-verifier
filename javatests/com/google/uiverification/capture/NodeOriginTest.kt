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

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.capture.compose.LayoutNodeBridge
import java.util.Collections
import java.util.IdentityHashMap
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the origin of every captured node ([NodeOrigin]): it comes from where the walk reached the
 * node, so Compose's own Views never become nodes and a View named like a Compose class is a View.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NodeOriginTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun viewScreenHasOnlyViewNodes() {
    show(
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(redTextView("ONE"))
        addView(redTextView("TWO"))
      }
    )

    val result = capture()

    assertThat(result.nodes.map { it.origin }.toSet()).containsExactly(NodeOrigin.VIEW)
    assertThat(originOfText(result, "ONE")).isEqualTo(NodeOrigin.VIEW)
  }

  /**
   * A capture records the comparison it was asked to assert only on a screen with Compose nodes: a
   * View screen cannot be compared as a Compose screen (docs/diff.md, "Compose-to-Compose
   * comparisons").
   */
  @Test
  fun comparisonIsRecordedOnlyOnAScreenWithComposeNodes() {
    val extras = CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE)

    show(compose { RedText("ONE") })
    val composeScreen = ScreenCapture.capture(activity.window.decorView, extras = extras)
    show(redTextView("ONE"))
    val viewScreen = ScreenCapture.capture(activity.window.decorView, extras = extras)

    assertThat(composeScreen.comparison).isEqualTo(Comparison.COMPOSE_TO_COMPOSE)
    assertThat(viewScreen.comparison).isNull()
    assertThat(capture().comparison).isNull()
  }

  @Test
  fun composeScreenHasItsHostAndComposeNodes() {
    show(
      compose {
        Column {
          RedText("ONE")
          RedText("TWO")
        }
      }
    )

    val result = capture()

    assertThat(result.nodes.count { it.origin == NodeOrigin.HOST }).isEqualTo(1)
    assertThat(originOfText(result, "ONE")).isEqualTo(NodeOrigin.COMPOSE)
    // The ComposeView around the host is not a host: it holds no layout node.
    val host = result.nodes.single { it.origin == NodeOrigin.HOST }
    assertThat(result.nodes.single { it.id == host.parentId }.origin).isEqualTo(NodeOrigin.VIEW)
    assertNoInternalView()
  }

  @Test
  fun androidViewTextIsEmbedded() {
    show(
      compose {
        Column {
          RedText("COMPOSE")
          AndroidView({ redTextView("EMBEDDED") })
        }
      }
    )

    val result = capture()

    assertThat(originOfText(result, "COMPOSE")).isEqualTo(NodeOrigin.COMPOSE)
    assertThat(originOfText(result, "EMBEDDED")).isEqualTo(NodeOrigin.EMBEDDED_VIEW)
    assertNoInternalView()
  }

  @Test
  fun composeInsideAnEmbeddedViewIsComposeAgain() {
    show(
      compose {
        Column {
          RedText("OUTER")
          AndroidView({ context ->
            ComposeView(context).apply {
              setContent {
                Column {
                  RedText("INNER")
                  AndroidView({ redTextView("DEEP") })
                }
              }
            }
          })
        }
      }
    )

    val result = capture()

    assertThat(originOfText(result, "OUTER")).isEqualTo(NodeOrigin.COMPOSE)
    assertThat(originOfText(result, "INNER")).isEqualTo(NodeOrigin.COMPOSE)
    assertThat(originOfText(result, "DEEP")).isEqualTo(NodeOrigin.EMBEDDED_VIEW)
    assertThat(result.nodes.count { it.origin == NodeOrigin.HOST }).isEqualTo(2)
    // Both texts have a `v` segment in their ids; only the origin tells them apart.
    assertThat(textNode(result, "INNER").split("/")).contains("v")
    assertThat(textNode(result, "DEEP").split("/")).contains("v")
    assertNoInternalView()
  }

  @Test
  fun windowsHaveTheOriginOfTheirContent() {
    show(
      compose {
        RedText("UNDER")
        Dialog(onDismissRequest = {}) { Box(Modifier.background(Color.White)) { RedText("IN") } }
      }
    )

    val result = capture()

    assertThat(originOfText(result, "IN")).isEqualTo(NodeOrigin.COMPOSE)
    assertThat(result.nodes.count { it.origin == NodeOrigin.HOST }).isEqualTo(2)
    assertNoInternalView()
  }

  @Test
  fun viewDialogOverComposeIsView() {
    show(compose { RedText("BODY") })
    val dialog = AlertDialog.Builder(activity).setMessage("LEGACY").show()
    try {
      settle()

      val result = capture()

      assertThat(originOfText(result, "BODY")).isEqualTo(NodeOrigin.COMPOSE)
      assertThat(originOfText(result, "LEGACY")).isEqualTo(NodeOrigin.VIEW)
    } finally {
      dialog.dismiss()
      idle()
    }
  }

  /**
   * Layers, embedded Views, and accessibility queries make Compose add Views to its host; none of
   * Compose's own Views becomes a node.
   */
  @Test
  fun composeInternalViewsAreNeverNodes() {
    show(
      compose {
        Column {
          Box(Modifier.graphicsLayer { rotationZ = 3f }) { RedText("ROTATED") }
          Box(Modifier.alpha(0.5f)) { RedText("HALF") }
          Box(Modifier.padding(8.dp).shadow(4.dp).background(Color.White)) { RedText("SHADOW") }
          AndroidView({ redTextView("EMBEDDED") })
        }
      }
    )
    val unused = hostViews().single().createAccessibilityNodeInfo()
    // AndroidViewsHandler and ViewFactoryHolder are added to the host around the embedded View.
    assertThat((hostViews().single() as ViewGroup).childCount).isGreaterThan(0)

    val result = capture()

    assertThat(result.nodes.all { it.origin != null }).isTrue()
    assertThat(result.nodes.count { it.origin == NodeOrigin.HOST }).isEqualTo(1)
    assertThat(result.nodes.count { it.origin == NodeOrigin.EMBEDDED_VIEW }).isEqualTo(1)
    assertNoInternalView()
  }

  /** A View added straight to the host is attached but neither placed nor drawn by Compose. */
  @Test
  fun viewAddedStraightToTheHostIsNotANode() {
    show(compose { RedText("COMPOSE") })
    (hostViews().single() as ViewGroup).addView(redTextView("SMUGGLED"))
    settle()

    val result = capture()

    assertThat(result.aspectsOf<TextAspect>().map { it.text }).containsExactly("COMPOSE")
  }

  /** Anti-hack: a class name cannot make a View a host. */
  @Test
  fun viewNamedLikeComposeIsAView() {
    show(
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(Fake.ComposeView(activity).apply { text = "FAKE COMPOSE" })
        addView(Fake.AndroidComposeView(activity).apply { text = "FAKE HOST" })
      }
    )

    val result = capture()

    assertThat(originOfText(result, "FAKE COMPOSE")).isEqualTo(NodeOrigin.VIEW)
    assertThat(originOfText(result, "FAKE HOST")).isEqualTo(NodeOrigin.VIEW)
    assertThat(result.nodes.none { it.origin == NodeOrigin.HOST }).isTrue()
  }

  @Test
  fun originsRoundTripThroughJson() {
    show(
      compose {
        Column {
          RedText("COMPOSE")
          AndroidView({ redTextView("EMBEDDED") })
        }
      }
    )
    val result = capture()

    assertThat(CaptureJson.read(CaptureJson.write(result)).nodes).isEqualTo(result.nodes)
  }

  /**
   * Checks that every View the capture visits is outside every host, or under a View that a layout
   * node of a host embeds: no View that Compose adds to its host for itself.
   */
  private fun assertNoInternalView() {
    val embedded = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())
    for (host in hostViews()) {
      val stack = ArrayList<LayoutInfo>()
      stack += LayoutNodeBridge.root(host) ?: continue
      while (stack.isNotEmpty()) {
        val node = stack.removeAt(stack.size - 1)
        LayoutNodeBridge.interopView(node)?.let { embedded += it }
        stack += LayoutNodeBridge.children(node)
      }
    }
    ScreenCapture.visitScreen(activity.window.decorView) { node ->
      if (node !is ScreenCapture.Node.OfView) return@visitScreen
      var current: View = node.viewNode.view
      while (current !in embedded) {
        val parent = current.parent as? View ?: break
        assertWithMessage("visited a View under a host: ${node.viewNode.id}")
          .that(LayoutNodeBridge.root(parent))
          .isNull()
        current = parent
      }
    }
  }

  private fun originOfText(result: CaptureResult, text: String): NodeOrigin? {
    val id = textNode(result, text)
    return result.nodes.single { it.id.value == id }.origin
  }

  private fun textNode(result: CaptureResult, text: String): String =
    result.aspectsOf<TextAspect>().single { it.text == text }.nodeId.value

  private fun hostViews(): List<View> {
    val hosts = ArrayList<View>()
    for (window in ScreenWindows.of(activity.window.decorView)) collectHosts(window.root, hosts)
    return hosts
  }

  private fun collectHosts(view: View, out: MutableList<View>) {
    // Hosts nested in embedded Views are in the View tree under the outer host.
    if (LayoutNodeBridge.root(view) != null) out += view
    val group = view as? ViewGroup ?: return
    for (index in 0 until group.childCount) collectHosts(group.getChildAt(index), out)
  }

  private fun capture(): CaptureResult = ScreenCapture.capture(activity.window.decorView)

  private fun show(view: View) {
    activity.setContentView(view)
    settle()
  }

  private fun settle() {
    assertThat(ScreenSettle.settle(activity.window.decorView, ::idle)).isTrue()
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

  private fun redTextView(text: String): TextView =
    TextView(activity).apply {
      this.text = text
      setTextColor(AndroidColor.RED)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
    }

  private fun idle() = shadowOf(Looper.getMainLooper()).idle()
}

/** Views whose class names imitate Compose's, but which hold no layout node. */
object Fake {
  class ComposeView(context: Context) : TextView(context)

  class AndroidComposeView(context: Context) : TextView(context)
}
