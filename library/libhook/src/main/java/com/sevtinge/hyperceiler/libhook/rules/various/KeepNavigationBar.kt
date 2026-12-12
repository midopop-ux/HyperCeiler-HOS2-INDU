/*
 * This file is part of HyperCeiler.
 *
 * HyperCeiler is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Copyright (C) 2023-2026 HyperCeiler Contributions
 */
package com.sevtinge.hyperceiler.libhook.rules.various

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import com.sevtinge.hyperceiler.common.log.XposedLog
import com.sevtinge.hyperceiler.common.utils.PrefsBridge
import com.sevtinge.hyperceiler.libhook.base.BaseHook
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the 3-button navigation bar visible and forces target app windows (including fullscreen
 * landscape video and dialogs, excluding PiP) to reserve navigation bar insets instead of drawing
 * underneath it.
 */
object KeepNavigationBar : BaseHook() {

    private const val HOOK_TAG = "KeepNavigationBar"
    private const val PREF_ENABLE = "various_keep_nav_bar_enable"
    private const val PREF_APPS = "various_keep_nav_bar_apps"

    private val NAV_BAR_SIDES =
        WindowInsets.Side.LEFT or WindowInsets.Side.RIGHT or WindowInsets.Side.BOTTOM

    private val EXCLUDED_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.miui.home",
        "com.mi.android.globallauncher",
        "com.sevtinge.hyperceiler",
    )

    private val installed = AtomicBoolean(false)

    @JvmStatic
    fun shouldApply(packageName: String?, isSystemApp: Boolean): Boolean {
        if (packageName.isNullOrBlank()) return false
        if (EXCLUDED_PACKAGES.contains(packageName)) return false
        if (!PrefsBridge.getBoolean(PREF_ENABLE, false)) return false

        val selected = PrefsBridge.getStringSet(PREF_APPS)
        val treatAsSystem = isSystemApp || isSystemPrefix(packageName)
        return if (treatAsSystem) {
            selected.contains(packageName)
        } else {
            selected.isEmpty() || selected.contains(packageName)
        }
    }

    private fun isSystemPrefix(pkg: String): Boolean =
        pkg.startsWith("com.miui") || pkg.startsWith("com.xiaomi") || pkg.startsWith("com.android")

    override fun init() {
        if (!installed.compareAndSet(false, true)) return
        BaseHook.registerHotReloadCleanup { installed.set(false) }

        hookPhoneWindow()
        hookWindowFlags()
        hookLayoutParams()
        hookViewRootImpl()
        hookInsetsController()
        hookViewSystemUiVisibility()
        hookActivityLifecycle()
        XposedLog.d(HOOK_TAG, packageName, "Initialized KeepNavigationBar hook")
    }

    private fun proceedWithArg0(chain: XposedInterface.Chain, newArg0: Any?): Any? {
        val args = chain.args.toTypedArray()
        args[0] = newArg0
        return chain.proceed(args)
    }

    private fun hookPhoneWindow() {
        val phoneWindowCls = findClassIfExists("com.android.internal.policy.PhoneWindow") ?: return

        chainAllMethods(phoneWindowCls, "isEdgeToEdgeEnforced", XposedInterface.Hooker { false })

        chainAllMethods(phoneWindowCls, "setDecorFitsSystemWindows", XposedInterface.Hooker { chain ->
            val arg0 = chain.args.getOrNull(0)
            if (arg0 is Boolean && !arg0) {
                proceedWithArg0(chain, true)
            } else {
                chain.proceed()
            }
        })

        chainAllMethods(phoneWindowCls, "generateLayout", XposedInterface.Hooker { chain ->
            val res = chain.proceed()
            runCatching {
                val w = chain.thisObject as? Window ?: return@runCatching
                runCatching { setBooleanField(w, "mEdgeToEdgeEnforced", false) }
                runCatching { setBooleanField(w, "mDecorFitsSystemWindows", true) }
                enforceNavBarLayoutParams(w.attributes)
            }
            res
        })
    }

    @Suppress("DEPRECATION")
    private fun hookWindowFlags() {
        val blockedFlags =
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION

        chainAllMethods(Window::class.java, "setFlags", XposedInterface.Hooker { chain ->
            if (chain.args.size >= 2 && chain.args[0] is Int && chain.args[1] is Int) {
                val flags = chain.args[0] as Int
                val mask = chain.args[1] as Int
                if ((mask and blockedFlags) != 0) {
                    val filtered = flags and blockedFlags.inv()
                    if (filtered != flags) {
                        return@Hooker proceedWithArg0(chain, filtered)
                    }
                }
            }
            chain.proceed()
        })
    }

    private fun hookLayoutParams() {
        val lpCls = WindowManager.LayoutParams::class.java

        chainAllMethods(lpCls, "setFitInsetsTypes", XposedInterface.Hooker { chain ->
            val lp = chain.thisObject as? WindowManager.LayoutParams
            val arg0 = chain.args.getOrNull(0)
            if (lp != null &&
                lp.type in WindowManager.LayoutParams.FIRST_APPLICATION_WINDOW..WindowManager.LayoutParams.LAST_APPLICATION_WINDOW &&
                arg0 is Int
            ) {
                val updated = arg0 or WindowInsets.Type.navigationBars()
                if (updated != arg0) {
                    return@Hooker proceedWithArg0(chain, updated)
                }
            }
            chain.proceed()
        })

        chainAllMethods(lpCls, "setFitInsetsSides", XposedInterface.Hooker { chain ->
            val lp = chain.thisObject as? WindowManager.LayoutParams
            val arg0 = chain.args.getOrNull(0)
            if (lp != null &&
                lp.type in WindowManager.LayoutParams.FIRST_APPLICATION_WINDOW..WindowManager.LayoutParams.LAST_APPLICATION_WINDOW &&
                arg0 is Int
            ) {
                val updated = arg0 or NAV_BAR_SIDES
                if (updated != arg0) {
                    return@Hooker proceedWithArg0(chain, updated)
                }
            }
            chain.proceed()
        })
    }

    private fun hookViewRootImpl() {
        val vriCls = findClassIfExists("android.view.ViewRootImpl") ?: return

        chainAllMethods(vriCls, "setView", XposedInterface.Hooker { chain ->
            if (chain.args.size >= 2) {
                val view = chain.args[0] as? View
                val lp = chain.args[1] as? WindowManager.LayoutParams
                if (!isInPip(view)) {
                    enforceNavBarLayoutParams(lp)
                }
            }
            chain.proceed()
        })

        chainAllMethods(vriCls, "relayoutWindow", XposedInterface.Hooker { chain ->
            if (chain.args.isNotEmpty()) {
                val view = runCatching { getObjectField(chain.thisObject, "mView") as? View }.getOrNull()
                val lp = chain.args[0] as? WindowManager.LayoutParams
                if (!isInPip(view)) {
                    enforceNavBarLayoutParams(lp)
                }
            }
            chain.proceed()
        })

        chainAllMethods(vriCls, "setLayoutParams", XposedInterface.Hooker { chain ->
            if (chain.args.isNotEmpty()) {
                val view = runCatching { getObjectField(chain.thisObject, "mView") as? View }.getOrNull()
                val lp = chain.args[0] as? WindowManager.LayoutParams
                if (!isInPip(view)) {
                    enforceNavBarLayoutParams(lp)
                }
            }
            chain.proceed()
        })

        chainAllMethods(vriCls, "hideInsets", XposedInterface.Hooker { chain ->
            val arg0 = chain.args.getOrNull(0)
            if (arg0 is Int) {
                val navBit = WindowInsets.Type.navigationBars()
                if ((arg0 and navBit) != 0) {
                    val filtered = arg0 and navBit.inv()
                    if (filtered == 0) return@Hooker null
                    return@Hooker proceedWithArg0(chain, filtered)
                }
            }
            chain.proceed()
        })
    }

    private fun hookInsetsController() {
        val icCls = findClassIfExists("android.view.InsetsController") ?: return

        chainAllMethods(icCls, "hide", XposedInterface.Hooker { chain ->
            val arg0 = chain.args.getOrNull(0)
            if (arg0 is Int) {
                val navBit = WindowInsets.Type.navigationBars()
                if ((arg0 and navBit) != 0) {
                    val filtered = arg0 and navBit.inv()
                    if (filtered == 0) return@Hooker null
                    return@Hooker proceedWithArg0(chain, filtered)
                }
            }
            chain.proceed()
        })

        chainAllMethods(icCls, "setSystemBarsAppearance", XposedInterface.Hooker { chain ->
            if (chain.args.size >= 2 && chain.args[0] is Int && chain.args[1] is Int) {
                val appearance = chain.args[0] as Int
                val mask = chain.args[1] as Int
                val lightNav = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                if ((mask and lightNav) != 0) {
                    val filtered = appearance and lightNav.inv()
                    if (filtered != appearance) {
                        return@Hooker proceedWithArg0(chain, filtered)
                    }
                }
            }
            chain.proceed()
        })
    }

    @Suppress("DEPRECATION")
    private fun hookViewSystemUiVisibility() {
        val blockedSysUi =
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        chainAllMethods(View::class.java, "setSystemUiVisibility", XposedInterface.Hooker { chain ->
            val arg0 = chain.args.getOrNull(0)
            if (arg0 is Int) {
                val filtered = arg0 and blockedSysUi.inv()
                if (filtered != arg0) {
                    return@Hooker proceedWithArg0(chain, filtered)
                }
            }
            chain.proceed()
        })
    }

    private fun hookActivityLifecycle() {
        val activityCls = Activity::class.java

        chainAllMethods(activityCls, "onResume", XposedInterface.Hooker { chain ->
            val res = chain.proceed()
            (chain.thisObject as? Activity)?.let { enforceActivityNavBar(it) }
            res
        })

        chainAllMethods(activityCls, "onWindowFocusChanged", XposedInterface.Hooker { chain ->
            val res = chain.proceed()
            if (chain.args.getOrNull(0) == true) {
                (chain.thisObject as? Activity)?.let { enforceActivityNavBar(it) }
            }
            res
        })
    }

    private fun enforceActivityNavBar(activity: Activity) {
        if (activity.isInPictureInPictureMode) return
        runCatching {
            val w = activity.window ?: return@runCatching
            val fitsSystem = runCatching { getBooleanField(w, "mDecorFitsSystemWindows") }.getOrDefault(true)
            if (!fitsSystem) {
                w.setDecorFitsSystemWindows(true)
            }
            val attrs = w.attributes
            if (enforceNavBarLayoutParams(attrs)) {
                w.attributes = attrs
            }
            w.insetsController?.let { ic ->
                ic.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
                ic.show(WindowInsets.Type.navigationBars())
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun enforceNavBarLayoutParams(lp: WindowManager.LayoutParams?): Boolean {
        if (lp == null) return false
        if (lp.type !in WindowManager.LayoutParams.FIRST_APPLICATION_WINDOW..WindowManager.LayoutParams.LAST_APPLICATION_WINDOW) {
            return false
        }
        val blockedFlags =
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION
        val newFlags = lp.flags and blockedFlags.inv()
        val newTypes = lp.fitInsetsTypes or WindowInsets.Type.navigationBars()
        val newSides = lp.fitInsetsSides or NAV_BAR_SIDES
        val changed = newFlags != lp.flags || newTypes != lp.fitInsetsTypes || newSides != lp.fitInsetsSides
        lp.flags = newFlags
        lp.fitInsetsTypes = newTypes
        lp.fitInsetsSides = newSides
        return changed
    }

    private fun isInPip(view: View?): Boolean {
        var ctx: Context? = view?.context ?: return false
        while (ctx is ContextWrapper) {
            if (ctx is Activity) {
                return ctx.isInPictureInPictureMode
            }
            ctx = ctx.baseContext
        }
        return (ctx as? Activity)?.isInPictureInPictureMode == true
    }
}
