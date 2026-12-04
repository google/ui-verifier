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

package com.google.uiverification.testkit

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt

/**
 * The sample screen of the test kit: a `Show` button that adds a `DETAILS` text below it. The
 * intent extra [VARIANT] picks the app: the legacy View screen, its Compose migration, or a wrong
 * migration (a mutant) that the check must catch.
 */
class SampleActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    when (val variant = intent.getStringExtra(VARIANT)) {
      LEGACY -> setContentView(legacy())
      MIGRATED,
      WRONG_TEXT,
      EMBEDDED_VIEW -> setContentView(migrated(variant))
      else -> error("Unknown variant $variant")
    }
  }

  private fun legacy(): FrameLayout {
    val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val show =
      text("Show").apply {
        layoutParams = LinearLayout.LayoutParams(px(120), px(48))
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener { column.addView(text("DETAILS")) }
      }
    column.addView(show)
    return FrameLayout(this).apply {
      setBackgroundColor(AndroidColor.WHITE)
      addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }
  }

  private fun migrated(variant: String): ComposeView =
    ComposeView(this).apply {
      setContent {
        var shown by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxSize().background(Color.White)) {
          Column {
            Box(
              Modifier.size(120.dp, 48.dp).clickable { shown = true },
              contentAlignment = Alignment.CenterStart,
            ) {
              BasicText("Show", style = STYLE)
            }
            if (shown) {
              when (variant) {
                WRONG_TEXT -> BasicText("DETAIL", style = STYLE)
                EMBEDDED_VIEW -> AndroidView({ text("DETAILS") })
                else -> BasicText("DETAILS", style = STYLE)
              }
            }
          }
        }
      }
    }

  /** A 16 sp red text. */
  private fun text(value: String): TextView =
    TextView(this).apply {
      text = value
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  private fun px(dp: Int): Int = (dp * resources.displayMetrics.density).roundToInt()

  companion object {
    /** The intent extra that picks the app. */
    const val VARIANT = "variant"

    const val LEGACY = "legacy"
    const val MIGRATED = "migrated"

    /** A mutant: the details read `DETAIL`. */
    const val WRONG_TEXT = "wrong_text"

    /** A mutant: the details are a legacy `TextView` embedded with `AndroidView`. */
    const val EMBEDDED_VIEW = "embedded_view"

    private val STYLE = TextStyle(color = Color.Red, fontSize = 16.sp)
  }
}
