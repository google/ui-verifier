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
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.NodeId
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The hint capture observes the drawn hint, so the test renders with native graphics. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class ViewCaptureJsonTest {

  @Test
  fun realCaptureRoundTripsThroughJson() {
    val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    val root =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(activity).apply { text = "Title" })
        addView(EditText(activity).apply { hint = "Search" })
      }
    activity.setContentView(root)
    shadowOf(Looper.getMainLooper()).idle()

    val result = ViewCapture.capture(root)
    val json = CaptureJson.write(result)

    assertThat(result.aspects.map { it::class.java }).contains(HintAspect::class.java)

    assertThat(CaptureJson.read(json)).isEqualTo(result)
    assertThat(CaptureJson.write(ViewCapture.capture(root))).isEqualTo(json)
  }

  @Test
  fun captureRecordsNodesWithParents() {
    val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    val root = LinearLayout(activity).apply { addView(TextView(activity).apply { text = "Title" }) }
    activity.setContentView(root)
    shadowOf(Looper.getMainLooper()).idle()

    val result = ViewCapture.capture(root)

    assertThat(result.nodes.map { it.id.value }).containsExactly("0", "0/0").inOrder()
    assertThat(result.nodes[1].parentId).isEqualTo(NodeId("0"))
  }
}
