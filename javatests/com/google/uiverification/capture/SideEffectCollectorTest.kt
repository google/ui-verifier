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

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.Parcel
import android.os.Parcelable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.URLSpan
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ClipboardManager as ComposeClipboardManager
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.core.app.ShareCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Fact
import java.io.Serializable
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * Checks the side-effect facts that [SideEffectCollector] records from started intents, activity
 * results, toasts, the clipboard, and network connections.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class SideEffectCollectorTest {

  @Before
  fun setUp() {
    ShadowToast.reset()
    val context = Robolectric.buildActivity(ComponentActivity::class.java).get()
    val shadowActivity = shadowOf(context)
    while (shadowActivity.nextStartedActivity != null) {
      // Drain global started-activity queue.
    }
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.clearPrimaryClip()
  }

  /** Case 1: Explicit Activity navigation with primitives, Strings, StringArrays, IntArrays. */
  @Test
  fun explicitActivityNavigation_normalizesKeyOrderAndArraysAndDetectsMutants() {
    val legacyActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    legacyActivity.startActivity(
      Intent(legacyActivity, DetailActivity::class.java).apply {
        putExtra("page_id", 42)
        putExtra("title", "Rome")
        putExtra("tags", arrayOf("history", "italy"))
        putExtra("ids", intArrayOf(1, 2, 3))
      }
    )
    val legacyFacts = collectFrom(legacyActivity)

    val migratedActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    migratedActivity.startActivity(
      Intent(migratedActivity, DetailActivity::class.java).apply {
        putExtra("ids", intArrayOf(1, 2, 3))
        putExtra("title", "Rome")
        putExtra("page_id", 42)
        putExtra("tags", arrayOf("history", "italy"))
      }
    )
    val migratedFacts = collectFrom(migratedActivity)

    assertThat(migratedFacts).isEqualTo(legacyFacts)

    // Mutant 1a: wrong int extra
    val mutant1a = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    mutant1a.startActivity(
      Intent(mutant1a, DetailActivity::class.java).apply {
        putExtra("page_id", 43)
        putExtra("title", "Rome")
        putExtra("tags", arrayOf("history", "italy"))
        putExtra("ids", intArrayOf(1, 2, 3))
      }
    )
    assertThat(collectFrom(mutant1a)).isNotEqualTo(legacyFacts)

    // Mutant 1b: missing extra
    val mutant1b = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    mutant1b.startActivity(
      Intent(mutant1b, DetailActivity::class.java).apply {
        putExtra("page_id", 42)
        putExtra("title", "Rome")
        putExtra("ids", intArrayOf(1, 2, 3))
      }
    )
    assertThat(collectFrom(mutant1b)).isNotEqualTo(legacyFacts)

    // Mutant 1c: wrong target Activity
    val mutant1c = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    mutant1c.startActivity(
      Intent(mutant1c, OtherActivity::class.java).apply {
        putExtra("page_id", 42)
        putExtra("title", "Rome")
        putExtra("tags", arrayOf("history", "italy"))
        putExtra("ids", intArrayOf(1, 2, 3))
      }
    )
    assertThat(collectFrom(mutant1c)).isNotEqualTo(legacyFacts)
  }

  /** Case 2: Custom Parcelable and Serializable in Intent extras without `toString()` override. */
  @Test
  fun customParcelableAndSerializableWithoutToString_matchByMarshalledContent() {
    val legacyActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    legacyActivity.startActivity(
      Intent(legacyActivity, DetailActivity::class.java).apply {
        putExtra("serializable_arg", SerializablePageArg(42, "Rome"))
        putExtra("parcelable_arg", ParcelablePageArg(42, "Rome"))
      }
    )
    val legacyFacts = collectFrom(legacyActivity)

    val migratedActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    migratedActivity.startActivity(
      Intent(migratedActivity, DetailActivity::class.java).apply {
        putExtra("serializable_arg", SerializablePageArg(42, "Rome"))
        putExtra("parcelable_arg", ParcelablePageArg(42, "Rome"))
      }
    )
    val migratedFacts = collectFrom(migratedActivity)

    assertThat(migratedFacts).isEqualTo(legacyFacts)

    // Mutant 2a: wrong Serializable field
    val mutant2a = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    mutant2a.startActivity(
      Intent(mutant2a, DetailActivity::class.java).apply {
        putExtra("serializable_arg", SerializablePageArg(43, "Rome"))
        putExtra("parcelable_arg", ParcelablePageArg(42, "Rome"))
      }
    )
    assertThat(collectFrom(mutant2a)).isNotEqualTo(legacyFacts)

    // Mutant 2b: wrong Parcelable field
    val mutant2b = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    mutant2b.startActivity(
      Intent(mutant2b, DetailActivity::class.java).apply {
        putExtra("serializable_arg", SerializablePageArg(42, "Rome"))
        putExtra("parcelable_arg", ParcelablePageArg(42, "Milan"))
      }
    )
    assertThat(collectFrom(mutant2b)).isNotEqualTo(legacyFacts)
  }

  /**
   * Case 2b: arguments whose `toString()` holds an identity hash inside a longer text: one that
   * appends its fields to `Object.toString()` (`TaggedPageArg@1a2b{id=42}`), and a data class
   * holding an object without its own `toString()`. The hash differs between equal objects, so they
   * are compared by content; a field the text leaves out still counts.
   */
  @Test
  fun argumentsWhoseTextHoldsAnIdentityHash_matchByMarshalledContent() {
    fun facts(title: String): List<Fact> {
      val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
      activity.startActivity(
        Intent(activity, DetailActivity::class.java).apply {
          putExtra("parcelable_arg", TaggedParcelablePageArg(42, title))
          putExtra("serializable_arg", HolderPageArg(42, SerializablePageArg(42, title)))
        }
      )
      return collectFrom(activity)
    }

    val legacyFacts = facts("Rome")

    assertThat(legacyFacts.single().value).doesNotContain("TaggedParcelablePageArg@")
    assertThat(facts("Rome")).isEqualTo(legacyFacts)
    assertThat(facts("Milan")).isNotEqualTo(legacyFacts)
  }

  /** Case 3: Nested Bundle inside Intent extras. */
  @Test
  fun nestedBundleInExtras_normalizesRecursivelyAndDetectsMutants() {
    val legacyActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    legacyActivity.startActivity(
      Intent(legacyActivity, DetailActivity::class.java).apply {
        putExtra(
          "nav_args",
          Bundle().apply {
            putString("article", "Rome")
            putInt("revision", 100)
            putBundle(
              "nested_meta",
              Bundle().apply {
                putBoolean("from_search", true)
                putSerializable("arg", SerializablePageArg(7, "Section"))
              },
            )
          },
        )
      }
    )
    val legacyFacts = collectFrom(legacyActivity)

    val migratedActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    migratedActivity.startActivity(
      Intent(migratedActivity, DetailActivity::class.java).apply {
        putExtra(
          "nav_args",
          Bundle().apply {
            putBundle(
              "nested_meta",
              Bundle().apply {
                putSerializable("arg", SerializablePageArg(7, "Section"))
                putBoolean("from_search", true)
              },
            )
            putInt("revision", 100)
            putString("article", "Rome")
          },
        )
      }
    )
    val migratedFacts = collectFrom(migratedActivity)

    assertThat(migratedFacts).isEqualTo(legacyFacts)

    // Mutant: nested boolean flipped
    val mutant = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    mutant.startActivity(
      Intent(mutant, DetailActivity::class.java).apply {
        putExtra(
          "nav_args",
          Bundle().apply {
            putString("article", "Rome")
            putInt("revision", 100)
            putBundle(
              "nested_meta",
              Bundle().apply {
                putBoolean("from_search", false)
                putSerializable("arg", SerializablePageArg(7, "Section"))
              },
            )
          },
        )
      }
    )
    assertThat(collectFrom(mutant)).isNotEqualTo(legacyFacts)
  }

  /**
   * Case 4: `ShareCompat.IntentBuilder` vs `Intent.createChooser(Intent(ACTION_SEND), null)`.
   * `ShareCompat` also sets `FLAG_ACTIVITY_NEW_DOCUMENT` on the shared intent, which opens the
   * share target as a task of its own on a device, so the equivalent `createChooser` sets it too.
   */
  @Test
  fun shareChooser_shareCompatMatchesCreateChooserAndDetectsMutants() {
    val legacyActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    ShareCompat.IntentBuilder(legacyActivity)
      .setType("text/plain")
      .setText("https://example.com/articles/Rome")
      .setChooserTitle("Share article")
      .startChooser()
    val legacyFacts = collectFrom(legacyActivity)

    val migratedActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    migratedActivity.startActivity(
      Intent.createChooser(
        Intent(Intent.ACTION_SEND).apply {
          type = "text/plain"
          putExtra(Intent.EXTRA_TEXT, "https://example.com/articles/Rome")
          addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
        },
        null,
      )
    )
    val migratedFacts = collectFrom(migratedActivity)

    assertThat(migratedFacts).isEqualTo(legacyFacts)

    // Mutant: the shared intent without the flag
    val noFlag = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    noFlag.startActivity(
      Intent.createChooser(
        Intent(Intent.ACTION_SEND).apply {
          type = "text/plain"
          putExtra(Intent.EXTRA_TEXT, "https://example.com/articles/Rome")
        },
        null,
      )
    )
    assertThat(collectFrom(noFlag)).isNotEqualTo(legacyFacts)

    // Mutant: wrong shared text
    val mutant = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    mutant.startActivity(
      Intent.createChooser(
        Intent(Intent.ACTION_SEND).apply {
          type = "text/plain"
          putExtra(Intent.EXTRA_TEXT, "https://example.com/articles/Paris")
        },
        null,
      )
    )
    assertThat(collectFrom(mutant)).isNotEqualTo(legacyFacts)
  }

  /** Case 5: Implicit `ACTION_VIEW` URI Intent from View `URLSpan.onClick` vs `LocalUriHandler`. */
  @Test
  fun implicitActionView_urlSpanMatchesLocalUriHandlerAndDetectsMutants() {
    val url = "https://example.com/articles/Rome"

    val legacyActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val textView = TextView(legacyActivity)
    val spannable = SpannableString("Read more about Rome")
    val urlSpan = URLSpan(url)
    spannable.setSpan(urlSpan, 16, 20, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    textView.text = spannable
    legacyActivity.setContentView(textView)
    urlSpan.onClick(textView)
    val legacyFacts = collectFrom(legacyActivity)

    val migratedActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    var uriHandlerRef: UriHandler? = null
    setCompose(migratedActivity) { uriHandlerRef = LocalUriHandler.current }
    val uriHandler =
      checkNotNull(uriHandlerRef) { "LocalUriHandler was not set during composition" }
    uriHandler.openUri(url)
    val migratedFacts = collectFrom(migratedActivity)

    assertThat(migratedFacts).isEqualTo(legacyFacts)

    // Mutant: wrong URL
    val mutantActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    var mutantUriHandler: UriHandler? = null
    setCompose(mutantActivity) { mutantUriHandler = LocalUriHandler.current }
    val resolvedMutantUriHandler =
      checkNotNull(mutantUriHandler) { "LocalUriHandler was not set during composition" }
    resolvedMutantUriHandler.openUri("https://example.com/articles/Athens")
    assertThat(collectFrom(mutantActivity)).isNotEqualTo(legacyFacts)
  }

  /** Case 6: `Activity.setResult(RESULT_OK, data)` + `activity.finish()`. */
  @Test
  fun activityResultAndFinish_matchesAndDetectsMutants() {
    val legacyActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    legacyActivity.setResult(Activity.RESULT_OK, Intent().apply { putExtra("selected_lang", "en") })
    legacyActivity.finish()
    val legacyFacts = collectFrom(legacyActivity)

    val migratedActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    migratedActivity.setResult(
      Activity.RESULT_OK,
      Intent().apply { putExtra("selected_lang", "en") },
    )
    migratedActivity.finish()
    val migratedFacts = collectFrom(migratedActivity)

    assertThat(migratedFacts).isEqualTo(legacyFacts)

    // Mutant 6a: finish() without setResult
    val mutant6a = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    mutant6a.finish()
    assertThat(collectFrom(mutant6a)).isNotEqualTo(legacyFacts)

    // Mutant 6b: wrong result extra
    val mutant6b = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    mutant6b.setResult(Activity.RESULT_OK, Intent().apply { putExtra("selected_lang", "fr") })
    mutant6b.finish()
    assertThat(collectFrom(mutant6b)).isNotEqualTo(legacyFacts)
  }

  /**
   * Case 7: `Toast` & `ClipboardManager` vs `LocalClipboardManager.setText`; neither the clip label
   * nor a toast's duration (`LENGTH_SHORT` vs `LENGTH_LONG`) is recorded.
   */
  @Test
  fun toastAndClipboard_ignoresClipLabelAndToastDuration_andDetectsMutants() {
    val legacyActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val legacyClipboard =
      legacyActivity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    legacyClipboard.setPrimaryClip(
      ClipData.newPlainText("Article Link", "https://example.com/articles/Rome")
    )
    Toast.makeText(legacyActivity, "Link copied", Toast.LENGTH_SHORT).show()
    val legacyFacts = collectFrom(legacyActivity)

    val migratedActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    @Suppress("DEPRECATION") var composeClipboard: ComposeClipboardManager? = null
    setCompose(migratedActivity) {
      @Suppress("DEPRECATION")
      composeClipboard = LocalClipboardManager.current
    }
    val clipboard = checkNotNull(composeClipboard)
    clipboard.setText(AnnotatedString("https://example.com/articles/Rome"))
    Toast.makeText(migratedActivity, "Link copied", Toast.LENGTH_LONG).show()
    val migratedFacts = collectFrom(migratedActivity)

    assertThat(migratedFacts).isEqualTo(legacyFacts)

    // Mutant 7a: wrong clipboard text
    clipboard.setText(AnnotatedString("https://example.com/articles/Wrong"))
    Toast.makeText(migratedActivity, "Link copied", Toast.LENGTH_SHORT).show()
    assertThat(collectFrom(migratedActivity)).isNotEqualTo(legacyFacts)

    // Mutant 7b: missing Toast
    clipboard.setText(AnnotatedString("https://example.com/articles/Rome"))
    assertThat(collectFrom(migratedActivity)).isNotEqualTo(legacyFacts)

    // Mutant 7c: another toast shown before the same one
    clipboard.setText(AnnotatedString("https://example.com/articles/Rome"))
    Toast.makeText(migratedActivity, "Copying", Toast.LENGTH_SHORT).show()
    Toast.makeText(migratedActivity, "Link copied", Toast.LENGTH_SHORT).show()
    assertThat(collectFrom(migratedActivity)).isNotEqualTo(legacyFacts)
  }

  /**
   * Case 7b: [SideEffectCollector.ClipboardDrain] records clipboard writes per step without wiping
   * the live clipboard, so a later step can still read/paste the copied text while emitting no
   * duplicate clipboard fact unless the clipboard is written again.
   */
  @Test
  fun clipboardDrain_preservesLiveClipboardAcrossStepsWithoutStaleFacts() {
    val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    SideEffectCollector.ClipboardDrain(activity).use { drain ->
      val source =
        object : SideEffectSource {
          override fun drainClipboard(): List<String> = drain.drain()

          override val context: Context
            get() = activity
        }

      clipboard.setPrimaryClip(ClipData.newPlainText("Code", "INVITE-42"))
      assertThat(SideEffectCollector.collect(source))
        .containsExactly(Fact(SideEffectCollector.CLIPBOARD, "INVITE-42"))

      // Step 2 reads/pastes from the live clipboard without writing to it.
      val pasted = clipboard.primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString()
      assertThat(pasted).isEqualTo("INVITE-42")
      assertThat(SideEffectCollector.collect(source)).isEmpty()
    }
  }

  /**
   * Case 7c: Kotlin interface delegation (`object : SideEffectSource by delegate`) forwards [close]
   * so an underlying [SideEffectCollector.ClipboardDrain] unregisters its clipboard listener.
   */
  @Test
  fun delegatingSideEffectSource_closesUnderlyingClipboardDrain() {
    val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val drain = SideEffectCollector.ClipboardDrain(activity)
    var closed = false
    val underlying =
      object : SideEffectSource {
        override fun drainClipboard(): List<String> = drain.drain()

        override val context: Context
          get() = activity

        override fun close() {
          closed = true
          drain.close()
        }
      }
    val wrapped: SideEffectSource = object : SideEffectSource by underlying {}
    try {
      clipboard.setPrimaryClip(ClipData.newPlainText("Step 1", "before-close"))
      assertThat(wrapped.drainClipboard()).containsExactly("before-close")

      wrapped.close()

      assertThat(closed).isTrue()
      clipboard.setPrimaryClip(ClipData.newPlainText("Step 2", "after-close"))
      assertThat(wrapped.drainClipboard()).isEmpty()
    } finally {
      drain.close()
    }
  }

  /** Case 8: every field that the app puts into an intent is recorded. */
  @Test
  fun intentRecord_recordsFlagsPackageComponentSelectorAndClipDataUris() {
    val base = intentFact { data = Uri.parse("https://example.com/a") }

    val flags = intentFact {
      data = Uri.parse("https://example.com/a")
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val pkg = intentFact {
      data = Uri.parse("https://example.com/a")
      setPackage("com.example.browser")
    }
    val component = intentFact {
      data = Uri.parse("https://example.com/a")
      setClassName("com.example.browser", "com.example.browser.Main")
    }
    val selector = intentFact {
      data = Uri.parse("https://example.com/a")
      this.selector = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
    }
    val clip = intentFact {
      data = Uri.parse("https://example.com/a")
      clipData = ClipData.newRawUri("", Uri.parse("content://com.example/photo/1"))
    }

    assertThat(base)
      .isEqualTo("Intent(action=android.intent.action.VIEW, data=https://example.com/a)")
    assertThat(flags).contains("flags=0x10000000")
    assertThat(pkg).contains("package=com.example.browser")
    assertThat(component).contains("component=com.example.browser/com.example.browser.Main")
    assertThat(selector)
      .contains(
        "selector=Intent(action=android.intent.action.MAIN, " +
          "categories=[android.intent.category.APP_BROWSER])"
      )
    assertThat(clip).contains("clipData=[content://com.example/photo/1]")
    assertThat(setOf(base, flags, pkg, component, selector, clip)).hasSize(6)
  }

  /** Case 9: `EXTRA_TITLE` is ignored on the chooser wrapper only. */
  @Test
  fun extraTitle_isIgnoredOnlyOnTheChooserWrapper() {
    fun createDocument(title: String) = intentFact {
      action = Intent.ACTION_CREATE_DOCUMENT
      type = "application/pdf"
      putExtra(Intent.EXTRA_TITLE, title)
    }
    fun chooser(chooserTitle: String?, sendTitle: String?): String {
      val send =
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Rome")
      if (sendTitle != null) send.putExtra(Intent.EXTRA_TITLE, sendTitle)
      val facts =
        SideEffectCollector.collect(
          startedIntents = listOf(Intent.createChooser(send, chooserTitle))
        )
      return facts.single().value
    }

    // The file name of a new document is the app's data.
    assertThat(createDocument("report.pdf")).isNotEqualTo(createDocument("notes.pdf"))
    assertThat(createDocument("report.pdf"))
      .contains("android.intent.extra.TITLE=string:report.pdf")
    // The chooser's own title is not.
    assertThat(chooser("Share article", null)).isEqualTo(chooser(null, null))
    // A title inside the shared intent is.
    assertThat(chooser(null, "Rome")).isNotEqualTo(chooser(null, "Milan"))
  }

  @Test
  fun connections_becomeOneSortedFactPerDestination() {
    val source =
      object : SideEffectSource {
        override fun drainConnections() =
          listOf("b.example.invalid:443", "a.example.invalid:80", "b.example.invalid:443")
      }

    assertThat(SideEffectCollector.collect(source))
      .containsExactly(
        Fact(SideEffectCollector.CONNECTION, "a.example.invalid:80"),
        Fact(SideEffectCollector.CONNECTION, "b.example.invalid:443"),
      )
      .inOrder()
  }

  private fun intentFact(build: Intent.() -> Unit): String {
    val intent = Intent(Intent.ACTION_VIEW).apply(build)
    val fact = SideEffectCollector.collect(startedIntents = listOf(intent)).single()
    assertThat(fact.kind).isEqualTo(SideEffectCollector.INTENT)
    return fact.value
  }

  private fun collectFrom(activity: Activity): List<Fact> {
    val shadowActivity = shadowOf(activity)
    val source =
      object : SideEffectSource {
        override fun drainStartedIntents(): List<Intent> {
          val intents = ArrayList<Intent>()
          while (true) {
            val next = shadowActivity.nextStartedActivity ?: break
            intents.add(next)
          }
          return intents
        }

        override val isFinishing: Boolean
          get() = activity.isFinishing

        override val resultCode: Int
          get() = shadowActivity.resultCode

        override val resultIntent: Intent?
          get() = shadowActivity.resultIntent

        // Every toast shown since the last drain, in order. `ShadowToast` reads the text of the
        // latest toast only, so each recorded toast is made the latest in turn.
        override fun drainToasts(): List<String> {
          val shown = shadowOf(activity.application).shownToasts
          val toasts = ArrayList(shown)
          val texts = ArrayList<String>()
          for (toast in toasts) {
            shown.clear()
            shown.add(toast)
            ShadowToast.getTextOfLatestToast()?.let { texts.add(it) }
          }
          shown.clear()
          return texts
        }

        override val context: Context
          get() = activity
      }
    return SideEffectCollector.collect(source)
  }

  private fun setCompose(activity: ComponentActivity, content: @Composable () -> Unit) {
    val composeView = ComposeView(activity).apply { setContent(content) }
    activity.setContentView(composeView)
    shadowOf(Looper.getMainLooper()).idle()
  }

  /** Target activity for explicit navigation tests. */
  class DetailActivity : Activity()

  /** Alternate target activity for navigation mutant tests. */
  class OtherActivity : Activity()

  /** A `Serializable` navigation argument without a custom `toString()`. */
  class SerializablePageArg(val id: Int, val title: String) : Serializable

  /** Prints its id after `Object.toString()`, as `TaggedParcelablePageArg@1a2b{id=42}`. */
  class TaggedParcelablePageArg(val id: Int, val title: String) : Parcelable {
    override fun toString(): String = super.toString() + "{id=$id}"

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
      dest.writeInt(id)
      dest.writeString(title)
    }

    companion object CREATOR : Parcelable.Creator<TaggedParcelablePageArg> {
      override fun createFromParcel(source: Parcel): TaggedParcelablePageArg =
        TaggedParcelablePageArg(source.readInt(), source.readString().orEmpty())

      override fun newArray(size: Int): Array<TaggedParcelablePageArg?> = arrayOfNulls(size)
    }
  }

  /** A `Serializable` data class wrapping an object whose `toString()` has an identity hash. */
  data class HolderPageArg(val id: Int, val page: SerializablePageArg) : Serializable

  /** A `Parcelable` navigation argument without a custom `toString()`. */
  class ParcelablePageArg(val id: Int, val title: String) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
      dest.writeInt(id)
      dest.writeString(title)
    }

    companion object CREATOR : Parcelable.Creator<ParcelablePageArg> {
      override fun createFromParcel(source: Parcel): ParcelablePageArg =
        ParcelablePageArg(source.readInt(), source.readString().orEmpty())

      override fun newArray(size: Int): Array<ParcelablePageArg?> = arrayOfNulls(size)
    }
  }
}
