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

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBreakExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtLoopExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.KtWhileExpressionBase

/**
 * One function with a body declared in a [SeamSource]: `fun name(...)` with a block body or an
 * expression body, nested ones included.
 *
 * @property name the function's name, without its receiver type.
 * @property firstLine the 1-based line where the declaration starts (its annotations and modifiers
 *   included).
 * @property lastLine the 1-based line of the last character of the body.
 */
internal class SeamFunction(
  val name: String,
  val declaration: KtNamedFunction,
  val firstLine: Int,
  val lastLine: Int,
)

/**
 * An element that a check found in the code that a hook runs.
 *
 * @property element the element of the syntax tree.
 * @property line the 1-based line where [element] starts.
 * @property via the helper that [element] is in, or `null` when it is in the hook itself or in a
 *   function nested in the hook.
 */
internal class Hit(val element: PsiElement, val line: Int, val via: String?)

/**
 * A Kotlin source file, parsed with the Kotlin compiler's parser ([KotlinParser]), and what
 * [SeamLint] reads from it: the functions it declares, the calls each makes, and which functions a
 * hook reaches through calls within the file.
 *
 * Comments and the contents of string literals are tokens of their own in the syntax tree, so they
 * never count as code. A hook reaches the functions it calls by name, directly or through other
 * functions of the file; calls into other files are not followed, and overloads are not told apart
 * (a call reaches every function of the file with that name). The text keeps its offsets and lines,
 * with `\r\n` and `\r` read as `\n`.
 *
 * @param name the file name, for the parser.
 */
internal class SeamSource(text: String, name: String = "Seam.kt") {

  /** The text of the file, with `\n` line breaks. */
  val text: String = text.replace("\r\n", "\n").replace('\r', '\n')

  /** The syntax tree of [text]. */
  internal val file: KtFile = KotlinParser.parse(name, this.text)

  private val lineStarts: IntArray

  init {
    val starts = ArrayList<Int>()
    starts += 0
    for ((index, char) in this.text.withIndex()) {
      if (char == '\n') starts += index + 1
    }
    lineStarts = starts.toIntArray()
  }

  /** [text] with every comment, KDoc included, replaced by spaces; line breaks kept. */
  val withoutComments: String = blankComments()

  /** The number of lines of [text]. */
  val lineCount: Int
    get() = lineStarts.size

  /** The 1-based lines where the parser found a syntax error, in order, each once. */
  val syntaxErrors: List<Int> =
    PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java)
      .map { lineOf(it) }
      .distinct()
      .sorted()

  /** Every function with a body declared in the file, nested ones included, in source order. */
  val functions: List<SeamFunction> =
    PsiTreeUtil.findChildrenOfType(file, KtNamedFunction::class.java)
      .filter { it.hasBody() }
      .sortedBy { it.textRange.startOffset }
      .mapNotNull { function ->
        function.name?.let {
          SeamFunction(it, function, lineOf(function), lineOf(function.textRange.endOffset - 1))
        }
      }

  private val byDeclaration: Map<KtNamedFunction, SeamFunction> = functions.associateBy {
    it.declaration
  }

  private val byName: Map<String, List<SeamFunction>> = functions.groupBy { it.name }

  /** The 1-based line of [offset] in [text]. */
  fun lineOf(offset: Int): Int {
    val index = lineStarts.binarySearch(offset)
    return if (index >= 0) index + 1 else -index - 1
  }

  /** The 1-based line where [element] starts. */
  fun lineOf(element: PsiElement): Int = lineOf(element.textRange.startOffset)

  /** Line [line] (1-based) of [text], without its line break. */
  fun line(line: Int): String = text.substring(lineRange(line))

  /** Line [line] (1-based) of [withoutComments], without its line break. */
  fun lineWithoutComments(line: Int): String = withoutComments.substring(lineRange(line))

  /** The number of [lines] that hold code: neither blank nor only comments. */
  fun codeLines(lines: IntRange = 1..lineCount): Int = lines.count {
    it in 1..lineCount && lineWithoutComments(it).isNotBlank()
  }

  /** The functions named [name], in source order. */
  fun functions(name: String): List<SeamFunction> = byName[name].orEmpty()

  /** The innermost function with a body that [element] is in, or `null`. */
  fun functionAt(element: PsiElement): SeamFunction? {
    var current: PsiElement? = element
    while (current != null && current !is KtFile) {
      if (current is KtNamedFunction) {
        byDeclaration[current]?.let {
          return it
        }
      }
      current = current.parent
    }
    return null
  }

  /**
   * The functions that [hook] runs within the file, mapped to each callee's own name (`null` for
   * the functions named [hook]): the hook, then its helpers breadth first.
   */
  fun reachable(hook: String): Map<SeamFunction, String?> {
    val result = LinkedHashMap<SeamFunction, String?>()
    for (function in functions(hook)) result[function] = null
    val queue = ArrayDeque(functions(hook))
    while (queue.isNotEmpty()) {
      val function = queue.removeFirst()
      for (name in calls(function)) {
        for (callee in functions(name)) {
          if (callee in result) continue
          result[callee] = callee.name
          queue += callee
        }
      }
    }
    return result
  }

  /**
   * The elements of type [type] that match [predicate] in the code that [hook] reaches, in source
   * order, each once. An element in a function nested in the hook is reported as the hook's.
   */
  fun <T : PsiElement> hits(hook: String, type: Class<T>, predicate: (T) -> Boolean): List<Hit> {
    val hits = LinkedHashMap<PsiElement, Hit>()
    for ((function, via) in reachable(hook)) {
      for (element in PsiTreeUtil.findChildrenOfType(function.declaration, type)) {
        if (element in hits || !predicate(element)) continue
        hits[element] = Hit(element, lineOf(element), via)
      }
    }
    return hits.values.sortedBy { it.element.textRange.startOffset }
  }

  /**
   * The names that [hook] or the functions it reaches call that the file does not declare, in the
   * order they are first called, each once.
   */
  fun callsOutside(hook: String): List<String> =
    reachable(hook).keys.flatMap { calls(it) }.filter { it !in byName }.distinct()

  /**
   * The names of the identifiers in [element], `` `backticked` `` ones without their backticks:
   * names that it declares, refers to, or calls, and the names in string templates. Comments and
   * the text of string literals hold none.
   */
  fun identifiers(element: PsiElement): List<String> =
    leaves(element)
      .filter { it.node.elementType == KtTokens.IDENTIFIER }
      .map { it.text.removeSurrounding("`") }
      .toList()

  /**
   * Whether [element] runs in the body of a loop of the function that holds it: a `while`, `do`, or
   * `for` loop, or the lambda of a `repeat` call.
   */
  fun inLoop(element: PsiElement): Boolean {
    var current: PsiElement? = element.parent
    while (current != null && current !is KtNamedFunction && current !is KtFile) {
      // Only the body runs again and again, not the loop's condition.
      if (current is KtLoopExpression && PsiTreeUtil.isAncestor(current.body, element, false)) {
        return true
      }
      if (current is KtLambdaExpression && callOfLambda(current)?.let(::calleeName) == "repeat") {
        return true
      }
      current = current.parent
    }
    return false
  }

  /**
   * Whether [element] runs in the body of a loop that a condition ends: a `while` or `do` loop, or
   * a `for` loop or `repeat` lambda whose body breaks or returns. A `for` or `repeat` without one
   * runs a fixed number of times.
   */
  fun inPollingLoop(element: PsiElement): Boolean {
    var current: PsiElement? = element.parent
    while (current != null && current !is KtNamedFunction && current !is KtFile) {
      val body =
        when {
          current is KtLoopExpression && PsiTreeUtil.isAncestor(current.body, element, false) ->
            current.body
          current is KtLambdaExpression && callOfLambda(current)?.let(::calleeName) == "repeat" ->
            current.bodyExpression
          else -> null
        }
      if (body != null) {
        if (current is KtWhileExpressionBase) return true
        val exits =
          PsiTreeUtil.findChildrenOfType(body, KtBreakExpression::class.java).isNotEmpty() ||
            PsiTreeUtil.findChildrenOfType(body, KtReturnExpression::class.java).isNotEmpty()
        if (exits) return true
      }
      current = current.parent
    }
    return false
  }

  private fun lineRange(line: Int): IntRange {
    val start = lineStarts[line - 1]
    val end = if (line < lineStarts.size) lineStarts[line] - 1 else text.length
    return start until end
  }

  private fun blankComments(): String {
    val chars = text.toCharArray()
    for (comment in leaves(file).filterIsInstance<PsiComment>()) {
      for (index in comment.textRange.startOffset until comment.textRange.endOffset) {
        if (chars[index] != '\n') chars[index] = ' '
      }
    }
    return String(chars)
  }

  /**
   * The names that [function] calls, in its own body and in the bodies of the functions and lambdas
   * nested in it, in source order, each once.
   */
  private fun calls(function: SeamFunction): List<String> {
    val names = ArrayList<String>()
    val elements =
      PsiTreeUtil.findChildrenOfAnyType(
          function.declaration,
          KtCallExpression::class.java,
          KtCallableReferenceExpression::class.java,
        )
        .sortedBy { it.textRange.startOffset }
    for (element in elements) {
      when (element) {
        is KtCallExpression -> calleeName(element)?.let(names::add)
        // `post(::settle)` runs `settle` as surely as a call does.
        is KtCallableReferenceExpression -> names.add(element.callableReference.getReferencedName())
      }
    }
    return names.distinct()
  }

  internal companion object {
    /**
     * The leaves of the tree under [root], tokens, comments, and whitespace included, in source
     * order. A KDoc counts as one leaf. (`PsiTreeUtil.findChildrenOfType` and `getChildren()` do
     * not visit leaves.)
     */
    fun leaves(root: PsiElement): Sequence<PsiElement> = sequence {
      val stack = ArrayDeque<PsiElement>()
      stack.addLast(root)
      while (stack.isNotEmpty()) {
        val element = stack.removeLast()
        if (element is PsiComment || element.firstChild == null) {
          yield(element)
          continue
        }
        // Push the children last to first, so that the first is visited first.
        var child = element.lastChild
        while (child != null) {
          stack.addLast(child)
          child = child.prevSibling
        }
      }
    }

    /** The name that [call] calls, or `null` when its callee is not a plain name. */
    fun calleeName(call: KtCallExpression): String? =
      (call.calleeExpression as? KtNameReferenceExpression)?.getReferencedName()

    /** The call that [lambda] is the last or an ordinary argument of, or `null`. */
    fun callOfLambda(lambda: KtLambdaExpression): KtCallExpression? {
      val argument = lambda.parent
      return when (argument) {
        is KtLambdaArgument -> argument.parent as? KtCallExpression
        is KtValueArgument -> argument.parent?.parent as? KtCallExpression
        else -> null
      }
    }
  }
}
