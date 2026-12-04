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
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.WebView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.ExcludedRegionAspect.DeclaredBy
import com.google.uiverification.aspect.GateRoot
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.ReportOnly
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
 * Checks the gate facts that the capture records for a migrated root ([GateCapture]): every View
 * under the root that is not Compose, visible or not, embedded or not, with the Views that the
 * class list allows. The root is `android.R.id.content`, which holds the screen on both sides.
 */
@OptIn(ReportOnly::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GateCaptureTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun composeScreenHasOnlyComposeUnderTheRoot() {
    show(
      compose {
        Column {
          RedText("ONE")
          LazyColumn { items(20) { RedText("ROW $it") } }
        }
      }
    )
    // An accessibility query makes Compose add a View of its own to the host; it is not reached.
    val unused = activity.window.decorView.createAccessibilityNodeInfo()

    val root = gate()

    assertThat(root.idName).isEqualTo("content")
    assertThat(root.bounds).isNotNull()
    assertThat(root.hosts).isEqualTo(1)
    assertThat(root.views).isEmpty()
  }

  @Test
  fun androidViewTextIsNotCompose() {
    show(
      compose {
        Column {
          RedText("COMPOSE")
          AndroidView({ redTextView("EMBEDDED") })
        }
      }
    )

    val view = gate().views.single()

    assertThat(view.origin).isEqualTo(NodeOrigin.EMBEDDED_VIEW)
    assertThat(view.allowed).isFalse()
    assertThat(view.visible).isTrue()
  }

  /** A legacy layout inflated inside `AndroidView`: one embedded View that is not Compose. */
  @Test
  fun androidViewOfALegacyLayoutIsOneViewThatIsNotCompose() {
    show(
      compose {
        AndroidView({ context -> column(context, redTextView("LEGACY TITLE"), ImageView(context)) })
      }
    )

    val view = gate().views.single()

    assertThat(view.origin).isEqualTo(NodeOrigin.EMBEDDED_VIEW)
    assertThat(view.allowed).isFalse()
  }

  @Test
  fun viewRecyclerViewUnderTheRootIsNotCompose() {
    val list =
      RecyclerView(activity).apply {
        layoutManager = LinearLayoutManager(activity)
        adapter = ComposeRows()
        layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
      }
    show(list)

    val root = gate()

    assertThat(root.views.single().origin).isEqualTo(NodeOrigin.VIEW)
    // The walk does not enter a View that is not Compose: the item hosts are not counted.
    assertThat(root.hosts).isEqualTo(0)
  }

  @Test
  fun goneLegacyViewUnderTheRootIsNotCompose() {
    show(compose { RedText("COMPOSE") })
    (content() as ViewGroup).addView(redTextView("LEGACY").apply { visibility = View.GONE })
    settle()

    val root = gate()

    assertThat(root.hosts).isEqualTo(1)
    val view = root.views.single()
    assertThat(view.origin).isEqualTo(NodeOrigin.VIEW)
    assertThat(view.visible).isFalse()
  }

  /**
   * The legacy layout kept, with an empty `ComposeView` beside it: a migration that does nothing.
   */
  @Test
  fun legacyLayoutKeptBesideAComposeViewIsNotCompose() {
    val legacy = column(activity, redTextView("TITLE"))
    activity.setContentView(legacy)
    (legacy.parent as ViewGroup).addView(compose {})
    settle()

    val root = gate()

    assertThat(root.hosts).isEqualTo(1)
    assertThat(root.views.map { it.origin }).containsExactly(NodeOrigin.VIEW)
  }

  @Test
  fun listedClassesAreAllowedAndListedWhateverTheirVisibility() {
    show(
      compose {
        Column {
          AndroidView({ SurfaceView(it) }, Modifier.size(80.dp))
          // A WebView is 0 x 0 under Robolectric; the walk still reaches it.
          AndroidView({ GateWebView(it) }, Modifier.size(80.dp))
        }
      }
    )

    val views = gate().views

    assertThat(views.map { it.className })
      .containsExactly("android.view.SurfaceView", "android.webkit.WebView")
      .inOrder()
    assertThat(views.all { it.allowed }).isTrue()
  }

  @Test
  fun markedViewIsAllowedOnlyWhenAllCategoriesAreSkipped() {
    show(
      compose {
        Column {
          AndroidView({ redTextView("ALL").apply { verifierSkip(Skip.ALL) } })
          AndroidView({ redTextView("STYLE_ONLY").apply { verifierSkip(Skip.STYLE) } })
          AndroidView({ redTextView("PLAIN") })
        }
      }
    )

    val views = gate().views

    assertThat(views.map { it.allowed }).containsExactly(true, false, false).inOrder()
    assertThat(views.map { it.declaredBy })
      .containsExactly(DeclaredBy.MARKER, DeclaredBy.MARKER, null)
      .inOrder()
    assertThat(views.map { it.declaredSkip }).containsExactly(Skip.ALL, Skip.STYLE, null).inOrder()
    assertThat(views[0].className).isNull()
  }

  @Test
  fun viewEmbeddedUnderAMarkedComposableRequiresSkipAll() {
    show(
      compose {
        Column {
          Box(Modifier.verifierSkip(Skip.ALL)) { Box { AndroidView({ redTextView("ALL") }) } }
          Box(Modifier.verifierSkip(Skip.CONTENT)) {
            Box { AndroidView({ redTextView("PARTIAL") }) }
          }
          AndroidView({ redTextView("OUTSIDE") })
        }
      }
    )

    val views = gate().views

    assertThat(views.map { it.declaredBy })
      .containsExactly(DeclaredBy.MARKER, DeclaredBy.MARKER, null)
      .inOrder()
    assertThat(views.map { it.allowed }).containsExactly(true, false, false).inOrder()
  }

  @Test
  fun markedLegacyViewUnderTheRootIsAllowed() {
    show(compose { RedText("COMPOSE") })
    (content() as ViewGroup).addView(redTextView("LEGACY").apply { verifierSkip() })
    settle()

    val view = gate().views.single()

    assertThat(view.origin).isEqualTo(NodeOrigin.VIEW)
    assertThat(view.declaredBy).isEqualTo(DeclaredBy.MARKER)
    assertThat(view.allowed).isTrue()
  }

  @Test
  fun strictCaptureAllowsNoViewAndKeepsTheDeclarations() {
    show(
      compose {
        Column {
          AndroidView({ SurfaceView(it) }, Modifier.size(80.dp))
          AndroidView({ redTextView("MARKED").apply { verifierSkip() } })
        }
      }
    )

    val result = ScreenCapture.capture(content(), migratedRoots = listOf(content()), strict = true)
    val views = gateRoot(result).views

    assertThat(views.map { it.allowed }).containsExactly(false, false)
    assertThat(views.map { it.declaredBy })
      .containsExactly(DeclaredBy.CLASS, DeclaredBy.MARKER)
      .inOrder()
    assertThat(result.conditions.strict).isTrue()
  }

  @Test
  fun classListNamesTheDeclarationOfAnAllowedView() {
    show(
      compose { AndroidView({ SurfaceView(it).apply { verifierSkip() } }, Modifier.size(80.dp)) }
    )

    val result = ScreenCapture.capture(content(), migratedRoots = listOf(content()))
    val view = gateRoot(result).views.single()

    assertThat(view.declaredBy).isEqualTo(DeclaredBy.CLASS)
    assertThat(view.className).isEqualTo("android.view.SurfaceView")
    assertThat(CaptureJson.read(CaptureJson.write(result))).isEqualTo(result)
  }

  @Test
  fun viewNamedLikeComposeIsNotCompose() {
    show(column(activity, GateFake.ComposeView(activity).apply { text = "FAKE" }))

    val root = gate()

    assertThat(root.hosts).isEqualTo(0)
    assertThat(root.views).hasSize(1)
  }

  @Test
  fun legacyLeafRootHasNoHost() {
    val text = redTextView("LEGACY")
    show(column(activity, text))

    val root = gateRoot(ScreenCapture.capture(text, migratedRoots = listOf(text)))

    assertThat(root.hosts).isEqualTo(0)
    assertThat(root.views).isEmpty()
  }

  @Test
  fun detachedRootIsRecordedWithoutBounds() {
    show(compose { RedText("COMPOSE") })
    val detached = LinearLayout(activity)

    val root = ScreenCapture.capture(content(), migratedRoots = listOf(detached))
    val facts = gateRoot(root)

    assertThat(facts.bounds).isNull()
  }

  @Test
  fun noRootsNoFacts() {
    show(compose { RedText("COMPOSE") })

    assertThat(ScreenCapture.capture(content()).state.gate).isNull()
  }

  @Test
  fun factsRoundTripThroughJson() {
    show(
      compose {
        Column {
          AndroidView({ redTextView("E") })
          AndroidView({ SurfaceView(it) })
        }
      }
    )
    val result = ScreenCapture.capture(content(), migratedRoots = listOf(content()))

    assertThat(CaptureJson.read(CaptureJson.write(result))).isEqualTo(result)
  }

  private fun gate(): GateRoot =
    gateRoot(ScreenCapture.capture(content(), migratedRoots = listOf(content())))

  private fun gateRoot(result: CaptureResult): GateRoot =
    checkNotNull(result.state.gate) { "Capture has no gate" }.roots.single()

  private fun content(): View = activity.findViewById(android.R.id.content)

  private inner class ComposeRows : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    override fun getItemCount() = 3

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
      object : RecyclerView.ViewHolder(compose {}) {}

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
      (holder.itemView as ComposeView).setContent { RedText("ITEM $position") }
    }
  }

  private fun show(view: View) {
    activity.setContentView(view)
    settle()
  }

  private fun settle() {
    assertThat(ScreenSettle.settle(activity.window.decorView, ::idle)).isTrue()
  }

  private fun column(context: Context, vararg children: View): LinearLayout =
    LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL
      for (child in children) addView(child)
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

/** An app's own `WebView`. */
private class GateWebView(context: Context) : WebView(context)

/** A View named like Compose's `ComposeView` that holds no layout node. */
private object GateFake {
  class ComposeView(context: Context) : TextView(context)
}
