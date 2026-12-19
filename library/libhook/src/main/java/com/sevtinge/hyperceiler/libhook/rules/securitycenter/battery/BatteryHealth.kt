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
package com.sevtinge.hyperceiler.libhook.rules.securitycenter.battery

import android.os.Message
import com.sevtinge.hyperceiler.libhook.base.BaseHook
import io.github.lingqiqi5211.ezhooktool.core.callMethod
import io.github.lingqiqi5211.ezhooktool.xposed.dsl.createAfterHook
import org.luckypray.dexkit.query.enums.StringMatchType
import java.lang.reflect.Method

object BatteryHealth : BaseHook() {
    override fun useDexKit() = true

    override fun initDexKit(): Boolean {
        getSecurityBatteryHealth
        cc
        findMethod
        return true
    }

    private val getSecurityBatteryHealth by lazy<Method> {
        requiredMember("getSecurityBatteryHealth") {
            it.findMethod {
                matcher {
                    addUsingString("battery_health_soh", StringMatchType.Equals)
                }
            }.singleOrNull()
        }
    }

    private val cc by lazy<Method> {
        requiredMember("SecurityBatteryHealthMethod") {
            it.findMethod {
                searchPackages("com.miui.powercenter.nightcharge")
                findFirst = true
                matcher {
                    name = "handleMessage"
                    paramTypes = listOf(Message::class.java.name)
                }
            }.singleOrNull()
        }
    }

    private val findMethod by lazy<Method> {
        requiredMember("ChargeFragmentMethod") {
            it.findMethod {
                searchPackages("com.miui.powercenter.nightcharge")
                findFirst = true
                matcher {
                    name = "onCreatePreferences"
                    paramCount = 2
                }
            }.singleOrNull()
        }
    }

    private var gff: Any? = null
    private var health: Int? = null

    override fun init() {
        getSecurityBatteryHealth.createAfterHook { param ->
            health = param.args[0] as? Int
        }

        findMethod.createAfterHook { param ->
            gff = runCatching {
                param.thisObject.callMethod("findPreference", "reference_battery_health")
            }.getOrNull()
        }

        cc.createAfterHook {
            val displayHealth = health ?: run {
                runCatching {
                    val full = java.io.File("/sys/class/power_supply/battery/charge_full").readText().trim().toLong()
                    val design = java.io.File("/sys/class/power_supply/battery/charge_full_design").readText().trim().toLong()
                    if (full > 0 && design > 0) {
                        (full * 100 / design).toInt().coerceIn(1, 100)
                    } else null
                }.getOrNull()
            }
            if (displayHealth != null) {
                runCatching {
                    gff?.callMethod("setText", "$displayHealth %")
                }
            }
        }
    }
}
