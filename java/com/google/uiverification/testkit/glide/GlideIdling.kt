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

package com.google.uiverification.testkit.glide

import android.content.Context
import android.os.Looper
import com.bumptech.glide.Glide
import com.bumptech.glide.GlideBuilder
import com.bumptech.glide.load.engine.executor.GlideExecutor
import java.util.function.Function
import org.robolectric.Shadows.shadowOf

/**
 * Lets a seam's `VerifierSeam.awaitIdle` wait for the images that Glide loads, so that a screen is
 * captured with its images loaded rather than with their placeholders:
 * ```
 * override fun seed() {
 *   GlideIdling.install(RuntimeEnvironment.getApplication())
 *   AppData.reset()
 * }
 * override fun awaitIdle() = GlideIdling.awaitIdle()
 * ```
 *
 * Glide decodes on its own threads and posts the result to the main looper. While it decodes, no
 * View is dirty and no recomposition is pending, so the settle of the capture cannot see the work,
 * and a load slower than the settle is captured as its placeholder, silently. [install] gives Glide
 * executors that count the tasks they accepted and have not finished; [awaitIdle] idles the main
 * looper and waits until no task is left, until neither has work.
 *
 * Public Glide API only, with three limits:
 * - The count uses `GlideExecutor.Builder.experimentalSetOnExecuteDecorator`, which Glide marks as
 *   experimental and may remove. Glide's own idling executor needs a package-private constructor.
 * - A Glide executor queues its tasks by priority, which needs `Comparable` tasks. A counted task
 *   compares equal to every other, so queued loads run in no set order; each still runs, and
 *   [awaitIdle] waits for all of them.
 * - The source, disk cache, and animation executors are counted. The unlimited source executor,
 *   which only requests with `useUnlimitedSourceGeneratorsPool(true)` use, is not: released Glide
 *   has no builder for it.
 *
 * Executors that Glide gets elsewhere are not counted. [awaitIdle] fails when the Glide instance is
 * not the one [install] made, for example after the app's test setup calls `Glide.init` or
 * `Glide.tearDown`. It cannot see an app's `AppGlideModule` that sets executors in `applyOptions`,
 * which Glide applies after the builder of [install]: an app with one must not set executors in
 * tests.
 */
object GlideIdling {

  /** How long [awaitIdle] waits, by default, before it fails. */
  const val DEFAULT_TIMEOUT_MILLIS = 10_000L

  private var installed: Installation? = null

  /**
   * Initializes Glide (`Glide.init`) with [builder] and executors that count their tasks, and
   * replaces any Glide instance that exists. [builder] carries the rest of the app's test setup,
   * such as a global request listener; its executors are replaced. Call it before each launch of
   * the screen, for example in `VerifierSeam.seed`: each launch then starts with empty caches.
   */
  @JvmOverloads
  fun install(context: Context, builder: GlideBuilder = GlideBuilder()) {
    val tasks = PendingTasks()
    builder
      .setSourceExecutor(tasks.count(GlideExecutor.newSourceBuilder(), "source"))
      .setDiskCacheExecutor(tasks.count(GlideExecutor.newDiskCacheBuilder(), "disk-cache"))
      .setAnimationExecutor(tasks.count(GlideExecutor.newAnimationBuilder(), "animation"))
    val appContext = context.applicationContext
    Glide.init(appContext, builder)
    installed = Installation(appContext, Glide.get(appContext), tasks)
  }

  /**
   * Repeats [idleMainLooper] and a wait until no task of the executors of [install] is pending,
   * until an idle of the main looper starts no new task. The repetition is needed because a
   * callback on the main thread can start more work, such as a load that starts once a View or a
   * composable has its size.
   *
   * A task leaves the count only after it returns, and Glide posts its result to the main looper
   * inside the task, so every result is posted when the count is zero. A load that waits for data
   * that never comes holds no task, and the screen is captured with its placeholder.
   *
   * @param idleMainLooper runs the main looper's due messages without moving its clock; by default
   *   Robolectric's `idle()` of the paused main looper.
   * @throws IllegalStateException if Glide was not initialized by [install], or if its tasks are
   *   still running after [timeoutMillis].
   */
  @JvmOverloads
  fun awaitIdle(
    timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    idleMainLooper: () -> Unit = { shadowOf(Looper.getMainLooper()).idle() },
  ) {
    val installation = checkNotNull(installed) { "Call GlideIdling.install before awaitIdle." }
    check(Glide.isInitialized() && Glide.get(installation.context) === installation.glide) {
      "Glide was initialized after GlideIdling.install; its executors are not counted, so its " +
        "images could be captured before they load."
    }
    val tasks = installation.tasks
    // Wall-clock time: Robolectric's SystemClock stands still while the looper is paused.
    val deadline = System.nanoTime() + timeoutMillis * 1_000_000
    while (true) {
      tasks.awaitNone(deadline, timeoutMillis)
      val started = tasks.started()
      idleMainLooper()
      if (tasks.started() == started) return
      check(System.nanoTime() < deadline) {
        "Glide and the main looper still start new work after $timeoutMillis ms."
      }
    }
  }

  private class Installation(val context: Context, val glide: Glide, val tasks: PendingTasks)

  /** Counts the tasks that its executors ([count]) accepted and have not finished. */
  private class PendingTasks {
    private val lock = Object()
    private var pending = 0
    private var started = 0L

    /** Builds the executor of [builder], with its default threads, counting its tasks. */
    fun count(builder: GlideExecutor.Builder, name: String): GlideExecutor =
      builder
        .setName("uvo-glide-$name")
        .experimentalSetOnExecuteDecorator(Function { task -> CountedTask(task) })
        .build()

    fun started(): Long = synchronized(lock) { started }

    /** Waits until no task is pending, or fails after [deadline] (`System.nanoTime`). */
    fun awaitNone(deadline: Long, timeoutMillis: Long) {
      synchronized(lock) {
        while (pending > 0) {
          val left = deadline - System.nanoTime()
          check(left > 0) {
            "Glide still runs $pending task(s) after $timeoutMillis ms; a load does not finish."
          }
          lock.wait(left / 1_000_000 + 1)
        }
      }
    }

    /** [task], counted from now until it returns; equal to every other in the priority queue. */
    private inner class CountedTask(private val task: Runnable) :
      Runnable, Comparable<CountedTask> {
      init {
        synchronized(lock) {
          pending++
          started++
        }
      }

      override fun run() {
        try {
          task.run()
        } finally {
          synchronized(lock) {
            pending--
            lock.notifyAll()
          }
        }
      }

      override fun compareTo(other: CountedTask): Int = 0
    }
  }
}
