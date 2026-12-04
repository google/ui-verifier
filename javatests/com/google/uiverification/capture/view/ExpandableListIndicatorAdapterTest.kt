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

package com.google.uiverification.capture.view

import android.app.Activity
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.BaseExpandableListAdapter
import android.widget.ExpandableListView
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.UnverifiedAspect
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Tests [ExpandableListIndicatorAdapter] through [ViewCapture]. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h640dp-xhdpi")
class ExpandableListIndicatorAdapterTest {

  private val adapter = ExpandableListIndicatorAdapter { list ->
    list.width - INDICATOR_WIDTH_PX until list.width
  }

  @Test
  fun eachVisibleGroupRowHasAnUnobservableIndicatorOnItsOwnNode() {
    val list = expandableList(groups = listOf("Alice", "Bob"), children = 2)
    list.expandGroup(0)
    layOut(list)

    val result = ViewCapture.capture(list.rootView, listOf(adapter))
    val indicators = indicators(result.state.aspects)

    // Group rows only: "Alice", then its two children, then "Bob".
    assertThat(indicators).hasSize(2)
    val origin = IntArray(2)
    list.getLocationInWindow(origin)
    val (x, y) = origin
    val alice = list.getChildAt(0)
    val bob = list.getChildAt(3)
    val firstBounds = indicators[0].bounds
    assertThat(firstBounds.left).isEqualTo((x + list.width - INDICATOR_WIDTH_PX).toFloat())
    assertThat(firstBounds.right).isEqualTo((x + list.width).toFloat())
    assertThat(firstBounds.top).isEqualTo((y + alice.top).toFloat())
    assertThat(firstBounds.bottom).isEqualTo((y + alice.bottom).toFloat())
    assertThat(indicators[1].bounds.top).isEqualTo((y + bob.top).toFloat())
    // Each belongs to its row's node, the node whose bounds are the row's.
    for ((indicator, row) in listOf(indicators[0] to alice, indicators[1] to bob)) {
      val node = result.state.nodes.single { it.id == indicator.nodeId }
      assertThat(node.bounds.top).isEqualTo((y + row.top).toFloat())
      assertThat(node.bounds.bottom).isEqualTo((y + row.bottom).toFloat())
      assertThat(indicator.unobservable).isTrue()
    }
  }

  @Test
  fun nothingWithoutTheAdapter() {
    val list = expandableList(groups = listOf("Alice"), children = 1)
    layOut(list)

    assertThat(indicators(ViewCapture.capture(list.rootView).state.aspects)).isEmpty()
  }

  @Test
  fun nothingWhenTheDeclaredRangeIsEmpty() {
    val list = expandableList(groups = listOf("Alice"), children = 1)
    layOut(list)

    val none = ExpandableListIndicatorAdapter { IntRange.EMPTY }
    assertThat(indicators(ViewCapture.capture(list.rootView, listOf(none)).state.aspects)).isEmpty()
  }

  private fun indicators(aspects: List<Any>): List<UnverifiedAspect> =
    aspects.filterIsInstance<UnverifiedAspect>().filter {
      it.reason == ExpandableListIndicatorAdapter.REASON
    }

  private fun expandableList(groups: List<String>, children: Int): ExpandableListView {
    val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    val list = ExpandableListView(activity)
    list.setAdapter(Adapter(groups, children))
    val root = FrameLayout(activity)
    root.addView(list, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    activity.setContentView(root)
    return list
  }

  private fun layOut(list: ExpandableListView) {
    shadowOf(Looper.getMainLooper()).idle()
    list.setIndicatorBoundsRelative(list.width - INDICATOR_WIDTH_PX, list.width)
    list.requestLayout()
    shadowOf(Looper.getMainLooper()).idle()
  }

  private class Adapter(private val groups: List<String>, private val children: Int) :
    BaseExpandableListAdapter() {
    override fun getGroupCount() = groups.size

    override fun getChildrenCount(groupPosition: Int) = children

    override fun getGroup(groupPosition: Int) = groups[groupPosition]

    override fun getChild(groupPosition: Int, childPosition: Int) =
      "${groups[groupPosition]} $childPosition"

    override fun getGroupId(groupPosition: Int) = groupPosition.toLong()

    override fun getChildId(groupPosition: Int, childPosition: Int) =
      groupPosition * 100L + childPosition

    override fun hasStableIds() = true

    override fun getGroupView(
      groupPosition: Int,
      isExpanded: Boolean,
      convertView: View?,
      parent: ViewGroup,
    ): View = row(parent, getGroup(groupPosition))

    override fun getChildView(
      groupPosition: Int,
      childPosition: Int,
      isLastChild: Boolean,
      convertView: View?,
      parent: ViewGroup,
    ): View = row(parent, getChild(groupPosition, childPosition))

    override fun isChildSelectable(groupPosition: Int, childPosition: Int) = true

    private fun row(parent: ViewGroup, text: String): View =
      TextView(parent.context).apply {
        this.text = text
        minHeight = ROW_HEIGHT_PX
      }
  }

  private companion object {
    const val INDICATOR_WIDTH_PX = 80
    const val ROW_HEIGHT_PX = 96
  }
}
