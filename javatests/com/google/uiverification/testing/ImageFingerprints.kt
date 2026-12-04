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

package com.google.uiverification.testing

import com.google.uiverification.aspect.ImageFingerprint

/**
 * The alpha level, 0 to 15, of the cell at [row] and [column] of the [ImageFingerprint.GRID] x
 * [ImageFingerprint.GRID] grid of this fingerprint, both counted from 0 at the top left.
 *
 * Each cell is 4 hex digits in row order (alpha, red, green, blue), so the alpha of a cell is the
 * first digit of its 4.
 */
fun ImageFingerprint.cellAlpha(row: Int, column: Int): Int {
  require(row in 0 until ImageFingerprint.GRID) { "row $row" }
  require(column in 0 until ImageFingerprint.GRID) { "column $column" }
  return HEX.indexOf(hex[(row * ImageFingerprint.GRID + column) * DIGITS_PER_CELL])
}

private const val HEX = "0123456789abcdef"
private const val DIGITS_PER_CELL = 4
