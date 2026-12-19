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
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import android.provider.Browser
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.IntentRecord
import java.io.ByteArrayOutputStream
import java.io.ObjectOutputStream
import java.io.Serializable

/**
 * Supplies OS boundary observations for one trace step without tying the capture package to a
 * specific test shadow library.
 */
interface SideEffectSource : AutoCloseable {
  /** Returns and drains the `Intent`s started since the previous step. */
  fun drainStartedIntents(): List<Intent> = emptyList()

  /**
   * Whether [intent], one of the intents the last [drainStartedIntents] returned, was started for a
   * result: with `Activity.startActivityForResult` and a request code of 0 or more, which is what
   * `ActivityResultLauncher.launch` and `Fragment.startActivityForResult` call. Android then gives
   * the started activity a calling activity (`Activity.getCallingActivity`) and delivers its result
   * back to the app; with a negative request code, as `startActivity` passes, it does neither.
   *
   * The intent is the same instance that [drainStartedIntents] returned, so a source that delegates
   * to another and changes the intents in place (for example to clear a timestamp extra) keeps the
   * answer.
   */
  fun startedForResult(intent: Intent): Boolean = false

  /** Whether the host activity is finishing (`Activity.isFinishing`). */
  val isFinishing: Boolean
    get() = false

  /** The result code set on the host activity (`Activity.setResult`). */
  val resultCode: Int
    get() = Activity.RESULT_CANCELED

  /** The result data `Intent` set on the host activity (`Activity.setResult`). */
  val resultIntent: Intent?
    get() = null

  /** Returns and drains the toast messages shown since the previous step. */
  fun drainToasts(): List<String> = emptyList()

  /**
   * Returns and drains the clipboard texts copied since the previous step without clearing the live
   * system clipboard, or `null` when this source does not track clipboard changes (falling back to
   * [context]).
   */
  fun drainClipboard(): List<String>? = null

  /** The context used to inspect the system `ClipboardManager` when [drainClipboard] is `null`. */
  val context: Context?
    get() = null

  /**
   * Returns and drains the destinations (`host:port`) that the app tried to connect to since the
   * previous step, in any order and possibly repeated.
   */
  fun drainConnections(): List<String> = emptyList()

  /**
   * Releases any listeners or resources registered by this source when a scenario ends; nothing by
   * default.
   */
  override fun close() {}
}

/**
 * Extracts canonical, toolkit-neutral [Fact]s for OS boundary side effects observed during an
 * interaction step: started `Intent`s, activity finish and result data, shown toasts, copied
 * clipboard text, and the destinations of network connections.
 *
 * Equivalent View and Compose implementations often construct OS boundary objects through different
 * helpers that add toolkit-specific metadata:
 * - `ShareCompat.IntentBuilder` adds caller package/activity extras that `Intent.createChooser`
 *   does not, and callers give the chooser a title or not.
 * - `URLSpan.onClick` adds [Browser.EXTRA_APPLICATION_ID] that Compose `LocalUriHandler.openUri`
 *   does not.
 * - `LocalClipboardManager.setText` sets the `ClipDescription` label to `"plain text"`, whereas
 *   View callers pass custom labels to `ClipData.newPlainText`.
 * - `Intent` extras can hold primitive arrays (`IntArray`, `String[]`), nested `Bundle`s whose keys
 *   were inserted in different orders, or custom `Parcelable` / `Serializable` arguments whose
 *   `toString()` prints an identity hash (`Item@1a2b`, also inside a longer text such as
 *   `Item@1a2b{id=3}`).
 *
 * [SideEffectCollector] normalizes each of these so equivalent side effects produce identical
 * [Fact] lists, while any difference in what the app put into an intent ([intentRecord]), a result,
 * a toast, or copied text produces a distinct [Fact].
 */
object SideEffectCollector {

  /** Fact kind for each started activity `Intent`. */
  const val INTENT = "intent"

  /**
   * The end of the [INTENT] fact of an activity started for a result
   * ([SideEffectSource.startedForResult]).
   */
  const val FOR_RESULT = " for result"

  /** Fact kind emitted when the host activity finishes. */
  const val ACTIVITY_FINISHED = "activity.finished"

  /** Fact kind for each shown toast text. */
  const val TOAST = "toast"

  /** Fact kind for text copied to the primary clipboard. */
  const val CLIPBOARD = "clipboard"

  /** Fact kind for each destination of a network connection ([Fact.CONNECTION]). */
  const val CONNECTION = Fact.CONNECTION

  /** Extra keys that toolkit helpers add on their own, left out on every intent. */
  private val IGNORED_EXTRA_KEYS =
    setOf(
      Browser.EXTRA_APPLICATION_ID,
      "androidx.core.app.EXTRA_CALLING_PACKAGE",
      "androidx.core.app.EXTRA_CALLING_ACTIVITY",
      "android.support.v4.app.EXTRA_CALLING_PACKAGE",
      "android.support.v4.app.EXTRA_CALLING_ACTIVITY",
    )

  /**
   * Tracks primary-clipboard writes on [context] via
   * [ClipboardManager.OnPrimaryClipChangedListener] without wiping the live clipboard, so
   * copy-then-paste interaction traces preserve the copied text across steps while unrelated later
   * steps do not re-emit old clipboard contents. Call [close] when the scenario ends to unregister
   * the listener.
   */
  class ClipboardDrain(private val context: Context) : AutoCloseable {
    private val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    private val copied = ArrayList<String>()
    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
      val text = readClipboardText(context, clipboard)
      if (text != null) {
        synchronized(copied) { copied.add(text) }
      }
    }

    init {
      clipboard?.addPrimaryClipChangedListener(listener)
    }

    /** Returns and clears the clipboard texts copied since the previous drain. */
    fun drain(): List<String> =
      synchronized(copied) {
        val snapshot = ArrayList(copied)
        copied.clear()
        snapshot
      }

    override fun close() {
      clipboard?.removePrimaryClipChangedListener(listener)
    }
  }

  /** Collects and normalizes all OS boundary side-effect [Fact]s from [source]. */
  fun collect(source: SideEffectSource, clearClipboard: Boolean = false): List<Fact> {
    val startedIntents = source.drainStartedIntents()
    val drainedClipboard = source.drainClipboard()
    return collect(
      startedIntents = startedIntents,
      startedForResult = startedIntents.filter { source.startedForResult(it) },
      isFinishing = source.isFinishing,
      resultCode = source.resultCode,
      resultIntent = source.resultIntent,
      toasts = source.drainToasts(),
      clipboardTexts = drainedClipboard,
      context = if (drainedClipboard == null) source.context else null,
      clearClipboard = clearClipboard,
      connections = source.drainConnections(),
    )
  }

  /**
   * Collects and normalizes all OS boundary side-effect [Fact]s from the given inputs. The
   * [connections] become one [CONNECTION] fact per destination, sorted: the order in which an app's
   * threads connect is not part of what it does.
   *
   * An intent of [startedIntents] that is also in [startedForResult] (the same instance) was
   * started for a result ([SideEffectSource.startedForResult]); its fact ends with [FOR_RESULT].
   * The request code itself is not recorded: `ActivityResultRegistry` picks it at random.
   */
  fun collect(
    startedIntents: List<Intent> = emptyList(),
    startedForResult: List<Intent> = emptyList(),
    isFinishing: Boolean = false,
    resultCode: Int = Activity.RESULT_CANCELED,
    resultIntent: Intent? = null,
    toasts: List<String> = emptyList(),
    context: Context? = null,
    clearClipboard: Boolean = false,
    connections: List<String> = emptyList(),
    clipboardTexts: List<String>? = null,
  ): List<Fact> {
    val facts = ArrayList<Fact>()

    for (intent in startedIntents) {
      val record = intentRecord(intent).describe()
      val forResult = startedForResult.any { it === intent }
      facts.add(Fact(INTENT, if (forResult) record + FOR_RESULT else record))
    }

    if (isFinishing) {
      val data = resultIntent?.let { intentRecord(it).describe() } ?: "null"
      facts.add(Fact(ACTIVITY_FINISHED, "resultCode=$resultCode, resultData=$data"))
    }

    for (toast in toasts) {
      if (toast.isNotEmpty()) {
        facts.add(Fact(TOAST, toast))
      }
    }

    if (clipboardTexts != null) {
      for (text in clipboardTexts) {
        if (text.isNotEmpty()) {
          facts.add(Fact(CLIPBOARD, text))
        }
      }
    } else if (context != null) {
      val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
      val text = readClipboardText(context, clipboard)
      if (text != null) {
        facts.add(Fact(CLIPBOARD, text))
      }
      if (clearClipboard && clipboard?.primaryClip != null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          clipboard.clearPrimaryClip()
        } else {
          clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
        }
      }
    }

    for (destination in connections.toSortedSet()) {
      facts.add(Fact(CONNECTION, destination))
    }

    return facts
  }

  private fun readClipboardText(context: Context, clipboard: ClipboardManager?): String? {
    val clip = clipboard?.primaryClip ?: return null
    if (clip.itemCount <= 0) return null
    val items = ArrayList<String>()
    for (i in 0 until clip.itemCount) {
      val text = clip.getItemAt(i).coerceToText(context)?.toString().orEmpty()
      if (text.isNotEmpty()) items.add(text)
    }
    return if (items.isEmpty()) null else items.joinToString("\n")
  }

  /**
   * Returns what [intent] records ([IntentRecord]): its action, data, type, package, component,
   * categories, flags, extras, `ClipData` URIs, and selector.
   *
   * Extras are formatted by value: arrays, nested `Bundle`s and `Intent`s, and `Parcelable`s and
   * `Serializable`s whose `toString` holds an identity hash, by their marshalled bytes. The keys
   * that toolkit helpers add on their own are left out on every intent
   * ([Browser.EXTRA_APPLICATION_ID], the `ShareCompat` caller extras). [Intent.EXTRA_TITLE] is left
   * out only on an `ACTION_CHOOSER` intent, where it is the title of the chooser, which
   * `ShareCompat` and `Intent.createChooser` callers set differently; on any other intent it is the
   * app's data (the file name of `ACTION_CREATE_DOCUMENT`, for example) and is recorded.
   */
  fun intentRecord(intent: Intent): IntentRecord {
    val ignored =
      if (intent.action == Intent.ACTION_CHOOSER) IGNORED_EXTRA_KEYS + Intent.EXTRA_TITLE
      else IGNORED_EXTRA_KEYS
    val extras = HashMap<String, String>()
    val bundle = intent.extras
    if (bundle != null) {
      for (key in bundle.keySet()) {
        if (key in ignored) continue
        @Suppress("DEPRECATION") val value = bundle.get(key)
        extras[key] = canonicalValue(value)
      }
    }
    val clipDataUris = ArrayList<String>()
    val clip = intent.clipData
    if (clip != null) {
      for (i in 0 until clip.itemCount) {
        val uri = clip.getItemAt(i).uri ?: continue
        clipDataUris.add(uri.toString())
      }
    }
    return IntentRecord(
      action = intent.action,
      data = intent.dataString,
      type = intent.type,
      packageName = intent.`package`,
      component = intent.component?.flattenToString(),
      categories = intent.categories?.toSet() ?: emptySet(),
      flags = intent.flags,
      extras = extras,
      clipDataUris = clipDataUris,
      selector = intent.selector?.let(::intentRecord),
    )
  }

  /** Formats [bundle] with sorted keys and value-based formatting of every entry. */
  private fun canonicalBundle(bundle: Bundle): String {
    val entries = ArrayList<String>()
    for (key in bundle.keySet().sorted()) {
      @Suppress("DEPRECATION") val value = bundle.get(key)
      entries.add("$key=${canonicalValue(value)}")
    }
    return entries.joinToString(", ")
  }

  private fun canonicalValue(value: Any?): String =
    when (value) {
      null -> "null"
      is Boolean -> "bool:$value"
      is Byte -> "byte:$value"
      is Short -> "short:$value"
      is Int -> "int:$value"
      is Long -> "long:$value"
      is Float -> "float:$value"
      is Double -> "double:$value"
      is Char -> "char:$value"
      is CharSequence -> "string:${escapeValue(value.toString())}"
      is Uri -> "uri:$value"
      is Enum<*> -> "enum:${value.name}"
      is Bundle -> "{${canonicalBundle(value)}}"
      is Intent -> intentRecord(value).describe()
      is IntArray -> value.joinToString(", ", prefix = "[", postfix = "]")
      is LongArray -> value.joinToString(", ", prefix = "[", postfix = "]")
      is FloatArray -> value.joinToString(", ", prefix = "[", postfix = "]")
      is DoubleArray -> value.joinToString(", ", prefix = "[", postfix = "]")
      is BooleanArray -> value.joinToString(", ", prefix = "[", postfix = "]")
      is ByteArray -> value.joinToString(", ", prefix = "[", postfix = "]")
      is ShortArray -> value.joinToString(", ", prefix = "[", postfix = "]")
      is CharArray -> value.joinToString(", ", prefix = "[", postfix = "]")
      is Array<*> -> {
        val elements = ArrayList<String>(value.size)
        for (element in value) elements.add(canonicalValue(element))
        elements.joinToString(", ", prefix = "[", postfix = "]")
      }
      is Iterable<*> -> {
        val elements = ArrayList<String>()
        for (element in value) elements.add(canonicalValue(element))
        elements.joinToString(", ", prefix = "[", postfix = "]")
      }
      is Parcelable -> canonicalParcelable(value)
      is Serializable -> canonicalSerializable(value)
      else -> value.toString()
    }

  private fun canonicalParcelable(parcelable: Parcelable): String {
    val asString = parcelable.toString()
    if (!IDENTITY_HASH.containsMatchIn(asString)) {
      return "parcelable:$asString"
    }
    val parcel = Parcel.obtain()
    try {
      parcelable.writeToParcel(parcel, 0)
      return "parcelable:0x${parcel.marshall().toHexString()}"
    } finally {
      parcel.recycle()
    }
  }

  private fun canonicalSerializable(serializable: Serializable): String {
    val asString = serializable.toString()
    if (!IDENTITY_HASH.containsMatchIn(asString)) {
      return "serializable:$asString"
    }
    val bytes = ByteArrayOutputStream()
    ObjectOutputStream(bytes).use { it.writeObject(serializable) }
    return "serializable:0x${bytes.toByteArray().toHexString()}"
  }

  /** Escapes structural delimiters inside string values so adjacent entries cannot collide. */
  private fun escapeValue(text: String): String {
    if (
      text.none {
        it == '\\' ||
          it == ',' ||
          it == '{' ||
          it == '}' ||
          it == '[' ||
          it == ']' ||
          it == '\n' ||
          it == '\r'
      }
    ) {
      return text
    }
    return buildString(text.length + 4) {
      for (ch in text) {
        when (ch) {
          '\\' -> append("\\\\")
          '\n' -> append("\\n")
          '\r' -> append("\\r")
          ',',
          '{',
          '}',
          '[',
          ']' -> {
            append('\\')
            append(ch)
          }
          else -> append(ch)
        }
      }
    }
  }

  /**
   * An identity hash as `Object.toString()` prints it (`Item@1a2b`), alone or inside a longer text
   * (`Item@1a2b{id=3}`, a data class holding such an object). It differs between equal objects.
   */
  private val IDENTITY_HASH = Regex("""[A-Za-z0-9_.$]+@[0-9a-fA-F]+(?![0-9A-Za-z_])""")
}
