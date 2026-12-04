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

import com.google.uiverification.seamlint.SeamSource.Companion.calleeName
import com.intellij.psi.util.PsiTreeUtil
import java.util.Locale
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtLiteralStringTemplateEntry
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtPostfixExpression
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtStringTemplateExpression

/**
 * The static rules of SeamLint (S0 to S4, docs/seam_lint.md) over the source of a `VerifierSeam`,
 * run on the reference screen before any candidate is compared with it.
 *
 * The checks read the syntax tree of the seam source ([SeamSource]), so comments and the text of
 * string literals never count as code. A hook's checks cover the hook and every function of the
 * same source that it calls, directly or through other helpers, so a seam cannot hide a View read
 * or a clock advance in a private helper. They do not resolve names and do not follow calls into
 * other files.
 */
object SeamLint {

  /** The hooks of `VerifierSeam` whose size [SeamMetrics.hookLines] reports, in this order. */
  val HOOKS =
    listOf(
      "seed",
      "launchIntent",
      "onLaunched",
      "awaitIdle",
      "migrationTargets",
      "stateProbe",
      "traces",
    )

  /**
   * Checks the seam source [seam] against S0 to S4, for a task described by [task], and measures
   * it.
   *
   * @param screenSources the sources of the reference screen and its state holders (an `Activity`,
   *   a `Fragment`, a `ViewModel`, a `@Dao`), by file name; S4 requires `stateProbe()` facts when
   *   they write persistent storage.
   */
  fun check(
    seam: String,
    task: SeamTask = SeamTask(),
    screenSources: Map<String, String> = emptyMap(),
  ): SeamLintReport {
    val source = SeamSource(seam)
    val findings = ArrayList<SeamFinding>()
    findings += syntax(source)
    findings += reflection(source)
    findings += viewReads(source, task)
    findings += clockAdvances(source)
    findings += hostAnchors(source, task)
    val factSites = source.hits("stateProbe", CALL) { calleeName(it) == "Fact" }.size
    findings += persistence(source, task, screenSources, factSites)
    return SeamLintReport(findings.distinct(), metrics(source, factSites))
  }

  /** S0: syntax errors, which may hide code from the other rules. */
  private fun syntax(source: SeamSource): List<SeamFinding> {
    val lines = source.syntaxErrors
    if (lines.isEmpty()) return emptyList()
    return listOf(
      SeamFinding(
        SeamRule.S0,
        Severity.WARN,
        "the seam has syntax errors on lines ${lines.joinToString()}; the other rules check what " +
          "the parser recovered, and may miss code there",
        lines.first(),
      )
    )
  }

  /** S1: reflection, classified by what it names: UI code, a dependency locator, or neither. */
  private fun reflection(source: SeamSource): List<SeamFinding> {
    val probed = source.reachable("stateProbe").keys + source.reachable("awaitIdle").keys
    val findings = ArrayList<SeamFinding>()
    for (reference in PsiTreeUtil.findChildrenOfType(source.file, NAME)) {
      val what = reflectionCall(reference) ?: continue
      val line = source.lineOf(reference)
      val function = source.functionAt(reference)
      val first = maxOf(line - 2, function?.firstLine ?: 1)
      val last = minOf(line + 1, function?.lastLine ?: source.lineCount)
      val words = words((first..last).joinToString("\n") { source.lineWithoutComments(it) })
      val ui = words.any { it in UI_WORDS }
      val locator = words.any { it in LOCATOR_WORDS }
      val place = function?.let { "`${it.name}()`" } ?: "the seam"
      val excerpt = excerpt(source, line)
      val inProbe = function != null && function in probed
      val (severity, message) =
        when {
          // stateProbe() and awaitIdle() read state: there a UI word decides, whatever else the
          // lines name.
          ui && inProbe ->
            Severity.ERROR to
              "UI-coupled reflection in $place ($what), which stateProbe() or awaitIdle() runs: " +
                "`$excerpt`"
          ui && locator ->
            Severity.WARN to
              "reflection in $place ($what) names both UI code and a dependency locator; " +
                "check that it reads no UI state: `$excerpt`"
          ui -> Severity.ERROR to "UI-coupled reflection in $place ($what): `$excerpt`"
          locator ->
            Severity.INFO to "reflection into a dependency locator in $place ($what): `$excerpt`"
          inProbe ->
            Severity.ERROR to
              "reflection in $place ($what), which stateProbe() or awaitIdle() runs, reads " +
                "state that a migration may move: `$excerpt`"
          else -> Severity.WARN to "unclassified reflection in $place ($what): `$excerpt`"
        }
      findings += SeamFinding(SeamRule.S1, severity, message, line)
    }
    return findings
  }

  /**
   * The reflective call or property that [reference] names, as the report names it, or `null` when
   * it names none: `Class.forName` only on `Class`, the others on any receiver.
   */
  private fun reflectionCall(reference: KtNameReferenceExpression): String? {
    val name = reference.getReferencedName()
    if (name == "forName") {
      val call = reference.parent as? KtCallExpression ?: return null
      return if (receiverName(call) == "Class") "Class.forName()" else null
    }
    if (name !in REFLECTION) return null
    return if (reference.parent is KtCallExpression) "$name()" else name
  }

  /** S1: View and binding reads in `stateProbe()` and `awaitIdle()`. */
  private fun viewReads(source: SeamSource, task: SeamTask): List<SeamFinding> {
    val findings = ArrayList<SeamFinding>()
    val migratedIds =
      task.viewsToMigrate.map { Regex("""\bR\s*\.\s*id\s*\.\s*${Regex.escape(it)}\b""") }
    // A helper that both hooks call is reported once, for the first.
    val reported = HashSet<Int>()
    for (hook in listOf("stateProbe", "awaitIdle")) {
      for (hit in source.hits(hook, NAME) { viewRead(it) != null }) {
        if (!reported.add(hit.element.textRange.startOffset)) continue
        val what = viewRead(hit.element as KtNameReferenceExpression) ?: continue
        // The whole call, whose arguments a formatter may have put on the next lines.
        val call = hit.element.parent as? KtCallExpression
        val lines =
          if (call == null) hit.line..hit.line
          else hit.line..source.lineOf(call.textRange.endOffset - 1)
        val text = lines.joinToString("\n") { source.lineWithoutComments(it) }
        val migrated = migratedIds.any { it in text }
        val severity =
          if (task.entireMigration || what == BINDING || migrated) Severity.ERROR else Severity.WARN
        val consequence =
          if (severity == Severity.ERROR) "the migration replaces what it reads"
          else "prefer a fact from the app's state or a callback"
        findings +=
          SeamFinding(
            SeamRule.S1,
            severity,
            "${place(hook, hit)} reads the View hierarchy ($what); $consequence: " +
              "`${excerpt(source, hit.line)}`",
            hit.line,
          )
      }
    }
    return findings
  }

  /** What View read [reference] names, as the report names it, or `null` when it names none. */
  private fun viewRead(reference: KtNameReferenceExpression): String? {
    val name = reference.getReferencedName()
    return when {
      name == "findViewById" || name == "requireViewById" -> name
      name == "binding" || name.endsWith("Binding") -> BINDING
      name == "onView" && reference.parent is KtCallExpression -> "Espresso onView"
      else -> null
    }
  }

  /**
   * S2: clock advances in `awaitIdle()`. A wall-clock sleep (`Thread.sleep`) in a loop that a
   * condition ends (a `while` or `do` loop, or a `for` or `repeat` body that breaks or returns)
   * polls until the condition holds, such as the app's background threads finishing; it moves no
   * clock that the screens read, so it is a note, not an error. A sleep in a loop that always runs
   * the same number of times is a fixed wait, and `SystemClock.sleep` moves the system clock under
   * Robolectric (`ShadowSystemClock`), so both are errors.
   */
  private fun clockAdvances(source: SeamSource): List<SeamFinding> {
    val findings = ArrayList<SeamFinding>()
    for (hit in source.hits("awaitIdle", CALL) { clockAdvance(it) != null }) {
      val what = clockAdvance(hit.element as KtCallExpression) ?: continue
      val polls = what == WALL_SLEEP && source.inPollingLoop(hit.element)
      val (severity, consequence) =
        if (polls) {
          Severity.INFO to "in a loop that polls; the loop's condition, not its sleep, must end it"
        } else {
          Severity.ERROR to "so the two screens may idle to different times"
        }
      findings +=
        SeamFinding(
          SeamRule.S2,
          severity,
          "${place("awaitIdle", hit)} $what, $consequence: `${excerpt(source, hit.line)}`",
          hit.line,
        )
    }
    return findings
  }

  /** How [call] moves a clock, as the report says it, or `null` when it moves none. */
  private fun clockAdvance(call: KtCallExpression): String? =
    when (calleeName(call)) {
      "idleMainLooper" ->
        if (call.valueArguments.isNotEmpty()) "idles the main looper for a duration" else null
      "idleFor" -> "idles a looper for a duration"
      "advanceBy" -> "advances the system clock"
      "advanceTimeBy" -> "advances a virtual clock"
      "setCurrentTimeMillis" -> "sets the system clock"
      "runUiThreadTasksIncludingDelayedTasks",
      "runToEndOfTasks" -> "runs delayed tasks early"
      "advanceTimeByFrame" -> "advances a virtual clock by a frame"
      "sleep" ->
        when (receiverName(call)) {
          "Thread" -> WALL_SLEEP
          "SystemClock" -> SYSTEM_SLEEP
          // TimeUnit.MILLISECONDS.sleep(...) sleeps on the wall clock too.
          in TIME_UNITS -> WALL_SLEEP
          // A bare sleep(...) after `import java.lang.Thread.sleep` or of SystemClock.
          null -> importedSleep(call)
          else -> null
        }
      else -> null
    }

  /** What a bare `sleep(...)` [call] is, by the import that brings `sleep` in, or `null`. */
  private fun importedSleep(call: KtCallExpression): String? {
    val imports = (call.containingFile as? KtFile)?.importDirectives.orEmpty()
    for (import in imports) {
      when (import.importedFqName?.asString()) {
        "java.lang.Thread.sleep" -> return WALL_SLEEP
        "android.os.SystemClock.sleep" -> return SYSTEM_SLEEP
      }
    }
    return null
  }

  /** S3: `migrationTargets()` anchored on Views that a migration may remove. */
  private fun hostAnchors(source: SeamSource, task: SeamTask): List<SeamFinding> {
    val findings = ArrayList<SeamFinding>()
    val appIds = source.hits("migrationTargets", DOT) { qualifier(it) == "R.id" }
    if (task.entireMigration && appIds.isNotEmpty()) {
      val content =
        source.hits("migrationTargets", DOT) {
          qualifier(it) == "android.R.id" && selectorName(it) == "content"
        }
      if (content.isEmpty()) {
        val first = appIds.first()
        findings +=
          SeamFinding(
            SeamRule.S3,
            Severity.WARN,
            "the whole screen migrates, but ${place("migrationTargets", first)} anchors on an " +
              "app R.id without android.R.id.content; a migration to setContent {} removes it: " +
              "`${excerpt(source, first.line)}`",
            first.line,
          )
      }
    }
    for (hit in source.hits("migrationTargets", POSTFIX) { isNonNullFind(it) }) {
      findings +=
        SeamFinding(
          SeamRule.S3,
          Severity.WARN,
          "${place("migrationTargets", hit)} asserts findViewById(...)!!, which throws when the " +
            "migrated screen no longer inflates that View: `${excerpt(source, hit.line)}`",
          hit.line,
        )
    }
    return findings
  }

  /** Whether [expression] is `findViewById(...)!!`, with or without a receiver. */
  private fun isNonNullFind(expression: KtPostfixExpression): Boolean {
    if (expression.operationToken != KtTokens.EXCLEXCL) return false
    val base = expression.baseExpression
    val call =
      when (base) {
        is KtCallExpression -> base
        is KtQualifiedExpression -> base.selectorExpression as? KtCallExpression
        else -> null
      }
    return call != null && calleeName(call) == "findViewById"
  }

  /** S4: persistent storage that `stateProbe()` emits no facts about. */
  private fun persistence(
    source: SeamSource,
    task: SeamTask,
    screenSources: Map<String, String>,
    factSites: Int,
  ): List<SeamFinding> {
    if (factSites > 0) return emptyList()
    val probeLine = source.functions("stateProbe").firstOrNull()?.firstLine
    // A probe that calls code outside the seam may build its facts there.
    val outside =
      source.callsOutside("stateProbe").filter {
        it !in BUILDERS && it !in NOT_FACT_BUILDERS && it.firstOrNull()?.isLowerCase() == true
      }
    val severity = if (outside.isEmpty()) Severity.ERROR else Severity.WARN
    val note =
      if (outside.isEmpty()) ""
      else " in the seam source (it calls ${outside.joinToString { "$it()" }}, outside it)"
    val findings = ArrayList<SeamFinding>()
    if (task.dataStorage.isNotEmpty()) {
      findings +=
        SeamFinding(
          SeamRule.S4,
          severity,
          "the task declares storage ${task.dataStorage}, but stateProbe() emits no Fact$note; " +
            "a migration that drops a write would match",
          probeLine,
        )
      return findings
    }
    for ((name, text) in screenSources.toSortedMap()) {
      val (line, what) = storageWrite(SeamSource(text, name)) ?: continue
      findings +=
        SeamFinding(
          SeamRule.S4,
          severity,
          "the screen writes $what (line $line of $name), but stateProbe() emits no " +
            "Fact$note; a migration that drops the write would match",
          probeLine,
        )
    }
    if (findings.isEmpty()) {
      val seeded =
        source.hits("seed", NAME) { SEEDED_STORAGE.matches(it.getReferencedName()) }.firstOrNull()
      if (seeded != null) {
        findings +=
          SeamFinding(
            SeamRule.S4,
            Severity.WARN,
            "seed() sets up persistent storage, but stateProbe() emits no Fact$note; check that " +
              "the screen only reads it: `${excerpt(source, seeded.line)}`",
            seeded.line,
          )
      }
    }
    return findings
  }

  /**
   * The first write to persistent storage in [screen], by kind in the order of [StorageWrite], as
   * its line and the storage it writes, or `null` when [screen] writes none.
   */
  private fun storageWrite(screen: SeamSource): Pair<Int, String>? {
    val calls = PsiTreeUtil.findChildrenOfType(screen.file, CALL).sortedBy { it.textOffset }
    val annotations =
      PsiTreeUtil.findChildrenOfType(screen.file, KtAnnotationEntry::class.java).sortedBy {
        it.textOffset
      }
    for (write in StorageWrite.entries) {
      val element =
        when (write) {
          StorageWrite.ROOM_ANNOTATION,
          StorageWrite.ROOM_QUERY -> annotations.firstOrNull { writes(write, it) }
          else -> calls.firstOrNull { writes(write, it) }
        } ?: continue
      return screen.lineOf(element) to write.what
    }
    return null
  }

  /** Whether [call] is a write of kind [write]. */
  private fun writes(write: StorageWrite, call: KtCallExpression): Boolean {
    val name = calleeName(call) ?: return false
    val hasLambda = call.lambdaArguments.isNotEmpty()
    return when (write) {
      StorageWrite.PREFERENCES_EDIT ->
        name == "edit" && call.valueArguments.isEmpty() && receiverName(call) != null
      StorageWrite.PREFERENCES_PUT -> name in PUTS
      StorageWrite.EDIT_BLOCK -> name == "edit" && hasLambda && receiverName(call) != null
      StorageWrite.DATASTORE_UPDATE ->
        name == "updateData" && hasLambda && receiverName(call) != null
      StorageWrite.DAO_CALL ->
        DAO_WRITE.matches(name) && receiverName(call)?.let(DAO::matches) == true
      StorageWrite.ROOM_ANNOTATION,
      StorageWrite.ROOM_QUERY -> false
    }
  }

  /** Whether [annotation] declares a write of kind [write]. */
  private fun writes(write: StorageWrite, annotation: KtAnnotationEntry): Boolean {
    val name = annotation.shortName?.asString() ?: return false
    return when (write) {
      StorageWrite.ROOM_ANNOTATION -> name in ROOM_WRITES
      StorageWrite.ROOM_QUERY -> {
        if (name != "Query") return false
        val sql =
          annotation.valueArguments.firstOrNull()?.getArgumentExpression()
            as? KtStringTemplateExpression ?: return false
        val text = sql.entries.filterIsInstance<KtLiteralStringTemplateEntry>()
        WRITING_SQL.containsMatchIn(text.joinToString("") { it.text })
      }
      else -> false
    }
  }

  private fun metrics(source: SeamSource, factSites: Int): SeamMetrics {
    val hookLines = LinkedHashMap<String, Int>()
    for (hook in HOOKS) {
      val functions = source.functions(hook)
      if (functions.isEmpty()) continue
      hookLines[hook] = functions.sumOf { source.codeLines(it.firstLine..it.lastLine) }
    }
    return SeamMetrics(
      totalLines = source.codeLines(),
      hookLines = hookLines,
      factSites = factSites,
      uiTraces =
        PsiTreeUtil.findChildrenOfType(source.file, CALL).count { calleeName(it) == "UiTrace" },
    )
  }

  /**
   * The lowercase words of the identifiers in [text], camel case split: `mainViewModel` gives
   * `main`, `view`, and `model`.
   */
  internal fun words(text: String): Set<String> =
    IDENTIFIER.findAll(text)
      .flatMap { identifier ->
        CAMEL_WORD.findAll(identifier.value).map { it.value.lowercase(Locale.ROOT) }
      }
      .toSet()

  /** "`hook()`", or "`hook()` (through `helper()`)" for a [hit] in a helper. */
  private fun place(hook: String, hit: Hit): String =
    if (hit.via == null || hit.via == hook) "`$hook()`" else "`$hook()` (through `${hit.via}()`)"

  /** Line [line] of [source], trimmed and shortened for a message. */
  private fun excerpt(source: SeamSource, line: Int): String {
    val text = source.line(line).trim()
    return if (text.length <= EXCERPT_LENGTH) text else text.take(EXCERPT_LENGTH - 3) + "..."
  }

  /**
   * The last name of the receiver of [call] (`Thread` for `Thread.sleep(1)` and
   * `java.lang.Thread.sleep(1)`), or `null` when it has none.
   */
  private fun receiverName(call: KtCallExpression): String? {
    // `a.b()` and `a?.b()` alike.
    val qualified = call.parent as? KtQualifiedExpression ?: return null
    if (qualified.selectorExpression != call) return null
    return lastName(qualified.receiverExpression)
  }

  /** The text of the receiver of [expression] without whitespace: `R.id` for `R.id.list`. */
  private fun qualifier(expression: KtDotQualifiedExpression): String =
    expression.receiverExpression.text.filterNot { it.isWhitespace() }

  /** The name that [expression] selects, or `null` when it selects no plain name. */
  private fun selectorName(expression: KtDotQualifiedExpression): String? =
    (expression.selectorExpression as? KtNameReferenceExpression)?.getReferencedName()

  /** The last name of [expression]: `b` of `a.b`, `c` of `a.c()`, or `null`. */
  private fun lastName(expression: KtExpression?): String? =
    when (expression) {
      is KtNameReferenceExpression -> expression.getReferencedName()
      is KtCallExpression -> calleeName(expression)
      is KtQualifiedExpression -> lastName(expression.selectorExpression)
      else -> null
    }

  /**
   * A kind of write to persistent storage in a screen source (S4), in the order they are looked
   * for.
   *
   * @property what the storage written, for messages.
   */
  private enum class StorageWrite(val what: String) {
    /** `prefs.edit()`. */
    PREFERENCES_EDIT("SharedPreferences"),

    /** `putString(...)` and the other typed puts of a `SharedPreferences.Editor`. */
    PREFERENCES_PUT("SharedPreferences"),

    /** `prefs.edit { ... }` (core-ktx) or `dataStore.edit { ... }`. */
    EDIT_BLOCK("SharedPreferences or a DataStore"),

    /** `dataStore.updateData { ... }`. */
    DATASTORE_UPDATE("a DataStore"),

    /** `@Insert`, `@Update`, `@Delete`, or `@Upsert` on a DAO method. */
    ROOM_ANNOTATION("a Room database"),

    /** A `@Query` whose SQL starts with `INSERT`, `UPDATE`, `DELETE`, or `REPLACE`. */
    ROOM_QUERY("a Room database"),

    /** `noteDao.insert(...)`, `db.noteDao().save(...)`, and the like. */
    DAO_CALL("a Room database"),
  }

  private val CALL = KtCallExpression::class.java

  private val NAME = KtNameReferenceExpression::class.java

  private val DOT = KtDotQualifiedExpression::class.java

  private val POSTFIX = KtPostfixExpression::class.java

  private const val EXCERPT_LENGTH = 100

  private const val BINDING = "a View binding"

  private const val WALL_SLEEP = "sleeps on the wall clock"

  private const val SYSTEM_SLEEP = "sleeps on the system clock"

  /** The receivers of `TimeUnit.<unit>.sleep(...)`, a wall-clock sleep. */
  private val TIME_UNITS =
    setOf("NANOSECONDS", "MICROSECONDS", "MILLISECONDS", "SECONDS", "MINUTES", "HOURS", "DAYS")

  private val REFLECTION =
    setOf(
      "getDeclaredField",
      "declaredFields",
      "getDeclaredMethod",
      "declaredMethods",
      "declaredMemberProperties",
      "declaredMemberFunctions",
      // The non-declared variants reach private members too once made accessible.
      "getField",
      "fields",
      "getMethod",
      "methods",
      "memberProperties",
      "memberFunctions",
      "javaField",
      "isAccessible",
      "setAccessible",
    )

  /** Words of identifiers that name UI code. */
  private val UI_WORDS =
    setOf(
      "activity",
      "fragment",
      "dialog",
      "view",
      "views",
      "adapter",
      "holder",
      "presenter",
      "binding",
      "widget",
      "recycler",
      "toolbar",
      "layout",
      "window",
    )

  /** Words of identifiers that name dependency locators: injection, storage, and networking. */
  private val LOCATOR_WORDS =
    setOf(
      "dagger",
      "hilt",
      "koin",
      "component",
      "injector",
      "injection",
      "application",
      "locator",
      "database",
      "dao",
      "room",
      "repository",
      "retrofit",
      "http",
      "api",
      "service",
      "client",
      "network",
      "connection",
      "prefs",
      "preferences",
      "dispatchers",
      "unsafe",
      "singleton",
      "instance",
    )

  private val PUTS =
    setOf("putString", "putInt", "putLong", "putFloat", "putBoolean", "putStringSet")

  private val ROOM_WRITES = setOf("Insert", "Update", "Delete", "Upsert")

  /**
   * SQL that writes: an `INSERT`, `UPDATE`, `DELETE`, or `REPLACE` statement, after leading
   * comments, or as the statement of a `WITH` clause.
   */
  private val WRITING_SQL =
    Regex(
      """^(?:\s|--[^\n]*\n|/\*.*?\*/)*(?:WITH\b.*?\b)?(?:INSERT|UPDATE|DELETE|REPLACE)\b""",
      setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

  private val DAO_WRITE = Regex("""(?:insert|update|delete|upsert|save)\w*""")

  private val DAO = Regex("""\w*[dD]ao""")

  private val SEEDED_STORAGE =
    Regex(
      """\w*SharedPreferences|PreferenceManager|\w*DataStore|dataStore|Room|\w*Dao|\w*Database"""
    )

  /**
   * Calls that leave the seam but build no fact (logging and printing, iteration for its side
   * effects), so they do not make S4 assume that the facts are built outside the seam.
   */
  private val NOT_FACT_BUILDERS =
    setOf("println", "print", "d", "e", "i", "v", "w", "wtf", "forEach", "onEach")

  /** The standard builders of lists and facts, which a probe may call without leaving the seam. */
  private val BUILDERS =
    setOf(
      "emptyList",
      "listOf",
      "listOfNotNull",
      "mutableListOf",
      "arrayListOf",
      "buildList",
      "add",
      "addAll",
      "map",
      "mapNotNull",
      "flatMap",
      "filter",
      "let",
      "also",
      "apply",
      "run",
      "with",
      "toString",
      "toList",
      "orEmpty",
      "sortedBy",
      "require",
      "requireNotNull",
      "check",
      "checkNotNull",
      "error",
    )

  private val IDENTIFIER = Regex("""[A-Za-z_][A-Za-z0-9_]*""")

  private val CAMEL_WORD = Regex("""[A-Z]+(?![a-z])|[A-Z]?[a-z]+|[0-9]+""")
}
