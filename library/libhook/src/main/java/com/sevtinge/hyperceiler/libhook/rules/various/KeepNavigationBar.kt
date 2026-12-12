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

/**
 * Keeps the 3-button navigation bar visible and forces target app windows (including fullscreen
 * landscape video and dialogs, excluding PiP) to reserve navigation bar insets instead of drawing
 * underneath it.
 */
object KeepNavigationBar : BaseHook() {

    private const val HOOK_TAG = "KeepNavigationBar"
    private const val PREF_ENABLE = "various_keep_nav_bar_enable"
    private const val PREF_APPS = "various_keep_nav_bar_apps"

    private val EXCLUDED_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.miui.home",
        "com.mi.android.globallauncher",
        "com.sevtinge.hyperceiler",
    )

    @JvmStatic
    fun shouldApply(packageName: String?, isSystemApp: Boolean): Boolean {
        if (packageName.isNullOrBlank()) return false
        if (EXCLUDED_PACKAGES.contains(packageName)) return false
        if (!PrefsBridge.getBoolean(PREF_ENABLE, false)) return false

        val selected = PrefsBridge.getStringSet(PREF_APPS)
        return if (isSystemApp) {
            selected.contains(packageName)
        } else {
            selected.isEmpty() || selected.contains(packageName)
        }
    }

    override fun init() {
        hookPhoneWindow()
        hookLayoutParams()
        hookViewRootImpl()
        hookInsetsController()
        hookViewSystemUiVisibility()
        hookActivityLifecycle()
        XposedLog.d(HOOK_TAG, packageName, "Initialized KeepNavigationBar hook")
    }

    @Suppress("DEPRECATION")
    private fun hookPhoneWindow() {
        val phoneWindowCls = findClassIfExists("com.android.internal.policy.PhoneWindow") ?: return
        val blockedFlags =
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION

        chainAllMethods(phoneWindowCls, "isEdgeToEdgeEnforced", XposedInterface.Hooker { false })

        chainAllMethods(phoneWindowCls, "setDecorFitsSystemWindows", XposedInterface.Hooker { chain ->
            if (chain.args.isNotEmpty() && chain.args[0] is Boolean) {
                chain.args[0] = true
            }
            chain.proceed()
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

        chainAllMethods(phoneWindowCls, "setFlags", XposedInterface.Hooker { chain ->
            if (chain.args.size >= 2 && chain.args[0] is Int && chain.args[1] is Int) {
                val flags = chain.args[0] as Int
                val mask = chain.args[1] as Int
                if ((mask and blockedFlags) != 0) {
                    chain.args[0] = flags and blockedFlags.inv()
                }
            }
            chain.proceed()
        })

        chainAllMethods(phoneWindowCls, "addFlags", XposedInterface.Hooker { chain ->
            if (chain.args.isNotEmpty() && chain.args[0] is Int) {
                chain.args[0] = (chain.args[0] as Int) and blockedFlags.inv()
            }
            chain.proceed()
        })
    }

    private fun hookLayoutParams() {
        val lpCls = WindowManager.LayoutParams::class.java

        chainAllMethods(lpCls, "setFitInsetsTypes", XposedInterface.Hooker { chain ->
            val lp = chain.thisObject as? WindowManager.LayoutParams
            if (lp != null &&
                lp.type in WindowManager.LayoutParams.FIRST_APPLICATION_WINDOW..WindowManager.LayoutParams.LAST_APPLICATION_WINDOW &&
                chain.args.isNotEmpty() &&
                chain.args[0] is Int
            ) {
                chain.args[0] = (chain.args[0] as Int) or WindowInsets.Type.navigationBars()
            }
            chain.proceed()
        })

        chainAllMethods(lpCls, "setFitInsetsSides", XposedInterface.Hooker { chain ->
            val lp = chain.thisObject as? WindowManager.LayoutParams
            if (lp != null &&
                lp.type in WindowManager.LayoutParams.FIRST_APPLICATION_WINDOW..WindowManager.LayoutParams.LAST_APPLICATION_WINDOW &&
                chain.args.isNotEmpty() &&
                chain.args[0] is Int
            ) {
                chain.args[0] = (chain.args[0] as Int) or WindowInsets.Side.all()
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

        chainAllMethods(vriCls, "hideInsets", XposedInterface.Hooker { chain ->
            if (chain.args.isNotEmpty() && chain.args[0] is Int) {
                val navBit = WindowInsets.Type.navigationBars()
                val types = chain.args[0] as Int
                if ((types and navBit) != 0) {
                    val filtered = types and navBit.inv()
                    if (filtered == 0) return@Hooker null
                    chain.args[0] = filtered
                }
            }
            chain.proceed()
        })
    }

    private fun hookInsetsController() {
        val icCls = findClassIfExists("android.view.InsetsController") ?: return

        chainAllMethods(icCls, "hide", XposedInterface.Hooker { chain ->
            if (chain.args.isNotEmpty() && chain.args[0] is Int) {
                val navBit = WindowInsets.Type.navigationBars()
                val types = chain.args[0] as Int
                if ((types and navBit) != 0) {
                    val filtered = types and navBit.inv()
                    if (filtered == 0) return@Hooker null
                    chain.args[0] = filtered
                }
            }
            chain.proceed()
        })

        chainAllMethods(icCls, "setSystemBarsAppearance", XposedInterface.Hooker { chain ->
            if (chain.args.size >= 2 && chain.args[0] is Int && chain.args[1] is Int) {
                val mask = chain.args[1] as Int
                val lightNav = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                if ((mask and lightNav) != 0) {
                    chain.args[0] = (chain.args[0] as Int) and lightNav.inv()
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
            if (chain.args.isNotEmpty() && chain.args[0] is Int) {
                chain.args[0] = (chain.args[0] as Int) and blockedSysUi.inv()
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
            w.setDecorFitsSystemWindows(true)
            val attrs = w.attributes
            enforceNavBarLayoutParams(attrs)
            w.attributes = attrs
            w.insetsController?.let { ic ->
                ic.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
                ic.show(WindowInsets.Type.navigationBars())
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun enforceNavBarLayoutParams(lp: WindowManager.LayoutParams?) {
        if (lp == null) return
        if (lp.type !in WindowManager.LayoutParams.FIRST_APPLICATION_WINDOW..WindowManager.LayoutParams.LAST_APPLICATION_WINDOW) {
            return
        }
        val blockedFlags =
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION
        lp.flags = lp.flags and blockedFlags.inv()
        lp.fitInsetsTypes = lp.fitInsetsTypes or WindowInsets.Type.navigationBars()
        lp.fitInsetsSides = lp.fitInsetsSides or WindowInsets.Side.all()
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
