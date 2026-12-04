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

package com.google.uiverification.testkit.touchmode

import android.os.Build
import android.view.View
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import org.robolectric.shadows.ShadowWindowManagerGlobal
import org.robolectric.util.ReflectionHelpers

/**
 * Installs a dynamic proxy around Robolectric's null-proxy `IWindowManager` on API 34 so that
 * `ViewRootImpl.isInTouchMode()` reads [ShadowWindowManagerGlobal.getInTouchMode].
 *
 * On API 33 `ViewRootImpl` reads touch mode from the window session, and on API 35+ from its own
 * state, both of which Robolectric tracks. On API 34 only, `ViewRootImpl.isInTouchMode()` queries
 * `IWindowManager.isInTouchMode(displayId)` via `WindowManagerGlobal.getWindowManagerService()`,
 * which Robolectric's default null-proxy answers with `false`, causing every newly attached window
 * to focus its first focusable `View` at launch. See `docs/maintenance.md` (item B1) for the tested
 * alternatives and Robolectric upgrade checklist.
 */
object TouchModeWindowManager {

  private class Handler(private val delegate: Any) : InvocationHandler {
    override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
      if (method.name == "isInTouchMode") {
        return ShadowWindowManagerGlobal.getInTouchMode()
      }
      return try {
        method.invoke(delegate, *(args ?: emptyArray()))
      } catch (e: InvocationTargetException) {
        throw e.targetException ?: e
      }
    }
  }

  /**
   * Ensures the API 34 `sWindowManagerService` touch-mode proxy is installed on the current SDK.
   */
  fun ensureInstalled() {
    if (Build.VERSION.SDK_INT != Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
    val loader = View::class.java.classLoader
    val wmGlobalClass = Class.forName("android.view.WindowManagerGlobal", true, loader)
    val current =
      ReflectionHelpers.callStaticMethod<Any?>(wmGlobalClass, "getWindowManagerService") ?: return
    if (Proxy.isProxyClass(current.javaClass) && Proxy.getInvocationHandler(current) is Handler) {
      return
    }
    val iwmClass = Class.forName("android.view.IWindowManager", true, loader)
    val proxy = Proxy.newProxyInstance(loader, arrayOf(iwmClass), Handler(current))
    ReflectionHelpers.setStaticField(wmGlobalClass, "sWindowManagerService", proxy)
  }
}
