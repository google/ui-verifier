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

@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE", "ERROR_SUPPRESSION")

package com.google.uiverification.capture.compose

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.Nodes
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.capture.view.ViewTraversal
import com.google.uiverification.testing.TestMainLooper
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * R1 empirical experiments for OR-alternative drawable groups:
 * 1. [LayoutNodeBridge.drawNodes] vs. unwrapped [DelegatingNode] behavior (coordinates identity,
 *    ink boxes, IoU, RippleNode, Material 3 `OutlinedCard`, and `Text`).
 * 2. 6x6 4-bit fingerprint dilution vs. perimeter/edge-band fingerprint across card sizes, shapes,
 *    border widths (including low-contrast M3 `outlineVariant` and `0.5.dp` hairlines), and screen
 *    densities (`mdpi` 1x, `xhdpi` 2x, `xxhdpi` 3x) for matched pairs and mutants (border deleted,
 *    border color, corner radius). Perimeter-band comparison is scoped to Compose-to-Compose (same
 *    Skia renderer on both sides), where drawables decide.
 * 3. Stacked translucent backgrounds composited onto one bitmap vs. pre-blended single background.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrawableAlternativeExperimentTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  // ---------------------------------------------------------------------------
  // Experiment 1: LayoutNodeBridge.drawNodes vs. DelegatingNode unwrapping
  // ---------------------------------------------------------------------------

  @OptIn(ComposeInternalsWorkaround::class)
  @Test
  fun exp1_drawNodesBehavior_sameCoordinatorBackgroundAndBorder() {
    val shapes =
      listOf(
        "Rectangle" to RectangleShape,
        "Rounded12" to RoundedCornerShape(12.dp),
        "Circle" to CircleShape,
      )
    for ((name, shape) in shapes) {
      val target = renderTarget {
        Box(
          Modifier.size(120.dp, 60.dp).background(BG_COLOR, shape).border(1.dp, BORDER_COLOR, shape)
        )
      }
      val bridgeNodes = LayoutNodeBridge.drawNodes(target.layoutInfo)
      val unwrapped = unwrappedDrawNodes(target.layoutInfo)
      val sameCoords = unwrapped.size == 2 && unwrapped[0].coordinates === unwrapped[1].coordinates
      val boxes = ArrayList<PxRect?>()
      val nonZeroCounts = ArrayList<Int>()
      val names = ArrayList<String>()
      for (dn in unwrapped) {
        val pixels = drawSingle(target, dn)
        boxes += inkBoxInWindow(pixels, dn.coordinates.size.width, dn.coordinates.size.height, dn)
        nonZeroCounts += countNonZeroAlpha(pixels)
        names += dn.node.javaClass.simpleName
      }
      val iou =
        if (boxes.size == 2 && boxes[0] != null && boxes[1] != null) {
          iou(boxes[0]!!, boxes[1]!!)
        } else {
          0f
        }
      println(
        "EXP1_BG_BORDER[$name]: bridgeCount=${bridgeNodes.size}, unwrappedCount=${unwrapped.size}, " +
          "names=$names, measures=${unwrapped.map { it.measures }}, sameCoords=$sameCoords, " +
          "boxes=$boxes, nonZeroPx=$nonZeroCounts, iou=$iou"
      )
      // LayoutNodeBridge.drawNodes now unwraps DelegatingNode (BorderModifierNode ->
      // CacheDrawModifierNodeImpl), matching unwrappedDrawNodes.
      assertThat(bridgeNodes).hasSize(2)
      // Unwrapping DelegatingNode finds both BackgroundNode and Border's CacheDrawModifierNodeImpl.
      assertThat(unwrapped).hasSize(2)
      assertThat(unwrapped[0].measures).isFalse()
      assertThat(unwrapped[1].measures).isFalse()
      assertThat(sameCoords).isTrue()
      assertThat(iou).isEqualTo(1.0f)
    }
  }

  @OptIn(ComposeInternalsWorkaround::class)
  @Test
  fun exp1_drawNodesBehavior_paddingBetweenBackgroundAndBorder() {
    val target = renderTarget {
      Box(
        Modifier.size(120.dp, 60.dp).background(BG_COLOR).padding(8.dp).border(1.dp, BORDER_COLOR)
      )
    }
    val bridgeNodes = LayoutNodeBridge.drawNodes(target.layoutInfo)
    val unwrapped = unwrappedDrawNodes(target.layoutInfo)
    val sameCoords = unwrapped.size == 2 && unwrapped[0].coordinates === unwrapped[1].coordinates
    val boxes = ArrayList<PxRect?>()
    for (dn in unwrapped) {
      val pixels = drawSingle(target, dn)
      boxes += inkBoxInWindow(pixels, dn.coordinates.size.width, dn.coordinates.size.height, dn)
    }
    val iou =
      if (boxes.size == 2 && boxes[0] != null && boxes[1] != null) {
        iou(boxes[0]!!, boxes[1]!!)
      } else {
        0f
      }
    println(
      "EXP1_PADDING_SPLIT: bridgeCount=${bridgeNodes.size}, unwrappedCount=${unwrapped.size}, " +
        "measures=${unwrapped.map { it.measures }}, sameCoords=$sameCoords, " +
        "sizes=${unwrapped.map { it.coordinates.size }}, boxes=$boxes, iou=$iou"
    )
    assertThat(bridgeNodes).hasSize(2)
    assertThat(unwrapped).hasSize(2)
    assertThat(sameCoords).isFalse()
  }

  @OptIn(ComposeInternalsWorkaround::class)
  @Test
  fun exp1_drawNodesBehavior_clickableRippleIdle() {
    // 1. Default clickable {} (no explicit interactionSource): indication node is created lazily.
    val lazyTarget = renderTarget {
      MaterialTheme { Box(Modifier.size(120.dp, 60.dp).background(BG_COLOR).clickable {}) }
    }
    val lazyBridge = LayoutNodeBridge.drawNodes(lazyTarget.layoutInfo)
    val lazyUnwrapped = unwrappedDrawNodes(lazyTarget.layoutInfo)
    val lazyNames = lazyUnwrapped.map { it.node.javaClass.simpleName }
    println(
      "EXP1_CLICKABLE_LAZY: bridgeCount=${lazyBridge.size}, unwrappedCount=${lazyUnwrapped.size}, " +
        "names=$lazyNames"
    )

    // 2. Eager Material3 clickable (explicit interactionSource + LocalIndication, as used by
    // Surface/Card/Button): RippleNode is attached immediately.
    val eagerTarget = renderTarget {
      MaterialTheme {
        val interactionSource = remember { MutableInteractionSource() }
        Box(
          Modifier.size(120.dp, 60.dp).background(BG_COLOR).clickable(
            interactionSource = interactionSource,
            indication = LocalIndication.current,
          ) {}
        )
      }
    }
    val eagerBridge = LayoutNodeBridge.drawNodes(eagerTarget.layoutInfo)
    val eagerUnwrapped = unwrappedDrawNodes(eagerTarget.layoutInfo)
    val eagerCounts = ArrayList<Int>()
    val eagerNames = ArrayList<String>()
    for (dn in eagerUnwrapped) {
      eagerCounts += countNonZeroAlpha(drawSingle(eagerTarget, dn))
      eagerNames += dn.node.javaClass.simpleName
    }
    val eagerSameCoords =
      eagerUnwrapped.size >= 2 &&
        eagerUnwrapped.all { it.coordinates === eagerUnwrapped[0].coordinates }
    println(
      "EXP1_CLICKABLE_EAGER_M3: bridgeCount=${eagerBridge.size}, unwrappedCount=${eagerUnwrapped.size}, " +
        "names=$eagerNames, measures=${eagerUnwrapped.map { it.measures }}, " +
        "sameCoords=$eagerSameCoords, nonZeroPx=$eagerCounts"
    )

    assertThat(lazyUnwrapped).hasSize(1)
    assertThat(eagerBridge).hasSize(2)
    assertThat(eagerUnwrapped).hasSize(2)
    assertThat(eagerSameCoords).isTrue()
    // BackgroundNode draws all pixels; idle RippleNode draws 0 pixels.
    assertThat(eagerCounts[0]).isGreaterThan(0)
    assertThat(eagerCounts[1]).isEqualTo(0)
  }

  @OptIn(ComposeInternalsWorkaround::class)
  @Test
  fun exp1_drawNodesBehavior_backgroundAndSmallBadgeDrawBehind() {
    val target = renderTarget {
      Box(
        Modifier.size(300.dp, 200.dp).background(Color.White).drawBehind {
          drawRect(
            Color.Red,
            topLeft = Offset(size.width - 16.dp.toPx(), 0f),
            size = Size(16.dp.toPx(), 16.dp.toPx()),
          )
        }
      )
    }
    val drawNodes = unwrappedDrawNodes(target.layoutInfo)
    val sameCoords = drawNodes.size == 2 && drawNodes[0].coordinates === drawNodes[1].coordinates
    val boxes = ArrayList<PxRect?>()
    for (dn in drawNodes) {
      val pixels = drawSingle(target, dn)
      boxes += inkBoxInWindow(pixels, dn.coordinates.size.width, dn.coordinates.size.height, dn)
    }
    val iou =
      if (boxes.size == 2 && boxes[0] != null && boxes[1] != null) {
        iou(boxes[0]!!, boxes[1]!!)
      } else {
        0f
      }
    println(
      "EXP1_SMALL_BADGE: count=${drawNodes.size}, sameCoords=$sameCoords, boxes=$boxes, iou=$iou"
    )
    assertThat(drawNodes).hasSize(2)
    assertThat(sameCoords).isTrue()
    assertThat(iou).isLessThan(0.01f)
  }

  @OptIn(ComposeInternalsWorkaround::class)
  @Test
  fun exp1_drawNodesBehavior_material3OutlinedCardAndText() {
    val root =
      ComposeView(activity).apply {
        setContent {
          MaterialTheme {
            Box(Modifier.fillMaxSize()) {
              OutlinedCard(
                modifier = Modifier.size(120.dp, 60.dp),
                border = BorderStroke(1.dp, BORDER_COLOR),
              ) {
                Text("Hello")
              }
            }
          }
        }
      }
    activity.setContentView(root)
    check(ScreenSettle.settle(root, TestMainLooper::idle))
    val host =
      ViewTraversal.visibleNodes(activity.window.decorView).single {
        LayoutNodeBridge.root(it.view) != null
      }
    val nodes = ComposeTraversal.visibleNodes(host)
    var cardNodeCount = 0
    var textNodeCount = 0
    for ((nodeIdx, node) in nodes.withIndex()) {
      val bridgeNodes = LayoutNodeBridge.drawNodes(node.layoutInfo)
      val unwrapped = unwrappedDrawNodes(node.layoutInfo)
      if (unwrapped.isEmpty()) continue
      val names = ArrayList<String>()
      val measures = ArrayList<Boolean>()
      val nonZeroCounts = ArrayList<Int>()
      val boxes = ArrayList<PxRect?>()
      for (dn in unwrapped) {
        names += dn.node.javaClass.simpleName
        measures += dn.measures
        val pixels = drawSingle(node, dn)
        nonZeroCounts += countNonZeroAlpha(pixels)
        boxes += inkBoxInWindow(pixels, dn.coordinates.size.width, dn.coordinates.size.height, dn)
      }
      val sameCoords =
        unwrapped.size >= 2 && unwrapped.all { it.coordinates === unwrapped[0].coordinates }
      val pairIou =
        if (boxes.size >= 2 && boxes[0] != null && boxes[1] != null) {
          iou(boxes[0]!!, boxes[1]!!)
        } else {
          -1f
        }
      println(
        "EXP1_M3_CARD_NODE[$nodeIdx]: bridgeCount=${bridgeNodes.size}, " +
          "unwrappedCount=${unwrapped.size}, names=$names, measures=$measures, " +
          "sameCoords=$sameCoords, nonZeroPx=$nonZeroCounts, iou=$pairIou"
      )
      if (unwrapped.size >= 2 && measures.all { !it }) {
        cardNodeCount++
        assertThat(sameCoords).isTrue()
        assertThat(pairIou).isEqualTo(1.0f)
      }
      if (measures.any { it }) {
        textNodeCount++
      }
    }
    assertThat(cardNodeCount).isEqualTo(1)
    assertThat(textNodeCount).isEqualTo(1)
  }

  // ---------------------------------------------------------------------------
  // Experiment 2: 6x6 4-bit fingerprint dilution vs. Perimeter/edge-band
  // ---------------------------------------------------------------------------

  @OptIn(ComposeInternalsWorkaround::class)
  @Test
  fun exp2_fingerprintDilutionVsPerimeterBand() {
    val sizes = listOf(48.dp to 48.dp, 120.dp to 60.dp, 300.dp to 200.dp)
    val shapes =
      listOf(
        ShapeCase("Rect", RectangleShape, RoundedCornerShape(12.dp)),
        ShapeCase("Round12", RoundedCornerShape(12.dp), RoundedCornerShape(4.dp)),
        ShapeCase("Circle", CircleShape, RoundedCornerShape(4.dp)),
      )
    val borderWidths = listOf(1.dp, 2.dp)
    val bandWidthsPx = listOf(2, 3, 4, 6, 8)

    var maxMatched6x6 = 0
    var minDeleted6x6 = Int.MAX_VALUE
    var deleted6x6Caught = 0
    var totalCases = 0

    val maxMatchedBand = IntArray(bandWidthsPx.size)
    val minDeletedBand = IntArray(bandWidthsPx.size) { Int.MAX_VALUE }
    val minColorMutantBand = IntArray(bandWidthsPx.size) { Int.MAX_VALUE }
    val minRadiusMutantBand = IntArray(bandWidthsPx.size) { Int.MAX_VALUE }
    val deletedCaughtBand = IntArray(bandWidthsPx.size)
    val colorCaughtBand = IntArray(bandWidthsPx.size)
    val radiusCaughtBand = IntArray(bandWidthsPx.size)

    println(
      "EXP2_HEADER: size | shape | border | 6x6(match/del/col/rad) | " +
        bandWidthsPx.joinToString(" | ") { "band${it}px(m/d/c/r)" }
    )

    for ((wDp, hDp) in sizes) {
      for (sc in shapes) {
        for (bw in borderWidths) {
          totalCases++

          // A: Split background + border composited onto one bitmap (with DelegatingNode
          // unwrapped).
          val splitTarget = renderTarget {
            Box(
              Modifier.size(wDp, hDp)
                .background(BG_COLOR, sc.shape)
                .border(bw, BORDER_COLOR, sc.shape)
            )
          }
          val splitBmp = compositeUnwrappedDrawNodes(splitTarget)

          // B: Single drawWithCache drawing outline fill + clipped border stroke.
          val unifiedTarget = renderTarget {
            Box(
              Modifier.size(wDp, hDp).drawWithCache {
                val outline = sc.shape.createOutline(size, layoutDirection, this)
                val clip = Path().apply { addOutline(outline) }
                val strokePx = bw.toPx()
                onDrawBehind {
                  clipPath(clip) {
                    drawRect(BG_COLOR)
                    drawPath(clip, BORDER_COLOR, style = Stroke(width = strokePx * 2f))
                  }
                }
              }
            )
          }
          val unifiedBmp = compositeUnwrappedDrawNodes(unifiedTarget)

          // M1: Border deleted.
          val deletedTarget = renderTarget {
            Box(Modifier.size(wDp, hDp).background(BG_COLOR, sc.shape))
          }
          val deletedBmp = compositeUnwrappedDrawNodes(deletedTarget)

          // M2: Border color changed (Red -> Green).
          val colorTarget = renderTarget {
            Box(
              Modifier.size(wDp, hDp)
                .background(BG_COLOR, sc.shape)
                .border(bw, MUTANT_BORDER_COLOR, sc.shape)
            )
          }
          val colorBmp = compositeUnwrappedDrawNodes(colorTarget)

          // M3: Corner radius changed.
          val radiusTarget = renderTarget {
            Box(
              Modifier.size(wDp, hDp)
                .background(BG_COLOR, sc.mutantShape)
                .border(bw, BORDER_COLOR, sc.mutantShape)
            )
          }
          val radiusBmp = compositeUnwrappedDrawNodes(radiusTarget)

          val fpSplit = ImageFingerprint.of(splitBmp.pixels, splitBmp.width, splitBmp.height)
          val fpUnified =
            ImageFingerprint.of(unifiedBmp.pixels, unifiedBmp.width, unifiedBmp.height)
          val fpDeleted =
            ImageFingerprint.of(deletedBmp.pixels, deletedBmp.width, deletedBmp.height)
          val fpColor = ImageFingerprint.of(colorBmp.pixels, colorBmp.width, colorBmp.height)
          val fpRadius = ImageFingerprint.of(radiusBmp.pixels, radiusBmp.width, radiusBmp.height)

          val d6Match = fpSplit.maxDifference(fpUnified)
          val d6Del = fpSplit.maxDifference(fpDeleted)
          val d6Col = fpSplit.maxDifference(fpColor)
          val d6Rad = fpSplit.maxDifference(fpRadius)

          maxMatched6x6 = max(maxMatched6x6, d6Match)
          minDeleted6x6 = min(minDeleted6x6, d6Del)
          if (d6Del >= 2) deleted6x6Caught++

          val bandParts = ArrayList<String>()
          for ((idx, bandPx) in bandWidthsPx.withIndex()) {
            val pbSplit =
              perimeterFingerprint(splitBmp.pixels, splitBmp.width, splitBmp.height, bandPx)
            val pbUnified =
              perimeterFingerprint(unifiedBmp.pixels, unifiedBmp.width, unifiedBmp.height, bandPx)
            val pbDeleted =
              perimeterFingerprint(deletedBmp.pixels, deletedBmp.width, deletedBmp.height, bandPx)
            val pbColor =
              perimeterFingerprint(colorBmp.pixels, colorBmp.width, colorBmp.height, bandPx)
            val pbRadius =
              perimeterFingerprint(radiusBmp.pixels, radiusBmp.width, radiusBmp.height, bandPx)

            val dm = maxDiff(pbSplit, pbUnified)
            val dd = maxDiff(pbSplit, pbDeleted)
            val dc = maxDiff(pbSplit, pbColor)
            val dr = maxDiff(pbSplit, pbRadius)

            maxMatchedBand[idx] = max(maxMatchedBand[idx], dm)
            minDeletedBand[idx] = min(minDeletedBand[idx], dd)
            minColorMutantBand[idx] = min(minColorMutantBand[idx], dc)
            minRadiusMutantBand[idx] = min(minRadiusMutantBand[idx], dr)
            if (dd >= 2) deletedCaughtBand[idx]++
            if (dc >= 2) colorCaughtBand[idx]++
            if (dr >= 2) radiusCaughtBand[idx]++

            bandParts += "$dm/$dd/$dc/$dr"
          }

          println(
            "EXP2_ROW: ${wDp.value.toInt()}x${hDp.value.toInt()} | ${sc.name} | ${bw.value.toInt()}dp | " +
              "$d6Match/$d6Del/$d6Col/$d6Rad | ${bandParts.joinToString(" | ")}"
          )
        }
      }
    }

    println(
      "EXP2_SUMMARY_6x6: totalCases=$totalCases, maxMatched=$maxMatched6x6, " +
        "minDeleted=$minDeleted6x6, deletedCaught(>=2)=$deleted6x6Caught/$totalCases"
    )
    for ((idx, bandPx) in bandWidthsPx.withIndex()) {
      println(
        "EXP2_SUMMARY_BAND_${bandPx}px: maxMatched=${maxMatchedBand[idx]}, " +
          "minDel=${minDeletedBand[idx]} (${deletedCaughtBand[idx]}/$totalCases), " +
          "minCol=${minColorMutantBand[idx]} (${colorCaughtBand[idx]}/$totalCases), " +
          "minRad=${minRadiusMutantBand[idx]} (${radiusCaughtBand[idx]}/$totalCases)"
      )
    }

    // Core R1 assertions:
    // 1. Standard 6x6 fails to catch 1.dp border deletion on 300x200 dp (minDeleted <= 1).
    assertThat(minDeleted6x6).isAtMost(1)
    // 2. At least one perimeter band width catches 100% of all 3 mutant classes with matched <= 1.
    var foundCleanBand = false
    for (idx in bandWidthsPx.indices) {
      if (
        maxMatchedBand[idx] <= 1 &&
          deletedCaughtBand[idx] == totalCases &&
          colorCaughtBand[idx] == totalCases &&
          radiusCaughtBand[idx] == totalCases
      ) {
        foundCleanBand = true
      }
    }
    assertThat(foundCleanBand).isTrue()
  }

  @OptIn(ComposeInternalsWorkaround::class)
  @Test
  fun exp2_lowContrastOutlineVariantAndHairline() {
    val shape = RoundedCornerShape(12.dp)
    val borderWidths = listOf(1.dp, 0.5.dp)
    val bandWidthsPx = listOf(1, 2, 3, 4)

    println(
      "EXP2_LOWCONTRAST_HEADER: border | 6x6(match/del) | " +
        bandWidthsPx.joinToString(" | ") { "band${it}px(m/d)" }
    )
    for (bw in borderWidths) {
      val splitBmp = renderAndComposite {
        Box(
          Modifier.size(300.dp, 200.dp)
            .background(M3_SURFACE_BG, shape)
            .border(bw, M3_OUTLINE_VARIANT, shape)
        )
      }
      val unifiedBmp = renderAndComposite {
        Box(
          Modifier.size(300.dp, 200.dp).drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val clip = Path().apply { addOutline(outline) }
            val strokePx = bw.toPx()
            onDrawBehind {
              clipPath(clip) {
                drawRect(M3_SURFACE_BG)
                drawPath(clip, M3_OUTLINE_VARIANT, style = Stroke(width = strokePx * 2f))
              }
            }
          }
        )
      }
      val deletedBmp = renderAndComposite {
        Box(Modifier.size(300.dp, 200.dp).background(M3_SURFACE_BG, shape))
      }

      val fpSplit = ImageFingerprint.of(splitBmp.pixels, splitBmp.width, splitBmp.height)
      val fpUnified = ImageFingerprint.of(unifiedBmp.pixels, unifiedBmp.width, unifiedBmp.height)
      val fpDeleted = ImageFingerprint.of(deletedBmp.pixels, deletedBmp.width, deletedBmp.height)
      val d6Match = fpSplit.maxDifference(fpUnified)
      val d6Del = fpSplit.maxDifference(fpDeleted)

      val bandParts = ArrayList<String>()
      var band2Del = 0
      var band2Match = 0
      for (bandPx in bandWidthsPx) {
        val pbSplit = perimeterFingerprint(splitBmp.pixels, splitBmp.width, splitBmp.height, bandPx)
        val pbUnified =
          perimeterFingerprint(unifiedBmp.pixels, unifiedBmp.width, unifiedBmp.height, bandPx)
        val pbDeleted =
          perimeterFingerprint(deletedBmp.pixels, deletedBmp.width, deletedBmp.height, bandPx)
        val dm = maxDiff(pbSplit, pbUnified)
        val dd = maxDiff(pbSplit, pbDeleted)
        if (bandPx == 2) {
          band2Match = dm
          band2Del = dd
        }
        bandParts += "$dm/$dd"
      }

      println(
        "EXP2_LOWCONTRAST_ROW: ${bw.value}dp | $d6Match/$d6Del | ${bandParts.joinToString(" | ")}"
      )
      assertThat(d6Match).isAtMost(1)
      assertThat(band2Match).isAtMost(1)
      if (bw == 1.dp) {
        // 1.dp M3 outlineVariant (#CAC4D0 on #FFFFFF) is caught at 2px (1.dp) band.
        assertThat(band2Del).isAtLeast(2)
      }
    }
  }

  @Config(qualifiers = "w400dp-h800dp-mdpi")
  @Test
  fun exp2_densityInvariance_mdpi() {
    measureDensityInvariance("mdpi(1x)")
  }

  @Config(qualifiers = "w400dp-h800dp-xxhdpi")
  @Test
  fun exp2_densityInvariance_xxhdpi() {
    measureDensityInvariance("xxhdpi(3x)")
  }

  private fun measureDensityInvariance(densityLabel: String) {
    val density = activity.resources.displayMetrics.density
    val shape = RoundedCornerShape(12.dp)
    val colorPairs =
      listOf(
        ColorPair("HighContrast", BG_COLOR, BORDER_COLOR),
        ColorPair("M3OutlineVar", M3_SURFACE_BG, M3_OUTLINE_VARIANT),
      )
    val bandCandidates =
      listOf(
        "fixed3px" to 3,
        "ceil(1dp)=${ceil(1f * density).toInt()}px" to ceil(1f * density).toInt(),
        "ceil(1.5dp)=${ceil(1.5f * density).toInt()}px" to ceil(1.5f * density).toInt(),
        "ceil(2dp)=${ceil(2f * density).toInt()}px" to ceil(2f * density).toInt(),
      )

    for (cp in colorPairs) {
      val splitBmp = renderAndComposite {
        Box(Modifier.size(300.dp, 200.dp).background(cp.bg, shape).border(1.dp, cp.border, shape))
      }
      val unifiedBmp = renderAndComposite {
        Box(
          Modifier.size(300.dp, 200.dp).drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val clip = Path().apply { addOutline(outline) }
            val strokePx = 1.dp.toPx()
            onDrawBehind {
              clipPath(clip) {
                drawRect(cp.bg)
                drawPath(clip, cp.border, style = Stroke(width = strokePx * 2f))
              }
            }
          }
        )
      }
      val deletedBmp = renderAndComposite {
        Box(Modifier.size(300.dp, 200.dp).background(cp.bg, shape))
      }

      val parts = ArrayList<String>()
      for ((label, bandPx) in bandCandidates) {
        val pbSplit = perimeterFingerprint(splitBmp.pixels, splitBmp.width, splitBmp.height, bandPx)
        val pbUnified =
          perimeterFingerprint(unifiedBmp.pixels, unifiedBmp.width, unifiedBmp.height, bandPx)
        val pbDeleted =
          perimeterFingerprint(deletedBmp.pixels, deletedBmp.width, deletedBmp.height, bandPx)
        val dm = maxDiff(pbSplit, pbUnified)
        val dd = maxDiff(pbSplit, pbDeleted)
        parts += "$label:$dm/$dd"
        assertThat(dm).isAtMost(1)
      }
      println("EXP2_DENSITY[$densityLabel, ${cp.name}]: ${parts.joinToString(" | ")}")
    }
  }

  // ---------------------------------------------------------------------------
  // Experiment 3: Stacked translucent backgrounds
  // ---------------------------------------------------------------------------

  @OptIn(ComposeInternalsWorkaround::class)
  @Test
  fun exp3_stackedTranslucentBackgroundsMatchPreblended() {
    val bottom = Color(0x801E88E5)
    val top = Color(0x80E53935)
    val preblended = top.compositeOver(bottom)

    val stackedTarget = renderTarget {
      Box(Modifier.size(120.dp, 60.dp).background(bottom).background(top))
    }
    val stackedBmp = compositeUnwrappedDrawNodes(stackedTarget)

    val singleTarget = renderTarget {
      Box(Modifier.size(120.dp, 60.dp).background(preblended))
    }
    val singleBmp = compositeUnwrappedDrawNodes(singleTarget)

    val fpStacked = ImageFingerprint.of(stackedBmp.pixels, stackedBmp.width, stackedBmp.height)
    val fpSingle = ImageFingerprint.of(singleBmp.pixels, singleBmp.width, singleBmp.height)
    val diff6x6 = fpStacked.maxDifference(fpSingle)

    val pbStacked = perimeterFingerprint(stackedBmp.pixels, stackedBmp.width, stackedBmp.height, 4)
    val pbSingle = perimeterFingerprint(singleBmp.pixels, singleBmp.width, singleBmp.height, 4)
    val diffBand4 = maxDiff(pbStacked, pbSingle)

    val sampleStacked = stackedBmp.pixels[stackedBmp.width * 10 + 10]
    val sampleSingle = singleBmp.pixels[singleBmp.width * 10 + 10]
    println(
      "EXP3_TRANSLUCENT: diff6x6=$diff6x6, diffBand4px=$diffBand4, " +
        "stackedPx=0x${sampleStacked.toUInt().toString(16)}, " +
        "singlePx=0x${sampleSingle.toUInt().toString(16)}"
    )

    assertThat(diff6x6).isAtMost(1)
    assertThat(diffBand4).isAtMost(1)
  }

  // ---------------------------------------------------------------------------
  // Helpers
  // ---------------------------------------------------------------------------

  private data class ShapeCase(val name: String, val shape: Shape, val mutantShape: Shape)

  private data class ColorPair(val name: String, val bg: Color, val border: Color)

  private class InkBitmap(val pixels: IntArray, val width: Int, val height: Int)

  private fun renderAndComposite(content: @Composable () -> Unit): InkBitmap =
    compositeUnwrappedDrawNodes(renderTarget(content))

  private fun renderTarget(content: @Composable () -> Unit): ComposeNode {
    val root =
      ComposeView(activity).apply {
        setContent { Box(Modifier.fillMaxSize()) { content() } }
      }
    activity.setContentView(root)
    check(ScreenSettle.settle(root, TestMainLooper::idle))
    val host =
      ViewTraversal.visibleNodes(activity.window.decorView).single {
        LayoutNodeBridge.root(it.view) != null
      }
    val nodes = ComposeTraversal.visibleNodes(host)
    return nodes.last { unwrappedDrawNodes(it.layoutInfo).isNotEmpty() }
  }

  /**
   * Like [LayoutNodeBridge.drawNodes], but recursively unwraps [DelegatingNode]s (such as
   * `BorderModifierNode` and `ClickableNode`) so their delegated [DrawModifierNode]s are included.
   */
  private fun unwrappedDrawNodes(node: LayoutInfo): List<LayoutNodeBridge.DrawNode> {
    val chain = (node as androidx.compose.ui.node.LayoutNode).nodes
    val result = ArrayList<LayoutNodeBridge.DrawNode>()
    var current: Modifier.Node? = chain.head
    while (current != null && current !== chain.tail) {
      collectDrawNodes(current, (current.kindSet and Nodes.Layout.mask) != 0, result)
      current = current.child
    }
    return result
  }

  private fun collectDrawNodes(
    node: Modifier.Node,
    outerMeasures: Boolean,
    out: MutableList<LayoutNodeBridge.DrawNode>,
  ) {
    if (!node.isAttached) return
    val draws = (node.kindSet and Nodes.Draw.mask) != 0
    if (!draws) return
    val coordinator = node.coordinator ?: return
    if (node is DrawModifierNode) {
      val measures = outerMeasures || (node.kindSet and Nodes.Layout.mask) != 0
      out += LayoutNodeBridge.DrawNode(node, coordinator, measures)
    } else if (node is DelegatingNode) {
      var delegate: Modifier.Node? = node.delegate
      while (delegate != null) {
        collectDrawNodes(delegate, outerMeasures, out)
        delegate = delegate.child
      }
    }
  }

  private fun drawSingle(node: ComposeNode, drawNode: LayoutNodeBridge.DrawNode): IntArray {
    val width = drawNode.coordinates.size.width
    val height = drawNode.coordinates.size.height
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
      val layout = node.layoutInfo
      CanvasDrawScope().draw(
        layout.density,
        layout.layoutDirection,
        Canvas(AndroidCanvas(bitmap)),
        drawNode.coordinates.size.toSize(),
      ) {
        val scope = OwnDrawingScope(this)
        with(drawNode.node) { scope.draw() }
      }
      val pixels = IntArray(width * height)
      bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
      return pixels
    } finally {
      bitmap.recycle()
    }
  }

  private fun compositeUnwrappedDrawNodes(node: ComposeNode): InkBitmap {
    val drawNodes = unwrappedDrawNodes(node.layoutInfo).filter { !it.measures }
    check(drawNodes.isNotEmpty()) { "No non-measuring draw nodes" }
    val width = drawNodes[0].coordinates.size.width
    val height = drawNodes[0].coordinates.size.height
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
      val layout = node.layoutInfo
      val androidCanvas = AndroidCanvas(bitmap)
      val composeCanvas = Canvas(androidCanvas)
      for (dn in drawNodes) {
        check(dn.coordinates === drawNodes[0].coordinates)
        CanvasDrawScope().draw(
          layout.density,
          layout.layoutDirection,
          composeCanvas,
          dn.coordinates.size.toSize(),
        ) {
          val scope = OwnDrawingScope(this)
          with(dn.node) { scope.draw() }
        }
      }
      val pixels = IntArray(width * height)
      bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
      return InkBitmap(pixels, width, height)
    } finally {
      bitmap.recycle()
    }
  }

  private fun inkBoxInWindow(
    pixels: IntArray,
    width: Int,
    height: Int,
    drawNode: LayoutNodeBridge.DrawNode,
  ): PxRect? {
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = Int.MIN_VALUE
    var bottom = Int.MIN_VALUE
    for (y in 0 until height) {
      for (x in 0 until width) {
        if ((pixels[y * width + x] ushr 24) == 0) continue
        left = min(left, x)
        top = min(top, y)
        right = max(right, x + 1)
        bottom = max(bottom, y + 1)
      }
    }
    if (left >= right || top >= bottom) return null
    val origin = drawNode.coordinates.localToWindow(Offset.Zero)
    return PxRect(origin.x + left, origin.y + top, origin.x + right, origin.y + bottom)
  }

  private fun countNonZeroAlpha(pixels: IntArray): Int {
    var count = 0
    for (p in pixels) {
      if ((p ushr 24) != 0) count++
    }
    return count
  }

  private fun iou(a: PxRect, b: PxRect): Float {
    val ixLeft = max(a.left, b.left)
    val ixTop = max(a.top, b.top)
    val ixRight = min(a.right, b.right)
    val ixBottom = min(a.bottom, b.bottom)
    val ixArea = max(0f, ixRight - ixLeft) * max(0f, ixBottom - ixTop)
    val unionArea = a.width * a.height + b.width * b.height - ixArea
    return if (unionArea <= 0f) 0f else ixArea / unionArea
  }

  /**
   * Computes a 4-edge perimeter-band fingerprint: 4 strips (top, bottom, left, right) of thickness
   * `bandPx` pixels, each divided into [SEGMENTS] equal-area segments with exact integer
   * premultiplied ARGB averaging and 4-bit quantization (same math as [ImageFingerprint.of]).
   * Returns 4 * [SEGMENTS] * 4 = 96 levels in 0..15.
   */
  private fun perimeterFingerprint(
    pixels: IntArray,
    width: Int,
    height: Int,
    bandPx: Int,
  ): IntArray {
    val bandY = min(bandPx, height)
    val bandX = min(bandPx, width)
    val out = IntArray(4 * SEGMENTS * 4)
    var pos = 0

    // Top strip: y in [0, bandY), x divided into SEGMENTS.
    pos = writeHorizontalStrip(pixels, width, 0, bandY, out, pos)
    // Bottom strip: y in [height - bandY, height), x divided into SEGMENTS.
    pos = writeHorizontalStrip(pixels, width, height - bandY, height, out, pos)
    // Left strip: x in [0, bandX), y divided into SEGMENTS.
    pos = writeVerticalStrip(pixels, width, height, 0, bandX, out, pos)
    // Right strip: x in [width - bandX, width), y divided into SEGMENTS.
    writeVerticalStrip(pixels, width, height, width - bandX, width, out, pos)
    return out
  }

  private fun writeHorizontalStrip(
    pixels: IntArray,
    width: Int,
    yStart: Int,
    yEnd: Int,
    out: IntArray,
    startPos: Int,
  ): Int {
    val stripHeight = yEnd - yStart
    val cellArea = width.toLong() * stripHeight
    var pos = startPos
    for (seg in 0 until SEGMENTS) {
      var alpha = 0L
      var red = 0L
      var green = 0L
      var blue = 0L
      val xFirst = seg * width / SEGMENTS
      val xEnd = ((seg + 1) * width + SEGMENTS - 1) / SEGMENTS
      for (y in yStart until yEnd) {
        val row = y * width
        for (x in xFirst until xEnd) {
          val wx =
            max(0, min((x + 1) * SEGMENTS, (seg + 1) * width) - max(x * SEGMENTS, seg * width))
              .toLong()
          val color = pixels[row + x]
          val a = (color ushr 24) and 0xFF
          alpha += wx * a
          red += wx * a * ((color shr 16) and 0xFF)
          green += wx * a * ((color shr 8) and 0xFF)
          blue += wx * a * (color and 0xFF)
        }
      }
      out[pos++] = level(alpha, cellArea)
      out[pos++] = level(red, cellArea * 255)
      out[pos++] = level(green, cellArea * 255)
      out[pos++] = level(blue, cellArea * 255)
    }
    return pos
  }

  private fun writeVerticalStrip(
    pixels: IntArray,
    width: Int,
    height: Int,
    xStart: Int,
    xEnd: Int,
    out: IntArray,
    startPos: Int,
  ): Int {
    val stripWidth = xEnd - xStart
    val cellArea = height.toLong() * stripWidth
    var pos = startPos
    for (seg in 0 until SEGMENTS) {
      var alpha = 0L
      var red = 0L
      var green = 0L
      var blue = 0L
      val yFirst = seg * height / SEGMENTS
      val yEnd = ((seg + 1) * height + SEGMENTS - 1) / SEGMENTS
      for (y in yFirst until yEnd) {
        val wy =
          max(0, min((y + 1) * SEGMENTS, (seg + 1) * height) - max(y * SEGMENTS, seg * height))
            .toLong()
        val row = y * width
        for (x in xStart until xEnd) {
          val color = pixels[row + x]
          val a = (color ushr 24) and 0xFF
          alpha += wy * a
          red += wy * a * ((color shr 16) and 0xFF)
          green += wy * a * ((color shr 8) and 0xFF)
          blue += wy * a * (color and 0xFF)
        }
      }
      out[pos++] = level(alpha, cellArea)
      out[pos++] = level(red, cellArea * 255)
      out[pos++] = level(green, cellArea * 255)
      out[pos++] = level(blue, cellArea * 255)
    }
    return pos
  }

  private fun level(sum: Long, divisor: Long): Int =
    (sum / (divisor * 16L)).toInt().coerceAtMost(15)

  private fun maxDiff(a: IntArray, b: IntArray): Int {
    var m = 0
    for (i in a.indices) {
      m = max(m, abs(a[i] - b[i]))
    }
    return m
  }

  private class OwnDrawingScope(scope: DrawScope) : ContentDrawScope, DrawScope by scope {
    override fun drawContent() {}
  }

  private companion object {
    const val SEGMENTS = 6
    val BG_COLOR = Color(0xFF1E88E5)
    val BORDER_COLOR = Color(0xFFE53935)
    val MUTANT_BORDER_COLOR = Color(0xFF43A047)
    val M3_SURFACE_BG = Color(0xFFFFFFFF)
    val M3_OUTLINE_VARIANT = Color(0xFFCAC4D0)
  }
}
