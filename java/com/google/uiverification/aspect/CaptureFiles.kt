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

package com.google.uiverification.aspect

import java.io.File
import java.io.Writer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * What one screen captured under one display profile: the screen as it opens, and the traces run on
 * it.
 *
 * @property screen the screen as it opens, with its probed state and, for the migration gate, the
 *   facts of its migrated roots.
 * @property traces the traces that ran, in suite order.
 * @property pruned the names of the traces left out because they are a prefix of another trace.
 * @property nondeterminism what differed between two replays of the traces on the legacy app, for a
 *   legacy capture that replayed them twice ([LegacyNondeterminism.FILE]), or `null`.
 * @property screenOpeningException the exception thrown while opening the screen-only capture
 *   (in-memory diagnostic for [VerifierCapture.checkOpened]), or `null` when opening succeeded or
 *   when read from disk.
 */
data class ProfileCaptures(
  val screen: CaptureResult,
  val traces: List<TraceCapture> = emptyList(),
  val pruned: List<String> = emptyList(),
  val nondeterminism: LegacyNondeterminism? = null,
  val screenOpeningException: String? = null,
)

/**
 * The files of the captures of one side (the legacy app, or the migrated app), so that the two
 * sides can be captured at different times and compared from the files alone.
 *
 * One directory per side, one subdirectory per profile, named after it:
 * ```
 * <side>/<profile>/profile.json   the profile (name, screen size, density, font scale, ...)
 * <side>/<profile>/screen.json    the screen as it opens (CaptureJson)
 * <side>/<profile>/traces.json    {"version", "pruned": [...], "traces": [TraceJson, ...]}
 * <side>/<profile>/nondeterminism.json  optional, legacy only (LegacyNondeterminism)
 * ```
 *
 * Reading fails with an [IllegalArgumentException] on a missing or malformed file, never skips one:
 * a profile captured in part would otherwise compare as fewer checks.
 */
object CaptureFiles {

  const val FORMAT_VERSION = 1

  const val PROFILE_FILE = "profile.json"
  const val SCREEN_FILE = "screen.json"
  const val TRACES_FILE = "traces.json"
  const val SHARD_FILE_PREFIX = "traces.shard_"

  /** What a shard file's name gets while [mergeShards] merges it; no reader reads such a file. */
  private const val MERGED_SUFFIX = ".merged"

  private val SHARD_FILE_REGEX = Regex("""traces\.shard_(\d+)_of_(\d+)\.json""")

  /** Deletes the shard files in [dir] of a number of shards that [stale] selects. */
  private fun deleteShardFiles(dir: File, stale: (Int) -> Boolean) {
    val files = dir.listFiles { _, name -> SHARD_FILE_REGEX.matches(name) }.orEmpty()
    for (file in files) {
      val total = SHARD_FILE_REGEX.matchEntire(file.name)?.groupValues?.get(2)?.toInt() ?: continue
      if (stale(total)) check(file.delete() || !file.exists()) { "Cannot delete the stale $file" }
    }
  }

  private fun sortShardFiles(files: List<File>): List<File> = files.sortedWith { f1, f2 ->
    val m1 = SHARD_FILE_REGEX.matchEntire(f1.name)
    val m2 = SHARD_FILE_REGEX.matchEntire(f2.name)
    if (m1 != null && m2 != null) {
      m1.groupValues[1].toInt().compareTo(m2.groupValues[1].toInt())
    } else {
      f1.name.compareTo(f2.name)
    }
  }

  @JvmStatic
  fun main(args: Array<String>) {
    if (args.isEmpty() || args[0] == "-h" || args[0] == "--help") {
      println("Usage: capture_merge <dir-to-merge-in-place>")
      println("   or: capture_merge <sourceDir1> <sourceDir2> ... <targetDir>")
      return
    }
    if (args.size == 1) {
      val dir = File(args[0])
      mergeShards(dir)
      println("Merged shards in $dir")
    } else {
      val sources = args.dropLast(1).map { File(it) }
      val target = File(args.last())
      merge(sources, target)
      println("Merged ${sources.size} directories into $target")
    }
  }

  /**
   * Writes [captures] of [profile] under [sideDir], replacing the files of the same profile. If
   * [shard] is specified, writes to a shard file (`traces.shard_<i>_of_<n>.json`) instead of
   * [TRACES_FILE], with [runToken], the token that all shards of one capture share, if any: a read
   * then merges only shard files of one run, so that the file of a shard that did not run this time
   * is never merged from an earlier capture.
   */
  fun write(
    sideDir: File,
    profile: DisplayProfile,
    captures: ProfileCaptures,
    shard: TraceShard? = null,
    suiteTraceNames: List<String> = emptyList(),
    runToken: String? = null,
  ) {
    val dir = File(sideDir, profile.name)
    check(dir.isDirectory || dir.mkdirs()) { "Cannot create $dir" }
    writeAtomic(File(dir, PROFILE_FILE), profileToJson(profile).toString())
    writeAtomic(File(dir, SCREEN_FILE), CaptureJson.write(captures.screen))
    // A capture without it (a replay into the same directory) keeps the file of the capture that
    // replayed the traces twice: it describes the same legacy app.
    captures.nondeterminism?.let {
      writeAtomic(File(dir, LegacyNondeterminism.FILE), LegacyNondeterminism.write(it))
    }
    if (shard != null) {
      val header = buildJsonObject {
        put("version", FORMAT_VERSION)
        put("shard", "${shard.index}/${shard.total}")
        if (runToken != null) put(RUN_KEY, runToken)
        if (suiteTraceNames.isNotEmpty()) {
          put("suite_trace_names", JsonArray(suiteTraceNames.map(::JsonPrimitive)))
        }
        put("pruned", JsonArray(captures.pruned.map(::JsonPrimitive)))
      }
      val shardFile = File(dir, "${SHARD_FILE_PREFIX}${shard.index}_of_${shard.total}.json")
      writeTraces(shardFile, header, captures.traces)
      // An unsharded file of an earlier capture would be read instead of the shards, and the shard
      // files of an earlier capture with another number of shards would be merged with these.
      File(dir, TRACES_FILE).delete()
      deleteShardFiles(dir) { total -> total != shard.total }
    } else {
      val header = buildJsonObject {
        put("version", FORMAT_VERSION)
        put("pruned", JsonArray(captures.pruned.map(::JsonPrimitive)))
      }
      writeTraces(File(dir, TRACES_FILE), header, captures.traces)
      // Shard files of an earlier sharded capture would be merged over this file.
      deleteShardFiles(dir) { true }
    }
  }

  /** Reads every profile captured under [sideDir], in the order of their names. */
  fun read(sideDir: File): Map<DisplayProfile, ProfileCaptures> = read(sideDir, allShards = true)

  /**
   * Reads every profile captured under [sideDir]. With [allShards], shard files that are read in
   * place of [TRACES_FILE] must be every shard of their capture ([checkAllShards]). Without it, the
   * shard files present are read as they are: the part of a capture that some shards wrote, such as
   * the directory of one Bazel shard before `capture_merge`; [merge] reads its directories so and
   * checks the shards over all of them.
   */
  fun read(sideDir: File, allShards: Boolean): Map<DisplayProfile, ProfileCaptures> {
    require(sideDir.isDirectory) { "No capture directory $sideDir" }
    val result = LinkedHashMap<DisplayProfile, ProfileCaptures>()
    val dirs = sideDir.listFiles { file -> file.isDirectory }.orEmpty().sortedBy { it.name }
    for (dir in dirs) {
      val profileFile = File(dir, PROFILE_FILE)
      val profile =
        try {
          profileFromJson(parse(profileFile))
        } catch (e: IllegalArgumentException) {
          throw IllegalArgumentException("Bad profile file $profileFile: ${e.message}", e)
        }
      require(profile.name == dir.name) { "The profile in $dir is named ${profile.name}" }
      val screenFile = File(dir, SCREEN_FILE)
      require(screenFile.isFile) { "Missing capture file $screenFile" }
      val tracesFile = File(dir, TRACES_FILE)
      val (tracesList, prunedList) =
        if (tracesFile.isFile) {
          val traces = parse(tracesFile)
          val version = traces.int("version")
          require(version == FORMAT_VERSION) { "Unsupported traces file version $version in $dir" }
          val list = traces.array("traces").map { TraceJson.read(it.toString()) }
          val prn = traces.array("pruned").map { it.jsonPrimitive.content }
          Pair(list, prn)
        } else {
          val shardFiles = dir.listFiles { _, name -> isShardFileName(name) }?.toList().orEmpty()
          require(shardFiles.isNotEmpty()) {
            "Missing capture file $tracesFile (and no shard files found in $dir)"
          }
          if (allShards) checkAllShards(shardFiles, dir.path)
          mergeShardFiles(sortShardFiles(shardFiles))
        }
      val nondeterminismFile = File(dir, LegacyNondeterminism.FILE)
      val nondeterminism =
        if (!nondeterminismFile.isFile) null
        else
          try {
            LegacyNondeterminism.read(nondeterminismFile.readText())
          } catch (e: RuntimeException) {
            throw IllegalArgumentException("Bad file $nondeterminismFile: ${e.message}", e)
          }
      result[profile] =
        ProfileCaptures(
          screen = CaptureJson.read(screenFile.readText()),
          traces = tracesList,
          pruned = prunedList,
          nondeterminism = nondeterminism,
        )
    }
    return result
  }

  /**
   * Merges any shard files (`traces.shard_*.json`) in each profile subdirectory of [dir] into
   * standard [TRACES_FILE] ("traces.json"), and deletes the shard files.
   */
  fun mergeShards(dir: File) {
    require(dir.isDirectory) { "No capture directory $dir" }
    val profileDirs = dir.listFiles { file -> file.isDirectory }.orEmpty().sortedBy { it.name }
    for (pDir in profileDirs) {
      val shardFiles = pDir.listFiles { _, name -> isShardFileName(name) }?.toList().orEmpty()
      if (shardFiles.isEmpty()) continue
      checkAllShards(shardFiles, pDir.path)
      val (tracesList, prunedList) = mergeShardFiles(sortShardFiles(shardFiles))
      val traces = buildJsonObject {
        put("version", FORMAT_VERSION)
        put("pruned", JsonArray(prunedList.map(::JsonPrimitive)))
        put("traces", JsonArray(tracesList.map { Json.parseToJsonElement(TraceJson.write(it)) }))
      }
      // A shard file left behind would be merged again, over the traces merged here. Each is first
      // renamed out of the shard file names, so that no failure leaves the merged file next to
      // some of the shards it holds; a rename that fails puts the others back.
      val merged = ArrayList<Pair<File, File>>()
      for (f in shardFiles) {
        val moved = File(pDir, "${f.name}$MERGED_SUFFIX")
        if (!f.renameTo(moved)) {
          for ((original, renamed) in merged) renamed.renameTo(original)
          error("Cannot move the shard file $f out of the way to merge it")
        }
        merged.add(f to moved)
      }
      try {
        writeAtomic(File(pDir, TRACES_FILE), traces.toString())
      } catch (e: Throwable) {
        for ((original, renamed) in merged) renamed.renameTo(original)
        throw e
      }
      for ((_, moved) in merged) {
        check(moved.delete() || !moved.exists()) { "Cannot delete the merged shard file $moved" }
      }
    }
  }

  /**
   * Merges captures from multiple shard directories [sourceDirs] into [targetDir], with the
   * screenshots of every directory ([SCREENSHOTS_DIRECTORY], the first file of a path kept) and the
   * files that one directory wrote ([SINGLE_DIRECTORY_FILES]).
   */
  fun merge(sourceDirs: List<File>, targetDir: File) {
    require(sourceDirs.isNotEmpty()) { "sourceDirs must not be empty" }
    check(targetDir.isDirectory || targetDir.mkdirs()) { "Cannot create $targetDir" }
    val allCaptures = ArrayList<Map<DisplayProfile, ProfileCaptures>>()
    for (src in sourceDirs) {
      // A shard of an explore capture without a run token writes nothing (shard 0 explores and
      // replays alone), so its directory may not exist; at least one must.
      if (!src.isDirectory && sourceDirs.size > 1) {
        System.err.println("warning: no capture directory $src; merging the others")
        continue
      }
      allCaptures.add(read(src, allShards = false))
    }
    require(allCaptures.isNotEmpty()) { "None of the capture directories exists: $sourceDirs" }
    val allCapturesByKey = ArrayList<Map<DisplayProfile, ProfileCaptures>>(allCaptures.size)
    val mergedProfiles = LinkedHashMap<DisplayProfile, DisplayProfile>()
    for (capMap in allCaptures) {
      val byKey = LinkedHashMap<DisplayProfile, ProfileCaptures>(capMap.size)
      for ((profile, captures) in capMap) {
        val key = profile.displayKey()
        byKey[key] = captures
        val existing = mergedProfiles[key]
        if (existing == null) {
          mergedProfiles[key] = profile
        } else if (
          existing.screenOnly != profile.screenOnly ||
            existing.popupTracesOnly != profile.popupTracesOnly
        ) {
          // Mixed shards: keep execution-tier flags only if every shard declared the same ones.
          mergedProfiles[key] = key
        }
      }
      allCapturesByKey.add(byKey)
    }
    // The shards of a profile may be spread over the directories; together they must be all.
    for (profile in mergedProfiles.values) {
      val shardFiles = ArrayList<File>()
      for (src in sourceDirs) {
        val srcPDir = File(src, profile.name)
        if (File(srcPDir, TRACES_FILE).isFile) continue
        shardFiles += srcPDir.listFiles { _, name -> isShardFileName(name) }.orEmpty()
      }
      if (shardFiles.isNotEmpty()) checkAllShards(shardFiles, "$sourceDirs (${profile.name})")
    }
    for ((key, profile) in mergedProfiles) {
      val pDir = File(targetDir, profile.name)
      check(pDir.isDirectory || pDir.mkdirs()) { "Cannot create $pDir" }
      writeAtomic(File(pDir, PROFILE_FILE), profileToJson(profile).toString())
      val tracesByName = LinkedHashMap<String, TraceCapture>()
      val prunedSet = LinkedHashSet<String>()
      var screenCapture: CaptureResult? = null
      val allTraces = ArrayList<TraceCapture>()
      val suiteOrder = ArrayList<String>()

      for (src in sourceDirs) {
        val srcPDir = File(src, profile.name)
        if (!srcPDir.isDirectory) continue
        val shardFiles = srcPDir.listFiles { _, name -> isShardFileName(name) }.orEmpty()
        for (sf in shardFiles) {
          try {
            val json = parse(sf)
            if (suiteOrder.isEmpty() && "suite_trace_names" in json) {
              for (elem in json.array("suite_trace_names")) {
                suiteOrder.add(elem.jsonPrimitive.content)
              }
            }
          } catch (ignored: Exception) {}
        }
      }

      for (capMap in allCapturesByKey) {
        val profCap = capMap[key] ?: continue
        if (screenCapture == null) {
          screenCapture = profCap.screen
        } else {
          require(screenCapture == profCap.screen) {
            "Screen capture mismatch between shards for profile ${profile.name}"
          }
        }
        for (p in profCap.pruned) {
          prunedSet.add(p)
        }
        for (t in profCap.traces) {
          if (t.name !in tracesByName) {
            tracesByName[t.name] = t
            allTraces.add(t)
          }
        }
      }
      val screen =
        checkNotNull(screenCapture) { "No screen capture found for profile ${profile.name}" }
      writeAtomic(File(pDir, SCREEN_FILE), CaptureJson.write(screen))
      for (capMap in allCapturesByKey) {
        val n = capMap[key]?.nondeterminism ?: continue
        writeAtomic(File(pDir, LegacyNondeterminism.FILE), LegacyNondeterminism.write(n))
        break
      }

      val orderedTraces =
        if (suiteOrder.isNotEmpty()) {
          orderBySuite(allTraces, suiteOrder)
        } else {
          allTraces
        }
      val traces = buildJsonObject {
        put("version", FORMAT_VERSION)
        put("pruned", JsonArray(prunedSet.map(::JsonPrimitive)))
        put("traces", JsonArray(orderedTraces.map { Json.parseToJsonElement(TraceJson.write(it)) }))
      }
      writeAtomic(File(pDir, TRACES_FILE), traces.toString())
      for (name in SINGLE_DIRECTORY_FILES) {
        val target = File(pDir, name)
        if (target.exists()) continue
        val source = sourceDirs.firstNotNullOfOrNull { src ->
          src.toPath().resolve(profile.name).resolve(name).toFile().takeIf { it.isFile }
        }
        source?.copyTo(target)
      }
      // The traces name their screenshots by paths relative to the profile directory.
      for (src in sourceDirs) {
        copyNewFiles(
          src.toPath().resolve(profile.name).resolve(SCREENSHOTS_DIRECTORY).toFile(),
          File(pDir, SCREENSHOTS_DIRECTORY),
        )
      }
    }
  }

  /**
   * The files that one directory of a sharded capture writes next to the captures of a profile: the
   * exploration of an explore capture, which only the shard that explored wrote, and the gesture
   * probes (`GestureProbes.FILE`).
   */
  private val SINGLE_DIRECTORY_FILES = listOf("autotraces.json", "exploration.json", "probes.json")

  /** The directory of a profile's screenshots (`Screenshots.DIRECTORY`). */
  private const val SCREENSHOTS_DIRECTORY = "screenshots"

  /** The key of a shard file's header that holds the run token of its capture ([write]). */
  private const val RUN_KEY = "run"

  /** Copies the files under [from] to the same paths under [to], keeping the files there. */
  private fun copyNewFiles(from: File, to: File) {
    if (!from.isDirectory) return
    for (file in from.walkTopDown()) {
      if (!file.isFile) continue
      val target = File(to, file.relativeTo(from).path)
      if (target.exists()) continue
      val parent = checkNotNull(target.parentFile)
      check(parent.isDirectory || parent.mkdirs()) { "Cannot create $parent" }
      file.copyTo(target)
    }
  }

  private fun isShardFileName(name: String): Boolean =
    name.startsWith(SHARD_FILE_PREFIX) && name.endsWith(".json")

  /**
   * Checks that [shardFiles], read from [where], are every shard of one sharded capture: each named
   * `traces.shard_<i>_of_<n>.json` with the same `n`, and every `i` from 0 to `n - 1` present. A
   * shard that did not run (a test filter that selected some shard classes only, or a fork that
   * crashed before writing) would otherwise leave its traces out of the merged captures without a
   * word, and the diff would compare fewer traces than the suite has.
   */
  private fun checkAllShards(shardFiles: List<File>, where: String) {
    val indices = HashSet<Int>()
    val totals = LinkedHashSet<Int>()
    for (file in shardFiles) {
      val match =
        requireNotNull(SHARD_FILE_REGEX.matchEntire(file.name)) {
          "Unexpected shard file name ${file.name} in $where; expected " +
            "${SHARD_FILE_PREFIX}<index>_of_<total>.json"
        }
      indices += match.groupValues[1].toInt()
      totals += match.groupValues[2].toInt()
    }
    require(totals.size == 1) {
      "Shard files of different shard counts (${totals.joinToString()}) in $where; delete the " +
        "stale ones or capture again"
    }
    val total = totals.single()
    val missing = (0 until total).filter { it !in indices }
    require(missing.isEmpty()) {
      "Missing shard${if (missing.size == 1) "" else "s"} ${missing.joinToString()} of $total in " +
        "$where: every shard must run before the shards are merged. Run all shard classes (for " +
        "example with --tests '<test class>*'), or capture without sharding with " +
        "-Dui_verification.parallel_forks=1"
    }
  }

  private fun mergeShardFiles(shardFiles: List<File>): Pair<List<TraceCapture>, List<String>> {
    val prunedSet = LinkedHashSet<String>()
    val suiteTraceNames = ArrayList<String>()
    val allTraces = ArrayList<TraceCapture>()
    val runs = LinkedHashMap<String?, MutableList<String>>()
    for (file in shardFiles) {
      val json = parse(file)
      val version = json.int("version")
      require(version == FORMAT_VERSION) { "Unsupported traces file version $version in $file" }
      val runFiles = runs.getOrPut(json[RUN_KEY]?.jsonPrimitive?.content) { ArrayList() }
      runFiles.add(file.name)
      for (p in json.array("pruned")) {
        prunedSet.add(p.jsonPrimitive.content)
      }
      if (suiteTraceNames.isEmpty() && "suite_trace_names" in json) {
        for (name in json.array("suite_trace_names")) {
          suiteTraceNames.add(name.jsonPrimitive.content)
        }
      }
      for (elem in json.array("traces")) {
        allTraces.add(TraceJson.read(elem.toString()))
      }
    }
    require(runs.size <= 1) {
      "Shard files of different capture runs in ${shardFiles.first().parent} (" +
        runs.entries.joinToString("; ") { (run, names) ->
          "${if (run == null) "no run token" else "run $run"}: ${names.joinToString()}"
        } +
        "): a shard that did not run left the file of an earlier capture. Run every shard of the " +
        "capture, or delete the stale shard files"
    }
    val orderedTraces =
      if (suiteTraceNames.isNotEmpty()) {
        orderBySuite(allTraces, suiteTraceNames)
      } else {
        allTraces
      }
    return Pair(orderedTraces, prunedSet.toList())
  }

  /**
   * [traces] in the order of [suiteOrder], each name once; a trace that the order does not name (a
   * file written before the order listed auto traces) follows, in file order, and is never dropped.
   */
  private fun orderBySuite(
    traces: List<TraceCapture>,
    suiteOrder: List<String>,
  ): List<TraceCapture> {
    val byName = LinkedHashMap<String, TraceCapture>()
    for (t in traces) byName.putIfAbsent(t.name, t)
    val out = ArrayList<TraceCapture>()
    for (name in suiteOrder) {
      val t = byName.remove(name) ?: continue
      out.add(t)
    }
    out.addAll(byName.values)
    return out
  }

  /**
   * Writes [header] with a last entry `"traces"`, the array of [traces], to [target]: the same text
   * as `header + ("traces" to JsonArray(traces))` serialized as one [JsonObject], written one trace
   * at a time. The tree and the text of every trace at once do not fit the default test heap of a
   * long exploration (dozens of traces in each of several profiles).
   */
  internal fun writeTraces(target: File, header: JsonObject, traces: List<TraceCapture>) {
    writeAtomic(target) { out ->
      val head = header.toString()
      out.write(head, 0, head.length - 1)
      if (header.isNotEmpty()) out.write(",")
      out.write(JsonPrimitive("traces").toString())
      out.write(":[")
      for ((index, trace) in traces.withIndex()) {
        if (index > 0) out.write(",")
        out.write(Json.parseToJsonElement(TraceJson.write(trace)).toString())
      }
      out.write("]}")
    }
  }

  private val tempFileCounter = AtomicLong()

  private fun writeAtomic(target: File, content: String) {
    writeAtomic(target) { out -> out.write(content) }
  }

  private fun writeAtomic(target: File, write: (Writer) -> Unit) {
    val tmp =
      File(
        target.parentFile,
        "${target.name}.tmp.${System.nanoTime()}_${tempFileCounter.incrementAndGet()}",
      )
    tmp.bufferedWriter().use(write)
    try {
      Files.move(
        tmp.toPath(),
        target.toPath(),
        StandardCopyOption.ATOMIC_MOVE,
        StandardCopyOption.REPLACE_EXISTING,
      )
    } catch (e: Exception) {
      if (!tmp.renameTo(target)) {
        tmp.copyTo(target, overwrite = true)
        tmp.delete()
      }
    }
  }

  private fun profileToJson(profile: DisplayProfile): JsonObject = buildJsonObject {
    put("name", profile.name)
    put("screenWidthDp", profile.screenWidthDp)
    put("screenHeightDp", profile.screenHeightDp)
    put("densityQualifier", profile.densityQualifier)
    put("fontScale", profile.fontScale)
    put("layoutDirection", profile.layoutDirection.name)
    put("night", profile.night)
    if (profile.screenOnly) put("screenOnly", true)
    if (profile.popupTracesOnly) put("popupTracesOnly", true)
  }

  private fun profileFromJson(o: JsonObject): DisplayProfile =
    DisplayProfile(
      name = o.string("name"),
      screenWidthDp = o.int("screenWidthDp"),
      screenHeightDp = o.int("screenHeightDp"),
      densityQualifier = o.string("densityQualifier"),
      fontScale = field(o, "fontScale") { it.float },
      layoutDirection =
        field(o, "layoutDirection") { CaptureConditions.LayoutDirection.valueOf(it.content) },
      night = field(o, "night") { it.boolean },
      screenOnly = if ("screenOnly" in o) field(o, "screenOnly") { it.boolean } else false,
      popupTracesOnly =
        if ("popupTracesOnly" in o) field(o, "popupTracesOnly") { it.boolean } else false,
    )

  private fun parse(file: File): JsonObject {
    require(file.isFile) { "Missing capture file $file" }
    return try {
      Json.parseToJsonElement(file.readText()).jsonObject
    } catch (e: SerializationException) {
      throw IllegalArgumentException("Malformed capture file $file: ${e.message}", e)
    } catch (e: IllegalArgumentException) {
      // Not an object.
      throw IllegalArgumentException("Malformed capture file $file: ${e.message}", e)
    }
  }

  private fun JsonObject.string(key: String): String = field(this, key) { it.content }

  private fun JsonObject.int(key: String): Int = field(this, key) { it.int }

  private fun JsonObject.array(key: String): JsonArray =
    (this[key] as? JsonArray) ?: throw IllegalArgumentException("Missing list '$key'")

  private fun <T> field(o: JsonObject, key: String, read: (JsonPrimitive) -> T): T {
    val value = o[key] as? JsonPrimitive ?: throw IllegalArgumentException("Missing field '$key'")
    return try {
      read(value)
    } catch (e: IllegalArgumentException) {
      throw IllegalArgumentException("Bad field '$key': ${e.message}", e)
    } catch (e: IllegalStateException) {
      throw IllegalArgumentException("Bad field '$key': ${e.message}", e)
    }
  }
}
