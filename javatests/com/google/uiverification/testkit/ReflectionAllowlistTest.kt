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

package com.google.uiverification.testkit

import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.capture.compose.LayoutNodeBridge
import com.google.uiverification.testkit.touchmode.TouchModeWindowManager
import java.io.File
import java.net.JarURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.jar.JarFile
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * Guards R4 and P7 across compiled `.class` files in `com.google.uiverification.**`:
 * - Reflection APIs (`java/lang/reflect/`, `ReflectionHelpers`, `getDeclaredField`,
 *   `getDeclaredMethod`, `getDeclaredConstructor`, `getDeclaredClasses`, `newProxyInstance`,
 *   `runFinalization`) may appear ONLY in `TouchModeWindowManager` (the single API 34 Robolectric
 *   environment proxy, documented in `docs/maintenance.md`), in `SeamLint` detection literals, and
 *   in this test.
 * - Compose internal node classes (`androidx/compose/ui/node/LayoutNode`, `NodeCoordinator`,
 *   `LayoutModifierNodeCoordinator`, `InteroperableComposeUiNode`,
 *   `androidx/compose/ui/node/Owner`) may appear ONLY in `LayoutNodeBridge` (the single P7 Compose
 *   internals bridge, documented in `docs/compose_internals_bridge.md`), in its version-specific
 *   part `LayoutNodeBridgeCompat`, which the name prefix covers, and in this test.
 */
@RunWith(JUnit4::class)
class ReflectionAllowlistTest {

  @Test
  fun reflectionAndComposeInternals_areRestrictedToApprovedBridges() {
    val classBytes = loadPackageClassBytes("com/google/uiverification")
    assertWithMessage("Expected com.google.uiverification classes on classpath")
      .that(classBytes)
      .isNotEmpty()

    val reflectionTokens =
      listOf(
        "java/lang/reflect/",
        "org/robolectric/util/ReflectionHelpers",
        "getDeclaredField",
        "getDeclaredMethod",
        "getDeclaredConstructor",
        "getDeclaredClasses",
        "newProxyInstance",
        "runFinalization",
      )
    val composeInternalTokens =
      listOf(
        "androidx/compose/ui/node/LayoutNode",
        "androidx/compose/ui/node/NodeCoordinator",
        "androidx/compose/ui/node/LayoutModifierNodeCoordinator",
        "androidx/compose/ui/node/InteroperableComposeUiNode",
        "androidx/compose/ui/node/Owner",
      )

    val selfPrefix = ReflectionAllowlistTest::class.java.name
    val touchModePrefix = TouchModeWindowManager::class.java.name
    val layoutNodeBridgePrefix = LayoutNodeBridge::class.java.name
    // SeamLint lives in a separate standalone JVM module not depended on by testkit.
    val seamLintPrefix = "com.google.uiverification.seamlint.SeamLint"
    val violations = ArrayList<String>()
    for ((name, bytes) in classBytes) {
      if (name.startsWith(selfPrefix)) continue
      val poolText = String(bytes, StandardCharsets.ISO_8859_1)

      val reflectionAllowed =
        name.startsWith(touchModePrefix) || name.startsWith(seamLintPrefix)
      if (!reflectionAllowed) {
        for (token in reflectionTokens) {
          if (token in poolText) {
            violations += "$name references forbidden reflection token '$token'"
          }
        }
      }

      val composeInternalsAllowed = name.startsWith(layoutNodeBridgePrefix)
      if (!composeInternalsAllowed) {
        for (token in composeInternalTokens) {
          if (token in poolText) {
            violations += "$name references Compose internal '$token' outside LayoutNodeBridge"
          }
        }
      }
    }

    assertWithMessage(violations.joinToString("\n")).that(violations).isEmpty()
  }

  private fun loadPackageClassBytes(prefix: String): Map<String, ByteArray> {
    val loader = checkNotNull(ReflectionAllowlistTest::class.java.classLoader)
    val result = sortedMapOf<String, ByteArray>()
    val urls = loader.getResources(prefix)
    while (urls.hasMoreElements()) {
      val url = urls.nextElement()
      when (url.protocol) {
        "file" -> {
          val dir = File(URI(url.toString()))
          val base = prefix.replace('/', '.')
          for (file in dir.walkTopDown()) {
            if (!file.isFile || file.extension != "class") continue
            val rel = file.relativeTo(dir).invariantSeparatorsPath.removeSuffix(".class")
            result["$base.${rel.replace('/', '.')}"] = file.readBytes()
          }
        }
        "jar" -> {
          val jar = (url.openConnection() as JarURLConnection).jarFile
          collectJarEntries(jar, prefix, result)
        }
      }
    }
    return result
  }

  private fun collectJarEntries(jar: JarFile, prefix: String, out: MutableMap<String, ByteArray>) {
    val entries = jar.entries()
    while (entries.hasMoreElements()) {
      val entry = entries.nextElement()
      if (entry.isDirectory) continue
      val entryName = entry.name
      if (!entryName.startsWith("$prefix/") || !entryName.endsWith(".class")) continue
      val className = entryName.removeSuffix(".class").replace('/', '.')
      jar.getInputStream(entry).use { stream -> out[className] = stream.readBytes() }
    }
  }
}
