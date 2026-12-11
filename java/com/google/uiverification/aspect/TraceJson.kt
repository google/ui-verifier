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

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Reads and writes a [TraceCapture] as JSON.
 *
 * Screen captures inside a trace are written and read through [CaptureJson], and the rest of the
 * file uses the same kotlinx.serialization JSON element tree API without a compiler plugin.
 */
object TraceJson {

  /** Schema version written to and required by every serialized trace JSON object. */
  const val FORMAT_VERSION = 1

  /** Serializes [trace] as JSON text. */
  fun write(trace: TraceCapture): String {
    val root = buildJsonObject {
      put("version", FORMAT_VERSION)
      put("name", trace.name)
      put("initial", Json.parseToJsonElement(CaptureJson.write(trace.initial)))
      put("initialSideEffects", JsonArray(trace.initialSideEffects.map(::factToJson)))
      put("initialStateProbes", JsonArray(trace.initialStateProbes.map(::factToJson)))
      put("steps", JsonArray(trace.steps.map(::stepToJson)))
      if (trace.initialScreenshot != null) put("initialScreenshot", trace.initialScreenshot)
      if (trace.initialFrames.isNotEmpty()) {
        put("initialFrames", JsonArray(trace.initialFrames.map(::frameToJson)))
      }
      // Written only when the screen did not open; absent means none.
      if (trace.openingException != null) put("openingException", trace.openingException)
    }
    return root.toString()
  }

  /**
   * Reads a [TraceCapture] written by [write]; throws [IllegalArgumentException] on malformed or
   * unsupported-version input.
   */
  fun read(json: String): TraceCapture {
    val root =
      try {
        Json.parseToJsonElement(json).asObject()
      } catch (e: SerializationException) {
        throw IllegalArgumentException("Malformed trace JSON: ${e.message}", e)
      }
    val version = root.int("version")
    require(version == FORMAT_VERSION) { "Unsupported trace format version $version" }
    return TraceCapture(
      name = root.string("name"),
      initial = CaptureJson.read(root.obj("initial").toString()),
      initialSideEffects = root.list("initialSideEffects").map { factFromJson(it.asObject()) },
      initialStateProbes = root.list("initialStateProbes").map { factFromJson(it.asObject()) },
      steps = root.list("steps").map { stepFromJson(it.asObject()) },
      initialScreenshot = root.stringOrNull("initialScreenshot"),
      initialFrames = root.listOrEmpty("initialFrames").map { frameFromJson(it.asObject()) },
      openingException = root.stringOrNull("openingException"),
    )
  }

  private fun stepToJson(step: StepCapture): JsonObject = buildJsonObject {
    put("action", actionToJson(step.action))
    put("resolution", step.resolution.name)
    if (step.delivery != null) put("delivery", deliveryToJson(step.delivery))
    if (step.linkIsLink != null) put("linkIsLink", step.linkIsLink)
    if (step.exception != null) put("exception", step.exception)
    if (step.held != null) put("held", Json.parseToJsonElement(CaptureJson.write(step.held)))
    if (step.heldNote != null) put("heldNote", step.heldNote)
    if (step.settled != null) {
      put("settled", Json.parseToJsonElement(CaptureJson.write(step.settled)))
    }
    put("sideEffects", JsonArray(step.sideEffects.map(::factToJson)))
    put("stateProbes", JsonArray(step.stateProbes.map(::factToJson)))
    if (step.unverifiedReason != null) put("unverifiedReason", step.unverifiedReason)
    if (step.anchorFallback != null) put("anchorFallback", actionToJson(step.anchorFallback))
    if (step.startMs != null) put("startMs", step.startMs)
    if (step.settledMs != null) put("settledMs", step.settledMs)
    if (step.screenshot != null) put("screenshot", step.screenshot)
    if (step.frames.isNotEmpty()) put("frames", JsonArray(step.frames.map(::frameToJson)))
    if (step.gestureFrames.isNotEmpty()) {
      put("gestureFrames", JsonArray(step.gestureFrames.map(::frameToJson)))
    }
    if (step.imeVisible != null) put("imeVisible", step.imeVisible)
  }

  private fun frameToJson(frame: FrameCapture): JsonObject = buildJsonObject {
    put("offsetMs", frame.offsetMs)
    put("capture", Json.parseToJsonElement(CaptureJson.write(frame.capture)))
    if (frame.screenshot != null) put("screenshot", frame.screenshot)
  }

  private fun frameFromJson(o: JsonObject): FrameCapture =
    FrameCapture(
      offsetMs = requireNotNull(o.longOrNull("offsetMs")) { "A frame has no offsetMs" },
      capture = CaptureJson.read(o.obj("capture").toString()),
      screenshot = o.stringOrNull("screenshot"),
    )

  private fun stepFromJson(o: JsonObject): StepCapture =
    StepCapture(
      action = actionFromJson(o.obj("action")),
      resolution = enumByName(o.string("resolution"), "resolution"),
      delivery = o.objOrNull("delivery")?.let(::deliveryFromJson),
      linkIsLink = o.booleanOrNull("linkIsLink"),
      exception = o.stringOrNull("exception"),
      held = o.objOrNull("held")?.let { CaptureJson.read(it.toString()) },
      heldNote = o.stringOrNull("heldNote"),
      settled = o.objOrNull("settled")?.let { CaptureJson.read(it.toString()) },
      sideEffects = o.list("sideEffects").map { factFromJson(it.asObject()) },
      stateProbes = o.list("stateProbes").map { factFromJson(it.asObject()) },
      unverifiedReason = o.stringOrNull("unverifiedReason"),
      anchorFallback = o.objOrNull("anchorFallback")?.let(::actionFromJson),
      startMs = o.longOrNull("startMs"),
      settledMs = o.longOrNull("settledMs"),
      screenshot = o.stringOrNull("screenshot"),
      frames = o.listOrEmpty("frames").map { frameFromJson(it.asObject()) },
      gestureFrames = o.listOrEmpty("gestureFrames").map { frameFromJson(it.asObject()) },
      imeVisible = o.booleanOrNull("imeVisible"),
    )

  /** Serializes [action] as a [JsonObject]. */
  fun actionToJson(action: UiAction): JsonObject = buildJsonObject {
    when (action) {
      is UiAction.Click -> {
        put("kind", "click")
        put("target", targetToJson(action.target))
        put("anchor", action.anchor.name)
        // Written only when set; absent means null.
        action.fx?.let { put("fx", finite(it)) }
      }
      is UiAction.LongClick -> {
        put("kind", "longClick")
        put("target", targetToJson(action.target))
        action.fx?.let { put("fx", finite(it)) }
      }
      is UiAction.Toggle -> {
        put("kind", "toggle")
        put("target", targetToJson(action.target))
      }
      is UiAction.SetText -> {
        put("kind", "setText")
        put("target", targetToJson(action.target))
        put("text", action.text)
      }
      is UiAction.PerformImeAction -> {
        put("kind", "performImeAction")
        put("target", targetToJson(action.target))
      }
      is UiAction.Swipe -> {
        put("kind", "swipe")
        put("target", targetToJson(action.target))
        put("direction", action.direction.name)
        if (action.origin != DragOrigin.TARGET) put("origin", action.origin.name)
      }
      is UiAction.Drag -> {
        put("kind", "drag")
        put("target", targetToJson(action.target))
        put("dxDp", finite(action.drag.dxDp))
        put("dyDp", finite(action.drag.dyDp))
        put("from", action.drag.from.name)
        // Written only when it is not the default; absent means DragOrigin.TARGET.
        if (action.drag.origin != DragOrigin.TARGET) put("origin", action.drag.origin.name)
        action.drag.fx?.let { put("fx", finite(it)) }
        action.drag.dyRows?.let { put("dyRows", finite(it)) }
      }
      UiAction.PressBack -> put("kind", "pressBack")
      is UiAction.Interrupt -> {
        put("kind", "interrupt")
        put("afterMs", action.afterMs)
        put("action", actionToJson(action.action))
      }
    }
  }

  /** Reads a [UiAction] written by [actionToJson]. */
  fun actionFromJson(o: JsonObject): UiAction =
    when (val kind = o.string("kind")) {
      "click" ->
        UiAction.Click(
          target = targetFromJson(o.obj("target")),
          anchor = enumByName(o.string("anchor"), "anchor"),
          fx = o.floatOrNull("fx"),
        )
      "longClick" -> UiAction.LongClick(targetFromJson(o.obj("target")), fx = o.floatOrNull("fx"))
      "toggle" -> UiAction.Toggle(targetFromJson(o.obj("target")))
      "setText" ->
        UiAction.SetText(target = targetFromJson(o.obj("target")), text = o.string("text"))
      "performImeAction" -> UiAction.PerformImeAction(targetFromJson(o.obj("target")))
      "swipe" ->
        UiAction.Swipe(
          target = targetFromJson(o.obj("target")),
          direction = enumByName(o.string("direction"), "direction"),
          origin =
            o.stringOrNull("origin")?.let { enumByName<DragOrigin>(it, "origin") }
              ?: DragOrigin.TARGET,
        )
      "drag" ->
        UiAction.Drag(
          target = targetFromJson(o.obj("target")),
          drag =
            DragSpec(
              dxDp = o.float("dxDp"),
              dyDp = o.float("dyDp"),
              from = enumByName(o.string("from"), "from"),
              origin =
                o.stringOrNull("origin")?.let { enumByName<DragOrigin>(it, "origin") }
                  ?: DragOrigin.TARGET,
              fx = o.floatOrNull("fx"),
              dyRows = o.floatOrNull("dyRows"),
            ),
        )
      "pressBack" -> UiAction.PressBack
      "interrupt" ->
        UiAction.Interrupt(afterMs = o.long("afterMs"), action = actionFromJson(o.obj("action")))
      else -> throw IllegalArgumentException("Unknown action kind '$kind'")
    }

  /** Serializes [target] as a [JsonObject]. */
  fun targetToJson(target: UiTarget): JsonObject = buildJsonObject {
    if (target.text != null) put("text", target.text)
    if (target.contentDescription != null) put("contentDescription", target.contentDescription)
    if (target.hint != null) put("hint", target.hint)
    if (target.imageFingerprint != null) put("imageFingerprint", target.imageFingerprint.hex)
    if (target.hasImage != null) put("hasImage", target.hasImage)
    if (target.checkable != null) put("checkable", target.checkable)
    if (target.editable != null) put("editable", target.editable)
    if (target.scrollable != null) put("scrollable", target.scrollable)
    if (target.index != null) put("index", target.index)
    if (target.within != null) put("within", targetToJson(target.within))
    if (target.link != null) put("link", target.link)
  }

  /** Reads a [UiTarget] written by [targetToJson]. */
  fun targetFromJson(o: JsonObject): UiTarget =
    UiTarget(
      text = o.stringOrNull("text"),
      contentDescription = o.stringOrNull("contentDescription"),
      hint = o.stringOrNull("hint"),
      imageFingerprint = o.stringOrNull("imageFingerprint")?.let(::ImageFingerprint),
      hasImage = o.booleanOrNull("hasImage"),
      checkable = o.booleanOrNull("checkable"),
      editable = o.booleanOrNull("editable"),
      scrollable = o.booleanOrNull("scrollable"),
      index = o.intOrNull("index"),
      within = o.objOrNull("within")?.let(::targetFromJson),
      link = o.stringOrNull("link"),
    )

  private fun deliveryToJson(delivery: TouchDelivery): JsonObject = buildJsonObject {
    put("windowIndex", delivery.windowIndex)
    put("inside", delivery.inside)
    put("x", finite(delivery.x))
    put("y", finite(delivery.y))
  }

  private fun deliveryFromJson(o: JsonObject): TouchDelivery =
    TouchDelivery(
      windowIndex = o.int("windowIndex"),
      inside = o.boolean("inside"),
      x = o.float("x"),
      y = o.float("y"),
    )

  /** Serializes [fact] as a [JsonObject]. */
  fun factToJson(fact: Fact): JsonObject = buildJsonObject {
    put("kind", fact.kind)
    put("value", fact.value)
  }

  /** Reads a [Fact] written by [factToJson]. */
  fun factFromJson(o: JsonObject): Fact = Fact(kind = o.string("kind"), value = o.string("value"))

  private inline fun <reified E : Enum<E>> enumByName(name: String, field: String): E =
    try {
      enumValueOf<E>(name)
    } catch (e: IllegalArgumentException) {
      throw IllegalArgumentException("Unknown $field '$name'", e)
    }

  private fun finite(value: Float): Float {
    require(value.isFinite()) { "JSON cannot represent $value" }
    return value
  }

  private fun JsonElement.asObject() =
    this as? JsonObject ?: throw IllegalArgumentException("Expected a JSON object: $this")

  private fun JsonObject.primitiveOrNull(key: String): JsonPrimitive? =
    when (val value = this[key]) {
      null,
      JsonNull -> null
      is JsonPrimitive -> value
      else -> throw IllegalArgumentException("Field '$key' is not a JSON primitive: $value")
    }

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

  private val JSON_NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

  private fun JsonObject.stringOrNull(key: String): String? {
    val value = primitiveOrNull(key) ?: return null
    require(value.isString) { "Field '$key' is not a string: $value" }
    return value.content
  }

  private fun JsonObject.string(key: String) =
    stringOrNull(key) ?: throw IllegalArgumentException("Field '$key' is missing or null")

  private fun JsonObject.objOrNull(key: String): JsonObject? =
    when (val value = this[key]) {
      null,
      JsonNull -> null
      is JsonObject -> value
      else -> throw IllegalArgumentException("Field '$key' is not an object: $value")
    }

  private fun JsonObject.obj(key: String) =
    objOrNull(key) ?: throw IllegalArgumentException("Field '$key' is missing or null")

  private fun JsonObject.listOrEmpty(key: String): List<JsonElement> =
    if (containsKey(key)) list(key) else emptyList()

  private fun JsonObject.list(key: String) =
    this[key] as? JsonArray ?: throw IllegalArgumentException("Field '$key' is not an array")

  private fun JsonObject.intOrNull(key: String): Int? {
    val value = primitiveOrNull(key) ?: return null
    return numberContent(value, key).toIntOrNull()
      ?: throw IllegalArgumentException("Field '$key' is not an integer: $value")
  }

  private fun JsonObject.int(key: String): Int =
    intOrNull(key) ?: throw IllegalArgumentException("Field '$key' is missing or null")

  private fun JsonObject.longOrNull(key: String): Long? {
    val value = primitiveOrNull(key) ?: return null
    return numberContent(value, key).toLongOrNull()
      ?: throw IllegalArgumentException("Field '$key' is not a 64-bit integer: $value")
  }

  private fun JsonObject.long(key: String): Long =
    longOrNull(key) ?: throw IllegalArgumentException("Field '$key' is missing or null")

  private fun JsonObject.float(key: String): Float =
    floatOrNull(key) ?: throw IllegalArgumentException("Field '$key' is missing or null")

  private fun JsonObject.floatOrNull(key: String): Float? {
    val value = primitiveOrNull(key) ?: return null
    val number = numberContent(value, key).toFloat()
    require(number.isFinite()) { "Field '$key' does not fit in a float: $value" }
    return number
  }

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
