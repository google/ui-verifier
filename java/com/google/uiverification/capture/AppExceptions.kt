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

package com.google.uiverification.capture

import android.annotation.SuppressLint
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ViewRootForTest
import java.util.WeakHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * Records the exceptions that an app throws during a trace where the trace runner cannot catch
 * them, so that [TraceRunner] attributes each to the step that ran or to the opening of the screen
 * (docs/capture_timing.md, "App exceptions").
 *
 * Under Robolectric, an exception of a task of the main looper (a View's touch handler, layout, or
 * draw, a posted runnable) reaches the code that idled the looper, where the runner catches it.
 * Three kinds do not:
 * - An exception of the measure, layout, or draw of a Compose root goes to the root's
 *   [RootForTest.UncaughtExceptionHandler]. A Compose test rule sets its own on every root it
 *   registers, which keeps the exception until the end of the test (for example a lazy list that
 *   composes its items in measure). While a [Scope] is open, every Compose root created gets the
 *   scope's handler instead, through `ViewRootForTest.onViewCreatedCallback`: the rule does not
 *   register those roots (its registry is set up only while that callback is its own), so `onNode`
 *   and `waitForIdle` of the rule do not see them until the scope closes. The trace runner uses
 *   only the rule's `mainClock`.
 * - An exception of a coroutine of a composition (a `LaunchedEffect`, a scope of
 *   `rememberCoroutineScope`) goes to the coroutine exception handler of the rule's effect context.
 *   The rule passes it to [coroutineHandler] when the rule is created with it
 *   (`createAndroidComposeRule(effectContext = AppExceptions.coroutineHandler)`, as
 *   `VerifierCaptureTest` does); otherwise the rule keeps it until the end of the test, which then
 *   fails.
 * - An exception that ends another thread goes to the default uncaught exception handler of the
 *   JVM, which a scope replaces while it is open and chains to the one before.
 *
 * Outside a scope, [coroutineHandler] and the handler of the roots throw the exception again, as if
 * they were not there.
 *
 * **The app's code and the verifier's.** Under Robolectric the app's code runs on the runner's own
 * stack: a `MotionEvent` dispatched to a window runs its touch handlers, an idle of the looper runs
 * its posted tasks and frames. So an exception that reaches the runner is not the app's by where it
 * is caught. Only the calls through which the verifier hands control to the app run in [app]:
 * dispatching input (touches, keys, an input method's text and actions, the window focus), moving
 * the clock and idling the looper, settling and drawing the screen, building the screen (the
 * factory), and the text probe's text changes. An exception of such a call reaches the runner as an
 * [AppException] that carries it, which the runner records as the app's. Any other exception is the
 * verifier's own (resolving a target, building a gesture, capturing a screen): it is never recorded
 * as the app's, and the run fails with it.
 */
object AppExceptions {

  /**
   * The coroutine exception handler to put in the effect context of a Compose test rule: it records
   * the exception in the open scope, or throws it again when no scope is open.
   */
  val coroutineHandler: CoroutineExceptionHandler = CoroutineRecorder()

  /**
   * How a trace records [e]: its class and message, as in `StepCapture.exception` and
   * `TraceCapture.openingException`, and, for an exception that ended a thread other than the one
   * that ran the trace, the name of that thread, so that a report can tell it from the app's own.
   */
  fun describe(e: Throwable): String {
    val thread = synchronized(threads) { threads[e] }
    val on = if (thread == null) "" else " (on thread $thread)"
    return "${e.javaClass.name}: ${e.message}$on"
  }

  /** The names of the threads that the exceptions recorded from other threads ended. */
  private val threads = WeakHashMap<Throwable, String>()

  /**
   * Runs [block], a call that hands control to the app (see [AppExceptions]), and returns its
   * result. While a scope is open, anything that [block] throws is thrown again as an
   * [AppException] that carries it (an [AppException] itself is thrown as it is): an exception, and
   * an error of the app such as Kotlin's `TODO()` (`NotImplementedError`), a `StackOverflowError`
   * of a recursive recomposition, or an `ExceptionInInitializerError`. Only a [VirtualMachineError]
   * other than a stack overflow (running out of memory) is thrown as it is, since it says nothing
   * about the app. Outside a scope the throwable is thrown as it is, so callers outside a trace see
   * no change.
   */
  fun <T> app(block: () -> T): T {
    if (current == null) return block()
    try {
      return block()
    } catch (e: AppException) {
      throw e
    } catch (e: StackOverflowError) {
      throw AppException(e)
    } catch (e: VirtualMachineError) {
      throw e
    } catch (e: Throwable) {
      throw AppException(e)
    }
  }

  /**
   * Runs [block], a `Unit`-returning call that hands control to the app (see [app]), without
   * requiring callers to capture an unused return value.
   */
  fun runApp(block: () -> Unit) {
    val unused = app(block)
  }

  @Volatile private var current: Scope? = null

  /** Records [e] in the open scope; returns false when no scope is open. */
  private fun record(e: Throwable): Boolean {
    val scope = current ?: return false
    scope.add(e)
    return true
  }

  /**
   * Opens a scope that records the app's exceptions until [Scope.close], which puts back the
   * handlers that were set before. Scopes nest: the inner one records until it closes.
   */
  fun open(): Scope = Scope()

  /** The exceptions recorded since a trace runner opened it; see [AppExceptions]. */
  // The trace runner runs only under a test (the test kit's capture test), where the test hooks of
  // Compose roots are meant to be used.
  @SuppressLint("VisibleForTests")
  class Scope internal constructor() : AutoCloseable {
    private val lock = Any()
    private val recorded = ArrayList<Throwable>()
    private val outer = current
    private val previousCallback = ViewRootForTest.onViewCreatedCallback
    private val previousDefault = Thread.getDefaultUncaughtExceptionHandler()
    private var closed = false

    init {
      // Current before the handlers are installed, so that they never miss this scope.
      current = this
      val previous = previousCallback
      ViewRootForTest.onViewCreatedCallback = { root ->
        previous?.invoke(root)
        root.setUncaughtExceptionHandler(RootRecorder)
      }
      val chained = previousDefault
      val runner = Thread.currentThread()
      Thread.setDefaultUncaughtExceptionHandler { thread, e ->
        if (thread !== runner) {
          synchronized(threads) { threads[e] = thread.name }
        }
        if (!record(e)) chained?.uncaughtException(thread, e)
      }
    }

    internal fun add(e: Throwable) {
      synchronized(lock) { recorded.add(e) }
    }

    /**
     * The first exception recorded since the last call, with the later ones added as suppressed, or
     * `null` when none was recorded.
     */
    fun take(): Throwable? {
      val taken = synchronized(lock) { ArrayList(recorded).also { recorded.clear() } }
      val first = taken.firstOrNull() ?: return null
      for (later in taken.drop(1)) {
        if (later !== first) first.addSuppressed(later)
      }
      return first
    }

    /** Throws the exception recorded since the last [take], if any. */
    fun throwRecorded() {
      val e = take() ?: return
      throw e
    }

    /** Puts back the handlers that were set when the scope opened. */
    override fun close() {
      if (closed) return
      closed = true
      ViewRootForTest.onViewCreatedCallback = previousCallback
      Thread.setDefaultUncaughtExceptionHandler(previousDefault)
      current = outer
    }
  }

  /**
   * An exception that the app threw ([thrown]) in a call that hands control to it ([app]), on its
   * way to the trace runner, which records [thrown] as the app's.
   */
  class AppException internal constructor(val thrown: Throwable) : RuntimeException(thrown)

  /** The handler of the Compose roots created while a scope is open. */
  private object RootRecorder : RootForTest.UncaughtExceptionHandler {
    override fun onUncaughtException(t: Throwable) {
      if (!record(t)) throw t
    }
  }

  private class CoroutineRecorder :
    AbstractCoroutineContextElement(CoroutineExceptionHandler), CoroutineExceptionHandler {
    override fun handleException(context: CoroutineContext, exception: Throwable) {
      if (!record(exception)) throw exception
    }
  }
}
