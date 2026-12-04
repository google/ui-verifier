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

package com.google.uiverification.seamlint

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Checks the static rules S0 to S4 of [SeamLint] and the seam metrics. */
@RunWith(JUnit4::class)
class SeamLintTest {

  @Test
  fun aCleanSeamPassesWithNoFindings() {
    val report = SeamLint.check(seam(), SeamTask(dataStorage = listOf("room")))

    assertWithMessage(report.text()).that(report.findings).isEmpty()
    assertThat(report.passed).isTrue()
    assertThat(report.text()).endsWith("seam lint: PASS (0 errors, 0 warnings, 0 notes)")
  }

  @Test
  fun metricsCountCodeLinesPerHookFactSitesAndTraces() {
    val metrics = checkNotNull(SeamLint.check(seam()).metrics)

    assertThat(metrics.hookLines)
      .containsExactly(
        "seed",
        3,
        "launchIntent",
        1,
        "awaitIdle",
        3,
        "migrationTargets",
        2,
        "stateProbe",
        1,
        "traces",
        5,
      )
      .inOrder()
    assertThat(metrics.factSites).isEqualTo(1)
    assertThat(metrics.uiTraces).isEqualTo(2)
    // The class line, its closing brace, and the hooks; the comment line does not count.
    assertThat(metrics.totalLines).isEqualTo(17)
  }

  // S1: reflection.

  @Test
  fun reflectionIntoUiCodeIsAnError() {
    val report =
      SeamLint.check(
        seam(
          probe =
            """
            override fun stateProbe(): List<Fact> {
              val field = NotesFragment::class.java.getDeclaredField("adapter")
              return listOf(Fact("adapter", field.toString()))
            }
            """
        )
      )

    val finding = report.findings.single()
    assertThat(finding.rule).isEqualTo(SeamRule.S1)
    assertThat(finding.severity).isEqualTo(Severity.ERROR)
    assertThat(finding.message).contains("UI-coupled reflection in `stateProbe()`")
    assertThat(finding.message).contains("getDeclaredField()")
    assertThat(report.passed).isFalse()
  }

  @Test
  fun reflectionIntoADependencyLocatorIsANote() {
    val report =
      SeamLint.check(
        seam(
          seed =
            """
            override fun seed() {
              val component = Class.forName("com.example.DaggerAppComponent")
              NotesDb.reset(component)
            }
            """
        )
      )

    val finding = report.findings.single()
    assertThat(finding.severity).isEqualTo(Severity.INFO)
    assertThat(finding.message).contains("dependency locator in `seed()` (Class.forName())")
    assertThat(report.passed).isTrue()
  }

  @Test
  fun reflectionThatNamesUiCodeAndALocatorIsAWarning() {
    val report =
      SeamLint.check(
        seam(
          seed =
            """
            override fun seed() {
              val app = activity.application
              app.javaClass.getDeclaredField("component")
            }
            """
        )
      )

    assertThat(report.findings.single().severity).isEqualTo(Severity.WARN)
  }

  @Test
  fun unclassifiedReflectionIsAnErrorInAProbeHelperAndAWarningElsewhere() {
    val report =
      SeamLint.check(
        seam(
          probe =
            """
            override fun stateProbe(): List<Fact> = listOf(Fact("count", count()))

            private fun count(): String = Counter::class.java.declaredFields.size.toString()

            private fun unused() = Counter::class.java.getDeclaredMethod("reset")
            """
        )
      )

    val bySeverity = report.findings.associateBy { it.severity }
    assertThat(bySeverity.getValue(Severity.ERROR).message).contains("reflection in `count()`")
    assertThat(bySeverity.getValue(Severity.WARN).message)
      .contains("unclassified reflection in `unused()`")
  }

  @Test
  fun reflectionInCommentsAndStringsIsIgnored() {
    val report =
      SeamLint.check(
        seam(
          probe =
            """
            override fun stateProbe(): List<Fact> {
              // NotesFragment::class.java.getDeclaredField("adapter")
              /* Class.forName("NotesActivity") */
              return listOf(Fact("hint", "call getDeclaredField(\"x\") on the View"))
            }
            """
        )
      )

    assertWithMessage(report.text()).that(report.findings).isEmpty()
  }

  // S1: View reads.

  @Test
  fun aViewReadInStateProbeIsAWarningForAPartialMigration() {
    val report =
      SeamLint.check(
        seam(
          probe =
            """
            override fun stateProbe(): List<Fact> =
              listOf(Fact("title", activity.findViewById<TextView>(R.id.title).text.toString()))
            """
        )
      )

    val finding = report.findings.single()
    assertThat(finding.rule).isEqualTo(SeamRule.S1)
    assertThat(finding.severity).isEqualTo(Severity.WARN)
    assertThat(finding.message).contains("`stateProbe()` reads the View hierarchy (findViewById)")
  }

  @Test
  fun aViewReadIsAnErrorWhenTheMigrationReplacesWhatItReads() {
    val probe =
      """
      override fun stateProbe(): List<Fact> =
        listOf(Fact("title", activity.findViewById<TextView>(R.id.title).text.toString()))
      """

    val entire = SeamLint.check(seam(probe = probe), SeamTask(entireMigration = true))
    val listed = SeamLint.check(seam(probe = probe), SeamTask(viewsToMigrate = listOf("title")))
    val other = SeamLint.check(seam(probe = probe), SeamTask(viewsToMigrate = listOf("titles")))

    assertThat(entire.findings.single().severity).isEqualTo(Severity.ERROR)
    assertThat(listed.findings.single().severity).isEqualTo(Severity.ERROR)
    assertThat(other.findings.single().severity).isEqualTo(Severity.WARN)
  }

  @Test
  fun aBindingReadInAHelperOfAwaitIdleIsAnError() {
    val report =
      SeamLint.check(
        seam(
          idle =
            """
            override fun awaitIdle() {
              waitForList()
            }

            private fun waitForList() {
              check(fragment.binding.list.adapter != null)
            }
            """
        )
      )

    val finding = report.findings.single()
    assertThat(finding.severity).isEqualTo(Severity.ERROR)
    assertThat(finding.message)
      .contains("`awaitIdle()` (through `waitForList()`) reads the View hierarchy (a View binding)")
    // The line of the read in the helper: the class line, the comment, the seed, then awaitIdle.
    assertThat(finding.line).isEqualTo(12)
  }

  @Test
  fun aViewReadInAHelperOfBothProbesIsReportedOnce() {
    val report =
      SeamLint.check(
        seam(
          idle =
            """
            override fun awaitIdle() {
              check(synced())
            }
            """,
          probe =
            """
            override fun stateProbe(): List<Fact> = listOf(Fact("synced", synced().toString()))

            private fun synced() = activity.findViewById<View>(R.id.list).isShown
            """,
        )
      )

    assertThat(report.findings.single().message).startsWith("`stateProbe()` (through `synced()`)")
  }

  @Test
  fun aViewReadOutsideTheProbesIsNotAFinding() {
    val report =
      SeamLint.check(
        seam(
          seed =
            """
            override fun onLaunched(activity: Activity) {
              activity.findViewById<View>(R.id.banner).visibility = View.GONE
            }

            override fun seed() {
              NotesDb.reset(listOf(Note("Groceries")))
            }
            """
        )
      )

    assertWithMessage(report.text()).that(report.findings).isEmpty()
  }

  // S2: clock advances.

  @Test
  fun aClockAdvanceInAwaitIdleIsAnError() {
    val report =
      SeamLint.check(
        seam(
          idle =
            """
            override fun awaitIdle() {
              ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)
              settle()
            }

            private fun settle() {
              Thread.sleep(100)
              ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            }
            """
        )
      )

    assertThat(report.findings.map { it.rule }.toSet()).containsExactly(SeamRule.S2)
    assertThat(report.findings.map { it.message.substringBefore(",") })
      .containsExactly(
        "`awaitIdle()` idles the main looper for a duration",
        "`awaitIdle()` (through `settle()`) sleeps on the wall clock",
        "`awaitIdle()` (through `settle()`) advances the system clock",
      )
    assertThat(report.findings.map { it.severity }.toSet()).containsExactly(Severity.ERROR)
  }

  @Test
  fun aSleepThatPollsInALoopIsANote() {
    val report =
      SeamLint.check(
        seam(
          idle =
            """
            override fun awaitIdle() {
              val deadline = System.nanoTime() + TIMEOUT_NS
              while (System.nanoTime() < deadline) {
                if (!backgroundWorkRunning()) {
                  break
                }
                Thread.sleep(1)
              }
              do Thread.sleep(1) while (backgroundWorkRunning())
            }
            """
        )
      )

    assertThat(report.findings.map { it.severity }).containsExactly(Severity.INFO, Severity.INFO)
    assertThat(report.findings.first().message).contains("in a loop that polls")
    assertThat(report.passed).isTrue()
  }

  @Test
  fun aClockAdvanceAfterAnExpressionBodyIsStillFound() {
    // An expression body whose expression starts on the next line ends there, before awaitIdle.
    val report =
      SeamLint.check(
        seam(
          targets =
            """
            override fun migrationTargets(activity: Activity): List<View> =
              listOf(activity.findViewById(android.R.id.content))

            override fun awaitIdle() {
              ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
            }
            """,
          idle = "",
        )
      )

    assertThat(report.findings.single().rule).isEqualTo(SeamRule.S2)
  }

  @Test
  fun idlingWithoutAdvancingTheClockAndAdvancesElsewhereAreNotFindings() {
    val report =
      SeamLint.check(
        seam(
          idle =
            """
            override fun awaitIdle() {
              ShadowLooper.idleMainLooper()
              shadowOf(Looper.getMainLooper()).idle()
            }
            """,
          seed =
            """
            override fun seed() {
              ShadowSystemClock.advanceBy(Duration.ofDays(1))
              NotesDb.reset(listOf(Note("Groceries")))
            }
            """,
        )
      )

    assertWithMessage(report.text()).that(report.findings).isEmpty()
  }

  // S3: host anchors.

  @Test
  fun anAppContainerIsAWarningWhenTheWholeScreenMigrates() {
    val targets =
      """
      override fun migrationTargets(activity: Activity): List<View> =
        listOf(activity.findViewById(R.id.notes_container))
      """

    val entire = SeamLint.check(seam(targets = targets), SeamTask(entireMigration = true))
    val partial = SeamLint.check(seam(targets = targets))

    val finding = entire.findings.single()
    assertThat(finding.rule).isEqualTo(SeamRule.S3)
    assertThat(finding.severity).isEqualTo(Severity.WARN)
    assertThat(finding.message).contains("without android.R.id.content")
    assertThat(partial.findings).isEmpty()
  }

  @Test
  fun anAppContainerNextToTheContentViewIsNotAFinding() {
    val targets =
      """
      override fun migrationTargets(activity: Activity): List<View> =
        listOfNotNull(
          activity.findViewById(R.id.notes_container),
          activity.findViewById(android.R.id.content),
        ).take(1)
      """

    val report = SeamLint.check(seam(targets = targets), SeamTask(entireMigration = true))

    assertWithMessage(report.text()).that(report.findings).isEmpty()
  }

  @Test
  fun aNonNullFindViewByIdIsAWarningButAnUnrelatedAssertionIsNot() {
    val asserted =
      """
      override fun migrationTargets(activity: Activity): List<View> =
        listOf(activity.findViewById<View>(R.id.list)!!)
      """
    val unrelated =
      """
      override fun migrationTargets(activity: Activity): List<View> {
        val root = activity.window!!.decorView
        return listOf(root.findViewById(android.R.id.content))
      }
      """

    val report = SeamLint.check(seam(targets = asserted))

    assertThat(report.findings.single().message).contains("findViewById(...)!!")
    assertThat(SeamLint.check(seam(targets = unrelated)).findings).isEmpty()
  }

  // S4: persistence.

  @Test
  fun declaredStorageWithoutFactsIsAnError() {
    val report =
      SeamLint.check(
        seam(probe = "override fun stateProbe(): List<Fact> = emptyList()"),
        SeamTask(dataStorage = listOf("shared_preferences")),
      )

    val finding = report.findings.single()
    assertThat(finding.rule).isEqualTo(SeamRule.S4)
    assertThat(finding.severity).isEqualTo(Severity.ERROR)
    assertThat(finding.message).contains("[shared_preferences]")
    assertThat(finding.line).isNotNull()
  }

  @Test
  fun aMissingStateProbeWithDeclaredStorageIsAnErrorOnTheWholeSeam() {
    val report = SeamLint.check(seam(probe = ""), SeamTask(dataStorage = listOf("room")))

    val finding = report.findings.single()
    assertThat(finding.severity).isEqualTo(Severity.ERROR)
    assertThat(finding.line).isNull()
  }

  @Test
  fun aFactInAFunctionThatStateProbeDoesNotCallDoesNotCount() {
    val report =
      SeamLint.check(
        seam(
          probe =
            """
            override fun stateProbe(): List<Fact> = emptyList()

            private fun forgotten() = listOf(Fact("note", "x"))
            """
        ),
        SeamTask(dataStorage = listOf("room")),
      )

    assertThat(report.findings.single().rule).isEqualTo(SeamRule.S4)
    assertThat(report.metrics?.factSites).isEqualTo(0)
  }

  @Test
  fun aFactBuiltInAHelperCounts() {
    val report =
      SeamLint.check(
        seam(
          probe =
            """
            override fun stateProbe(): List<Fact> = notes()

            private fun notes() = NotesDb.titles().map { note(it) }

            private fun note(title: String) = Fact("note", title)
            """
        ),
        SeamTask(dataStorage = listOf("room")),
      )

    assertWithMessage(report.text()).that(report.findings).isEmpty()
    assertThat(report.metrics?.factSites).isEqualTo(1)
  }

  @Test
  fun aProbeThatDelegatesOutsideTheSeamIsAWarning() {
    val report =
      SeamLint.check(
        seam(probe = "override fun stateProbe(): List<Fact> = NotesProbe.snapshot()"),
        SeamTask(dataStorage = listOf("room")),
      )

    val finding = report.findings.single()
    assertThat(finding.severity).isEqualTo(Severity.WARN)
    assertThat(finding.message).contains("it calls snapshot(), outside it")
  }

  @Test
  fun aScreenThatWritesStorageRequiresFacts() {
    val probe = "override fun stateProbe(): List<Fact> = emptyList()"
    val activity =
      """
      class NotesActivity : AppCompatActivity() {
        // prefs.edit() in a comment is not a write.
        fun onSave(title: String) {
          getPreferences(MODE_PRIVATE).edit().putString("draft", title).apply()
        }
      }
      """
        .trimIndent()
    val dao =
      """
      @Dao
      interface NoteDao {
        @Query("SELECT * FROM note") fun all(): List<Note>
        @Query("delete from note where id = :id") fun remove(id: Long)
      }
      """
        .trimIndent()
    val reader = "@Dao interface NoteDao { @Query(\"SELECT * FROM note\") fun all(): List<Note> }"

    val report =
      SeamLint.check(
        seam(probe = probe),
        screenSources = mapOf("NotesActivity.kt" to activity, "NoteDao.kt" to dao),
      )
    val readOnly =
      SeamLint.check(seam(probe = probe), screenSources = mapOf("NoteDao.kt" to reader))

    assertThat(report.findings.map { it.message.substringBefore(",") })
      .containsExactly(
        "the screen writes SharedPreferences (line 4 of NotesActivity.kt)",
        "the screen writes a Room database (line 4 of NoteDao.kt)",
      )
    assertThat(report.findings.map { it.severity }.toSet()).containsExactly(Severity.ERROR)
    assertWithMessage(readOnly.text()).that(readOnly.findings).isEmpty()
  }

  @Test
  fun daoCallsAndDataStoreUpdatesAreWritesButAMentionInAStringIsNot() {
    val probe = "override fun stateProbe(): List<Fact> = emptyList()"
    val viewModel =
      """
      class NotesViewModel(private val db: NotesDatabase) : ViewModel() {
        val hint = "call prefs.edit() to save"
        fun add(note: Note) = viewModelScope.launch { db.noteDao().insertAll(note) }
      }
      """
        .trimIndent()
    val settings =
      """
      class Settings(private val store: DataStore<Prefs>) {
        suspend fun dark(on: Boolean) = store.updateData { it.copy(dark = on) }
      }
      """
        .trimIndent()

    val report =
      SeamLint.check(
        seam(probe = probe),
        screenSources = mapOf("NotesViewModel.kt" to viewModel, "Settings.kt" to settings),
      )

    assertThat(report.findings.map { it.message.substringBefore(",") })
      .containsExactly(
        "the screen writes a Room database (line 3 of NotesViewModel.kt)",
        "the screen writes a DataStore (line 2 of Settings.kt)",
      )
  }

  @Test
  fun aSeedThatSetsUpStorageWithoutFactsIsAWarning() {
    val report =
      SeamLint.check(
        seam(
          seed =
            """
            override fun seed() {
              val prefs = PreferenceManager.getDefaultSharedPreferences(context)
              prefs.edit().putBoolean("onboarded", true).commit()
            }
            """,
          probe = "",
        )
      )

    val finding = report.findings.single()
    assertThat(finding.rule).isEqualTo(SeamRule.S4)
    assertThat(finding.severity).isEqualTo(Severity.WARN)
    assertThat(finding.message).contains("seed() sets up persistent storage")
  }

  @Test
  fun aForNameOnAnotherReceiverAndAPropertyNamedLikeReflectionInAStringAreNotReflection() {
    val report =
      SeamLint.check(
        seam(
          probe =
            """
            override fun stateProbe(): List<Fact> =
              listOf(
                Fact("font", Typefaces.forName("serif").toString()),
                Fact("f", "declaredFields"),
              )
            """
        )
      )

    assertWithMessage(report.text()).that(report.findings).isEmpty()
  }

  @Test
  fun reflectionWithAQualifiedClassReceiverIsFound() {
    val report =
      SeamLint.check(
        seam(
          probe =
            """
            override fun stateProbe(): List<Fact> =
              listOf(Fact("x", java.lang.Class.forName("com.example.NotesActivity").name))
            """
        )
      )

    assertThat(report.findings.single().message).contains("UI-coupled reflection")
    assertThat(report.findings.single().message).contains("(Class.forName())")
  }

  // S0: syntax errors.

  @Test
  fun aSyntaxErrorIsAWarningAndTheRestIsStillChecked() {
    val report =
      SeamLint.check(
        seam(
          seed =
            """
            override fun seed() {
              NotesDb.reset(listOf(Note("Groceries"))
            }
            """,
          idle =
            """
            override fun awaitIdle() {
              Thread.sleep(100)
            }
            """,
        )
      )

    val syntax = report.findings.single { it.rule == SeamRule.S0 }
    assertThat(syntax.severity).isEqualTo(Severity.WARN)
    assertThat(syntax.message).startsWith("the seam has syntax errors on lines ")
    assertThat(report.findings.map { it.rule }).contains(SeamRule.S2)
  }

  // S2: what runs in a loop.

  @Test
  fun aSleepPollsOnlyInALoopThatAConditionEnds() {
    val report =
      SeamLint.check(
        seam(
          idle =
            """
            override fun awaitIdle() {
              repeat(10) { if (!busy()) return; Thread.sleep(5) }
              for (attempt in 0 until 10) { if (!busy()) break; Thread.sleep(5) }
              repeat(10) { Thread.sleep(5) }
              for (attempt in 0 until 10) SystemClock.sleep(5)
              while (busy()) SystemClock.sleep(5)
              runOnMain { Thread.sleep(5) }
            }
            """
        )
      )

    // A fixed number of sleeps is a fixed wait, and SystemClock.sleep moves the system clock under
    // Robolectric even in a loop that polls.
    assertThat(report.findings.map { it.line to it.severity })
      .containsExactly(
        8 to Severity.INFO,
        9 to Severity.INFO,
        10 to Severity.ERROR,
        11 to Severity.ERROR,
        12 to Severity.ERROR,
        13 to Severity.ERROR,
      )
      .inOrder()
  }

  @Test
  fun anImportedSleepAndATimeUnitSleepAreSleeps() {
    val report =
      SeamLint.check(
        "import java.lang.Thread.sleep\n\n" +
          seam(
            idle =
              """
              override fun awaitIdle() {
                sleep(100)
                TimeUnit.MILLISECONDS.sleep(100)
              }
              """
          )
      )

    assertThat(report.findings.map { it.message.substringBefore(",") })
      .containsExactly(
        "`awaitIdle()` sleeps on the wall clock",
        "`awaitIdle()` sleeps on the wall clock",
      )
  }

  @Test
  fun aSleepOnAnotherReceiverIsNotAClockAdvance() {
    val report =
      SeamLint.check(
        seam(
          idle =
            """
            override fun awaitIdle() {
              ShadowLooper.idleMainLooper()
              throttle.sleep(100)
            }
            """
        )
      )

    assertWithMessage(report.text()).that(report.findings).isEmpty()
  }

  // Words.

  @Test
  fun wordsSplitIdentifiersInCamelCase() {
    assertThat(SeamLint.words("mainViewModel.getDeclaredField(\"HTTPClient_2\")"))
      .containsExactly("main", "view", "model", "get", "declared", "field", "http", "client", "2")
  }

  /**
   * A seam whose hooks are the given texts; an empty text leaves the hook out. By default it is
   * clean: it seeds a database, anchors on the content View, idles without advancing the clock, and
   * probes the database.
   */
  private fun seam(
    seed: String =
      """
      override fun seed() {
        NotesDb.reset(listOf(Note("Groceries")))
      }
      """,
    idle: String =
      """
      override fun awaitIdle() {
        ShadowLooper.idleMainLooper()
      }
      """,
    targets: String =
      """
      override fun migrationTargets(activity: Activity): List<View> =
        listOf(activity.findViewById(android.R.id.content))
      """,
    probe: String =
      "override fun stateProbe(): List<Fact> = NotesDb.titles().map { Fact(\"note\", it) }",
  ): String {
    val hooks =
      listOf(
        seed,
        "override fun launchIntent(context: Context) = Intent(context, NotesActivity::class.java)",
        idle,
        targets,
        """
        override fun traces(): List<UiTrace> =
          listOf(
            UiTrace("open", listOf(UiAction.Click(UiTarget(text = "Groceries")))),
            UiTrace("back", listOf(UiAction.PressBack)),
          )
        """,
        probe,
      )
    return buildString {
      appendLine("class NotesSeam : VerifierSeam() {")
      appendLine("  // The notes screen.")
      for (hook in hooks.map { it.trimIndent() }.filter { it.isNotEmpty() }) {
        for (line in hook.lines()) appendLine("  $line")
      }
      appendLine("}")
    }
  }
}
