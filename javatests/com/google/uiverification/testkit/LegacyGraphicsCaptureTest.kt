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

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that [VerifierCapture] refuses to capture under Robolectric's legacy graphics, and says
 * how to switch to native graphics.
 *
 * Only the Gradle build runs this test: the Bazel build of this project runs every test under
 * native graphics, so this test has no Bazel target.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class LegacyGraphicsCaptureTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @Test
  fun captureUnderLegacyGraphicsFails() {
    val seam = SampleSeam(SampleActivity.MIGRATED)

    val e =
      assertThrows(IllegalStateException::class.java) {
        VerifierCapture(rule).capture(seam, folder.root)
      }

    assertThat(e).hasMessageThat().contains("LEGACY graphics")
    assertThat(e).hasMessageThat().contains("@GraphicsMode(GraphicsMode.Mode.NATIVE)")
    assertThat(e).hasMessageThat().contains("-Drobolectric.graphicsMode=NATIVE")
    assertThat(seam.seeded).isEqualTo(0)
    assertThat(folder.root.list()).isEmpty()
  }
}
