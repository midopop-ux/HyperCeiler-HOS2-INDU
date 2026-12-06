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
package com.sevtinge.hyperceiler.libhook.rules.home.recent

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.sevtinge.hyperceiler.common.log.XposedLog
import com.sevtinge.hyperceiler.libhook.base.BaseHook
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference

/**
 * Fixes Launcher Recents touch-blocking delay (~800-1030ms of dropped taps) when Recents is
 * opened programmatically via `CommandQueue.toggleRecentApps()` / `OverviewCommandHelper` rather
 * than via bottom swipe.
 */
object RecentsTouchFix : BaseHook() {

    private const val HOOK_TAG = "RecentsTouchFix"
    private const val CLS_OVERVIEW_CMD = "com.miui.home.recents.OverviewCommandHelper"
    private const val CLS_RECT_SPRING_ANIM = "com.miui.home.recents.util.RectFSpringAnim"
    private const val ANIM_TYPE_CLOSE_TO_RECENTS = "CLOSE_TO_RECENTS"

    private const val COMMAND_WINDOW_MS = 1500L
    private const val SNAPPY_DAMPING = 0.90f
    private const val SNAPPY_RESPONSE = 0.24f
    private const val SETTLE_MIN_VISIBLE_CHANGE = 2.0f
    private const val END_CAP_DELAY_MS = 260L

    private val SPRING_KEYS = arrayOf(
        "centerX",
        "centerY",
        "Width",
        "Height",
        "RadiusRatio",
        "Radius",
        "Ratio",
        "Alpha",
        "SurfaceExtAlpha",
        "appLeashBlurRadius",
    )

    @Volatile
    private var lastOverviewCommandUptimeMs: Long = 0L

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun init() {
        val overviewCmdClass = findClassIfExists(CLS_OVERVIEW_CMD)
        val springAnimClass = findClassIfExists(CLS_RECT_SPRING_ANIM)
        if (overviewCmdClass == null || springAnimClass == null) {
            XposedLog.w(HOOK_TAG, packageName, "OverviewCommandHelper or RectFSpringAnim not found; skipping")
            return
        }

        BaseHook.registerHotReloadCleanup {
            lastOverviewCommandUptimeMs = 0L
            mainHandler.removeCallbacksAndMessages(null)
        }

        chainAllMethods(overviewCmdClass, "onOverviewToggle", XposedInterface.Hooker { chain ->
            lastOverviewCommandUptimeMs = SystemClock.uptimeMillis()
            chain.proceed()
        })

        chainAllMethods(overviewCmdClass, "onOverviewShown", XposedInterface.Hooker { chain ->
            lastOverviewCommandUptimeMs = SystemClock.uptimeMillis()
            chain.proceed()
        })

        chainAllMethods(springAnimClass, "setAnimParamByType", XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            runCatching {
                if (!isRecentOverviewCommand()) return@runCatching
                val animType = chain.args.getOrNull(0) as? Enum<*> ?: return@runCatching
                if (animType.name != ANIM_TYPE_CLOSE_TO_RECENTS) return@runCatching

                val anim = chain.thisObject ?: return@runCatching
                for (key in SPRING_KEYS) {
                    runCatching {
                        callMethod(anim, "setAnimParam", key, SNAPPY_DAMPING, SNAPPY_RESPONSE, 0f)
                    }
                }
                runCatching {
                    callMethod(
                        anim,
                        "setMinimumVisibleChange",
                        SETTLE_MIN_VISIBLE_CHANGE,
                        SETTLE_MIN_VISIBLE_CHANGE,
                        SETTLE_MIN_VISIBLE_CHANGE,
                        SETTLE_MIN_VISIBLE_CHANGE,
                    )
                }
            }.onFailure { t ->
                XposedLog.w(HOOK_TAG, packageName, "setAnimParamByType failed", t)
            }
            result
        })

        chainAllMethods(springAnimClass, "startAllAnim", XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            runCatching {
                if (!isRecentOverviewCommand()) return@runCatching
                val anim = chain.thisObject ?: return@runCatching
                // Field name intentionally matches HyperOS spelling (`mLastAminType`).
                val lastType = runCatching {
                    getObjectField(anim, "mLastAminType") as? Enum<*>
                }.getOrNull()
                if (lastType?.name != ANIM_TYPE_CLOSE_TO_RECENTS) return@runCatching

                lastOverviewCommandUptimeMs = 0L
                val animRef = WeakReference(anim)
                mainHandler.postDelayed({ finishSpringIfStillRunning(animRef) }, END_CAP_DELAY_MS)
            }.onFailure { t ->
                XposedLog.w(HOOK_TAG, packageName, "startAllAnim failed", t)
            }
            result
        })

        XposedLog.d(HOOK_TAG, packageName, "Initialized RecentsTouchFix hook")
    }

    private fun finishSpringIfStillRunning(animRef: WeakReference<Any>) {
        runCatching {
            val anim = animRef.get() ?: return
            val started = runCatching {
                callMethod(anim, "isStart") as? Boolean
            }.getOrDefault(false) ?: false
            if (!started) return

            val active = runCatching {
                callMethod(anim, "isNotRequestEndOrCancel") as? Boolean
            }.getOrDefault(false) ?: false
            if (!active) return

            val hyperAnim = runCatching {
                getObjectField(anim, "mHyperSpringAnimation")
            }.getOrNull()
            if (hyperAnim != null) {
                val running = runCatching {
                    callMethod(hyperAnim, "isRunning") as? Boolean
                }.getOrDefault(false) ?: false
                if (!running) return
            }

            runCatching { callMethod(anim, "end") }
        }.onFailure { t ->
            XposedLog.w(HOOK_TAG, packageName, "finishSpringIfStillRunning failed", t)
        }
    }

    private fun isRecentOverviewCommand(): Boolean {
        val ts = lastOverviewCommandUptimeMs
        return ts != 0L && (SystemClock.uptimeMillis() - ts) in 0..COMMAND_WINDOW_MS
    }
}
