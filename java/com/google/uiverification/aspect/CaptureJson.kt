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

import com.google.uiverification.marker.Skip
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Reads and writes a [CaptureResult] as JSON.
 *
 * The dump is a flat list of aspects plus the node list, so the diff never needs the original
 * toolkit tree. Output is deterministic: aspects and nodes keep capture order, object keys have a
 * fixed order, and numbers are written without locale formatting. Floats are written with
 * [Float.toString], which reads back to the same [Float].
 *
 * Positions and sizes are in screen pixels, next to the display `density` and the other
 * `conditions` they were captured under, and each state lists its `windows`.
 *
 * [FORMAT_VERSION] goes up when a capture of the older format would be read wrongly or would miss a
 * fact that the diff needs: a changed unit or meaning, or a new field that every capture must have.
 * A new optional field that reads as `null` when absent keeps the version. Older format versions
 * are not read:
 * - Version 1: positions were in dp, with no density.
 * - Version 2: positions were in window pixels of a single window, with no window list.
 * - Version 3: captures had no capture conditions.
 * - Version 4: nodes had no collection flags.
 * - Version 5: captures did not record whether windows were placed as on a device.
 * - Version 6: captures did not record the origin of their nodes, the excluded regions, or the gate
 *   facts.
 * - Version 7: there was no `FRAME` skip category, and captures did not record what declared an
 *   allowed gate View.
 * - Version 8: captures did not record strict mode.
 * - Version 9: captures did not record the time zone or the locales.
 * - Version 10 (current): records time zone and locales, plus optional `accessibility` and
 *   `selectors` state snapshots, an optional `comparison` ([CaptureResult.comparison]), optional
 *   `perimeterFingerprint` on `drawable` aspects, and optional `drawableAlternatives` on a
 *   [ScreenState], all added without a new version: captures without them read with `null` or an
 *   empty list. Only a capture that asserts a comparison has `semantics` aspects
 *   ([SemanticsAspect]), so every capture written before them reads as before.
 *
 * Without those fields, positions cannot be compared across a multi-window screen, the diff cannot
 * tell whether two dumps were taken under the same conditions or which lists hold each aspect, the
 * migration gate cannot tell which toolkit drew a node, and the diff would compare the rectangle of
 * a region that skips everything. Version 10 captures may also hold the optional `accessibility`
 * and `selectors` objects of a state (docs/accessibility.md); without them a state reads with
 * `null`.
 *
 * Every aspect kind must be listed here; writing an unknown kind fails instead of silently dropping
 * it. Reading fails with an [IllegalArgumentException] on malformed JSON, a missing field, or a
 * field of the wrong type.
 *
 * The whole format is in this one file, rather than in each aspect class, so that its schema and
 * [FORMAT_VERSION] change together and the aspect classes stay plain data without JSON types. Keys
 * are literals: each one is written by one writer and read by the matching reader in this file, and
 * `CaptureJsonTest.roundTripsEveryAspectKindAndNodes` writes and reads back every field of every
 * kind, so it fails if a writer and its reader disagree on a key.
 *
 * Dependency rule: this code uses only the JSON element tree of the kotlinx.serialization runtime
 * library ([JsonObject], [JsonArray], [JsonPrimitive], [Json.parseToJsonElement]); no
 * `@Serializable` class and no serialization compiler plugin. The capture code is compiled into the
 * app under test, so it must not require a compiler plugin there: the runtime library is one test
 * dependency, and its element tree API has been stable since 1.0.
 */
@OptIn(ReportOnly::class)
object CaptureJson {

  /** Schema version written to and required by every screen capture JSON object. */
  const val FORMAT_VERSION = 10

  /** Writes [result]; a probed state, if any, is written under `probed`. */
  fun write(result: CaptureResult): String {
    val root = buildJsonObject {
      put("version", FORMAT_VERSION)
      putFloat("density", result.density)
      put("conditions", conditionsToJson(result.conditions))
      result.comparison?.let { put("comparison", it.jsonName) }
      put("windows", JsonArray(result.state.windows.map(::windowToJson)))
      put("nodes", JsonArray(result.state.nodes.map(::nodeToJson)))
      put("aspects", JsonArray(result.state.aspects.map(::aspectToJson)))
      if (result.state.drawableAlternatives.isNotEmpty()) {
        put(
          "drawableAlternatives",
          JsonArray(result.state.drawableAlternatives.map(::drawableAlternativeToJson)),
        )
      }
      result.state.gate?.let { put("gate", gateToJson(it)) }
      result.state.accessibility?.let { put("accessibility", accessibilityToJson(it)) }
      result.state.selectors?.let { put("selectors", selectorsToJson(it)) }
      val probed = result.probed
      if (probed != null) put("probed", probedToJson(probed))
    }
    return root.toString()
  }

  /**
   * Reads a capture written by [write]; throws [IllegalArgumentException] on malformed or
   * unsupported-version input.
   */
  fun read(json: String): CaptureResult {
    val root =
      try {
        Json.parseToJsonElement(json).asObject()
      } catch (e: SerializationException) {
        throw IllegalArgumentException("Malformed capture JSON: ${e.message}", e)
      }
    val version = root.int("version")
    require(version == FORMAT_VERSION) { "Unsupported capture format version $version" }
    return CaptureResult(
      density = root.float("density"),
      conditions = conditionsFromJson(root.obj("conditions")),
      state = stateFromJson(root),
      probed = root["probed"]?.let { probedFromJson(it.asObject()) },
      comparison =
        root.stringOrNull("comparison")?.let { name ->
          requireNotNull(Comparison.of(name)) { "Unknown comparison '$name'" }
        },
    )
  }

  private fun probedToJson(probed: ProbedState): JsonObject = buildJsonObject {
    put("unverified", probed.unverified)
    put("restored", probed.restored)
    if (probed.restoreFailureReason != null) {
      put("restoreFailureReason", probed.restoreFailureReason)
    }
    put(
      "fields",
      JsonArray(
        probed.fields.map {
          buildJsonObject {
            put("node", it.nodeId.value)
            put("probe", it.probe)
            put("accepted", it.accepted)
          }
        }
      ),
    )
    put("windows", JsonArray(probed.state.windows.map(::windowToJson)))
    put("nodes", JsonArray(probed.state.nodes.map(::nodeToJson)))
    put("aspects", JsonArray(probed.state.aspects.map(::aspectToJson)))
    if (probed.state.drawableAlternatives.isNotEmpty()) {
      put(
        "drawableAlternatives",
        JsonArray(probed.state.drawableAlternatives.map(::drawableAlternativeToJson)),
      )
    }
    probed.state.gate?.let { put("gate", gateToJson(it)) }
    probed.state.accessibility?.let { put("accessibility", accessibilityToJson(it)) }
    probed.state.selectors?.let { put("selectors", selectorsToJson(it)) }
  }

  private fun probedFromJson(o: JsonObject) =
    ProbedState(
      state = stateFromJson(o),
      fields =
        o.list("fields").map {
          val field = it.asObject()
          ProbedField(
            NodeId(field.string("node")),
            field.string("probe"),
            field.boolean("accepted"),
          )
        },
      unverified = o.stringOrNull("unverified"),
      restored = o.boolean("restored"),
      restoreFailureReason = o.stringOrNull("restoreFailureReason"),
    )

  /** Reads the `aspects`, `nodes`, and `windows` of one state from [o]. */
  private fun stateFromJson(o: JsonObject) =
    ScreenState(
      aspects = o.list("aspects").map { aspectFromJson(it.asObject()) },
      nodes = o.list("nodes").map { nodeFromJson(it.asObject()) },
      windows = o.list("windows").map { windowFromJson(it.asObject()) },
      gate = o["gate"]?.let { gateFromJson(it.asObject()) },
      accessibility = o["accessibility"]?.let { accessibilityFromJson(it.asObject()) },
      selectors = o["selectors"]?.let { selectorsFromJson(it.asObject()) },
      drawableAlternatives =
        if ("drawableAlternatives" !in o) emptyList()
        else o.list("drawableAlternatives").map { drawableAlternativeFromJson(it.asObject()) },
    )

  private fun gateToJson(gate: GateFacts): JsonObject = buildJsonObject {
    put("roots", JsonArray(gate.roots.map(::gateRootToJson)))
    put("windows", JsonArray(gate.windows.map(::gateRootToJson)))
  }

  private fun gateRootToJson(root: GateRoot): JsonObject = buildJsonObject {
    put("bounds", root.bounds?.let(::rectToJson) ?: JsonNull)
    put("idName", root.idName)
    put("hosts", root.hosts)
    put("views", JsonArray(root.views.map(::gateViewToJson)))
    put("window", root.window)
    if (root.nodeId != null) put("nodeId", root.nodeId.value)
  }

  private fun gateViewToJson(view: GateView): JsonObject = buildJsonObject {
    put("bounds", rectToJson(view.bounds))
    put("origin", view.origin.name)
    put("visible", view.visible)
    put("allowed", view.allowed)
    put("idName", view.idName)
    put("className", view.className)
    put("declaredBy", view.declaredBy?.name)
    val declaredSkip = view.declaredSkip
    if (declaredSkip != null && !declaredSkip.isEmpty) {
      val categories = buildJsonArray {
        for ((name, category) in Skip.NAMED) if (category in declaredSkip) add(name)
      }
      put("declaredSkip", categories)
    }
  }

  private fun gateFromJson(o: JsonObject) =
    GateFacts(
      o.list("roots").map { gateRootFromJson(it.asObject()) },
      o.list("windows").map { gateRootFromJson(it.asObject()) },
    )

  private fun gateRootFromJson(o: JsonObject) =
    GateRoot(
      bounds = (o["bounds"] as? JsonArray)?.let(::rectFromJson),
      idName = o.stringOrNull("idName"),
      hosts = o.int("hosts"),
      views = o.list("views").map { gateViewFromJson(it.asObject()) },
      window = o.intOrNull("window"),
      nodeId = o.stringOrNull("nodeId")?.let(::NodeId),
    )

  private fun gateViewFromJson(o: JsonObject): GateView {
    val allowed = o.boolean("allowed")
    val declaredBy = o.stringOrNull("declaredBy")?.let(::declaredByFromJson)
    val declaredSkip =
      when {
        "declaredSkip" in o -> skipFromJson(o.list("declaredSkip"))
        declaredBy != null && allowed -> Skip.ALL
        else -> null
      }
    return GateView(
      bounds = rectFromJson(o.list("bounds")),
      origin = originFromJson(o.string("origin")),
      visible = o.boolean("visible"),
      allowed = allowed,
      idName = o.stringOrNull("idName"),
      className = o.stringOrNull("className"),
      declaredBy = declaredBy,
      declaredSkip = declaredSkip,
    )
  }

  private fun conditionsToJson(conditions: CaptureConditions): JsonObject = buildJsonObject {
    put("screenWidthDp", conditions.screenWidthDp)
    put("screenHeightDp", conditions.screenHeightDp)
    putFloat("fontScale", conditions.fontScale)
    put("layoutDirection", conditions.layoutDirection.name)
    put("night", conditions.night)
    put("windowsAtRequestedSize", conditions.windowsAtRequestedSize)
    put("strict", conditions.strict)
    put("timeZone", conditions.timeZone)
    put("locales", conditions.locales)
  }

  private fun conditionsFromJson(o: JsonObject) =
    CaptureConditions(
      screenWidthDp = o.int("screenWidthDp"),
      screenHeightDp = o.int("screenHeightDp"),
      fontScale = o.float("fontScale"),
      layoutDirection = layoutDirectionFromJson(o.string("layoutDirection")),
      night = o.boolean("night"),
      windowsAtRequestedSize = o.boolean("windowsAtRequestedSize"),
      strict = o.boolean("strict"),
      timeZone = o.stringOrNull("timeZone"),
      locales = o.stringOrNull("locales"),
    )

  private fun layoutDirectionFromJson(name: String): CaptureConditions.LayoutDirection =
    try {
      CaptureConditions.LayoutDirection.valueOf(name)
    } catch (e: IllegalArgumentException) {
      throw IllegalArgumentException("Unknown layout direction '$name'", e)
    }

  private fun windowToJson(window: CaptureWindow): JsonObject = buildJsonObject {
    put("index", window.index)
    put("bounds", rectToJson(window.bounds))
    put("type", window.type)
    putFloat("dimBehind", window.dimBehind)
  }

  private fun windowFromJson(o: JsonObject) =
    CaptureWindow(
      index = o.int("index"),
      bounds = rectFromJson(o.list("bounds")),
      type = o.intOrNull("type"),
      dimBehind = o.floatOrNull("dimBehind"),
    )

  private fun nodeToJson(node: CaptureNode): JsonObject = buildJsonObject {
    put("id", node.id.value)
    put("parent", node.parentId?.value)
    put("bounds", rectToJson(node.bounds))
    put("collection", node.collection)
    put("collectionItem", node.collectionItem)
    put("origin", node.origin?.name)
    // Written only when set, so that captures that recomputed no layer are as before.
    if (node.layerRecomputed) put("layerRecomputed", true)
  }

  private fun nodeFromJson(o: JsonObject) =
    CaptureNode(
      id = NodeId(o.string("id")),
      parentId = o.stringOrNull("parent")?.let(::NodeId),
      bounds = rectFromJson(o.list("bounds")),
      collection = o.boolean("collection"),
      collectionItem = o.boolean("collectionItem"),
      origin = o.stringOrNull("origin")?.let(::originFromJson),
      layerRecomputed = o.booleanOrNull("layerRecomputed") ?: false,
    )

  private fun originFromJson(name: String): NodeOrigin =
    try {
      NodeOrigin.valueOf(name)
    } catch (e: IllegalArgumentException) {
      throw IllegalArgumentException("Unknown node origin '$name'", e)
    }

  private fun aspectToJson(aspect: Aspect): JsonObject = buildJsonObject {
    put("kind", kindOf(aspect))
    put("node", aspect.nodeId.value)
    put("bounds", rectToJson(aspect.bounds))
    put("provenance", aspect.provenance)
    when (aspect) {
      is TextAspect -> {
        put("text", aspect.text)
        put("lineCount", aspect.lineCount)
        putFloat("firstBaseline", aspect.firstBaseline)
        putFloat("lastBaseline", aspect.lastBaseline)
        putStyle(aspect.style)
        if (aspect.styleRuns.isNotEmpty()) {
          put(
            "styleRuns",
            buildJsonArray {
              for (run in aspect.styleRuns) {
                add(
                  buildJsonObject {
                    put("start", run.start)
                    put("end", run.end)
                    putStyle(run.style)
                  }
                )
              }
            },
          )
        }
        if (aspect.ellipsized) put("ellipsized", true)
        // An opacity of 1, which most texts have, is left out, as in captures made before the
        // opacity was captured; an unobservable one is declared in "unobservable".
        val opacity = aspect.opacity
        if (opacity != null && opacity != 1f) putFloat("opacity", opacity)
        if (aspect.clipped) put("clipped", true)
        putUnobservable(aspect.unobservable)
        aspect.fullText?.let { put("fullText", it) }
      }
      is HintAspect -> {
        put("hint", aspect.hint)
        put("lineCount", aspect.lineCount)
        putFloat("firstBaseline", aspect.firstBaseline)
        putFloat("lastBaseline", aspect.lastBaseline)
        putStyle(aspect.style)
      }
      is TextContentAspect -> {
        put("text", aspect.text)
        putFloat("alignedEdge", aspect.alignedEdge)
        put("alignedRight", aspect.alignedRight)
        putFloat("lineTop", aspect.lineTop)
        putFloat("firstBaseline", aspect.firstBaseline)
        putFloat("firstBaselinePrecisionPx", aspect.firstBaselinePrecisionPx)
        putFloat("fontSize", aspect.fontSize)
        putFloat("fontSizePrecisionPx", aspect.fontSizePrecisionPx)
        putUnobservable(aspect.unobservable)
      }
      is AffordanceAspect -> {
        val actions = buildJsonArray { for (action in aspect.actions.sorted()) add(action.name) }
        put("actions", actions)
        put("enabled", aspect.enabled)
        put("checked", aspect.checked)
        if (aspect.focused) put("focused", true)
        if (aspect.password) put("password", true)
        if (aspect.indeterminate) put("indeterminate", true)
        if (aspect.inputConstraint != null) put("inputConstraint", aspect.inputConstraint.name)
      }
      is ImageAspect -> {
        put("fingerprint", aspect.fingerprint.hex)
        if (aspect.source != null) put("source", aspect.source)
        // An opacity of 1 is left out, as in captures made before the opacity of images was
        // captured; one that cannot be read is written as null.
        if (aspect.opacity != 1f) putFloat("opacity", aspect.opacity)
      }
      is DrawableAspect -> {
        put("fingerprint", aspect.fingerprint.hex)
        if (aspect.opacity != null) putFloat("opacity", aspect.opacity)
        aspect.perimeterFingerprint?.let { put("perimeterFingerprint", it.hex) }
      }
      is ContentDescriptionAspect -> put("description", aspect.description)
      is UnverifiedAspect -> {
        put("reason", aspect.reason)
        if (aspect.unobservable) put("unobservable", true)
      }
      is SemanticsAspect -> {
        put("role", aspect.role)
        put("stateDescription", aspect.stateDescription)
        val progress = aspect.progress
        if (progress == null) {
          put("progress", JsonNull)
        } else {
          put(
            "progress",
            buildJsonObject {
              putFloat("current", progress.current)
              putFloat("start", progress.start)
              putFloat("end", progress.end)
              put("steps", progress.steps)
            },
          )
        }
        put("actions", buildJsonArray { for (action in aspect.actions) add(action) })
        put("customActions", buildJsonArray { for (label in aspect.customActions) add(label) })
        put("mergesDescendants", aspect.mergesDescendants)
        if (aspect.selected != null) put("selected", aspect.selected)
        if (aspect.isClearingSemantics) put("isClearingSemantics", true)
      }
      is ExcludedRegionAspect -> {
        put("declaredBy", aspect.declaredBy.name)
        put("className", aspect.className)
        val categories = buildJsonArray {
          for ((name, category) in Skip.NAMED) if (category in aspect.skip) add(name)
        }
        put("skip", categories)
      }
    }
  }

  private fun JsonObjectBuilder.putStyle(style: TextStyle?) {
    if (style == null) return
    putFloat("fontSize", style.fontSize)
    if (style.color != null) put("color", colorToJson(style.color))
    if (style.fontWeight != null) put("fontWeight", style.fontWeight)
    if (style.italic != null) put("italic", style.italic)
  }

  /** Writes the dimensions declared unobservable, by name, in declaration order of the enum. */
  private fun JsonObjectBuilder.putUnobservable(dimensions: Set<TextDimension>) {
    put(
      "unobservable",
      buildJsonArray { for (dimension in dimensions.sorted()) add(dimension.name) },
    )
  }

  /** The opacity of a text: absent means 1, unless the text declares it unobservable. */
  private fun readOpacity(o: JsonObject): Float? =
    when {
      "opacity" in o -> o.float("opacity")
      TextDimension.OPACITY in readUnobservable(o) -> null
      else -> 1f
    }

  private fun readUnobservable(o: JsonObject): Set<TextDimension> {
    val dimensions = LinkedHashSet<TextDimension>()
    for (element in o.list("unobservable")) {
      require(element is JsonPrimitive && element.isString) {
        "A text dimension must be a string: $element"
      }
      dimensions += TextDimension.valueOf(element.content)
    }
    return dimensions
  }

  private fun readStyle(o: JsonObject): TextStyle? {
    if ("fontSize" !in o) return null
    return TextStyle(
      color = o.stringOrNull("color")?.let(::colorFromJson),
      fontSize = o.float("fontSize"),
      fontWeight = o.intOrNull("fontWeight"),
      italic = o.booleanOrNull("italic"),
    )
  }

  private fun readStyleRuns(o: JsonObject): List<TextStyleRun> {
    if ("styleRuns" !in o) return emptyList()
    val runs = ArrayList<TextStyleRun>()
    for (element in o.list("styleRuns")) {
      val run = element.asObject()
      val style = readStyle(run) ?: throw IllegalArgumentException("A style run has no style: $run")
      runs += TextStyleRun(run.int("start"), run.int("end"), style)
    }
    return runs
  }

  private fun kindOf(aspect: Aspect): String =
    when (aspect) {
      is TextAspect -> "text"
      is HintAspect -> "hint"
      is TextContentAspect -> "textContent"
      is AffordanceAspect -> "affordance"
      is ImageAspect -> "image"
      is DrawableAspect -> "drawable"
      is ContentDescriptionAspect -> "contentDescription"
      is UnverifiedAspect -> "unverified"
      is ExcludedRegionAspect -> "excluded"
      is SemanticsAspect -> "semantics"
      else -> throw IllegalArgumentException("No JSON form for aspect $aspect")
    }

  private fun aspectFromJson(o: JsonObject): Aspect {
    val nodeId = NodeId(o.string("node"))
    val bounds = rectFromJson(o.list("bounds"))
    val provenance = o.string("provenance")
    return when (val kind = o.string("kind")) {
      "text" ->
        TextAspect(
          nodeId,
          bounds,
          provenance,
          text = o.string("text"),
          lineCount = o.int("lineCount"),
          firstBaseline = o.float("firstBaseline"),
          lastBaseline = o.float("lastBaseline"),
          style = readStyle(o),
          styleRuns = readStyleRuns(o),
          ellipsized = o.booleanOrNull("ellipsized") ?: false,
          clipped = o.booleanOrNull("clipped") ?: false,
          unobservable = readUnobservable(o),
          fullText = o.stringOrNull("fullText"),
          opacity = readOpacity(o),
        )
      "hint" ->
        HintAspect(
          nodeId,
          bounds,
          provenance,
          hint = o.string("hint"),
          lineCount = o.int("lineCount"),
          firstBaseline = o.float("firstBaseline"),
          lastBaseline = o.float("lastBaseline"),
          style = readStyle(o),
        )
      "textContent" ->
        TextContentAspect(
          nodeId,
          bounds,
          provenance,
          text = o.string("text"),
          alignedEdge = o.floatOrNull("alignedEdge"),
          alignedRight = o.boolean("alignedRight"),
          lineTop = o.float("lineTop"),
          firstBaseline = o.floatOrNull("firstBaseline"),
          firstBaselinePrecisionPx = o.float("firstBaselinePrecisionPx"),
          fontSize = o.floatOrNull("fontSize"),
          fontSizePrecisionPx = o.float("fontSizePrecisionPx"),
          unobservable = readUnobservable(o),
        )
      "affordance" ->
        AffordanceAspect(
          nodeId,
          bounds,
          provenance,
          actions = o.list("actions").map { actionFromJson(it) }.toSet(),
          enabled = o.boolean("enabled"),
          checked = o.booleanOrNull("checked"),
          focused = o.booleanOrNull("focused") ?: false,
          password = o.booleanOrNull("password") ?: false,
          indeterminate = o.booleanOrNull("indeterminate") ?: false,
          inputConstraint =
            o.stringOrNull("inputConstraint")?.let(AffordanceAspect.InputConstraint::valueOf),
        )
      "image" ->
        ImageAspect(
          nodeId,
          bounds,
          provenance,
          fingerprintFromJson(o.string("fingerprint")),
          o.stringOrNull("source"),
          if ("opacity" in o) o.floatOrNull("opacity") else 1f,
        )
      "drawable" ->
        DrawableAspect(
          nodeId,
          bounds,
          provenance,
          fingerprintFromJson(o.string("fingerprint")),
          if ("opacity" in o) o.floatOrNull("opacity") else null,
          o.stringOrNull("perimeterFingerprint")?.let(::perimeterFingerprintFromJson),
        )
      "contentDescription" ->
        ContentDescriptionAspect(nodeId, bounds, provenance, o.string("description"))
      "unverified" ->
        UnverifiedAspect(
          nodeId,
          bounds,
          provenance,
          o.string("reason"),
          o.booleanOrNull("unobservable") ?: false,
        )
      "excluded" ->
        ExcludedRegionAspect(
          nodeId,
          bounds,
          provenance,
          declaredByFromJson(o.string("declaredBy")),
          o.stringOrNull("className"),
          skipFromJson(o.list("skip")),
        )
      "semantics" ->
        SemanticsAspect(
          nodeId,
          bounds,
          provenance,
          role = o.stringOrNull("role"),
          stateDescription = o.stringOrNull("stateDescription"),
          progress =
            o["progress"]
              ?.takeIf { it !is JsonNull }
              ?.asObject()
              ?.let {
                SemanticsAspect.ProgressRange(
                  it.float("current"),
                  it.float("start"),
                  it.float("end"),
                  it.int("steps"),
                )
              },
          actions = o.list("actions").map { stringFromJson(it) },
          customActions = o.list("customActions").map { stringFromJson(it) },
          mergesDescendants = o.boolean("mergesDescendants"),
          selected = o.booleanOrNull("selected"),
          isClearingSemantics = o.booleanOrNull("isClearingSemantics") ?: false,
        )
      else -> throw IllegalArgumentException("Unknown aspect kind '$kind'")
    }
  }

  private fun stringFromJson(value: JsonElement): String {
    require(value is JsonPrimitive && value.isString) { "Expected a string: $value" }
    return value.content
  }

  private fun declaredByFromJson(name: String): ExcludedRegionAspect.DeclaredBy =
    try {
      ExcludedRegionAspect.DeclaredBy.valueOf(name)
    } catch (e: IllegalArgumentException) {
      throw IllegalArgumentException("Unknown exclusion source '$name'", e)
    }

  /** Reads the skipped categories, written by name; at least one, each known. */
  private fun skipFromJson(names: JsonArray): Skip {
    var skip = Skip.NONE
    for (element in names) {
      require(element is JsonPrimitive && element.isString) {
        "A category must be a string: $element"
      }
      val category = Skip.NAMED.firstOrNull { it.first == element.content }?.second
      requireNotNull(category) { "Unknown skip category '${element.content}'" }
      skip = skip or category
    }
    require(!skip.isEmpty) { "An excluded region must skip at least one category" }
    return skip
  }

  private fun rectToJson(r: PxRect) = buildJsonArray {
    for (value in listOf(r.left, r.top, r.right, r.bottom)) add(finite(value))
  }

  private fun rectFromJson(values: JsonArray): PxRect {
    require(values.size == 4) { "A rectangle needs 4 numbers: $values" }
    val (l, t, r, b) = values.map { parseFloat(it, "bounds") }
    return PxRect(l, t, r, b)
  }

  private fun actionFromJson(value: JsonElement): AffordanceAspect.Action {
    require(value is JsonPrimitive && value.isString) { "An action must be a string: $value" }
    return AffordanceAspect.Action.valueOf(value.content)
  }

  private fun fingerprintFromJson(hex: String): ImageFingerprint =
    try {
      ImageFingerprint(hex)
    } catch (e: IllegalArgumentException) {
      throw IllegalArgumentException("Bad image fingerprint '$hex'", e)
    }

  private fun perimeterFingerprintFromJson(hex: String): PerimeterFingerprint =
    try {
      PerimeterFingerprint(hex)
    } catch (e: IllegalArgumentException) {
      throw IllegalArgumentException("Bad perimeter fingerprint '$hex'", e)
    }

  private fun drawableAlternativeToJson(alt: DrawableAlternative): JsonObject = buildJsonObject {
    put("members", buildJsonArray { for (index in alt.memberIndices) add(index) })
    put("composite", aspectToJson(alt.composite))
  }

  private fun drawableAlternativeFromJson(o: JsonObject): DrawableAlternative {
    val members = ArrayList<Int>()
    for (element in o.list("members")) {
      val index =
        numberContent(element, "members").toIntOrNull()
          ?: throw IllegalArgumentException("Field 'members' element is not an integer: $element")
      members += index
    }
    val composite = aspectFromJson(o.obj("composite"))
    require(composite is DrawableAspect) {
      "DrawableAlternative composite must be a drawable aspect: $composite"
    }
    return DrawableAlternative(members, composite)
  }

  private fun accessibilityToJson(s: AccessibilitySnapshot): JsonObject = buildJsonObject {
    put("nodes", JsonArray(s.nodes.map(::a11yNodeToJson)))
  }

  private fun a11yNodeToJson(n: A11yNode): JsonObject = buildJsonObject {
    put("node", n.nodeId.value)
    put("bounds", rectToJson(n.bounds))
    put("provenance", n.provenance)
    if (n.compose) put("compose", true)
    if (n.hidden) put("hidden", true)
    if (n.mergesDescendants) put("merges", true)
    if (n.screenReaderFocusable) put("srFocusable", true)
    if (n.virtualChildren) put("virtual", true)
    n.text?.let { put("text", it) }
    n.contentDescription?.let { put("cd", it) }
    n.hintText?.let { put("hint", it) }
    if (n.showingHintText) put("showingHint", true)
    n.labeledByText?.let { put("labeledBy", it) }
    n.error?.let { put("error", it) }
    if (n.contentInvalid) put("invalid", true)
    n.className?.let { put("class", it) }
    n.roleDescription?.let { put("roleDesc", it) }
    n.composeRole?.let { put("role", it.name) }
    if (n.checkable) put("checkable", true)
    if (n.checked) put("checked", true)
    if (n.partial) put("partial", true)
    if (n.selected) put("selected", true)
    if (n.checkedFromSelected) put("checkedFromSelected", true)
    if (!n.enabled) put("enabled", false)
    if (n.clickable) put("clickable", true)
    if (n.longClickable) put("longClickable", true)
    if (n.focusable) put("focusable", true)
    if (n.editable) put("editable", true)
    if (n.scrollable) put("scrollable", true)
    if (n.password) put("password", true)
    if (n.heading) put("heading", true)
    if (n.liveRegion != LiveRegion.NONE) put("live", n.liveRegion.name)
    if (n.actions.isNotEmpty()) put("actions", JsonArray(n.actions.map(::a11yActionToJson)))
  }

  private fun a11yActionToJson(a: A11yAction): JsonObject = buildJsonObject {
    put("kind", a.kind.name)
    a.label?.let { put("label", it) }
  }

  private fun accessibilityFromJson(o: JsonObject) =
    AccessibilitySnapshot(o.list("nodes").map { a11yNodeFromJson(it.asObject()) })

  private fun a11yNodeFromJson(o: JsonObject) =
    A11yNode(
      nodeId = NodeId(o.string("node")),
      bounds = rectFromJson(o.list("bounds")),
      provenance = o.string("provenance"),
      compose = o.booleanOrNull("compose") ?: false,
      hidden = o.booleanOrNull("hidden") ?: false,
      mergesDescendants = o.booleanOrNull("merges") ?: false,
      screenReaderFocusable = o.booleanOrNull("srFocusable") ?: false,
      virtualChildren = o.booleanOrNull("virtual") ?: false,
      text = o.stringOrNull("text"),
      contentDescription = o.stringOrNull("cd"),
      hintText = o.stringOrNull("hint"),
      showingHintText = o.booleanOrNull("showingHint") ?: false,
      labeledByText = o.stringOrNull("labeledBy"),
      error = o.stringOrNull("error"),
      contentInvalid = o.booleanOrNull("invalid") ?: false,
      className = o.stringOrNull("class"),
      roleDescription = o.stringOrNull("roleDesc"),
      composeRole = o.stringOrNull("role")?.let(::composeRoleFromJson),
      checkable = o.booleanOrNull("checkable") ?: false,
      checked = o.booleanOrNull("checked") ?: false,
      partial = o.booleanOrNull("partial") ?: false,
      selected = o.booleanOrNull("selected") ?: false,
      checkedFromSelected = o.booleanOrNull("checkedFromSelected") ?: false,
      enabled = o.booleanOrNull("enabled") ?: true,
      clickable = o.booleanOrNull("clickable") ?: false,
      longClickable = o.booleanOrNull("longClickable") ?: false,
      focusable = o.booleanOrNull("focusable") ?: false,
      editable = o.booleanOrNull("editable") ?: false,
      scrollable = o.booleanOrNull("scrollable") ?: false,
      password = o.booleanOrNull("password") ?: false,
      heading = o.booleanOrNull("heading") ?: false,
      liveRegion = o.stringOrNull("live")?.let(::liveRegionFromJson) ?: LiveRegion.NONE,
      actions =
        if ("actions" !in o) emptyList()
        else o.list("actions").map { a11yActionFromJson(it.asObject()) },
    )

  private fun composeRoleFromJson(text: String): ComposeRole =
    when (text) {
      "BUTTON" -> ComposeRole.BUTTON
      "CHECKBOX" -> ComposeRole.CHECKBOX
      "SWITCH" -> ComposeRole.SWITCH
      "RADIO_BUTTON" -> ComposeRole.RADIO_BUTTON
      "TAB" -> ComposeRole.TAB
      "IMAGE" -> ComposeRole.IMAGE
      "DROPDOWN_LIST" -> ComposeRole.DROPDOWN_LIST
      "OTHER" -> ComposeRole.OTHER
      else -> throw IllegalArgumentException("Unknown compose role '$text'")
    }

  private fun liveRegionFromJson(text: String): LiveRegion =
    when (text) {
      "NONE" -> LiveRegion.NONE
      "POLITE" -> LiveRegion.POLITE
      "ASSERTIVE" -> LiveRegion.ASSERTIVE
      else -> throw IllegalArgumentException("Unknown live region '$text'")
    }

  private fun a11yActionKindFromJson(text: String): A11yAction.Kind =
    when (text) {
      "CLICK" -> A11yAction.Kind.CLICK
      "LONG_CLICK" -> A11yAction.Kind.LONG_CLICK
      "CUSTOM" -> A11yAction.Kind.CUSTOM
      else -> throw IllegalArgumentException("Unknown action kind '$text'")
    }

  private fun a11yActionFromJson(o: JsonObject) =
    A11yAction(kind = a11yActionKindFromJson(o.string("kind")), label = o.stringOrNull("label"))

  private fun selectorsToJson(s: SelectorSnapshot): JsonObject = buildJsonObject {
    put("entries", JsonArray(s.entries.map(::selectorEntryToJson)))
  }

  private fun selectorEntryToJson(e: SelectorEntry): JsonObject = buildJsonObject {
    put("node", e.nodeId.value)
    put("name", e.name)
    put("kind", e.kind.name)
    put("asResourceId", e.asResourceId)
  }

  private fun selectorsFromJson(o: JsonObject) =
    SelectorSnapshot(o.list("entries").map { selectorEntryFromJson(it.asObject()) })

  private fun selectorEntryFromJson(o: JsonObject) =
    SelectorEntry(
      nodeId = NodeId(o.string("node")),
      name = o.string("name"),
      kind = selectorKindFromJson(o.string("kind")),
      asResourceId = o.boolean("asResourceId"),
    )

  private fun selectorKindFromJson(text: String): SelectorEntry.Kind =
    when (text) {
      "VIEW_ID" -> SelectorEntry.Kind.VIEW_ID
      "TEST_TAG" -> SelectorEntry.Kind.TEST_TAG
      else -> throw IllegalArgumentException("Unknown selector kind '$text'")
    }

  /** Colors are written as `#AARRGGBB` so dumps stay readable. */
  private fun colorToJson(color: Argb) = color.toString()

  private fun colorFromJson(text: String): Argb {
    require(text.length == 9 && text[0] == '#') { "Bad color '$text'" }
    return Argb(text.substring(1).toLong(16).toInt())
  }

  /** JSON has no NaN or infinity, so writing one fails instead of producing an unreadable dump. */
  private fun finite(value: Float): Float {
    require(value.isFinite()) { "JSON cannot represent $value" }
    return value
  }

  private fun JsonObjectBuilder.putFloat(key: String, value: Float?) {
    put(key, value?.let(::finite))
  }

  private fun JsonElement.asObject() =
    this as? JsonObject ?: throw IllegalArgumentException("Expected a JSON object: $this")

  /** Returns the primitive under [key], or `null` if it is `null` or absent, like the writer. */
  private fun JsonObject.primitiveOrNull(key: String): JsonPrimitive? =
    when (val value = this[key]) {
      null,
      JsonNull -> null
      is JsonPrimitive -> value
      else -> throw IllegalArgumentException("Field '$key' is not a JSON primitive: $value")
    }

  /**
   * Returns the text of a JSON number. The element tree keeps unquoted tokens as raw text, and
   * [String.toFloat] also accepts `NaN`, hex, and padding, so the token is checked against the JSON
   * number grammar first.
   */
  private fun numberContent(value: JsonElement, key: String): String {
    require(
      value is JsonPrimitive &&
        !value.isString &&
        value != JsonNull &&
        JSON_NUMBER.matches(value.content)
    ) {
      "Field '$key' is not a number: $value"
    }
    return value.content
  }

  private fun parseFloat(value: JsonElement, key: String): Float {
    val number = numberContent(value, key).toFloat()
    require(number.isFinite()) { "Field '$key' does not fit in a float: $value" }
    return number
  }

  private val JSON_NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

  private fun JsonObject.stringOrNull(key: String): String? {
    val value = primitiveOrNull(key) ?: return null
    require(value.isString) { "Field '$key' is not a string: $value" }
    return value.content
  }

  private fun JsonObject.string(key: String) =
    stringOrNull(key) ?: throw IllegalArgumentException("Field '$key' is missing or null")

  private fun JsonObject.obj(key: String) =
    this[key] as? JsonObject ?: throw IllegalArgumentException("Field '$key' is not an object")

  private fun JsonObject.list(key: String) =
    this[key] as? JsonArray ?: throw IllegalArgumentException("Field '$key' is not an array")

  private fun JsonObject.intOrNull(key: String): Int? {
    val value = primitiveOrNull(key) ?: return null
    return numberContent(value, key).toIntOrNull()
      ?: throw IllegalArgumentException("Field '$key' is not an integer: $value")
  }

  private fun JsonObject.int(key: String) =
    intOrNull(key) ?: throw IllegalArgumentException("Field '$key' is missing or null")

  private fun JsonObject.floatOrNull(key: String): Float? {
    val value = primitiveOrNull(key) ?: return null
    return parseFloat(value, key)
  }

  private fun JsonObject.float(key: String) =
    floatOrNull(key) ?: throw IllegalArgumentException("Field '$key' is missing or null")

  private fun JsonObject.booleanOrNull(key: String): Boolean? {
    val value = primitiveOrNull(key) ?: return null
    require(!value.isString && (value.content == "true" || value.content == "false")) {
      "Field '$key' is not a boolean: $value"
    }
    return value.content == "true"
  }

  private fun JsonObject.boolean(key: String) =
    booleanOrNull(key) ?: throw IllegalArgumentException("Field '$key' is missing or null")
}
