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
import android.graphics.Color
import android.graphics.Insets
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import com.sevtinge.hyperceiler.common.log.XposedLog
import com.sevtinge.hyperceiler.common.utils.PrefsBridge
import com.sevtinge.hyperceiler.libhook.base.BaseHook
import io.github.libxposed.api.XposedInterface
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the 3-button navigation bar visible and reserves its insets inside [DecorView] via
 * `mContentRoot` margins so target app windows (including fullscreen landscape video, excluding PiP)
 * end cleanly at the navigation bar edge without mutating `WindowManager.LayoutParams.fitInsetsTypes`.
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

    private val installed = AtomicBoolean(false)
    private val appliedMargins = WeakHashMap<View, Rect>()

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
        BaseHook.registerHotReloadCleanup {
            installed.set(false)
            synchronized(appliedMargins) { appliedMargins.clear() }
        }

        hookPhoneWindow()
        hookWindowFlags()
        hookDecorView()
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

        chainAllMethods(phoneWindowCls, "setNavigationBarColor", XposedInterface.Hooker { chain ->
            val arg0 = chain.args.getOrNull(0)
            if (arg0 is Int && arg0 != Color.BLACK) {
                proceedWithArg0(chain, Color.BLACK)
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
                runCatching { w.navigationBarColor = Color.BLACK }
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

    private fun hookDecorView() {
        val decorViewCls = findClassIfExists("com.android.internal.policy.DecorView") ?: return

        chainAllMethods(decorViewCls, "onApplyWindowInsets", XposedInterface.Hooker { chain ->
            val incomingInsets = chain.args.getOrNull(0) as? WindowInsets
            val result = chain.proceed()
            val resultInsets = result as? WindowInsets ?: return@Hooker result
            val decorView = chain.thisObject as? View ?: return@Hooker result
            if (incomingInsets == null) return@Hooker result

            runCatching {
                applyContentRootNavMargins(decorView, incomingInsets, resultInsets)
            }.getOrDefault(resultInsets)
        })
    }

    private fun applyContentRootNavMargins(
        decorView: View,
        incomingInsets: WindowInsets,
        resultInsets: WindowInsets,
    ): WindowInsets {
        val contentRoot = runCatching {
            getObjectField(decorView, "mContentRoot") as? View
        }.getOrNull() ?: return resultInsets
        val lp = contentRoot.layoutParams as? ViewGroup.MarginLayoutParams ?: return resultInsets

        val (prevLeft, prevRight, prevBottom) = synchronized(appliedMargins) {
            val r = appliedMargins[decorView]
            if (r != null) Triple(r.left, r.right, r.bottom) else Triple(0, 0, 0)
        }
        val baseLeft = (lp.leftMargin - prevLeft).coerceAtLeast(0)
        val baseRight = (lp.rightMargin - prevRight).coerceAtLeast(0)
        val baseBottom = (lp.bottomMargin - prevBottom).coerceAtLeast(0)

        if (isInPip(decorView)) {
            if (lp.leftMargin != baseLeft || lp.rightMargin != baseRight || lp.bottomMargin != baseBottom) {
                lp.leftMargin = baseLeft
                lp.rightMargin = baseRight
                lp.bottomMargin = baseBottom
                contentRoot.layoutParams = lp
            }
            synchronized(appliedMargins) { appliedMargins.remove(decorView) }
            return resultInsets
        }

        val visibleNav = incomingInsets.getInsets(WindowInsets.Type.navigationBars())
        val ignNav = incomingInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
        val navLeft = maxOf(visibleNav.left, ignNav.left)
        val navRight = maxOf(visibleNav.right, ignNav.right)
        val navBottom = maxOf(visibleNav.bottom, ignNav.bottom)

        val reservedLeft = baseLeft + contentRoot.paddingLeft + decorView.paddingLeft
        val reservedRight = baseRight + contentRoot.paddingRight + decorView.paddingRight
        val reservedBottom = baseBottom + contentRoot.paddingBottom + decorView.paddingBottom

        val extraLeft = (navLeft - reservedLeft).coerceAtLeast(0)
        val extraRight = (navRight - reservedRight).coerceAtLeast(0)
        val extraBottom = (navBottom - reservedBottom).coerceAtLeast(0)

        val targetLeft = baseLeft + extraLeft
        val targetRight = baseRight + extraRight
        val targetBottom = baseBottom + extraBottom

        if (lp.leftMargin != targetLeft || lp.rightMargin != targetRight || lp.bottomMargin != targetBottom) {
            lp.leftMargin = targetLeft
            lp.rightMargin = targetRight
            lp.bottomMargin = targetBottom
            contentRoot.layoutParams = lp
        }
        synchronized(appliedMargins) {
            appliedMargins.getOrPut(decorView) { Rect() }.set(extraLeft, 0, extraRight, extraBottom)
        }

        val resNav = resultInsets.getInsets(WindowInsets.Type.navigationBars())
        val consumeLeft = minOf(extraLeft, resNav.left)
        val consumeRight = minOf(extraRight, resNav.right)
        val consumeBottom = minOf(extraBottom, resNav.bottom)

        var out = if (consumeLeft > 0 || consumeRight > 0 || consumeBottom > 0) {
            resultInsets.inset(consumeLeft, 0, consumeRight, consumeBottom)
        } else {
            resultInsets
        }

        if (out.getInsets(WindowInsets.Type.navigationBars()) != Insets.NONE ||
            out.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()) != Insets.NONE
        ) {
            out = WindowInsets.Builder(out)
                .setInsets(WindowInsets.Type.navigationBars(), Insets.NONE)
                .setInsetsIgnoringVisibility(WindowInsets.Type.navigationBars(), Insets.NONE)
                .build()
        }
        return out
    }

    private fun hookViewRootImpl() {
        val vriCls = findClassIfExists("android.view.ViewRootImpl") ?: return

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

    @Suppress("DEPRECATION")
    private fun enforceActivityNavBar(activity: Activity) {
        if (activity.isInPictureInPictureMode) return
        runCatching {
            val w = activity.window ?: return@runCatching
            val fitsSystem = runCatching { getBooleanField(w, "mDecorFitsSystemWindows") }.getOrDefault(true)
            if (!fitsSystem) {
                w.setDecorFitsSystemWindows(true)
            }
            if (w.navigationBarColor != Color.BLACK) {
                w.navigationBarColor = Color.BLACK
            }
            w.insetsController?.let { ic ->
                ic.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
                ic.show(WindowInsets.Type.navigationBars())
            }
        }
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
