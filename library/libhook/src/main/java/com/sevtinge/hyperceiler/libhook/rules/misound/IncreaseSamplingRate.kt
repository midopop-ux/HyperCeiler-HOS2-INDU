/*
  * This file is part of HyperCeiler.

  * HyperCeiler is free software: you can redistribute it and/or modify
  * it under the terms of the GNU Affero General Public License as
  * published by the Free Software Foundation, either version 3 of the
  * License.

  * This program is distributed in the hope that it will be useful,
  * but WITHOUT ANY WARRANTY; without even the implied warranty of
  * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
  * GNU Affero General Public License for more details.

  * You should have received a copy of the GNU Affero General Public License
  * along with this program.  If not, see <https://www.gnu.org/licenses/>.

  * Copyright (C) 2023-2026 HyperCeiler Contributions
*/
package com.sevtinge.hyperceiler.libhook.rules.misound

import com.sevtinge.hyperceiler.common.log.XposedLog
import com.sevtinge.hyperceiler.libhook.base.BaseHook
import io.github.lingqiqi5211.ezhooktool.core.findAllMethods
import io.github.lingqiqi5211.ezhooktool.core.loadClassOrNull
import io.github.lingqiqi5211.ezhooktool.xposed.dsl.createAfterHook
import io.github.lingqiqi5211.ezhooktool.xposed.dsl.createHooks

//from SetoHook by SetoSkins
object IncreaseSamplingRate : BaseHook() {
    private const val TARGET_SAMPLE_RATE = 0x2ee00 // 192000 Hz

    override fun init() {
        hookIntFieldOnMethods("com.miui.misound.EqualizerView", "l")
        hookIntFieldOnMethods("com.miui.misound.mihearingassist.h", "a")
        hookIntFieldOnMethods("miuix.media.Mp3Encoder", "DEFAULT_SAMPLE_RATE")

        runCatching {
            val clazz = loadClassOrNull("com.miui.misound.mihearingassist.h") ?: return@runCatching
            clazz.findAllMethods { name("b") }.createHooks {
                before { param ->
                    if (param.args.size > 1 && param.args[1] is Int) {
                        param.args[1] = TARGET_SAMPLE_RATE
                    }
                    if (param.args.size > 6 && param.args[6] is Int) {
                        param.args[6] = TARGET_SAMPLE_RATE
                    }
                }
            }
        }.onFailure {
            XposedLog.e(TAG, lpparam.packageName, "hook mihearingassist.h#b failed", it)
        }

        hookFirstIntArg("com.miui.misound.soundid.controller.AudioTrackController", 2)
        hookFirstIntArg("com.miui.misound.soundid.controller.AudioTrackController", 3)
    }

    private fun hookIntFieldOnMethods(className: String, fieldName: String) {
        runCatching {
            val clazz = loadClassOrNull(className) ?: return@runCatching
            val field = clazz.getDeclaredField(fieldName).apply { isAccessible = true }
            if (field.type != Int::class.javaPrimitiveType) return@runCatching
            if (java.lang.reflect.Modifier.isStatic(field.modifiers)) {
                field.setInt(null, TARGET_SAMPLE_RATE)
                return@runCatching
            }
            clazz.declaredConstructors.forEach { ctor ->
                ctor.createAfterHook { param ->
                    runCatching { field.setInt(param.thisObject, TARGET_SAMPLE_RATE) }
                }
            }
        }.onFailure {
            XposedLog.e(TAG, lpparam.packageName, "hook $className#$fieldName failed", it)
        }
    }

    private fun hookFirstIntArg(className: String, paramCount: Int) {
        runCatching {
            val clazz = loadClassOrNull(className) ?: return@runCatching
            clazz.findAllMethods { paramCount(paramCount) }.createHooks {
                before { param ->
                    if (param.args.isNotEmpty() && param.args[0] is Int) {
                        param.args[0] = TARGET_SAMPLE_RATE
                    }
                }
            }
        }.onFailure {
            XposedLog.e(TAG, lpparam.packageName, "hook $className(paramCount=$paramCount) failed", it)
        }
    }
}
