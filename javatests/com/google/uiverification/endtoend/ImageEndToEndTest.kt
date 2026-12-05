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
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.paint
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.RelativeCornerSize
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.capture.compose.LayoutNodeBridge
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.ImageDiff
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * End-to-end tests of images (docs/image_capture.md, docs/diff.md "Images" and "Drawables").
 *
 * Each legacy screen draws a vector icon from a resource, tinted red, at the top left of the
 * window; the migrated screen draws the same resource with the usual Compose idiom. Red is the
 * color of the icon under test, so the red ink of a hardware rendering checks that a matched case
 * really draws the same icon on both sides, and that a mutant changes it as intended (overview.md
 * R1). Each View tints its drawable, which also gives it a drawable of its own (`mutate()`), so
 * that no scene draws a rendering that another scene's drawable of the same resource made
 * (docs/image_capture.md, "A vector icon that reuses another size's rendering").
 *
 * Some cases draw the icon as an image on one side and as something else on the other: a View's
 * background against `Modifier.paint`, an `ImageView` against a `drawBehind` that draws the same
 * painter, a checkbox whose button is the icon against a toggleable `Icon`. The diff pairs the
 * image with the drawable of the other screen, so these match, and differ when the icon does.
 *
 * An icon that a custom View draws in `onDraw` has no candidate (docs/limitation.md, "Icons drawn
 * without a drawable"), so its Compose counterpart is unexpected although the pixels are the same;
 * the test pins that limitation.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class ImageEndToEndTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity)
  }

  // Images on both sides.

  @Test
  fun imageView_matchesImage() {
    e2e.assertMatched(
      legacy = ::starView,
      migrated = {
        Image(painterResource(R.drawable.ic_star), null, colorFilter = ColorFilter.tint(Color.Red))
      },
      also = ::assertImagesPaired,
    )
  }

  @Test
  fun imageView_matchesIcon() {
    e2e.assertMatched(legacy = ::starView, migrated = { StarIcon() }, also = ::assertImagesPaired)
  }

  @Test
  fun imageViewScaledToFit_matchesImageScaledToFit() {
    e2e.assertMatched(
      legacy = { context ->
        starView(context).apply {
          scaleType = ImageView.ScaleType.FIT_CENTER
          layoutParams = FrameLayout.LayoutParams(e2e.px(48), e2e.px(48))
        }
      },
      migrated = {
        Image(
          painterResource(R.drawable.ic_star),
          null,
          Modifier.size(48.dp),
          contentScale = ContentScale.Fit,
          colorFilter = ColorFilter.tint(Color.Red),
        )
      },
      also = ::assertImagesPaired,
    )
  }

  @Test
  fun paddedImageView_matchesPaddedIcon() {
    e2e.assertMatched(
      legacy = { context -> starView(context).apply { setPadding(e2e.px(8), e2e.px(4), 0, 0) } },
      migrated = { StarIcon(Modifier.padding(start = 8.dp, top = 4.dp)) },
      also = ::assertImagesPaired,
    )
  }

  @Test
  fun colorShape_matchesColorPainter() {
    e2e.assertMatched(
      legacy = { context ->
        ImageView(context).apply {
          setImageDrawable(
            GradientDrawable().apply {
              setColor(AndroidColor.RED)
              setSize(e2e.px(24), e2e.px(24))
            }
          )
        }
      },
      migrated = { Image(ColorPainter(Color.Red), null, Modifier.size(24.dp)) },
      also = ::assertImagesPaired,
    )
  }

  // Images turned by multiples of 90 degrees or mirrored (docs/image_capture.md, "Turned and
  // mirrored images"): the star is not symmetric under these turns, but it is under a mirror
  // across its vertical axis, so the mirror is across the horizontal axis.

  @Test
  fun imageViewTurnedBy90_matchesIconRotatedBy90() {
    assertTurnedMatched(degrees = 90f)
  }

  @Test
  fun imageViewTurnedBy180_matchesIconRotatedBy180() {
    assertTurnedMatched(degrees = 180f)
  }

  @Test
  fun imageViewTurnedBy270_matchesIconRotatedBy270() {
    assertTurnedMatched(degrees = 270f)
  }

  @Test
  fun imageViewMirrored_matchesIconMirrored() {
    e2e.assertMatched(
      legacy = { context -> starView(context).apply { scaleY = -1f } },
      migrated = { StarIcon(Modifier.graphicsLayer(scaleY = -1f)) },
      also = ::assertImagesPaired,
    )
  }

  @Test
  fun imageViewTurnedBy90_vsUprightIcon_isUnmatchedOnTheFingerprint() {
    e2e.assertUnmatched(
      legacy = { context -> starView(context).apply { rotation = 90f } },
      migrated = { StarIcon() },
      dimensions = setOf(ImageDiff.FINGERPRINT),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = false),
    )
  }

  @Test
  fun uprightImageView_vsIconRotatedBy180_isUnmatchedOnTheFingerprint() {
    e2e.assertUnmatched(
      legacy = ::starView,
      migrated = { StarIcon(Modifier.rotate(180f)) },
      dimensions = setOf(ImageDiff.FINGERPRINT),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = false),
    )
  }

  private fun assertTurnedMatched(degrees: Float) {
    e2e.assertMatched(
      legacy = { context -> starView(context).apply { rotation = degrees } },
      migrated = { StarIcon(Modifier.rotate(degrees)) },
      also = ::assertImagesPaired,
    )
  }

  // Images faded by the opacity of their node (docs/diff.md, "Opacity"): the image is drawn alone
  // without it, so only the opacity check tells a faded icon from an opaque one. 0.38 is the
  // Material disabled alpha.

  @Test
  fun fadedImageView_matchesFadedIcon() {
    e2e.assertMatched(
      legacy = { context -> starView(context).apply { alpha = DISABLED_ALPHA } },
      migrated = { StarIcon(Modifier.alpha(DISABLED_ALPHA)) },
      also = { result -> assertImageOpacities(result, DISABLED_ALPHA, DISABLED_ALPHA) },
    )
  }

  @Test
  fun imageViewInAFadedParent_matchesIconInAFadedBox() {
    e2e.assertMatched(
      legacy = { context ->
        FrameLayout(context).apply {
          alpha = DISABLED_ALPHA
          addView(starView(context))
        }
      },
      migrated = { Box(Modifier.alpha(DISABLED_ALPHA)) { StarIcon() } },
      also = { result -> assertImageOpacities(result, DISABLED_ALPHA, DISABLED_ALPHA) },
    )
  }

  /** The gap this closes: the fingerprints and edges match, and only the opacity differs. */
  @Test
  fun fadedImageView_vsOpaqueIcon_isUnmatchedOnlyOnOpacity() {
    e2e.assertUnmatched(
      legacy = { context -> starView(context).apply { alpha = DISABLED_ALPHA } },
      migrated = { StarIcon() },
      dimensions = setOf(ImageDiff.OPACITY),
      ink = EndToEnd.InkChange.Recolored(AndroidColor.RED),
      only = true,
      also = { result -> assertImageOpacities(result, DISABLED_ALPHA, 1f) },
    )
  }

  /**
   * A layer configured by a block: on Compose 1.13 and later its alpha is read, and the opacities
   * match. Before, its alpha cannot be read, which leaves the opacity out of the comparison: the
   * screen matches on what is read, as a text's does (docs/diff.md, "Opacity").
   */
  @Test
  fun fadedImageView_matchesIconFadedByABlockLayer() {
    e2e.assertMatched(
      legacy = { context -> starView(context).apply { alpha = DISABLED_ALPHA } },
      migrated = { StarIcon(Modifier.graphicsLayer { alpha = DISABLED_ALPHA }) },
      also = { result ->
        val reads = LayoutNodeBridge.readsEveryLayerAlpha
        assertImageOpacities(result, DISABLED_ALPHA, if (reads) DISABLED_ALPHA else null)
        val matched = assertWithMessage(result.summary).that(result.dimensions(Verdict.MATCHED))
        if (reads) {
          matched.contains(ImageDiff.OPACITY)
        } else {
          matched.doesNotContain(ImageDiff.OPACITY)
        }
      },
    )
  }

  // An image on one side, a drawable on the other.

  @Test
  fun backgroundIcon_matchesPaint() {
    e2e.assertMatched(
      legacy = { context -> backgroundStar(context, R.drawable.ic_star) },
      migrated = { PaintedIcon(R.drawable.ic_star) },
      also = { result -> assertPairedWithADrawable(result, legacyIsDrawable = true) },
    )
  }

  @Test
  fun imageView_matchesTheSamePainterDrawnBehind() {
    e2e.assertMatched(
      legacy = ::starView,
      migrated = { DrawnBehind(Color.Red) },
      also = { result -> assertPairedWithADrawable(result, legacyIsDrawable = false) },
    )
  }

  @Test
  fun checkBoxButton_matchesAToggleableIcon() {
    e2e.assertMatched(
      legacy = { context ->
        CheckBox(context).apply {
          setButtonDrawable(R.drawable.ic_star)
          buttonTintList = ColorStateList.valueOf(AndroidColor.RED)
          background = null
          isChecked = true
          layoutParams = FrameLayout.LayoutParams(e2e.px(24), e2e.px(24))
        }
      },
      migrated = {
        Icon(
          painterResource(R.drawable.ic_star),
          null,
          Modifier.toggleable(value = true, role = Role.Checkbox) {},
          tint = Color.Red,
        )
      },
      also = { result -> assertPairedWithADrawable(result, legacyIsDrawable = true) },
    )
  }

  // The limitation.

  @Test
  fun iconDrawnInOnDraw_isUnexpected() {
    e2e.assertUnmatched(
      legacy = { context -> OnDrawIcon(context) },
      migrated = { StarIcon() },
      dimensions = setOf(Finding.UNEXPECTED),
      ink = EndToEnd.InkChange.Same,
      only = true,
    )
  }

  // Images clipped by a shape (docs/image_capture.md, "The image's own clip").

  @Test
  fun shapeableImageViewCircle_matchesImageClippedToACircle() {
    e2e.assertMatched(
      legacy = { context -> shapeable(context, circle()) },
      migrated = { RedImage(Modifier.size(AVATAR_DP.dp).clip(CircleShape)) },
      also = ::assertImagesPaired,
    )
  }

  @Test
  fun shapeableImageViewRoundRect_matchesImageClippedToARoundRect() {
    e2e.assertMatched(
      legacy = { context -> shapeable(context, rounded(8)) },
      migrated = { RedImage(Modifier.size(AVATAR_DP.dp).clip(RoundedCornerShape(8.dp))) },
      also = ::assertImagesPaired,
    )
  }

  @Test
  fun imageViewClippedToItsOutline_matchesImageClippedToARoundRect() {
    e2e.assertMatched(
      legacy = { context ->
        redSquare(context).apply {
          outlineProvider =
            object : ViewOutlineProvider() {
              override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, e2e.px(8).toFloat())
              }
            }
          clipToOutline = true
        }
      },
      migrated = { RedImage(Modifier.size(AVATAR_DP.dp).clip(RoundedCornerShape(8.dp))) },
      also = ::assertImagesPaired,
    )
  }

  /**
   * A corner radius larger than half the size: Material draws overlapping arcs, Compose clamps the
   * radii, and the screens really differ (docs/diff.md, "Images"). This is a difference, not a
   * false report.
   */
  @Test
  fun radiusLargerThanHalfTheSize_isUnmatchedOnTheFingerprint() {
    e2e.assertUnmatched(
      legacy = { context -> shapeable(context, rounded(16), sizeDp = 24) },
      migrated = { RedImage(Modifier.size(24.dp).clip(RoundedCornerShape(16.dp))) },
      dimensions = setOf(ImageDiff.FINGERPRINT),
      // Material's shape is a little smaller than the disc: up to 2 px at xxhdpi.
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = false),
      only = true,
    )
  }

  @Test
  fun squareImage_vsImageClippedToACircle_isUnmatchedOnTheFingerprint() {
    e2e.assertUnmatched(
      legacy = ::redSquare,
      migrated = { RedImage(Modifier.size(AVATAR_DP.dp).clip(CircleShape)) },
      dimensions = setOf(ImageDiff.FINGERPRINT),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = true),
      only = true,
    )
  }

  /**
   * A clip on the image's parent is not the image's own clip, so the image stays a square although
   * the screen shows a disc (docs/limitation.md, "A clip on an ancestor of an image"): migrate the
   * clip onto the image.
   */
  @Test
  fun clipOnAParentOfTheImage_isUnmatchedOnTheFingerprint() {
    e2e.assertUnmatched(
      legacy = { context -> shapeable(context, circle()) },
      migrated = { Box(Modifier.clip(CircleShape)) { RedImage(Modifier.size(AVATAR_DP.dp)) } },
      dimensions = setOf(ImageDiff.FINGERPRINT),
      ink = EndToEnd.InkChange.Same,
      only = true,
    )
  }

  @Test
  fun statusDotAddedToAnAvatar_isUnmatchedOnTheFingerprint() {
    e2e.assertUnmatched(
      legacy = { context -> shapeable(context, circle()) },
      migrated = {
        Image(
          withDot(redBitmap()).asImageBitmap(),
          null,
          Modifier.size(AVATAR_DP.dp).clip(CircleShape),
        )
      },
      dimensions = setOf(ImageDiff.FINGERPRINT),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = true),
      only = true,
    )
  }

  // Mutants of imageView_matchesIcon and of the cases with a drawable.

  @Test
  fun otherIcon_isUnmatchedOnTheFingerprint() {
    e2e.assertUnmatched(
      legacy = ::starView,
      migrated = { StarIcon(icon = R.drawable.ic_heart) },
      dimensions = setOf(ImageDiff.FINGERPRINT),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = false),
    )
  }

  @Test
  fun otherTint_isUnmatchedOnTheFingerprint() {
    e2e.assertUnmatched(
      legacy = ::starView,
      migrated = { StarIcon(tint = Color(EndToEnd.OTHER_RED)) },
      dimensions = setOf(ImageDiff.FINGERPRINT),
      ink = EndToEnd.InkChange.Recolored(EndToEnd.OTHER_RED),
      only = true,
    )
  }

  @Test
  fun shiftedBy3Dp_isUnmatchedOnTheEdges() {
    e2e.assertUnmatched(
      legacy = ::starView,
      migrated = { StarIcon(Modifier.offset(x = 3.dp)) },
      dimensions = setOf("left", "right"),
      ink = EndToEnd.InkChange.Moved(e2e.px(3), 0),
      only = true,
    )
  }

  @Test
  fun largerIcon_isUnmatchedOnTheEdges() {
    e2e.assertUnmatched(
      legacy = ::starView,
      migrated = { StarIcon(Modifier.size(28.dp)) },
      dimensions = setOf("right", "bottom"),
      ink = EndToEnd.InkChange.Larger,
    )
  }

  @Test
  fun missingIcon_isUnmatchedAsMissing() {
    e2e.assertUnmatched(
      legacy = ::starView,
      migrated = { Box(Modifier.size(24.dp)) },
      dimensions = setOf(Finding.MISSING),
      ink = EndToEnd.InkChange.Gone,
      only = true,
    )
  }

  /** The background icon paired with the other icon by overlap: one finding, on what it shows. */
  @Test
  fun backgroundIconReplacedByAnotherIcon_isUnmatchedOnTheFingerprint() {
    e2e.assertUnmatched(
      legacy = { context -> backgroundStar(context, R.drawable.ic_star) },
      migrated = { PaintedIcon(R.drawable.ic_heart) },
      dimensions = setOf(ImageDiff.FINGERPRINT),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = false),
      also = { result -> assertPairedWithADrawable(result, legacyIsDrawable = true) },
    )
  }

  @Test
  fun painterDrawnBehindInAnotherTint_isUnmatchedOnTheFingerprint() {
    e2e.assertUnmatched(
      legacy = ::starView,
      migrated = { DrawnBehind(Color(EndToEnd.OTHER_RED)) },
      dimensions = setOf(ImageDiff.FINGERPRINT),
      ink = EndToEnd.InkChange.Recolored(EndToEnd.OTHER_RED),
      only = true,
      also = { result -> assertPairedWithADrawable(result, legacyIsDrawable = false) },
    )
  }

  // Screens.

  private fun circle(): ShapeAppearanceModel =
    ShapeAppearanceModel.builder().setAllCornerSizes(RelativeCornerSize(0.5f)).build()

  private fun rounded(dp: Int): ShapeAppearanceModel =
    ShapeAppearanceModel.builder().setAllCornerSizes(e2e.px(dp).toFloat()).build()

  /** A red square in a `ShapeableImageView` of [shape]: the View masks it in `onDraw`. */
  private fun shapeable(
    context: Context,
    shape: ShapeAppearanceModel,
    sizeDp: Int = AVATAR_DP,
  ): ShapeableImageView =
    ShapeableImageView(ContextThemeWrapper(context, R.style.Theme_Material3_Light_NoActionBar))
      .apply {
        shapeAppearanceModel = shape
        setImageBitmap(redBitmap(sizeDp))
        layoutParams = FrameLayout.LayoutParams(e2e.px(sizeDp), e2e.px(sizeDp))
      }

  private fun redSquare(context: Context): ImageView =
    ImageView(context).apply {
      setImageBitmap(redBitmap())
      layoutParams = FrameLayout.LayoutParams(e2e.px(AVATAR_DP), e2e.px(AVATAR_DP))
    }

  private fun redBitmap(sizeDp: Int = AVATAR_DP): Bitmap =
    Bitmap.createBitmap(e2e.px(sizeDp), e2e.px(sizeDp), Bitmap.Config.ARGB_8888).apply {
      density = activity.resources.displayMetrics.densityDpi
      eraseColor(AndroidColor.RED)
    }

  /** [bitmap] with a 6 dp green dot inside its bottom right, as a status dot on an avatar. */
  private fun withDot(bitmap: Bitmap): Bitmap {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AndroidColor.GREEN }
    val size = bitmap.width.toFloat()
    AndroidCanvas(bitmap).drawCircle(0.78f * size, 0.78f * size, e2e.px(3).toFloat(), paint)
    return bitmap
  }

  @Composable
  private fun RedImage(modifier: Modifier) {
    Image(ColorPainter(Color.Red), null, modifier)
  }

  private fun starView(context: Context): ImageView =
    ImageView(context).apply {
      setImageResource(R.drawable.ic_star)
      imageTintList = ColorStateList.valueOf(AndroidColor.RED)
    }

  private fun backgroundStar(context: Context, icon: Int): View =
    View(context).apply {
      setBackgroundResource(icon)
      backgroundTintList = ColorStateList.valueOf(AndroidColor.RED)
      layoutParams = FrameLayout.LayoutParams(e2e.px(24), e2e.px(24))
    }

  @Composable
  private fun StarIcon(
    modifier: Modifier = Modifier,
    icon: Int = R.drawable.ic_star,
    tint: Color = Color.Red,
  ) {
    Icon(painterResource(icon), null, modifier, tint = tint)
  }

  @Composable
  private fun PaintedIcon(icon: Int) {
    Box(
      Modifier.size(24.dp).paint(painterResource(icon), colorFilter = ColorFilter.tint(Color.Red))
    )
  }

  @Composable
  private fun DrawnBehind(tint: Color) {
    val painter = painterResource(R.drawable.ic_star)
    Box(
      Modifier.size(24.dp).drawBehind {
        with(painter) { draw(size, colorFilter = ColorFilter.tint(tint)) }
      },
    )
  }

  /** A View that draws the red star in `onDraw`, without naming it through any getter. */
  private class OnDrawIcon(context: Context) : View(context) {
    private val icon =
      checkNotNull(context.getDrawable(R.drawable.ic_star)).mutate().apply {
        setTint(AndroidColor.RED)
      }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
      setMeasuredDimension(icon.intrinsicWidth, icon.intrinsicHeight)
    }

    override fun onDraw(canvas: AndroidCanvas) {
      icon.setBounds(0, 0, width, height)
      icon.draw(canvas)
    }
  }

  // Checks.

  private fun assertImagesPaired(result: EndToEnd.Result) {
    val paired = result.report.findings.filter { it.legacy is ImageAspect }
    assertWithMessage(result.summary).that(paired).hasSize(1)
    assertWithMessage(result.summary)
      .that(paired.single().migrated)
      .isInstanceOf(ImageAspect::class.java)
  }

  /** Checks that the one image finding pairs images of opacities [legacy] and [migrated]. */
  private fun assertImageOpacities(result: EndToEnd.Result, legacy: Float, migrated: Float?) {
    assertImagesPaired(result)
    val finding = result.report.findings.single { it.legacy is ImageAspect }
    assertWithMessage(result.summary)
      .that((finding.legacy as ImageAspect).opacity)
      .isWithin(OPACITY_EPSILON)
      .of(legacy)
    val opacity = (finding.migrated as ImageAspect).opacity
    if (migrated == null) {
      assertWithMessage(result.summary).that(opacity).isNull()
    } else {
      assertWithMessage(result.summary).that(opacity).isWithin(OPACITY_EPSILON).of(migrated)
    }
  }

  /**
   * Checks that the one image finding pairs an image with a drawable, the drawable on the legacy
   * screen if [legacyIsDrawable] and on the migrated screen otherwise.
   */
  private fun assertPairedWithADrawable(result: EndToEnd.Result, legacyIsDrawable: Boolean) {
    val paired =
      result.report.findings.filter { it.legacy is DrawableAspect || it.migrated is DrawableAspect }
    assertWithMessage(result.summary).that(paired).hasSize(1)
    val finding = paired.single()
    val drawable = if (legacyIsDrawable) finding.legacy else finding.migrated
    val image = if (legacyIsDrawable) finding.migrated else finding.legacy
    assertWithMessage(result.summary).that(drawable).isInstanceOf(DrawableAspect::class.java)
    assertWithMessage(result.summary).that(image).isInstanceOf(ImageAspect::class.java)
  }

  private companion object {
    /** The size of the clipped images, a common avatar size. */
    const val AVATAR_DP = 40

    /** The alpha of a disabled Material component. */
    const val DISABLED_ALPHA = 0.38f

    const val OPACITY_EPSILON = 1e-4f
  }
}
