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

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the rule order of [VerifierCaptureTest]: a rule of the subclass, as an app declares a
 * dependency-injection rule, starts before the compose rule launches its activity, and a chain from
 * [ruleChain] places rules around and inside the compose rule. The inherited `capture` test runs
 * the capture under these rules.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RuleOrderCaptureTest : VerifierCaptureTest() {

  private val events = ArrayList<String>()

  @get:Rule val folder = TemporaryFolder()
  @get:Rule val appRule = RecordingRule("app")

  override fun outputDirectory(): File = folder.root

  override fun ruleChain(): TestRule =
    RuleChain.outerRule(RecordingRule("outer")).around(composeRule).around(RecordingRule("inner"))

  override fun seam(): VerifierSeam = SampleSeam(SampleActivity.MIGRATED)

  @Test
  fun appRulesStartBeforeTheComposeRule() {
    assertThat(events)
      .containsExactly("app: no activity", "outer: no activity", "inner: activity")
      .inOrder()
  }

  /** Records, when it starts, whether the compose rule has launched its activity. */
  inner class RecordingRule(private val name: String) : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
      object : Statement() {
        override fun evaluate() {
          events.add(if (activityLaunched()) "$name: activity" else "$name: no activity")
          base.evaluate()
        }
      }
  }

  private fun activityLaunched(): Boolean =
    try {
      val unused = composeRule.activity
      true
    } catch (e: RuntimeException) {
      false
    }
}
