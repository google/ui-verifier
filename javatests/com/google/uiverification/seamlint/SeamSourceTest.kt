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
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtCallExpression
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Checks [SeamSource]: comments, lines, the functions it finds, what a hook reaches, and loops. */
@RunWith(JUnit4::class)
class SeamSourceTest {

  @Test
  fun commentsAreBlankedAndLineBreaksKept() {
    val source = SeamSource("val a = 1 // b {\n/* c\n /* nested */ d } */ val e = 2\n/** f */")

    assertThat(source.withoutComments)
      .isEqualTo(
        "val a = 1" +
          " ".repeat(7) +
          "\n" +
          " ".repeat(4) +
          "\n" +
          " ".repeat(21) +
          "val e = 2\n" +
          " ".repeat(8)
      )
    assertThat(source.withoutComments.length).isEqualTo(source.text.length)
  }

  @Test
  fun stringsHoldNoIdentifiersButTemplatesDo() {
    val source = SeamSource("val s = \"findViewById \${binding.root} \$count\" + raw()")

    assertThat(source.identifiers(source.file))
      .containsExactly("s", "binding", "root", "count", "raw")
  }

  @Test
  fun aFunInACommentOrAStringIsNoFunction() {
    val source = SeamSource("// fun a() {}\nval s = \"fun b() {}\"\n/* fun c() {} */")

    assertThat(source.functions).isEmpty()
  }

  @Test
  fun blockBodiesEndAtTheirMatchingBrace() {
    val source =
      SeamSource(
        """
        class Seam {
          override fun stateProbe(): List<Fact> {
            val s = "}"
            return listOf(Fact("a", s))
          }

          fun other() {}
        }
        """
          .trimIndent()
      )

    assertThat(source.functions.map { Triple(it.name, it.firstLine, it.lastLine) })
      .containsExactly(Triple("stateProbe", 2, 5), Triple("other", 7, 7))
      .inOrder()
  }

  @Test
  fun expressionBodiesGoOnWhileTheExpressionDoes() {
    // An expression body that goes on on the next lines must not swallow the next function, and
    // must not end on its first line either.
    val source =
      SeamSource(
        """
        class Seam {
          override fun seed() = Db.reset() +
            Db.fill()

          override fun awaitIdle() =
            idleMainLooper()

          fun last(): Int = 3
        }
        """
          .trimIndent()
      )

    assertThat(source.functions.map { Triple(it.name, it.firstLine, it.lastLine) })
      .containsExactly(Triple("seed", 2, 3), Triple("awaitIdle", 5, 6), Triple("last", 8, 8))
      .inOrder()
  }

  @Test
  fun functionsWithoutBodiesAreLeftOut() {
    val source =
      SeamSource("abstract class Seam {\n  abstract fun seed()\n  open fun awaitIdle() {}\n}")

    assertThat(source.functions.map { it.name }).containsExactly("awaitIdle")
  }

  @Test
  fun extensionAndGenericFunctionsAreNamedWithoutTheirReceiver() {
    val source = SeamSource("fun <T> List<T>.second(): T = this[1]\nfun String.`odd name`() {}")

    assertThat(source.functions.map { it.name }).containsExactly("second", "odd name").inOrder()
  }

  @Test
  fun linesAreOneBasedAndTheInnermostFunctionHoldsAnElement() {
    val source = SeamSource("fun outer() {\n  fun inner() {\n    x()\n  }\n  y()\n}")
    val calls = PsiTreeUtil.findChildrenOfType(source.file, KtCallExpression::class.java)

    assertThat(source.functions.map { Triple(it.name, it.firstLine, it.lastLine) })
      .containsExactly(Triple("outer", 1, 6), Triple("inner", 2, 4))
      .inOrder()
    assertThat(calls.map { source.lineOf(it) to source.functionAt(it)?.name })
      .containsExactly(3 to "inner", 5 to "outer")
      .inOrder()
  }

  @Test
  fun codeLinesSkipBlankAndCommentLines() {
    val source = SeamSource("fun a() {\n\n  // note\n  /*\n   * doc\n   */\n  b() /* c */\n}\n")

    assertThat(source.codeLines()).isEqualTo(3)
    assertThat(source.codeLines(2..6)).isEqualTo(0)
  }

  @Test
  fun aLineOfAMultilineStringIsCode() {
    val source = SeamSource("val s = \"\"\"a { // b\n\"c\"\"\"\"")

    assertThat(source.codeLines()).isEqualTo(2)
    assertThat(source.withoutComments).isEqualTo(source.text)
  }

  @Test
  fun windowsLineEndingsAreReadAsLineBreaks() {
    val source = SeamSource("fun a() {\r\n  b()\r\n}\r\n")

    assertThat(source.line(2)).isEqualTo("  b()")
    assertThat(source.functions.single().lastLine).isEqualTo(3)
  }

  @Test
  fun syntaxErrorsAreReportedByLine() {
    val source = SeamSource("fun a() {\n  b(\n}\nfun c() {}")

    assertThat(source.syntaxErrors).isNotEmpty()
    assertThat(source.functions.map { it.name }).contains("c")
    assertThat(SeamSource("fun a() = 1").syntaxErrors).isEmpty()
  }

  @Test
  fun aHookReachesItsHelpersTransitivelyButNotOtherFiles() {
    val source =
      SeamSource(
        """
        class Seam {
          override fun stateProbe(): List<Fact> = notes().map { note(it) }
          private fun notes() = Db.titles()
          private fun note(title: String) = Fact("note", format(title))
          private fun format(title: String) = title.trim()
          private fun unused() = Fact("x", "y")
        }
        """
          .trimIndent()
      )

    assertThat(source.reachable("stateProbe").map { it.key.name to it.value })
      .containsExactly(
        "stateProbe" to null,
        "notes" to "notes",
        "note" to "note",
        "format" to "format",
      )
      .inOrder()
    assertThat(source.callsOutside("stateProbe")).containsExactly("map", "titles", "Fact", "trim")
  }

  @Test
  fun hitsInANestedFunctionOrAHelperNameHowTheyAreReached() {
    val source =
      SeamSource(
        """
        class Seam {
          override fun awaitIdle() {
            fun local() = sleep(1)
            local()
            settle()
          }
          private fun settle() = sleep(2)
        }
        """
          .trimIndent()
      )

    val hits =
      source.hits("awaitIdle", KtCallExpression::class.java) {
        SeamSource.calleeName(it) == "sleep"
      }

    assertThat(hits.map { it.line to it.via }).containsExactly(3 to null, 7 to "settle").inOrder()
  }

  @Test
  fun aCallRunsInALoopOnlyInTheBodyOfALoopOfItsFunction() {
    val source =
      SeamSource(
        """
        fun f() {
          while (busy()) sleep(1)
          do { sleep(2) } while (busy())
          for (i in 0 until 3) {
            if (busy()) sleep(3)
          }
          repeat(3) { sleep(4) }
          while (sleep(5)) {}
          sleep(6)
          while (busy()) {
            fun later() = sleep(7)
          }
          run { sleep(8) }
        }
        """
          .trimIndent()
      )

    val sleeps =
      PsiTreeUtil.findChildrenOfType(source.file, KtCallExpression::class.java).filter {
        SeamSource.calleeName(it) == "sleep"
      }

    assertThat(sleeps.map { it.valueArguments.single().text to source.inLoop(it) })
      .containsExactly(
        "1" to true,
        "2" to true,
        "3" to true,
        "4" to true,
        "5" to false,
        "6" to false,
        "7" to false,
        "8" to false,
      )
      .inOrder()
  }
}
