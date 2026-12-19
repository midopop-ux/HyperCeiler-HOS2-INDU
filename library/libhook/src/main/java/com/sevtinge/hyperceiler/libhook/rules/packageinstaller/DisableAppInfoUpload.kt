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
package com.sevtinge.hyperceiler.libhook.rules.packageinstaller

import android.content.Context
import com.sevtinge.hyperceiler.common.log.XposedLog
import com.sevtinge.hyperceiler.libhook.R
import com.sevtinge.hyperceiler.libhook.base.BaseHook
import io.github.lingqiqi5211.ezhooktool.xposed.dsl.createHook
import org.luckypray.dexkit.query.matchers.base.AccessFlagsMatcher
import org.luckypray.dexkit.result.MethodDataList
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean


object DisableAppInfoUpload : BaseHook() {
    override fun useDexKit() = true
    private lateinit var avlUploadInvokerList: List<Method>
    private lateinit var interceptCheckInvokerList: List<Method>
    private lateinit var infoLayoutInvokerList: List<Method>
    private val avlUploadObserved = AtomicBoolean(false)
    private val interceptCheckObserved = AtomicBoolean(false)

    override fun initDexKit(): Boolean {
        /**
         * methods invoke api '/avl/upload/'
         */
        avlUploadInvokerList = requiredMemberList("avlUploadInvokerList") {
            it.findMethod {
                matcher {
                    paramCount(4)
                    paramTypes(
                        null,
                        findClass("com.miui.packageInstaller.model.ApkInfo"),
                        Boolean::class.javaPrimitiveType,
                        null
                    )
                    usingStrings("appSourcepackageName", "packageName")
                    returnType(Void::class.javaPrimitiveType as Class<*>)
                    modifiers(AccessFlagsMatcher.create(Modifier.STATIC))
                }
            }
        }
        /**
         * methods invoke api '/v4/game/interceptcheck/'
         */
        interceptCheckInvokerList = requiredMemberList("interceptCheckInvokerList") {
            it.findMethod {
                matcher {
                    paramCount(6)
                    paramTypes(
                        Context::class.java,
                        null,
                        Int::class.javaPrimitiveType,
                        findClass("com.miui.packageInstaller.model.ApkInfo"),
                        HashMap::class.java,
                        null
                    )
                    returnType(Object::class.java)
                    usingStrings("device_type", "packageName", "installationMode", "apk_bit")
                }
            }
        }
        /**
         * methods invoke api '/info/layout'
         */
        infoLayoutInvokerList = optionalMemberList("infoLayoutInvokerList") {
            // Gate on the presence of '/info/layout' and strip constructors so getMethodInstance() never throws.
            if (it.findClass { matcher { usingStrings("/info/layout") } }.isEmpty()) {
                MethodDataList()
            } else it.findMethod {
                matcher {
                    paramCount(7)
                    paramTypes(
                        String::class.java,
                        String::class.java,
                        String::class.java,
                        Integer::class.java,
                        String::class.java,
                        String::class.java,
                        null
                    )
                }
            }.apply {
                removeIf { data -> data.name == "<init>" || data.name == "<clinit>" }
            }
        }
        return true
    }

    override fun init() {
        disableInvokeInfoLayoutApi()
        disableInvokeInterceptCheckApi()
        disableInvokeAvlUploadApi()
    }

    /**
     * after installing
     */
    private fun disableInvokeAvlUploadApi() {
        logD("/avl/upload/", avlUploadInvokerList)

        avlUploadInvokerList.forEach {
            it.createHook {
                replace {
                    if (avlUploadObserved.compareAndSet(false, true)) {
                        XposedLog.i(TAG, lpparam.packageName, "Blocked /avl/upload/ invocation")
                    }
                    Unit
                }
            }
        }
    }

    private fun disableInvokeInterceptCheckApi() {
        logD("/interceptcheck", interceptCheckInvokerList)

        interceptCheckInvokerList.forEach { method ->
            method.createHook {
                replace {
                    try {
                        val classLoader = method.declaringClass.classLoader
                        val cloudParamsClass = Class.forName(
                            "com.miui.packageInstaller.model.CloudParams",
                            false,
                            classLoader
                        )
                        val successClass = Class.forName(
                            "com.miui.packageInstaller.model.CloudResult\$Success",
                            false,
                            classLoader
                        )
                        // Return default CloudParams instead of null so local risk checks do not treat it as NO_NETWORK.
                        val cloudParams = cloudParamsClass.getDeclaredConstructor().newInstance()
                        val result = successClass.getDeclaredConstructor(cloudParamsClass)
                            .newInstance(cloudParams)
                        if (interceptCheckObserved.compareAndSet(false, true)) {
                            XposedLog.i(
                                TAG,
                                lpparam.packageName,
                                "Blocked /interceptcheck invocation; returned local default CloudParams"
                            )
                        }
                        result
                    } catch (e: ReflectiveOperationException) {
                        XposedLog.w(
                            TAG,
                            lpparam.packageName,
                            "Unable to create local intercept check result",
                            e
                        )
                        null
                    }
                }
            }
        }
    }

    private fun disableInvokeInfoLayoutApi() {
        logD("/info/layout'", infoLayoutInvokerList)

        infoLayoutInvokerList.forEach { method ->
            method.createHook {
                if (method.returnType == Object::class.java) {
                    returnConstant(null)
                } else {
                    replace { }
                }
            }
        }

        setResReplacement("com.miui.packageinstaller", "layout", "layout_network_error", R.layout.replacement_empty)
        setResReplacement("com.miui.packageinstaller", "layout", "safe_mode_layout_network_error", R.layout.replacement_empty)
    }

    private fun logD(prefix: String, list: List<Method>) {
        XposedLog.d(
            TAG,
            lpparam.packageName,
            "'${prefix}' find methods: " + list.joinToString(" | ") { "${it.declaringClass.name}#${it.name}" }
        )
    }
}
