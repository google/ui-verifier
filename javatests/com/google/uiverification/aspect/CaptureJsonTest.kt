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

import com.google.common.truth.Truth.assertThat
import com.google.uiverification.marker.Skip
import com.google.uiverification.testing.TestCaptureConditions
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@OptIn(ReportOnly::class)
@RunWith(JUnit4::class)
class CaptureJsonTest {

  private val rect = PxRect(1.5f, 2.25f, 100f, 40.125f)

  private val text =
    TextAspect(
      NodeId("0/1"),
      rect,
      "view 0/1 @id/title",
      text = "Hello \"quoted\"\nnext line \u2022 é",
      lineCount = 2,
      firstBaseline = 20.5f,
      lastBaseline = 40.125f,
      style =
        TextStyle(color = Argb(0x80FF0000.toInt()), fontSize = 14f, fontWeight = 700, italic = true),
    )
  private val textWithoutStyle =
    TextAspect(
      NodeId("0/1b"),
      rect,
      "view 0/1b",
      text = "Mixed styles",
      lineCount = 1,
      firstBaseline = 15f,
      lastBaseline = 15f,
      style = null,
    )
  private val expandedLabel =
    textWithoutStyle.copy(
      nodeId = NodeId("0/1c"),
      text = "Email",
      unobservable = TextDimension.STYLE,
    )
  private val hint =
    HintAspect(
      NodeId("0/2"),
      rect,
      "view 0/2",
      hint = "Search",
      lineCount = 1,
      firstBaseline = 25f,
      lastBaseline = 25f,
      style =
        TextStyle(
          color = Argb(0xFF888888.toInt()),
          fontSize = 16f,
          fontWeight = 400,
          italic = false,
        ),
    )
  private val collapsedLabel =
    TextContentAspect(
      NodeId("0/4"),
      rect,
      "view 0/4",
      text = "Email",
      alignedEdge = 16f,
      alignedRight = false,
      lineTop = 4.5f,
      firstBaseline = null,
      unobservable = setOf(TextDimension.FIRST_BASELINE, TextDimension.FONT_SIZE),
    )
  private val labelWithoutEdge =
    TextContentAspect(
      NodeId("0/5"),
      rect,
      "view 0/5",
      text = "Name",
      alignedEdge = null,
      alignedRight = true,
      lineTop = 0f,
      firstBaseline = 12.25f,
    )
  private val measuredLabel =
    TextContentAspect(
      NodeId("0/6"),
      rect,
      "view 0/6",
      text = "Phone",
      alignedEdge = 32f,
      alignedRight = false,
      lineTop = 24f,
      firstBaseline = 42.25f,
      firstBaselinePrecisionPx = 1f,
      fontSize = 24.3f,
      fontSizePrecisionPx = 2.03f,
    )
  private val toggle =
    AffordanceAspect(
      NodeId("0/4"),
      rect,
      "view 0/4",
      actions = setOf(AffordanceAspect.Action.LONG_CLICK, AffordanceAspect.Action.CLICK),
      enabled = false,
      checked = true,
    )
  private val scroller =
    AffordanceAspect(
      NodeId("0/5"),
      rect,
      "view 0/5",
      actions = setOf(AffordanceAspect.Action.SCROLL),
      enabled = true,
      checked = null,
    )
  private val image =
    ImageAspect(
      NodeId("0/7"),
      rect,
      "view 0/7",
      ImageFingerprint("f00f".repeat(18) + "0000".repeat(18)),
    )
  private val drawable =
    DrawableAspect(
      NodeId("0/8"),
      rect,
      "view 0/8",
      ImageFingerprint("0ff0".repeat(18) + "0000".repeat(18)),
    )
  private val description =
    ContentDescriptionAspect(NodeId("0/9"), rect, "view 0/9", "Add to favorites")
  private val unverified = UnverifiedAspect(NodeId("0/3"), rect, "view 0/3", "text is not laid out")
  private val slider =
    SemanticsAspect(
      NodeId("c/12"),
      rect,
      "compose c/12",
      role = "Slider",
      stateDescription = "40 percent",
      progress = SemanticsAspect.ProgressRange(0.4f, 0f, 1f, steps = 0),
      actions = listOf("OnClick", "SetProgress"),
      customActions = listOf("Reset"),
      mergesDescendants = true,
      selected = true,
      isClearingSemantics = true,
    )
  private val plainSemantics = SemanticsAspect(NodeId("c/13"), rect, "compose c/13")
  private val unobservablePixels =
    UnverifiedAspect(NodeId("0/11"), rect, "view 0/11", "pixels", unobservable = true)
  private val webRegion =
    ExcludedRegionAspect(
      NodeId("0/10"),
      rect,
      "view 0/10 excluded",
      ExcludedRegionAspect.DeclaredBy.CLASS,
      "android.webkit.WebView",
      Skip.ALL,
    )
  private val markedRegion =
    ExcludedRegionAspect(
      NodeId("0/11"),
      rect,
      "compose 0/11 excluded",
      ExcludedRegionAspect.DeclaredBy.MARKER,
      null,
      Skip.STYLE or Skip.CONTENT,
    )
  private val nodes =
    listOf(
      CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 400f, 800f)),
      CaptureNode(NodeId("0/1"), NodeId("0"), rect, collection = true),
      CaptureNode(NodeId("0/1/0"), NodeId("0/1"), rect, collectionItem = true),
      CaptureNode(NodeId("0/1/1"), NodeId("0/1"), rect, origin = NodeOrigin.VIEW),
      CaptureNode(NodeId("0/1/2"), NodeId("0/1"), rect, origin = NodeOrigin.HOST),
      CaptureNode(NodeId("0/1/2/c"), NodeId("0/1/2"), rect, origin = NodeOrigin.COMPOSE),
      CaptureNode(NodeId("0/1/2/c/v"), NodeId("0/1/2/c"), rect, origin = NodeOrigin.EMBEDDED_VIEW),
    )

  @Test
  fun roundTripsEveryAspectKindAndNodes() {
    val result =
      CaptureResult(
        DENSITY,
        CONDITIONS,
        listOf(
          text,
          textWithoutStyle,
          expandedLabel,
          hint,
          collapsedLabel,
          labelWithoutEdge,
          measuredLabel,
          toggle,
          scroller,
          image,
          drawable,
          description,
          unverified,
          unobservablePixels,
          webRegion,
          markedRegion,
          slider,
          plainSemantics,
        ),
        nodes,
      )

    assertThat(CaptureJson.read(CaptureJson.write(result))).isEqualTo(result)
  }

  @Test
  fun excludedRegionWritesItsCategoriesByNameAndRejectsBadOnes() {
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(markedRegion)))

    assertThat(json)
      .contains(""""declaredBy":"MARKER","className":null,"skip":["STYLE","CONTENT"]""")
    val broken =
      listOf(
        json.replace(""""STYLE","CONTENT"""", """"STYLE","LAYOUT""""),
        json.replace(""""skip":["STYLE","CONTENT"]""", """"skip":[]"""),
        json.replace(""""MARKER"""", """"GUESS""""),
      )
    for (bad in broken) {
      assertThat(bad).isNotEqualTo(json)
      assertThrows(bad, IllegalArgumentException::class.java) { CaptureJson.read(bad) }
    }
  }

  /** A node cut by a recomputed layer is marked; an unmarked node writes nothing new. */
  @Test
  fun layerRecomputedIsWrittenOnlyWhenSet() {
    val marked =
      CaptureNode(
        NodeId("0/c/0"),
        NodeId("0"),
        rect,
        origin = NodeOrigin.COMPOSE,
        layerRecomputed = true,
      )
    val result = CaptureResult(DENSITY, CONDITIONS, emptyList(), listOf(nodes.first(), marked))
    val json = CaptureJson.write(result)

    assertThat(json).contains(""""layerRecomputed":true""")
    assertThat(CaptureJson.read(json)).isEqualTo(result)
    assertThat(CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, emptyList(), nodes)))
      .doesNotContain("layerRecomputed")
  }

  @Test
  fun nodeOriginIsWrittenByNameAndUnknownOnesAreRejected() {
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, emptyList(), nodes))

    assertThat(json).contains(""""origin":"EMBEDDED_VIEW"""")
    assertThat(CaptureJson.read(json).nodes.map { it.origin })
      .containsExactly(
        null,
        null,
        null,
        NodeOrigin.VIEW,
        NodeOrigin.HOST,
        NodeOrigin.COMPOSE,
        NodeOrigin.EMBEDDED_VIEW,
      )
      .inOrder()
    val bad = json.replace(""""origin":"HOST"""", """"origin":"OWNER"""")
    assertThrows(IllegalArgumentException::class.java) { CaptureJson.read(bad) }
  }

  @Test
  fun roundTripsProbedState() {
    for (reason in listOf(null, "a field did not accept its probe text")) {
      val restoreReason = if (reason == null) null else "window count changed (1 -> 2)"
      val probed =
        ProbedState(
          state = ScreenState(listOf(text, unverified), nodes),
          fields =
            listOf(
              ProbedField(NodeId("0/1"), "1", accepted = true),
              ProbedField(NodeId("0/2"), "", accepted = reason == null),
            ),
          unverified = reason,
          restored = reason == null,
          restoreFailureReason = restoreReason,
        )
      val result = CaptureResult(DENSITY, CONDITIONS, ScreenState(listOf(hint), nodes), probed)

      val written = CaptureJson.write(result)
      if (restoreReason == null) {
        assertThat(written).doesNotContain("restoreFailureReason")
      } else {
        assertThat(written).contains("restoreFailureReason")
      }
      assertThat(CaptureJson.read(written)).isEqualTo(result)
    }
  }

  /**
   * The comparison a capture asserts is written next to the conditions, read back, and left out
   * when there is none, so that a capture that asserts nothing, such as one written before the
   * field existed, reads as asserting nothing.
   */
  @Test
  fun roundTripsTheComparison() {
    val asserted =
      CaptureResult(
        DENSITY,
        CONDITIONS,
        ScreenState(listOf(hint)),
        comparison = Comparison.COMPOSE_TO_COMPOSE,
      )
    val json = CaptureJson.write(asserted)

    assertThat(json).contains(""""comparison":"compose-to-compose"""")
    assertThat(CaptureJson.read(json)).isEqualTo(asserted)
    val none = CaptureResult(DENSITY, CONDITIONS, listOf(hint))
    assertThat(CaptureJson.write(none)).doesNotContain("comparison")
    assertThat(CaptureJson.read(CaptureJson.write(none)).comparison).isNull()
  }

  @Test
  fun rejectsAnUnknownComparison() {
    val json =
      CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(hint)))
        .replaceFirst(""""conditions":""", """"comparison":"view-to-view","conditions":""")

    val error = assertThrows(IllegalArgumentException::class.java) { CaptureJson.read(json) }

    assertThat(error).hasMessageThat().contains("view-to-view")
  }

  @Test
  fun roundTripsWindows() {
    val windows =
      listOf(
        CaptureWindow(0, PxRect(0f, 0f, 400f, 800f), type = 1, dimBehind = null),
        CaptureWindow(1, PxRect(50f, 300f, 250f, 400f), type = 1000, dimBehind = 0.6f),
        CaptureWindow(2, PxRect(0f, 0f, 100f, 100f), type = null, dimBehind = null),
      )
    val result = CaptureResult(DENSITY, CONDITIONS, ScreenState(listOf(text), nodes, windows))

    val read = CaptureJson.read(CaptureJson.write(result))

    assertThat(read).isEqualTo(result)
    assertThat(read.state.windows).isEqualTo(windows)
  }

  @Test
  fun outputIsDeterministic() {
    val result = CaptureResult(DENSITY, CONDITIONS, listOf(hint), nodes.take(1))

    assertThat(CaptureJson.write(result))
      .isEqualTo(
        """{"version":10,"density":2.0,""" +
          """"conditions":{"screenWidthDp":400,"screenHeightDp":800,"fontScale":1.0,"layoutDirection":"LTR","night":false,"windowsAtRequestedSize":false,"strict":false,""" +
          """"timeZone":"UTC","locales":"en-US"},""" +
          """"windows":[],"nodes":[{"id":"0","parent":null,"bounds":[0.0,0.0,400.0,800.0],""" +
          """"collection":false,"collectionItem":false,"origin":null}],""" +
          """"aspects":[{"kind":"hint","node":"0/2","bounds":[1.5,2.25,100.0,40.125],""" +
          """"provenance":"view 0/2","hint":"Search","lineCount":1,"firstBaseline":25.0,"lastBaseline":25.0,""" +
          """"fontSize":16.0,"color":"#FF888888","fontWeight":400,"italic":false}]}"""
      )
  }

  @Test
  fun roundTripsTheStyleRunsOfAText() {
    val textStyle = checkNotNull(text.style) { "Fixture text has no style" }
    val bold = textStyle.copy(fontWeight = 700, color = null)
    val spanned =
      textWithoutStyle.copy(
        text = "Hello World",
        styleRuns = listOf(TextStyleRun(0, 6, textStyle), TextStyleRun(6, 11, bold)),
      )
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(spanned, text)))

    assertThat(CaptureJson.read(json).aspects).containsExactly(spanned, text).inOrder()
    assertThat(json).contains(""""styleRuns":[{"start":0,"end":6,""")
    // A text in one style does not write the field.
    assertThat(json.split("styleRuns")).hasSize(2)
  }

  @Test
  fun roundTripsAPasswordAffordance() {
    val password = scroller.copy(nodeId = NodeId("0/9"), password = true)
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(password, scroller)))

    assertThat(CaptureJson.read(json).aspects).containsExactly(password, scroller).inOrder()
    // Only a password affordance writes the field.
    assertThat(json.split("\"password\"")).hasSize(2)
  }

  @Test
  fun roundTripsAFocusedAffordance() {
    val focused = scroller.copy(nodeId = NodeId("0/9"), focused = true)
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(focused, scroller)))

    assertThat(CaptureJson.read(json).aspects).containsExactly(focused, scroller).inOrder()
    // Only a focused affordance writes the field.
    assertThat(json.split("\"focused\"")).hasSize(2)
  }

  @Test
  fun roundTripsAnEllipsizedText() {
    val ellipsized =
      textWithoutStyle.copy(
        text = "Subject line$ELLIPSIS",
        ellipsized = true,
        unobservable = setOf(TextDimension.RIGHT),
        fullText = "Subject line of the message",
      )
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(ellipsized, text)))

    assertThat(CaptureJson.read(json).aspects).containsExactly(ellipsized, text).inOrder()
    assertThat(json).contains(""""ellipsized":true""")
    // A text that is not ellipsized does not write the field.
    assertThat(json.split("ellipsized")).hasSize(2)
  }

  @Test
  fun roundTripsTheOpacityOfAText() {
    val faded = textWithoutStyle.copy(opacity = 0.5f)
    val unknown = textWithoutStyle.copy(opacity = null, unobservable = setOf(TextDimension.OPACITY))
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(faded, unknown, text)))

    assertThat(CaptureJson.read(json).aspects).containsExactly(faded, unknown, text).inOrder()
    assertThat(json).contains(""""opacity":0.5""")
    // An opaque text does not write the field, as captures made before the opacity was captured.
    assertThat(json.split("\"opacity\"")).hasSize(2)
  }

  @Test
  fun roundTripsTheOpacityOfAnImage() {
    val faded = image.copy(opacity = 0.38f)
    val unknown = image.copy(nodeId = NodeId("0/12"), opacity = null)
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(faded, unknown, image)))

    assertThat(CaptureJson.read(json).aspects).containsExactly(faded, unknown, image).inOrder()
    assertThat(json).contains(""""opacity":0.38""")
    assertThat(json).contains(""""opacity":null""")
    // An opaque image does not write the field, as captures made before it was captured.
    assertThat(json.split("\"opacity\"")).hasSize(3)
  }

  @Test
  fun unobservableDimensionsAreWrittenByName() {
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(expandedLabel, text)))

    assertThat(json).contains(""""unobservable":["COLOR","FONT_SIZE","FONT_WEIGHT","ITALIC"]""")
    assertThat(json).contains(""""unobservable":[]""")
  }

  @Test
  fun unknownOrMissingUnobservableDimensionsAreRejected() {
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(expandedLabel)))
    val broken =
      listOf(
        json.replace(""""COLOR"""", """"COLOUR""""),
        json.replace(""""COLOR"""", "1"),
        json.replace(""","unobservable":["COLOR","FONT_SIZE","FONT_WEIGHT","ITALIC"]""", ""),
      )

    for (bad in broken) {
      assertThat(bad).isNotEqualTo(json)
      assertThrows(bad, IllegalArgumentException::class.java) { CaptureJson.read(bad) }
    }
  }

  /** A dimension declared unobservable has no value, and only some dimensions can be declared. */
  @Test
  fun declaredDimensionsWithAValueAreRejected() {
    assertThrows(IllegalArgumentException::class.java) {
      text.copy(unobservable = setOf(TextDimension.COLOR))
    }
    assertThrows(IllegalArgumentException::class.java) {
      textWithoutStyle.copy(unobservable = setOf(TextDimension.FIRST_BASELINE))
    }
    assertThrows(IllegalArgumentException::class.java) {
      measuredLabel.copy(unobservable = setOf(TextDimension.FONT_SIZE))
    }
    assertThrows(IllegalArgumentException::class.java) {
      collapsedLabel.copy(unobservable = setOf(TextDimension.COLOR))
    }
  }

  @Test
  fun styleWithUnknownPartsRoundTrips() {
    val partial =
      text.copy(style = TextStyle(color = null, fontSize = 12f, fontWeight = null, italic = null))
    val result = CaptureResult(DENSITY, CONDITIONS, listOf(partial))
    val json = CaptureJson.write(result)

    assertThat(json).doesNotContain("color")
    assertThat(CaptureJson.read(json)).isEqualTo(result)
  }

  @Test
  fun affordanceActionsAreWrittenInAFixedOrder() {
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(toggle)))

    assertThat(json).contains(""""actions":["CLICK","LONG_CLICK"],"enabled":false,"checked":true""")
  }

  @Test
  fun floatsRoundTripExactly() {
    val odd = PxRect(0.1f, 1f / 3f, 123.456f, 1e-3f + 200f)
    val smallestPositive = Float.fromBits(1) // A subnormal float.
    val extreme = PxRect(smallestPositive, -0f, Float.MAX_VALUE, 1e-7f)
    val result =
      CaptureResult(
        DENSITY,
        CONDITIONS,
        listOf(
          UnverifiedAspect(NodeId("n"), odd, "p", "r"),
          UnverifiedAspect(NodeId("m"), extreme, "p", "r"),
        ),
      )

    val bounds = CaptureJson.read(CaptureJson.write(result)).aspects.map { it.bounds }

    assertThat(bounds).containsExactly(odd, extreme).inOrder()
  }

  @Test
  fun nonFiniteFloatsCannotBeWritten() {
    for (bad in
      listOf(
        text.copy(firstBaseline = Float.NaN),
        text.copy(lastBaseline = Float.POSITIVE_INFINITY),
      )) {
      assertThrows(IllegalArgumentException::class.java) {
        CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(bad)))
      }
    }
  }

  @Test
  fun stringsAreEscaped() {
    val json =
      CaptureJson.write(
        CaptureResult(DENSITY, CONDITIONS, listOf(unverifiedWithReason("a\"b\\c\nd\te\u0001")))
      )

    assertThat(json).contains(""""reason":"a\"b\\c\nd\te\u0001"""")
  }

  @Test
  fun unicodeAndControlCharactersRoundTrip() {
    val reason = "bullet \u2022 é emoji \uD83D\uDE00 control \u0002 nul \u0000 cr \r"
    val result = CaptureResult(DENSITY, CONDITIONS, listOf(unverifiedWithReason(reason)))

    assertThat(CaptureJson.read(CaptureJson.write(result))).isEqualTo(result)
  }

  @Test
  fun unicodeEscapesAreRead() {
    val json =
      CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(unverifiedWithReason("X"))))
        .replace(""""reason":"X"""", """"reason":"\u00e9\/\uD83D\uDE00"""")

    val aspect = CaptureJson.read(json).aspects.single() as UnverifiedAspect

    assertThat(aspect.reason).isEqualTo("é/\uD83D\uDE00")
  }

  @Test
  fun malformedJsonIsRejected() {
    for (bad in listOf("", "{", "[1,", "\"open", "{\"a\" 1}", "{'a':1}", "{} x")) {
      val e = assertThrows(bad, IllegalArgumentException::class.java) { CaptureJson.read(bad) }
      assertThat(e).hasMessageThat().startsWith("Malformed capture JSON")
    }
  }

  @Test
  fun nonObjectRootIsRejected() {
    for (bad in listOf("[1]", "tru", "\"text\"", "null")) {
      assertThrows(bad, IllegalArgumentException::class.java) { CaptureJson.read(bad) }
    }
  }

  @Test
  fun fieldsOfTheWrongTypeAreRejected() {
    val json =
      CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(text, collapsedLabel), nodes))
    val broken =
      listOf(
        json.replace(""""lineCount":2""", """"lineCount":"2""""),
        json.replace(""""lineCount":2""", """"lineCount":2.5"""),
        json.replace(""""lineCount":2""", """"lineCount":two"""),
        json.replace(""""alignedRight":false""", """"alignedRight":"false""""),
        json.replace(""""alignedRight":false""", """"alignedRight":fals"""),
        json.replace(""""text":"Email"""", """"text":5"""),
        json.replace(""""text":"Email"""", """"text":null"""),
        json.replace(""""bounds":[0.0,0.0,400.0,800.0]""", """"bounds":[0.0,0.0,400.0]"""),
        json.replace(""""provenance":"view 0/4",""", ""),
      )

    for (bad in broken) {
      assertThat(bad).isNotEqualTo(json)
      assertThrows(bad, IllegalArgumentException::class.java) { CaptureJson.read(bad) }
    }
  }

  @Test
  fun numbersOutsideTheJsonGrammarAreRejected() {
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(text)))

    for (number in listOf("NaN", "Infinity", "0x1p3", "1f", "01", "1e999", "\"20.5\"")) {
      val bad = json.replace(""""firstBaseline":20.5""", """"firstBaseline":$number""")

      assertThat(bad).isNotEqualTo(json)
      assertThrows(bad, IllegalArgumentException::class.java) { CaptureJson.read(bad) }
    }
  }

  @Test
  fun contentDescriptionIsWrittenAsItIs() {
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(description)))

    assertThat(json).contains(""""kind":"contentDescription"""")
    assertThat(json).contains(""""description":"Add to favorites"""")
  }

  @Test
  fun imageFingerprintIsWrittenAsHex() {
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(image)))

    assertThat(json).contains(""""kind":"image"""")
    assertThat(json).contains(""""fingerprint":"${image.fingerprint.hex}"""")
  }

  @Test
  fun imageSourceRoundTrips() {
    val named = image.copy(source = "matches @drawable/ic_star|@drawable/ic_star_alias (tinted)")
    val result =
      CaptureResult(DENSITY, CONDITIONS, listOf(named, image.copy(source = "url:https://a/b.png")))

    val json = CaptureJson.write(result)

    assertThat(json).contains(""""source":"url:https://a/b.png"""")
    assertThat(CaptureJson.read(json)).isEqualTo(result)
  }

  @Test
  fun unknownImageSourceIsNotWritten() {
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(image)))

    assertThat(json).doesNotContain("source")
    assertThat(CaptureJson.read(json)).isEqualTo(CaptureResult(DENSITY, CONDITIONS, listOf(image)))
  }

  @Test
  fun drawableIsWrittenWithItsOwnKind() {
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(drawable)))

    assertThat(json).contains(""""kind":"drawable"""")
    assertThat(json).contains(""""fingerprint":"${drawable.fingerprint.hex}"""")
  }

  @Test
  fun malformedImageFingerprintIsRejected() {
    val json =
      """{"version":${CaptureJson.FORMAT_VERSION},"density":2.0,""" +
        CONDITIONS_JSON +
        """"windows":[],"nodes":[],""" +
        """"aspects":[{"kind":"image","node":"0",""" +
        """"bounds":[0,0,1,1],"provenance":"p","fingerprint":"ff"}]}"""

    val thrown = assertThrows(IllegalArgumentException::class.java) { CaptureJson.read(json) }
    assertThat(thrown).hasMessageThat().contains("fingerprint")
  }

  @Test
  fun unknownAspectKindCannotBeWritten() {
    val custom =
      object : Aspect {
        override val nodeId = NodeId("x")
        override val bounds = rect
        @ReportOnly override val provenance = "p"

        override fun moved(dx: Float, dy: Float) = this
      }

    assertThrows(IllegalArgumentException::class.java) {
      CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(custom)))
    }
  }

  @Test
  fun unknownAspectKindCannotBeRead() {
    val json =
      """{"version":${CaptureJson.FORMAT_VERSION},"density":2.0,""" +
        CONDITIONS_JSON +
        """"windows":[],"nodes":[],""" +
        """"aspects":[{"kind":"sparkle","node":"0",""" +
        """"bounds":[0,0,1,1],"provenance":"p"}]}"""

    val thrown = assertThrows(IllegalArgumentException::class.java) { CaptureJson.read(json) }
    assertThat(thrown).hasMessageThat().contains("sparkle")
  }

  @Test
  fun otherFormatVersionIsRejected() {
    for (version in listOf(CaptureJson.FORMAT_VERSION - 1, CaptureJson.FORMAT_VERSION + 1)) {
      assertThrows(IllegalArgumentException::class.java) {
        CaptureJson.read(
          """{"version":$version,"density":2.0,""" +
            CONDITIONS_JSON +
            """"windows":[],"nodes":[],"aspects":[]}"""
        )
      }
    }
  }

  @Test
  fun conditionsRoundTrip() {
    val conditions =
      listOf(
        CONDITIONS,
        CONDITIONS.copy(screenWidthDp = 411, screenHeightDp = 731),
        CONDITIONS.copy(fontScale = 1.3f),
        CONDITIONS.copy(layoutDirection = CaptureConditions.LayoutDirection.RTL),
        CONDITIONS.copy(night = true),
        CONDITIONS.copy(windowsAtRequestedSize = true),
        CONDITIONS.copy(strict = true),
        CONDITIONS.copy(timeZone = "Asia/Seoul, ICU America/Los_Angeles"),
        CONDITIONS.copy(locales = "ko-KR,en-US, default en-US"),
        CONDITIONS.copy(timeZone = null, locales = null),
      )
    for (condition in conditions) {
      val result = CaptureResult(DENSITY, condition, listOf(hint))

      assertThat(CaptureJson.read(CaptureJson.write(result)).conditions).isEqualTo(condition)
    }
  }

  @Test
  fun missingOrBadConditionsAreRejected() {
    val json = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(hint)))
    val broken =
      listOf(
        json.replace(CONDITIONS_JSON, ""),
        json.replace(""""night":false""", """"night":"no""""),
        json.replace(""","windowsAtRequestedSize":false""", ""),
        json.replace(""","strict":false""", ""),
        json.replace(""""timeZone":"UTC"""", """"timeZone":1"""),
        json.replace(""""locales":"en-US"""", """"locales":true"""),
        json.replace(""""layoutDirection":"LTR"""", """"layoutDirection":"UP""""),
        json.replace(""""fontScale":1.0,""", ""),
        json.replace(""""screenWidthDp":400""", """"screenWidthDp":0"""),
      )

    for (bad in broken) {
      assertThat(bad).isNotEqualTo(json)
      assertThrows(bad, IllegalArgumentException::class.java) { CaptureJson.read(bad) }
    }
  }

  @Test
  fun densityRoundTrips() {
    for (density in listOf(1f, 1.5f, 2.625f, 3f)) {
      val result = CaptureResult(density, CONDITIONS, listOf(hint))

      assertThat(CaptureJson.read(CaptureJson.write(result)).density).isEqualTo(density)
    }
  }

  @Test
  fun roundTripsAccessibilitySnapshotWithEveryField() {
    val node =
      A11yNode(
        nodeId = NodeId("0/1"),
        bounds = rect,
        provenance = "view 0/1",
        compose = true,
        hidden = true,
        mergesDescendants = true,
        screenReaderFocusable = true,
        virtualChildren = true,
        text = "Hello",
        contentDescription = "Greeting",
        hintText = "Enter text",
        showingHintText = true,
        labeledByText = "Label",
        error = "Error message",
        contentInvalid = true,
        className = "android.widget.EditText",
        roleDescription = "Custom role",
        composeRole = ComposeRole.BUTTON,
        checkable = true,
        checked = true,
        partial = true,
        selected = true,
        checkedFromSelected = true,
        enabled = false,
        clickable = true,
        longClickable = true,
        focusable = true,
        editable = true,
        scrollable = true,
        password = true,
        heading = true,
        liveRegion = LiveRegion.POLITE,
        actions =
          listOf(
            A11yAction(A11yAction.Kind.CLICK, "Click me"),
            A11yAction(A11yAction.Kind.LONG_CLICK, null),
            A11yAction(A11yAction.Kind.CUSTOM, "Custom action"),
          ),
      )
    val snapshot = AccessibilitySnapshot(listOf(node))
    val result =
      CaptureResult(
        density = DENSITY,
        conditions = CONDITIONS,
        state = ScreenState(aspects = listOf(hint), accessibility = snapshot),
      )

    val read = CaptureJson.read(CaptureJson.write(result))
    assertThat(read.state.accessibility).isEqualTo(snapshot)
  }

  @Test
  fun writesOnlyNonDefaultAccessibilityKeys() {
    val node =
      A11yNode(nodeId = NodeId("0/1"), bounds = PxRect(0f, 0f, 10f, 10f), provenance = "view 0/1")
    val snapshot = AccessibilitySnapshot(listOf(node))
    val result =
      CaptureResult(
        density = DENSITY,
        conditions = CONDITIONS,
        state = ScreenState(aspects = emptyList(), accessibility = snapshot),
      )

    val json = CaptureJson.write(result)
    assertThat(json)
      .contains(
        """"accessibility":{"nodes":[{"node":"0/1","bounds":[0.0,0.0,10.0,10.0],"provenance":"view 0/1"}]}"""
      )
  }

  @Test
  fun readsCaptureWithoutAccessibilityAsNull() {
    val result =
      CaptureResult(
        density = DENSITY,
        conditions = CONDITIONS,
        state = ScreenState(aspects = listOf(hint)),
      )
    val json = CaptureJson.write(result)
    assertThat(json).doesNotContain("accessibility")

    val read = CaptureJson.read(json)
    assertThat(read.state.accessibility).isNull()
  }

  @Test
  fun captureWithoutSnapshotWritesNoNewKeys() {
    val result =
      CaptureResult(
        density = DENSITY,
        conditions = CONDITIONS,
        state = ScreenState(aspects = listOf(hint)),
      )
    val json = CaptureJson.write(result)
    assertThat(json).doesNotContain("accessibility")
    assertThat(json).doesNotContain("selectors")
  }

  @Test
  fun roundTripsProbedStateSnapshot() {
    val a11y =
      AccessibilitySnapshot(
        listOf(
          A11yNode(nodeId = NodeId("0/1"), bounds = rect, provenance = "view 0/1", clickable = true)
        )
      )
    val selectors =
      SelectorSnapshot(
        listOf(SelectorEntry(NodeId("0/1"), "login_btn", SelectorEntry.Kind.VIEW_ID, true))
      )
    val probedState =
      ScreenState(aspects = listOf(hint), accessibility = a11y, selectors = selectors)
    val probed =
      ProbedState(
        state = probedState,
        fields = listOf(ProbedField(NodeId("0/1"), "probe", accepted = true)),
        unverified = null,
        restored = true,
      )
    val result =
      CaptureResult(
        density = DENSITY,
        conditions = CONDITIONS,
        state = ScreenState(aspects = listOf(hint)),
        probed = probed,
      )

    val read = CaptureJson.read(CaptureJson.write(result))
    assertThat(read.probed?.state?.accessibility).isEqualTo(a11y)
    assertThat(read.probed?.state?.selectors).isEqualTo(selectors)
  }

  @Test
  fun roundTripsSelectorSnapshot() {
    val selectors =
      SelectorSnapshot(
        listOf(
          SelectorEntry(NodeId("0/1"), "login_btn", SelectorEntry.Kind.VIEW_ID, true),
          SelectorEntry(NodeId("0/2"), "user_tag", SelectorEntry.Kind.TEST_TAG, false),
        )
      )
    val result =
      CaptureResult(
        density = DENSITY,
        conditions = CONDITIONS,
        state = ScreenState(aspects = listOf(hint), selectors = selectors),
      )

    val read = CaptureJson.read(CaptureJson.write(result))
    assertThat(read.state.selectors).isEqualTo(selectors)
  }

  @Test
  fun rejectsUnknownLiveRegionName() {
    val node =
      A11yNode(
        nodeId = NodeId("0/1"),
        bounds = rect,
        provenance = "p",
        liveRegion = LiveRegion.POLITE,
      )
    val json =
      CaptureJson.write(
        CaptureResult(
          density = DENSITY,
          conditions = CONDITIONS,
          state =
            ScreenState(aspects = listOf(hint), accessibility = AccessibilitySnapshot(listOf(node))),
        )
      )
    val bad = json.replace(""""live":"POLITE"""", """"live":"UNKNOWN"""")
    assertThrows(IllegalArgumentException::class.java) { CaptureJson.read(bad) }
  }

  @Test
  fun rejectsAccessibilityActionsThatAreNotAnArray() {
    val node = A11yNode(nodeId = NodeId("0/1"), bounds = rect, provenance = "p")
    val json =
      CaptureJson.write(
        CaptureResult(
          density = DENSITY,
          conditions = CONDITIONS,
          state =
            ScreenState(aspects = listOf(hint), accessibility = AccessibilitySnapshot(listOf(node))),
        )
      )
    val bad = json.replace(""""provenance":"p"""", """"provenance":"p","actions":"click"""")
    assertThat(bad).contains(""""actions":"click"""")
    assertThrows(IllegalArgumentException::class.java) { CaptureJson.read(bad) }
  }

  @Test
  fun roundTripsDrawablePerimeterFingerprintAndOmitsWhenNull() {
    val withPerimeter =
      drawable.copy(perimeterFingerprint = PerimeterFingerprint("ff00".repeat(24)))
    val withResult = CaptureResult(DENSITY, CONDITIONS, listOf(withPerimeter))
    val withJson = CaptureJson.write(withResult)

    assertThat(withJson).contains(""""perimeterFingerprint":"${"ff00".repeat(24)}"""")
    assertThat(CaptureJson.read(withJson)).isEqualTo(withResult)

    val withoutResult = CaptureResult(DENSITY, CONDITIONS, listOf(drawable))
    val withoutJson = CaptureJson.write(withoutResult)
    assertThat(withoutJson).doesNotContain("perimeterFingerprint")
    assertThat(CaptureJson.read(withoutJson)).isEqualTo(withoutResult)

    val badHex = withJson.replace("ff00".repeat(24), "bad")
    assertThrows(IllegalArgumentException::class.java) { CaptureJson.read(badHex) }
  }

  @Test
  fun roundTripsDrawableAlternativesAndOmitsWhenEmpty() {
    val bg =
      DrawableAspect(
        NodeId("c/1"),
        rect,
        "compose c/1 bg",
        ImageFingerprint("f00f".repeat(36)),
        opacity = 1f,
        perimeterFingerprint = PerimeterFingerprint("f00f".repeat(24)),
      )
    val border =
      DrawableAspect(
        NodeId("c/1"),
        rect,
        "compose c/1 border",
        ImageFingerprint("ff00".repeat(36)),
        opacity = 1f,
        perimeterFingerprint = PerimeterFingerprint("ff00".repeat(24)),
      )
    val composite =
      DrawableAspect(
        NodeId("c/1"),
        rect,
        "compose c/1 composite",
        ImageFingerprint("f00f".repeat(36)),
        opacity = 1f,
        perimeterFingerprint = PerimeterFingerprint("ff00".repeat(24)),
      )
    val alt = DrawableAlternative(listOf(1, 2), composite)
    val stateWithAlt =
      ScreenState(aspects = listOf(hint, bg, border), drawableAlternatives = listOf(alt))
    val result =
      CaptureResult(
        DENSITY,
        CONDITIONS,
        stateWithAlt,
        probed = ProbedState(stateWithAlt, emptyList(), unverified = null, restored = true),
      )
    val json = CaptureJson.write(result)

    assertThat(json).contains(""""drawableAlternatives":[""")
    assertThat(CaptureJson.read(json)).isEqualTo(result)

    val emptyResult = CaptureResult(DENSITY, CONDITIONS, listOf(hint, bg, border))
    assertThat(CaptureJson.write(emptyResult)).doesNotContain("drawableAlternatives")
  }

  @Test
  fun rejectsMalformedDrawableAlternatives() {
    val bg =
      DrawableAspect(NodeId("c/1"), rect, "compose c/1 bg", ImageFingerprint("f00f".repeat(36)))
    val border =
      DrawableAspect(NodeId("c/1"), rect, "compose c/1 border", ImageFingerprint("ff00".repeat(36)))
    val alt = DrawableAlternative(listOf(1, 2), bg)
    val validJson =
      CaptureJson.write(
        CaptureResult(
          DENSITY,
          CONDITIONS,
          ScreenState(aspects = listOf(hint, bg, border), drawableAlternatives = listOf(alt)),
        )
      )

    val broken =
      listOf(
        // Out-of-bounds index
        validJson.replace(""""members":[1,2]""", """"members":[1,99]"""),
        // Negative index
        validJson.replace(""""members":[1,2]""", """"members":[-1,2]"""),
        // Index 0 points to HintAspect, not DrawableAspect
        validJson.replace(""""members":[1,2]""", """"members":[0,2]"""),
        // Fewer than 2 members
        validJson.replace(""""members":[1,2]""", """"members":[1]"""),
        validJson.replace(""""members":[1,2]""", """"members":[]"""),
        // Duplicate member indices
        validJson.replace(""""members":[1,2]""", """"members":[1,1]"""),
        // Non-integer member index
        validJson.replace(""""members":[1,2]""", """"members":[1,2.5]"""),
        validJson.replace(""""members":[1,2]""", """"members":["1","2"]"""),
        // Composite is not a drawable aspect
        validJson.replace(""""composite":{"kind":"drawable"""", """"composite":{"kind":"image""""),
      )
    for (bad in broken) {
      assertThat(bad).isNotEqualTo(validJson)
      assertThrows(bad, IllegalArgumentException::class.java) { CaptureJson.read(bad) }
    }

    // Overlapping alternatives sharing a member index are rejected.
    val extra = border.copy(nodeId = NodeId("c/2"))
    assertThrows(IllegalArgumentException::class.java) {
      ScreenState(
        aspects = listOf(hint, bg, border, extra),
        drawableAlternatives =
          listOf(DrawableAlternative(listOf(1, 2), bg), DrawableAlternative(listOf(2, 3), border)),
      )
    }
  }

  @Test
  fun roundTripsSemanticsSelectedAndClearingFields() {
    val selectedTrue =
      SemanticsAspect(
        NodeId("c/20"),
        rect,
        "compose c/20",
        selected = true,
        mergesDescendants = true,
      )
    val selectedFalse = SemanticsAspect(NodeId("c/21"), rect, "compose c/21", selected = false)
    val clearing = SemanticsAspect(NodeId("c/22"), rect, "compose c/22", isClearingSemantics = true)
    val plain = SemanticsAspect(NodeId("c/23"), rect, "compose c/23", role = "Button")
    val result =
      CaptureResult(DENSITY, CONDITIONS, listOf(selectedTrue, selectedFalse, clearing, plain))
    val json = CaptureJson.write(result)

    assertThat(CaptureJson.read(json)).isEqualTo(result)
    assertThat(json).contains(""""selected":true""")
    assertThat(json).contains(""""selected":false""")
    assertThat(json).contains(""""isClearingSemantics":true""")
    // Only non-null selected (2 of 4) and true isClearingSemantics (1 of 4) are written.
    assertThat(json.split("\"selected\"")).hasSize(3)
    assertThat(json.split("\"isClearingSemantics\"")).hasSize(2)

    // Backward compatibility: older JSON without selected or isClearingSemantics reads defaults.
    val legacyJson = CaptureJson.write(CaptureResult(DENSITY, CONDITIONS, listOf(plain)))
    assertThat(legacyJson).doesNotContain("selected")
    assertThat(legacyJson).doesNotContain("isClearingSemantics")
    val readPlain = CaptureJson.read(legacyJson).aspects.single() as SemanticsAspect
    assertThat(readPlain.selected).isNull()
    assertThat(readPlain.isClearingSemantics).isFalse()
  }

  private companion object {
    /** The ellipsis that the toolkits draw where they cut a line. */
    const val ELLIPSIS = "\u2026"

    const val DENSITY = 2f
    const val CONDITIONS_JSON =
      """"conditions":{"screenWidthDp":400,"screenHeightDp":800,"fontScale":1.0,""" +
        """"layoutDirection":"LTR","night":false,"windowsAtRequestedSize":false,"strict":false,""" +
        """"timeZone":"UTC","locales":"en-US"},"""
    val CONDITIONS = TestCaptureConditions.CONDITIONS.copy(timeZone = "UTC", locales = "en-US")
  }

  private fun unverifiedWithReason(reason: String) =
    UnverifiedAspect(NodeId("n"), rect, "p", reason)
}
