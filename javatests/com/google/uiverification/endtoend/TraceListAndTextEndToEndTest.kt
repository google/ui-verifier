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
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.TraceDiffReport
import com.google.uiverification.diff.Verdict
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Interaction traces on idiomatic View and Compose lists, links, and fields, with real touches: a
 * `RecyclerView` against a `LazyColumn` (a row and a label that is not clickable), an
 * `ItemTouchHelper` swipe against a `SwipeToDismissBox`, a `ClickableSpan` against a
 * `LinkAnnotation` ([UiTarget.link]), and the IME actions of a field followed by another (NEXT) and
 * of the last field (DONE). Every pair is idiomatic, with nothing tuned to match (no touch-slop
 * compensation, no handler for an action that the IME does not send); each has a mutant.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceListAndTextEndToEndTest {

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

  // RecyclerView and LazyColumn.

  @Test
  fun list_clickARow_matchesLazyColumn_andMutantIsCaught() {
    val actions = listOf(UiAction.Click(UiTarget(text = "Banana")))

    val report = harness.runAndDiff("row", actions, { recyclerList(it) }, { lazyList(it) })
    val mutant =
      harness.runAndDiff("row", actions, { recyclerList(it) }, { lazyList(it, offByOne = true) })

    assertMatched(report)
    assertFact(report, 0, "opened", "Banana")
    assertCaught(mutant, "opened")
  }

  @Test
  fun list_clickALabelThatIsNotClickable_doesNothingOnBoth_andMutantIsCaught() {
    val actions = listOf(UiAction.Click(UiTarget(text = "Fruits")))

    val report = harness.runAndDiff("label", actions, { recyclerList(it) }, { lazyList(it) })
    val mutant =
      harness.runAndDiff(
        "label",
        actions,
        { recyclerList(it) },
        { lazyList(it, clickableHeader = true) },
      )

    assertMatched(report)
    assertFact(report, 0, "opened", "")
    assertCaught(mutant, "opened")
  }

  // ItemTouchHelper and SwipeToDismissBox.

  @Test
  fun swipe_itemTouchHelperMatchesSwipeToDismissBox_andMutantIsCaught() {
    val actions = listOf(UiAction.Swipe(UiTarget(text = "Banana"), SwipeDirection.START))

    val report = harness.runAndDiff("swipe", actions, { swipeList(it) }, { dismissList(it) })
    val mutant =
      harness.runAndDiff(
        "swipe",
        actions,
        { swipeList(it) },
        { dismissList(it, endToStart = false) },
      )

    assertMatched(report)
    assertFact(report, 0, "items", "Apple,Cherry")
    // A swipe to the start is released as a fling, which has no held screen
    // (docs/touch_dispatch.md).
    assertThat(report.steps.single().heldReport).isNull()
    assertCaught(mutant, "items")
  }

  // A link inside a text.

  @Test
  fun link_clickableSpanMatchesLinkAnnotation_andMutantIsCaught() {
    val actions = listOf(UiAction.Click(UiTarget(text = TERMS_TEXT, link = TERMS_LINK)))

    val report = harness.runAndDiff("link", actions, { spanText(it) }, { annotatedText(it) })
    val mutant =
      harness.runAndDiff("link", actions, { spanText(it) }, { annotatedText(it, link = false) })
    val notALink =
      harness.runAndDiff("link", actions, { spanText(it, link = false) }, { annotatedText(it) })

    assertMatched(report)
    assertFact(report, 0, "opened", "terms")
    assertCaught(mutant, "opened")
    // A legacy link that is not a link means that the trace is wrong.
    val stop = checkNotNull(notALink.stop) { "Expected notALink to stop" }
    assertThat(stop.traceError).isTrue()
    assertThat(stop.reason).isEqualTo("the legacy link characters are not a link")
  }

  // IME actions.

  @Test
  fun ime_nextMovesToTheFollowingField_doneSubmits_andMutantsAreCaught() {
    val actions =
      listOf(
        UiAction.PerformImeAction(UiTarget(hint = "First name")),
        UiAction.PerformImeAction(UiTarget(hint = "Last name")),
      )

    val report = harness.runAndDiff("ime", actions, { viewFields(it) }, { composeFields(it) })
    val doneFirst =
      harness.runAndDiff(
        "ime",
        actions,
        { viewFields(it) },
        { composeFields(it, firstAction = ImeAction.Done) },
      )
    val noSubmit =
      harness.runAndDiff("ime", actions, { viewFields(it) }, { composeFields(it, submits = false) })

    assertMatched(report)
    assertFact(report, 0, "focused", "Last name")
    assertFact(report, 1, "submitted", "true")
    val focused = doneFirst.steps[0].checks.single { it.dimension == "focused" }
    assertWithMessage(ReportText.summary(doneFirst))
      .that(focused.verdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertCaught(noSubmit, "submitted")
  }

  // Assertions.

  private fun assertMatched(report: TraceDiffReport) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.stop).isNull()
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  private fun assertFact(report: TraceDiffReport, step: Int, kind: String, value: String) {
    val check = report.steps[step].checks.single { it.dimension == kind }
    assertWithMessage(ReportText.summary(report)).that(check.legacy).isEqualTo(value)
  }

  private fun assertCaught(report: TraceDiffReport, kind: String) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    val check = report.steps.last().checks.single { it.dimension == kind }
    assertWithMessage(summary).that(check.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  // Lists: a header "Fruits" that is not clickable, then rows that open their item.

  private fun recyclerList(activity: ComponentActivity): TraceScenario {
    var opened = ""
    val rows = listOf("Fruits") + FRUITS
    val list = RecyclerView(activity)
    list.layoutManager = LinearLayoutManager(activity)
    list.adapter =
      object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
          object : RecyclerView.ViewHolder(row(activity)) {}

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
          val view = holder.itemView as TextView
          view.text = rows[position]
          if (position == 0) {
            view.setOnClickListener(null)
            view.isClickable = false
          } else {
            view.setOnClickListener { opened = rows[holder.bindingAdapterPosition] }
          }
        }
      }
    return TraceScenario(
      root = harness.mountView(activity, list),
      stateProbe = { listOf(Fact("opened", opened)) },
    )
  }

  private fun lazyList(
    activity: ComponentActivity,
    offByOne: Boolean = false,
    clickableHeader: Boolean = false,
  ): TraceScenario {
    var opened = ""
    val root =
      harness.mountCompose(activity) {
        LazyColumn {
          item {
            val header =
              if (clickableHeader) Modifier.clickable { opened = FRUITS[0] } else Modifier
            Box(
              Modifier.fillMaxWidth().height(ROW_DP.dp).then(header).padding(start = 16.dp),
              contentAlignment = Alignment.CenterStart,
            ) {
              BasicText("Fruits", style = harness.redStyle)
            }
          }
          items(FRUITS.size) { index ->
            Box(
              Modifier.fillMaxWidth()
                .height(ROW_DP.dp)
                .clickable { opened = FRUITS[if (offByOne) (index + 1) % FRUITS.size else index] }
                .padding(start = 16.dp),
              contentAlignment = Alignment.CenterStart,
            ) {
              BasicText(FRUITS[index], style = harness.redStyle)
            }
          }
        }
      }
    return TraceScenario(root = root, stateProbe = { listOf(Fact("opened", opened)) })
  }

  private fun row(activity: ComponentActivity): TextView =
    harness.text(activity, "").apply {
      layoutParams =
        RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, harness.px(activity, ROW_DP))
      gravity = Gravity.CENTER_VERTICAL
      setPadding(harness.px(activity, 16), 0, 0, 0)
    }

  // Swipe to dismiss.

  private fun swipeList(activity: ComponentActivity): TraceScenario {
    val items = ArrayList(FRUITS)
    val list = RecyclerView(activity)
    list.layoutManager = LinearLayoutManager(activity)
    val adapter =
      object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
          object :
            RecyclerView.ViewHolder(
              row(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
            ) {}

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
          (holder.itemView as TextView).text = items[position]
        }
      }
    list.adapter = adapter
    ItemTouchHelper(
        object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
          override fun onMove(
            recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder,
          ): Boolean = false

          override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
            val position = viewHolder.bindingAdapterPosition
            items.removeAt(position)
            adapter.notifyItemRemoved(position)
          }
        }
      )
      .attachToRecyclerView(list)
    return TraceScenario(
      root = harness.mountView(activity, list),
      stateProbe = { listOf(Fact("items", items.joinToString(","))) },
    )
  }

  private fun dismissList(activity: ComponentActivity, endToStart: Boolean = true): TraceScenario {
    val repo = ArrayList(FRUITS)
    val root =
      harness.mountCompose(activity) {
        val items = remember { mutableStateListOf(*FRUITS.toTypedArray()) }
        LazyColumn {
          items(items, key = { it }) { item ->
            SwipeToDismissBox(
              state = rememberSwipeToDismissBoxState(),
              backgroundContent = {},
              enableDismissFromEndToStart = endToStart,
              onDismiss = {
                items.remove(item)
                repo.remove(item)
              },
            ) {
              Box(
                Modifier.fillMaxWidth()
                  .height(ROW_DP.dp)
                  .background(Color.White)
                  .padding(start = 16.dp),
                contentAlignment = Alignment.CenterStart,
              ) {
                BasicText(item, style = harness.redStyle)
              }
            }
          }
        }
      }
    return TraceScenario(
      root = root,
      stateProbe = { listOf(Fact("items", repo.joinToString(","))) },
    )
  }

  // Links.

  private fun spanText(activity: ComponentActivity, link: Boolean = true): TraceScenario {
    var opened = ""
    val text = SpannableString(TERMS_TEXT)
    if (link) {
      val start = TERMS_TEXT.indexOf(TERMS_LINK)
      text.setSpan(
        object : ClickableSpan() {
          override fun onClick(widget: View) {
            opened = "terms"
          }
        },
        start,
        start + TERMS_LINK.length,
        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
      )
    }
    val view =
      harness.text(activity, "").apply {
        this.text = text
        movementMethod = LinkMovementMethod.getInstance()
        highlightColor = AndroidColor.TRANSPARENT
        // A ClickableSpan draws in the link color, which the style runs compare; the Compose link
        // has no style of its own, so both draw the link in the text's red.
        setLinkTextColor(AndroidColor.RED)
      }
    val root = LinearLayout(activity).apply { addView(view) }
    return TraceScenario(
      root = harness.mountView(activity, root),
      stateProbe = { listOf(Fact("opened", opened)) },
    )
  }

  private fun annotatedText(activity: ComponentActivity, link: Boolean = true): TraceScenario {
    var opened = ""
    val root =
      harness.mountCompose(activity) {
        val text = buildAnnotatedString {
          val start = TERMS_TEXT.indexOf(TERMS_LINK)
          append(TERMS_TEXT.substring(0, start))
          if (link) {
            withLink(LinkAnnotation.Clickable("terms") { opened = "terms" }) { append(TERMS_LINK) }
          } else {
            append(TERMS_LINK)
          }
          append(TERMS_TEXT.substring(start + TERMS_LINK.length))
        }
        BasicText(text, style = harness.redStyle)
      }
    return TraceScenario(root = root, stateProbe = { listOf(Fact("opened", opened)) })
  }

  // IME actions: "First name" followed by "Last name".

  private fun viewFields(activity: ComponentActivity): TraceScenario {
    var submitted = false
    val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val first = field(activity, "First name")
    val last = field(activity, "Last name")
    last.setOnEditorActionListener { _, actionId, _ ->
      if (actionId == EditorInfo.IME_ACTION_DONE) {
        submitted = true
        true
      } else {
        false
      }
    }
    root.addView(first)
    root.addView(last)
    return TraceScenario(
      root = harness.mountView(activity, root),
      stateProbe = {
        val focused =
          when {
            first.isFocused -> "First name"
            last.isFocused -> "Last name"
            else -> ""
          }
        listOf(Fact("focused", focused), Fact("submitted", submitted.toString()))
      },
    )
  }

  private fun composeFields(
    activity: ComponentActivity,
    firstAction: ImeAction = ImeAction.Next,
    submits: Boolean = true,
  ): TraceScenario {
    var submitted = false
    var focused = ""
    val root =
      harness.mountCompose(activity) {
        Column {
          ComposeField("First name", firstAction, {}) { if (it) focused = "First name" }
          ComposeField("Last name", ImeAction.Done, { if (submits) submitted = true }) {
            if (it) focused = "Last name"
          }
        }
      }
    return TraceScenario(
      root = root,
      stateProbe = { listOf(Fact("focused", focused), Fact("submitted", submitted.toString())) },
    )
  }

  @Composable
  private fun ComposeField(
    hint: String,
    action: ImeAction,
    onDone: () -> Unit,
    onFocus: (Boolean) -> Unit,
  ) {
    var value by remember { mutableStateOf("") }
    // The value and callback overload, which most apps call.
    @Suppress("DEPRECATION")
    BasicTextField(
      value = value,
      onValueChange = { value = it },
      modifier =
        Modifier.size(FIELD_WIDTH_DP.dp, FIELD_HEIGHT_DP.dp).onFocusChanged {
          onFocus(it.isFocused)
        },
      textStyle = harness.redStyle,
      singleLine = true,
      cursorBrush = SolidColor(Color.Transparent),
      keyboardOptions = KeyboardOptions(imeAction = action),
      keyboardActions = KeyboardActions(onDone = { onDone() }),
      decorationBox = { inner ->
        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
          if (value.isEmpty()) BasicText(hint, style = harness.redStyle)
          inner()
        }
      },
    )
  }

  private fun field(activity: ComponentActivity, hint: String): EditText =
    EditText(activity).apply {
      layoutParams =
        LinearLayout.LayoutParams(
          harness.px(activity, FIELD_WIDTH_DP),
          harness.px(activity, FIELD_HEIGHT_DP),
        )
      gravity = Gravity.TOP or Gravity.START
      background = null
      setPadding(
        harness.px(activity, 16),
        harness.px(activity, 12),
        harness.px(activity, 16),
        harness.px(activity, 12),
      )
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      setHintTextColor(AndroidColor.RED)
      this.hint = hint
      includeFontPadding = false
      isCursorVisible = false
      setSingleLine(true)
    }

  private companion object {
    val FRUITS = listOf("Apple", "Banana", "Cherry")
    const val ROW_DP = 48
    const val FIELD_WIDTH_DP = 200
    const val FIELD_HEIGHT_DP = 48
    const val TERMS_TEXT = "Read the terms of use before you start"
    const val TERMS_LINK = "terms of use"
  }
}
