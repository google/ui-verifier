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
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.diff.Verdict.MATCHED
import com.google.uiverification.diff.Verdict.UNMATCHED
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class CollectionsTest {

  @Test
  fun entries_areTheItemsOfTheList_orItsChildren() {
    val withItems = Collections.of(list(items = true))
    val withoutItems = Collections.of(list(items = false))

    for (c in listOf(withItems, withoutItems)) {
      assertThat(c.lists.map { it.id.value }).containsExactly("list")
      assertThat(c.entries.getValue(NodeId("list")).map { it.id.value })
        .containsExactly("list/0", "list/1")
        .inOrder()
      assertThat(c.listsOf(text("Alpha", "list/0/title0", 0))).containsExactly(NodeId("list"))
      assertThat(c.entryOf(text("Alpha", "list/0/title0", 0), NodeId("list")))
        .isEqualTo(NodeId("list/0"))
    }
  }

  /** Items deeper than the list's children, as the tabs of a `TabLayout`, are its entries. */
  @Test
  fun itemsBelowAnIntermediateNode_areTheEntries() {
    val state =
      ScreenState(
        emptyList(),
        listOf(
          node("tabs", null, collection = true),
          node("tabs/strip", "tabs"),
          node("tabs/strip/0", "tabs/strip", item = true),
          node("tabs/strip/1", "tabs/strip", item = true),
        ),
      )

    val c = Collections.of(state)

    assertThat(c.entries.getValue(NodeId("tabs")).map { it.id.value })
      .containsExactly("tabs/strip/0", "tabs/strip/1")
  }

  /**
   * The lists that hold a node are every list above it, the nearest first; the list node itself is
   * not inside its list, and an entry holds itself.
   */
  @Test
  fun listsOf_areTheListsAboveTheNode_nearestFirst() {
    val c = Collections.of(nestedCarousel())
    val inner = NodeId("outer/0/carousel")

    assertThat(c.listsOf(text("Rome", "outer/0/carousel/0/title", 0)))
      .containsExactly(inner, NodeId("outer"))
      .inOrder()
    assertThat(c.listsOf(text("Rome", "outer/0/carousel", 0))).containsExactly(NodeId("outer"))
    assertThat(c.listsOf(text("Rome", "outer", 0))).isEmpty()
    assertThat(c.entryOf(text("Rome", "outer/0/carousel/0/title", 0), NodeId("outer")))
      .isEqualTo(NodeId("outer/0"))
    assertThat(c.entryOf(text("Rome", "outer/0/carousel/0/title", 0), inner))
      .isEqualTo(NodeId("outer/0/carousel/0"))
    assertThat(c.entryOf(text("Rome", "outer/0", 0), NodeId("outer"))).isEqualTo(NodeId("outer/0"))
  }

  @Test
  fun sameList_matches() {
    val report = Diff.diff(capture(list(items = false)), capture(list(items = true)))

    assertThat(report.verdict).isEqualTo(MATCHED)
  }

  @Test
  fun textMovedOutOfTheListAtTheSamePlace_isUnmatchedOnList() {
    val migrated = list(items = false, outside = 1)

    val report = Diff.diff(capture(list(items = false)), capture(migrated))

    val unmatched = report.findings.filter { it.verdict == UNMATCHED }
    assertThat(unmatched.single().checks.filter { it.verdict == UNMATCHED })
      .containsExactly(Check(CollectionCheck.LIST, UNMATCHED, "node list", "none"))
  }

  /**
   * A text moved to another entry of the paired list is reported only: the entries of a list
   * without declared items are its child nodes, which can split one entry into several.
   */
  @Test
  fun textMovedToAnotherEntry_isReportOnlyOnListEntry() {
    // The second title is drawn by the first entry, at the same place.
    val migrated = list(items = false, titleOwner = 0)

    val report = Diff.diff(capture(list(items = false)), capture(migrated))

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.findings.map { it.verdict }).containsExactly(MATCHED, MATCHED)
    assertThat(report.entryCrossings.single().checks)
      .containsExactly(Check(CollectionCheck.ENTRY, UNMATCHED, "node list/1", "node list/0"))
    assertThat(ReportText.summary(report).lineSequence().first())
      .isEqualTo(
        "report-only: UNMATCHED legacy test / migrated test: list entry node list/1 -> node list/0"
      )
  }

  /** A list on one screen only is not grouped there: nothing to cross. */
  @Test
  fun listOnOneScreenOnly_checksNothing() {
    val plain =
      ScreenState(
        listOf(text("Alpha", "rows/0", 0), text("Bravo", "rows/1", 1)),
        listOf(node("rows", null), node("rows/0", "rows"), node("rows/1", "rows")),
      )

    assertThat(Diff.diff(capture(list(items = false)), capture(plain)).verdict).isEqualTo(MATCHED)
    assertThat(Diff.diff(capture(plain), capture(list(items = false))).verdict).isEqualTo(MATCHED)
  }

  /**
   * A carousel list inside a row of an outer list, against the same cards in a row that scrolls
   * without the collection contract (a `Row` with `horizontalScroll`): the carousel has no partner,
   * so whether the cards stay in their lists is unknown, and nothing is checked. Both directions.
   */
  @Test
  fun nestedListAgainstAGroupWithoutTheContract_checksNothing() {
    val plain =
      ScreenState(
        listOf(text("Rome", "lazy/0/scroll/0/title", 0), text("Bravo", "lazy/1/title", 1)),
        listOf(
          node("root", null),
          node("lazy", "root", rows(0, 2), collection = true),
          node("lazy/0", "lazy", rows(0, 0)),
          node("lazy/0/scroll", "lazy/0", rows(0, 0)),
          node("lazy/0/scroll/0", "lazy/0/scroll", PxRect(0f, 0f, 200f, 112f)),
          node("lazy/0/scroll/0/title", "lazy/0/scroll/0"),
          node("lazy/1", "lazy", rows(1, 1)),
          node("lazy/1/title", "lazy/1"),
        ),
      )

    for ((legacy, migrated) in listOf(nestedCarousel() to plain, plain to nestedCarousel())) {
      val report = Diff.diff(capture(legacy), capture(migrated))

      assertThat(report.verdict).isEqualTo(MATCHED)
      assertThat(report.entryCrossings).isEmpty()
    }
  }

  /**
   * A card that one screen draws in a carousel inside a list row and the other in the row itself,
   * outside its carousel, which keeps the other card: every list is paired, so the card left a
   * list. A carousel left with no card would hold nothing to pair it by, and stay unpaired.
   */
  @Test
  fun textMovedOutOfAPairedNestedList_isUnmatchedOnList() {
    val migrated =
      ScreenState(
        listOf(
          text("Rome", "lazy/0/title", 0),
          paris("lazy/0/row/0/title"),
          text("Bravo", "lazy/1/title", 1),
        ),
        listOf(
          node("root", null),
          node("lazy", "root", rows(0, 2), collection = true),
          node("lazy/0", "lazy", rows(0, 0)),
          node("lazy/0/title", "lazy/0"),
          node("lazy/0/row", "lazy/0", rows(0, 0), collection = true),
          node("lazy/0/row/0", "lazy/0/row", PxRect(200f, 0f, 400f, 112f)),
          node("lazy/0/row/0/title", "lazy/0/row/0"),
          node("lazy/1", "lazy", rows(1, 1)),
          node("lazy/1/title", "lazy/1"),
        ),
      )

    val report = Diff.diff(capture(nestedCarousel(paris = true)), capture(migrated))

    assertThat(report.findings.single { it.verdict == UNMATCHED }.checks)
      .contains(
        Check(CollectionCheck.LIST, UNMATCHED, "node outer/0/carousel in node outer", "node lazy")
      )
  }

  /**
   * Two lists against one list that shows the same rows, as a `NestedScrollView` of two
   * `RecyclerView`s migrated to one `LazyColumn`: the second list has no partner, so its rows are
   * not checked, and the rows of the paired list stay in it.
   */
  @Test
  fun twoListsMergedIntoOne_checksNothing() {
    val two =
      ScreenState(
        listOf(
          text("Alpha", "recent/0/t", 0),
          text("Bravo", "recent/1/t", 1),
          text("Charlie", "popular/0/t", 2),
        ),
        listOf(
          node("root", null),
          node("recent", "root", rows(0, 1), collection = true),
          node("recent/0", "recent", rows(0, 0)),
          node("recent/0/t", "recent/0"),
          node("recent/1", "recent", rows(1, 1)),
          node("recent/1/t", "recent/1"),
          node("popular", "root", rows(2, 2), collection = true),
          node("popular/0", "popular", rows(2, 2)),
          node("popular/0/t", "popular/0"),
        ),
      )

    val report = Diff.diff(capture(two), capture(lazyList("Alpha", "Bravo", "Charlie")))

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.entryCrossings).isEmpty()
  }

  /**
   * A footer below the list that the other screen draws as the last row of the list, at the same
   * place: every list is paired, and the footer scrolls with the list on one side only.
   */
  @Test
  fun footerMovedIntoTheList_isUnmatchedOnList() {
    val legacy =
      ScreenState(
        listOf(
          text("Alpha", "list/0/t", 0),
          text("Bravo", "list/1/t", 1),
          text("Charlie", "footer", 2),
        ),
        listOf(
          node("root", null),
          node("list", "root", rows(0, 1), collection = true),
          node("list/0", "list", rows(0, 0)),
          node("list/0/t", "list/0"),
          node("list/1", "list", rows(1, 1)),
          node("list/1/t", "list/1"),
          node("footer", "root", rows(2, 2)),
        ),
      )

    val report = Diff.diff(capture(legacy), capture(lazyList("Alpha", "Bravo", "Charlie")))

    assertThat(report.findings.single { it.verdict == UNMATCHED }.checks)
      .contains(Check(CollectionCheck.LIST, UNMATCHED, "none", "node lazy"))
  }

  /**
   * A known false report (docs/limitation.md): a sticky header that a View library draws as an
   * overlay above the `RecyclerView`, outside the list, against a Compose `stickyHeader`, inside
   * it. Every list is paired, and nothing in a static capture tells it from a row's text moved out
   * of the list at the same place, so it stays `UNMATCHED` on `list`.
   */
  @Test
  fun stickyHeaderOverlaidOutsideTheList_isUnmatchedOnList() {
    val overlay =
      ScreenState(
        listOf(
          text("Alpha", "header", 0),
          text("Bravo", "list/1/t", 1),
          text("Charlie", "list/2/t", 2),
        ),
        listOf(
          node("root", null),
          node("list", "root", rows(0, 2), collection = true),
          node("list/1", "list", rows(1, 1)),
          node("list/1/t", "list/1"),
          node("list/2", "list", rows(2, 2)),
          node("list/2/t", "list/2"),
          node("header", "root", rows(0, 0)),
        ),
      )

    val report = Diff.diff(capture(overlay), capture(lazyList("Alpha", "Bravo", "Charlie")))

    assertThat(report.findings.single { it.verdict == UNMATCHED }.checks)
      .contains(Check(CollectionCheck.LIST, UNMATCHED, "none", "node lazy"))
  }

  /**
   * A background image that a `LazyColumn` draws on its own node against an image behind a
   * `RecyclerView`: the list node itself is not inside its list, so neither image is in a list.
   */
  @Test
  fun aspectOnTheListNodeItself_isNotInsideTheList() {
    val behind =
      ScreenState(
        listOf(image("background", rows(0, 2)), text("Alpha", "list/0/t", 0)),
        listOf(
          node("root", null),
          node("background", "root", rows(0, 2)),
          node("list", "root", rows(0, 2), collection = true),
          node("list/0", "list", rows(0, 0)),
          node("list/0/t", "list/0"),
        ),
      )
    val onTheList =
      ScreenState(
        listOf(image("lazy", rows(0, 2)), text("Alpha", "lazy/0/t", 0)),
        listOf(
          node("root", null),
          node("lazy", "root", rows(0, 2), collection = true),
          node("lazy/0", "lazy", rows(0, 0)),
          node("lazy/0/t", "lazy/0"),
        ),
      )

    assertThat(Diff.diff(capture(behind), capture(onTheList)).verdict).isEqualTo(MATCHED)
    assertThat(Diff.diff(capture(onTheList), capture(behind)).verdict).isEqualTo(MATCHED)
  }

  /**
   * A text whose entry has no partner on the other screen gets no entry check: the migrated title
   * of the second row is drawn by a third entry that the legacy list does not have.
   */
  @Test
  fun textInAnEntryWithoutAPartner_checksNoEntry() {
    val legacy = lazyList("Alpha", "Bravo")
    val migrated =
      ScreenState(
        listOf(text("Alpha", "lazy/0/t", 0), text("Bravo", "lazy/2/t", 1)),
        listOf(
          node("root", null),
          node("lazy", "root", rows(0, 2), collection = true),
          node("lazy/0", "lazy", rows(0, 0)),
          node("lazy/0/t", "lazy/0"),
          node("lazy/1", "lazy", rows(1, 1)),
          node("lazy/2", "lazy", rows(2, 2)),
          node("lazy/2/t", "lazy/2"),
        ),
      )

    val report = Diff.diff(capture(legacy), capture(migrated))

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.entryCrossings).isEmpty()
  }

  /**
   * A dialog's list over the activity's list, on both sides, with the dialog drawn lower on the
   * migrated screen and the activity's list taller there: by position, each dialog list is nearer
   * the other screen's activity list. The lists pair by the rows they hold, dialog with dialog and
   * activity with activity, so the equivalent screens match.
   */
  @Test
  fun dialogListOverActivityList_pairsByContent() {
    val legacy = withDialog(activityList(height = 1200f), dialogList(top = 560f), inline = false)
    val migrated = withDialog(activityList(height = 1400f), dialogList(top = 540f), inline = false)

    val report = Diff.diff(capture(legacy), capture(migrated))

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.entryCrossings).isEmpty()
    assertThat(listPairs(legacy, migrated, report))
      .containsExactly("list -> list", "w1/list -> w1/list")
  }

  /** The same, with the migrated dialog's list drawn inline, over the activity's list. */
  @Test
  fun dialogListAgainstAnInlineList_pairsByContent() {
    val legacy = withDialog(activityList(height = 1200f), dialogList(top = 560f), inline = false)
    val migrated = withDialog(activityList(height = 1400f), dialogList(top = 540f), inline = true)

    val report = Diff.diff(capture(legacy), capture(migrated))

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.entryCrossings).isEmpty()
    assertThat(listPairs(legacy, migrated, report))
      .containsExactly("list -> list", "w1/list -> root/list")
  }

  /** A row's text of the dialog's list drawn outside that list, at the same place, is found. */
  @Test
  fun textMovedOutOfTheDialogList_isUnmatchedOnList() {
    val legacy = withDialog(activityList(height = 1200f), dialogList(top = 560f), inline = false)
    val migrated =
      withDialog(
        activityList(height = 1400f),
        dialogList(top = 540f, outside = true),
        inline = false,
      )

    val report = Diff.diff(capture(legacy), capture(migrated))

    assertThat(report.findings.single { it.verdict == UNMATCHED }.checks)
      .contains(Check(CollectionCheck.LIST, UNMATCHED, "node w1/list", "none"))
  }

  /**
   * A pager whose page holds a title and a list of rows, all with the same bounds; the legacy pager
   * has one more list between the pager and its page, as the inner `RecyclerView` of a
   * `ViewPager2`. The page's list pairs with the list of the same rows, the legacy pager with the
   * migrated one, and the extra list stays unpaired, so the title is not checked against it.
   */
  @Test
  fun nestedListsWithTheSameBounds_pairByWhatTheyHold() {
    val legacy = pager(extraList = true)
    val migrated = pager(extraList = false)

    val report = Diff.diff(capture(legacy), capture(migrated))

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(listPairs(legacy, migrated, report))
      .containsExactly("pager -> pager", "pager/inner/0/list -> pager/0/list")
  }

  /**
   * Two lists of two rows each, under a header, against one list that holds the header and the four
   * rows: the migrated list holds as much of each legacy list, so it is ambiguous, stays unpaired,
   * and the header moved into it is not checked.
   */
  @Test
  fun listHoldingTwoListsEqually_staysUnpaired() {
    val two =
      ScreenState(
        listOf(
          text("Header", "header", 0),
          text("Alpha", "recent/0/t", 1),
          text("Bravo", "recent/1/t", 2),
          text("Charlie", "popular/0/t", 3),
          text("Delta", "popular/1/t", 4),
        ),
        listOf(
          node("root", null),
          node("header", "root", rows(0, 0)),
          node("recent", "root", rows(1, 2), collection = true),
          node("recent/0", "recent", rows(1, 1)),
          node("recent/0/t", "recent/0"),
          node("recent/1", "recent", rows(2, 2)),
          node("recent/1/t", "recent/1"),
          node("popular", "root", rows(3, 4), collection = true),
          node("popular/0", "popular", rows(3, 3)),
          node("popular/0/t", "popular/0"),
          node("popular/1", "popular", rows(4, 4)),
          node("popular/1/t", "popular/1"),
        ),
      )
    val one = lazyList("Header", "Alpha", "Bravo", "Charlie", "Delta", lastRow = 4)

    val report = Diff.diff(capture(two), capture(one))

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.entryCrossings).isEmpty()
    assertThat(listPairs(two, one, report)).isEmpty()
  }

  /**
   * An outer list `outer` of two rows; the first row holds a carousel list `outer/0/carousel` with
   * the card "Rome", and with [paris] a second card "Paris", the second row the title "Bravo".
   */
  private fun nestedCarousel(paris: Boolean = false): ScreenState {
    val aspects =
      arrayListOf(text("Rome", "outer/0/carousel/0/title", 0), text("Bravo", "outer/1/title", 1))
    val nodes =
      arrayListOf(
        node("root", null),
        node("outer", "root", rows(0, 2), collection = true),
        node("outer/0", "outer", rows(0, 0)),
        node("outer/0/carousel", "outer/0", rows(0, 0), collection = true),
        node("outer/0/carousel/0", "outer/0/carousel", PxRect(0f, 0f, 200f, 112f)),
        node("outer/0/carousel/0/title", "outer/0/carousel/0"),
        node("outer/1", "outer", rows(1, 1)),
        node("outer/1/title", "outer/1"),
      )
    if (paris) {
      aspects += paris("outer/0/carousel/1/title")
      nodes += node("outer/0/carousel/1", "outer/0/carousel", PxRect(200f, 0f, 400f, 112f))
      nodes += node("outer/0/carousel/1/title", "outer/0/carousel/1")
    }
    return ScreenState(aspects, nodes)
  }

  /** The card "Paris" of node [node], right of the first card. */
  private fun paris(node: String): TextAspect =
    text("Paris", node, 0).let { it.copy(bounds = it.bounds.moved(200f, 0f)) }

  /** A list `lazy` with one entry `lazy/<i>` per title, on rows 0 to [lastRow]. */
  private fun lazyList(vararg titles: String, lastRow: Int = 2): ScreenState {
    val nodes =
      arrayListOf(node("root", null), node("lazy", "root", rows(0, lastRow), collection = true))
    val aspects = ArrayList<Aspect>()
    for ((i, title) in titles.withIndex()) {
      nodes += node("lazy/$i", "lazy", rows(i, i))
      nodes += node("lazy/$i/t", "lazy/$i")
      aspects += text(title, "lazy/$i/t", i)
    }
    return ScreenState(aspects, nodes)
  }

  /** The activity's list `list`, [height] px tall, with the rows "Alpha" and "Bravo". */
  private fun activityList(height: Float): ScreenState =
    ScreenState(
      listOf(text("Alpha", "list/0/t", 0), text("Bravo", "list/1/t", 1)),
      listOf(
        node("root", null),
        node("list", "root", PxRect(0f, 0f, 600f, height), collection = true),
        node("list/0", "list", rows(0, 0)),
        node("list/0/t", "list/0"),
        node("list/1", "list", rows(1, 1)),
        node("list/1/t", "list/1"),
      ),
    )

  /**
   * A dialog's list `list`, 240 px tall from [top], with the rows "Delta" and "Echo" at the same
   * place whatever [top]; with [outside], the dialog draws "Echo" from a node outside its list.
   */
  private fun dialogList(top: Float, outside: Boolean = false): ScreenState {
    val nodes =
      arrayListOf(
        node("dialog", null, PxRect(150f, top, 450f, top + 240f)),
        node("list", "dialog", PxRect(150f, top, 450f, top + 240f), collection = true),
        node("list/0", "list", PxRect(150f, 590f, 450f, 650f)),
        node("list/0/t", "list/0"),
      )
    val echo = if (outside) "footer" else "list/1"
    nodes += node(echo, if (outside) "dialog" else "list", PxRect(150f, 670f, 450f, 730f))
    nodes += node("$echo/t", echo)
    return ScreenState(
      listOf(dialogText("Delta", "list/0/t", 600f), dialogText("Echo", "$echo/t", 680f)),
      nodes,
    )
  }

  /**
   * [activity] with [dialog] over it: in a window of its own, whose node ids start with `w1/`, or,
   * when [inline], under the activity's root node.
   */
  private fun withDialog(activity: ScreenState, dialog: ScreenState, inline: Boolean): ScreenState {
    val prefix = if (inline) "root/" else "w1/"
    fun moved(id: NodeId) = NodeId(prefix + id.value)
    val nodes = ArrayList(activity.nodes)
    for (node in dialog.nodes) {
      val parent = node.parentId?.let(::moved) ?: if (inline) NodeId("root") else null
      nodes += node.copy(id = moved(node.id), parentId = parent)
    }
    val aspects = ArrayList(activity.aspects)
    for (aspect in dialog.aspects) {
      val t = aspect as TextAspect
      aspects += t.copy(nodeId = moved(t.nodeId))
    }
    return ScreenState(aspects, nodes)
  }

  /** A text of the dialog, at [top]. */
  private fun dialogText(value: String, node: String, top: Float): TextAspect =
    text(value, node, 0)
      .copy(
        bounds = PxRect(200f, top, 290f, top + 32f),
        firstBaseline = top + 26f,
        lastBaseline = top + 26f,
      )

  /**
   * A pager `pager` whose page holds the title "Rome" and the list `.../list` of the rows "Alpha"
   * and "Bravo", every node with the same bounds; with [extraList], one more list lies between the
   * pager and its page.
   */
  private fun pager(extraList: Boolean): ScreenState {
    val page = if (extraList) "pager/inner/0" else "pager/0"
    val nodes = arrayListOf(node("root", null), node("pager", "root", collection = true))
    if (extraList) nodes += node("pager/inner", "pager", collection = true)
    nodes += node(page, page.substringBeforeLast("/"))
    nodes += node("$page/title", page)
    nodes += node("$page/list", page, collection = true)
    nodes += node("$page/list/0", "$page/list", rows(1, 1))
    nodes += node("$page/list/0/t", "$page/list/0")
    nodes += node("$page/list/1", "$page/list", rows(2, 2))
    nodes += node("$page/list/1/t", "$page/list/1")
    val aspects =
      listOf(
        text("Rome", "$page/title", 0),
        text("Alpha", "$page/list/0/t", 1),
        text("Bravo", "$page/list/1/t", 2),
      )
    return ScreenState(aspects, nodes)
  }

  /**
   * The paired lists of [legacy] and [migrated] by the content pairs of [report], as `<legacy id>
   * -> <migrated id>`.
   */
  private fun listPairs(
    legacy: ScreenState,
    migrated: ScreenState,
    report: DiffReport,
  ): List<String> =
    CollectionPairing.of(legacy, migrated, report).lists.map { (l, m) ->
      "${l.value} -> ${m.value}"
    }

  /** The bounds of rows [first] to [last], 112 px each. */
  private fun rows(first: Int, last: Int) = PxRect(0f, first * 112f, 600f, (last + 1) * 112f)

  private fun image(node: String, bounds: PxRect) =
    ImageAspect(NodeId(node), bounds, "test", ImageFingerprint("ff00".repeat(36)))

  /**
   * Two rows that swap places: the titles pair by their characters and moved, which is style, and
   * the order check makes the swap a component difference (docs/diff.md, "The order of list
   * entries"). The migrated rows declare no list: the legacy list gives the order.
   */
  @Test
  fun swappedRows_areUnmatchedOnListOrder_alsoAgainstRowsWithoutAList() {
    val report =
      Diff.diff(
        capture(rowScreen(listOf("Alpha", "Bravo"), list = true)),
        capture(rowScreen(listOf("Bravo", "Alpha"), list = false)),
      )

    val orders =
      report.findings.map { f -> f.checks.filter { it.dimension == CollectionCheck.ORDER } }
    assertThat(orders)
      .containsExactly(
        listOf(Check(CollectionCheck.ORDER, UNMATCHED, "above \"Bravo\"", "below \"Bravo\"")),
        listOf(Check(CollectionCheck.ORDER, UNMATCHED, "below \"Alpha\"", "above \"Alpha\"")),
      )
    assertThat(report.verdict(Category.COMPONENT)).isEqualTo(UNMATCHED)
  }

  /** Rows in the same order, and rows that no list holds on either screen, are not ordered. */
  @Test
  fun rowsInOrder_orWithoutAList_haveNoListOrder() {
    val inOrder =
      Diff.diff(
        capture(rowScreen(listOf("Alpha", "Bravo"), list = true)),
        capture(rowScreen(listOf("Alpha", "Bravo"), list = false)),
      )
    val noList =
      Diff.diff(
        capture(rowScreen(listOf("Alpha", "Bravo"), list = false)),
        capture(rowScreen(listOf("Bravo", "Alpha"), list = false)),
      )

    assertThat(inOrder.verdict).isEqualTo(MATCHED)
    for (report in listOf(inOrder, noList)) {
      assertThat(report.findings).isNotEmpty()
      for (finding in report.findings) {
        assertThat(finding.checks.map { it.dimension }).doesNotContain(CollectionCheck.ORDER)
      }
    }
  }

  /** A title that another text of a screen repeats is not unique, and takes no part. */
  @Test
  fun swappedRowsOfRepeatedTitles_haveNoListOrder() {
    val repeated = rowScreen(listOf("Bravo", "Alpha"), list = false)
    val migrated =
      ScreenState(
        repeated.aspects + text("Alpha", "other", 3),
        repeated.nodes + node("other", "root"),
      )

    val report =
      Diff.diff(capture(rowScreen(listOf("Alpha", "Bravo"), list = true)), capture(migrated))

    assertThat(report.findings).isNotEmpty()
    for (finding in report.findings) {
      assertThat(finding.checks.map { it.dimension }).doesNotContain(CollectionCheck.ORDER)
    }
  }

  /** A screen of a row per title in [titles], top to bottom, in a list if [list]. */
  private fun rowScreen(titles: List<String>, list: Boolean): ScreenState {
    val nodes = arrayListOf(node("root", null), node("list", "root", collection = list))
    val aspects = ArrayList<Aspect>()
    for ((i, title) in titles.withIndex()) {
      nodes += node("list/$i", "list")
      nodes += node("list/$i/title", "list/$i")
      aspects += text(title, "list/$i/title", i)
    }
    return ScreenState(aspects, nodes)
  }

  /**
   * A list `list` of two entries `list/0` and `list/1`, each with a title; [outside] draws that
   * entry's title from a node outside the list, and [titleOwner] draws the second title from the
   * entry of that index.
   */
  private fun list(items: Boolean, outside: Int = -1, titleOwner: Int = 1): ScreenState {
    val nodes =
      arrayListOf(
        node("root", null),
        node("list", "root", collection = true),
        node("list/0", "list", item = items),
        node("list/1", "list", item = items),
        node("other", "root"),
      )
    val aspects = ArrayList<Aspect>()
    for ((i, title) in listOf("Alpha", "Bravo").withIndex()) {
      val owner =
        when {
          i == outside -> "other"
          i == 1 -> "list/$titleOwner"
          else -> "list/$i"
        }
      val id = "$owner/title$i"
      nodes += node(id, owner)
      aspects += text(title, id, i)
    }
    return ScreenState(aspects, nodes)
  }

  private fun node(
    id: String,
    parent: String?,
    bounds: PxRect = PxRect(0f, 0f, 600f, 600f),
    collection: Boolean = false,
    item: Boolean = false,
  ) = CaptureNode(NodeId(id), parent?.let(::NodeId), bounds, collection, item)

  private fun text(value: String, node: String, row: Int): TextAspect {
    val top = row * 112f + 40f
    return TextAspect(
      NodeId(node),
      PxRect(0f, top, 90f, top + 32f),
      "test",
      value,
      lineCount = 1,
      firstBaseline = top + 26f,
      lastBaseline = top + 26f,
      TextStyle(color = Argb(0xFF000000.toInt()), fontSize = 32f, fontWeight = 400, italic = false),
    )
  }

  private fun capture(state: ScreenState) =
    CaptureResult(
      2f,
      CaptureConditions(
        screenWidthDp = 400,
        screenHeightDp = 800,
        fontScale = 1f,
        layoutDirection = CaptureConditions.LayoutDirection.LTR,
        night = false,
      ),
      state,
      ProbedState(state, emptyList(), unverified = null, restored = true),
    )
}
