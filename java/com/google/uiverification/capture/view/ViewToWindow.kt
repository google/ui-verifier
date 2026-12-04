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

import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import com.google.uiverification.capture.PxAxisTransform
import com.google.uiverification.capture.PxScaleTranslate
import kotlin.math.roundToInt

/** Maps a View's local pixels to window pixels, as the View is drawn. */
object ViewToWindow {

  /**
   * Returns the transformation from [view]'s local pixels to window pixels, or `null` if [view] or
   * an ancestor rotates, skews, mirrors (a negative scale), or applies perspective to what it
   * draws.
   *
   * A View draws its content with the canvas translated to its position (`left`, `top`), then
   * transformed by [View.getMatrix] (`scaleX`/`scaleY` and `translationX`/`translationY` around the
   * pivot, and rotations), then scrolled by its own scroll offset. Each ancestor does the same.
   * This function composes these steps from the View up to the root, in the same order as
   * [View.getLocationInWindow]. The framework's `View.transformMatrixToGlobal` does this too, but
   * only from API 29, and the minimum is API 24.
   *
   * Above the root, [View.getLocationInWindow] also subtracts the window's own scroll (used, for
   * example, to pan the window for the soft keyboard), which no public API exposes. It is a whole
   * number of pixels, so it is recovered as the difference between [View.getLocationInWindow] and
   * the rounded image of the View's origin.
   *
   * Callers map local coordinates of the View's content: a point the View draws at `(x, y)` on its
   * canvas, after its own scroll, is at `(x - scrollX, y - scrollY)` in local pixels.
   */
  fun transform(view: View): PxScaleTranslate? =
    axisTransform(view)?.takeIf { it.keepsOrientation }?.scaleTranslate

  /**
   * Returns the transformation from [view]'s local pixels to window pixels, composed as for
   * [transform], when it keeps the pixel grid on a grid: [view] and its ancestors may also turn
   * what they draw by multiples of 90 degrees and mirror it (a negative scale). Returns `null` for
   * other rotations, skews, and perspective.
   */
  fun axisTransform(view: View): PxAxisTransform? {
    val matrix = localToRoot(view)
    val values = FloatArray(MATRIX_VALUE_COUNT)
    matrix.getValues(values)
    // The values are a 3 x 3 matrix, row by row:
    //   MSCALE_X  MSKEW_X   MTRANS_X
    //   MSKEW_Y   MSCALE_Y  MTRANS_Y
    //   MPERSP_0  MPERSP_1  MPERSP_2
    // A perspective changes the last row from (0, 0, 1). A turn by 90 or 270 degrees moves the
    // scales to the skews, a turn by 180 degrees negates the scales, and other angles give non-zero
    // scales and skews ([PxAxisTransform.of]).
    if (
      values[Matrix.MPERSP_0] != 0f ||
        values[Matrix.MPERSP_1] != 0f ||
        values[Matrix.MPERSP_2] != 1f
    ) {
      return null
    }
    val originX = values[Matrix.MTRANS_X]
    val originY = values[Matrix.MTRANS_Y]
    val location = IntArray(2)
    view.getLocationInWindow(location)
    // getLocationInWindow maps the local origin as the matrix does, then rounds it.
    return PxAxisTransform.of(
      scaleX = values[Matrix.MSCALE_X],
      skewX = values[Matrix.MSKEW_X],
      skewY = values[Matrix.MSKEW_Y],
      scaleY = values[Matrix.MSCALE_Y],
      translateX = originX + (location[0] - originX.roundToInt()),
      translateY = originY + (location[1] - originY.roundToInt()),
      width = view.width,
      height = view.height,
    )
  }

  /**
   * Returns the box, in window pixels, that [view]'s own rectangle (0, 0, width, height) covers as
   * the View is drawn: the rectangle mapped by the View's and its ancestors' positions, scrolls,
   * and matrices (scale, rotation, translation), then the smallest box around it, each edge rounded
   * to the nearest pixel. A View that nothing transforms gets its position from
   * [View.getLocationInWindow] and its size; a View turned by 180 degrees covers the same box as
   * unturned, where [View.getLocationInWindow] alone gives its far corner, the image of its local
   * origin.
   */
  fun bounds(view: View): Rect {
    val matrix = localToRoot(view)
    val origin = floatArrayOf(0f, 0f)
    matrix.mapPoints(origin)
    val location = IntArray(2)
    view.getLocationInWindow(location)
    // The window's own scroll, as in axisTransform: getLocationInWindow rounds the image of the
    // local origin and subtracts it.
    val windowX = location[0] - origin[0].roundToInt()
    val windowY = location[1] - origin[1].roundToInt()
    val box = RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())
    matrix.mapRect(box)
    return Rect(
      box.left.roundToInt() + windowX,
      box.top.roundToInt() + windowY,
      box.right.roundToInt() + windowX,
      box.bottom.roundToInt() + windowY,
    )
  }

  /**
   * The matrix from [view]'s local pixels to its root View's pixels, as [transform] composes it.
   */
  private fun localToRoot(view: View): Matrix {
    val matrix = Matrix()
    var current = view
    while (true) {
      matrix.postConcat(current.matrix)
      matrix.postTranslate(current.left.toFloat(), current.top.toFloat())
      val parent = current.parent as? View ?: break
      matrix.postTranslate(-parent.scrollX.toFloat(), -parent.scrollY.toFloat())
      current = parent
    }
    return matrix
  }

  /** [Matrix.getValues] fills the 3 x 3 matrix row by row, so it needs 9 values. */
  private const val MATRIX_VALUE_COUNT = 9
}
