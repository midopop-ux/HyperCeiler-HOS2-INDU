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
package com.sevtinge.hyperceiler.libhook.rules.systemui.navigation

import android.content.Context
import android.content.pm.ActivityInfo
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.provider.Settings
import android.view.Surface
import android.view.View
import com.sevtinge.hyperceiler.common.log.XposedLog
import com.sevtinge.hyperceiler.common.utils.PrefsBridge
import com.sevtinge.hyperceiler.libhook.base.BaseHook
import io.github.lingqiqi5211.ezhooktool.core.callMethod
import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.function.Supplier

/**
 * Rotation suggestion button hook for Android 16+ (SDK >= 36).
 *
 * Avoids hardcoding R8/D8 desugared lambda indices by matching structural traits:
 * functional interface, method signature, and captured owner field type.
 * Each hook target is registered independently so a missing target skips only itself.
 */
object RotationButtonB : BaseHook() {

    private val NAV_BAR_CANDIDATES = arrayOf(
        "com.android.systemui.navigationbar.views.NavigationBar",
        "com.android.systemui.navigationbar.NavigationBar",
    )
    private val NAV_BAR_VIEW_CANDIDATES = arrayOf(
        "com.android.systemui.navigationbar.views.NavigationBarView",
        "com.android.systemui.navigationbar.NavigationBarView",
    )
    private const val ROTATION_CONTROLLER =
        "com.android.systemui.shared.rotation.RotationButtonController"
    private const val MAX_LAMBDA_INDEX = 64
    private const val DESUGARED_PREFIX = "\$\$ExternalSyntheticLambda"

    var isListen = false

    private val enable: Boolean
        get() = PrefsBridge.getStringAsInt("system_framework_other_rotation_button_int", 0) != 1

    override fun init() {
        val navigationBarClass = findFirstClass(NAV_BAR_CANDIDATES)
        if (navigationBarClass != null) {
            hookAllConstructors(navigationBarClass, object : IMethodHook {
                override fun after(param: HookParam) {
                    if (!enable) return
                    ensureRotationObserver(param.thisObject, resolveContext(param.thisObject))
                }
            })
        }

        hookOrientationSupplier()

        tryHook("NavigationBar#onRotationProposal") {
            val clazz = navigationBarClass ?: error("NavigationBar not found")
            findAndHookMethod(
                clazz, "onRotationProposal",
                Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
                object : IMethodHook {
                    override fun before(param: HookParam) {
                        if (!enable) {
                            param.result = null
                        }
                    }
                }
            )
        }

        hookRotateSuggestionClick()
    }

    private fun hookOrientationSupplier() {
        for (candidate in NAV_BAR_VIEW_CANDIDATES) {
            val viewClass = findClassIfExists(candidate) ?: continue

            var hooked = false
            for (method in viewClass.declaredMethods) {
                if (isInlinedRotationSupplier(method)) {
                    hookMethod(method, object : IMethodHook {
                        override fun before(param: HookParam) {
                            forceOrientation(param, param.thisObject)
                        }
                    })
                    hooked = true
                }
            }
            if (hooked) {
                return
            }

            val supplier = findDesugaredLambda(
                viewClass, Supplier::class.java, "get", emptyArray()
            ) ?: continue
            hookMethod(supplier.method, object : IMethodHook {
                override fun before(param: HookParam) {
                    if (!enable) return
                    val owner = getObjectField(param.thisObject, supplier.capturedField)
                        ?: return
                    forceOrientation(param, owner)
                }
            })
            return
        }
    }

    private fun isInlinedRotationSupplier(method: Method): Boolean {
        return method.parameterTypes.isEmpty() &&
            method.name.startsWith("lambda$") &&
            returnsRotationLikeValue(method.returnType)
    }

    private fun returnsRotationLikeValue(returnType: Class<*>): Boolean {
        return returnType == Int::class.javaPrimitiveType ||
            returnType == Integer::class.java ||
            returnType == Any::class.java
    }

    private fun forceOrientation(param: HookParam, owner: Any) {
        if (!enable) return
        val lightContext = resolveContext(owner, "mLightContext") ?: return
        val intValue = when (getScreenOrientation(lightContext)) {
            0 -> 1
            1 -> 0
            else -> -1
        }
        if (intValue == -1) {
            XposedLog.e(
                TAG,
                lpparam.packageName,
                "Unknown parameters, unable to continue execution, execute the original method!"
            )
            return
        }
        param.result = intValue
    }

    private fun hookRotateSuggestionClick() {
        val controllerClass = findClassIfExists(ROTATION_CONTROLLER) ?: return

        var hooked = false
        for (method in controllerClass.declaredMethods) {
            if (method.name.startsWith("onRotateSuggestionClick") &&
                method.parameterTypes.isNotEmpty() &&
                method.parameterTypes[0] == View::class.java
            ) {
                hookMethod(method, object : IMethodHook {
                    override fun after(param: HookParam) {
                        if (enable) {
                            showRotateSuggestion(param.thisObject)
                        }
                    }
                })
                hooked = true
            }
        }
        if (hooked) {
            return
        }

        val click = findDesugaredLambda(
            controllerClass, View.OnClickListener::class.java, "onClick",
            arrayOf(View::class.java)
        )
        if (click == null) {
            XposedLog.w(TAG, "Rotate suggestion click callback not found (neither inline nor desugared matched)")
            return
        }
        hookMethod(click.method, object : IMethodHook {
            override fun before(param: HookParam) {
                if (!enable) return
                val controller = getObjectField(param.thisObject, click.capturedField)
                    ?: return
                showRotateSuggestion(controller)
            }
        })
    }

    @Suppress("TooGenericExceptionCaught")
    private fun showRotateSuggestion(controller: Any) {
        try {
            BaseHook.callMethod(controller, "setRotateSuggestionButtonState", true, false)
        } catch (ignored: Throwable) {
            try {
                BaseHook.callMethod(controller, "setRotateSuggestionButtonState", true)
            } catch (alsoIgnored: Throwable) {
                XposedLog.e(TAG, "Neither setRotateSuggestionButtonState overload was found")
            }
        }
    }

    private class DesugaredLambda(
        val clazz: Class<*>,
        val method: Method,
        val capturedField: String
    )

    private fun findDesugaredLambda(
        ownerClass: Class<*>,
        functionalInterface: Class<*>?,
        methodName: String,
        paramTypes: Array<Class<*>>,
    ): DesugaredLambda? {
        val classLoader = ownerClass.classLoader ?: return null
        val ownerName = ownerClass.name
        var matched: DesugaredLambda? = null
        var hits = 0
        for (index in 0 until MAX_LAMBDA_INDEX) {
            val lambdaClass = try {
                Class.forName(ownerName + DESUGARED_PREFIX + index, false, classLoader)
            } catch (ignored: Throwable) {
                continue
            }
            if (functionalInterface != null && !functionalInterface.isAssignableFrom(lambdaClass)) {
                continue
            }
            val target = lambdaClass.declaredMethods.firstOrNull { method ->
                method.name == methodName && method.parameterTypes.contentEquals(paramTypes)
            } ?: continue
            val capturedFieldName = findCapturedField(lambdaClass, ownerClass) ?: continue
            hits++
            if (matched == null) {
                matched = DesugaredLambda(lambdaClass, target, capturedFieldName)
            }
        }
        val m = matched
        if (m != null && hits > 1) {
            XposedLog.w(TAG, "Matched $hits desugared lambda classes, using ${m.clazz.name}")
        }
        return matched
    }

    private fun findCapturedField(lambdaClass: Class<*>, ownerClass: Class<*>): String? {
        for (field in lambdaClass.declaredFields) {
            if (field.type == ownerClass) {
                return field.name
            }
        }
        return null
    }

    @Suppress("TooGenericExceptionCaught")
    private inline fun tryHook(what: String, register: () -> Unit) {
        try {
            register()
        } catch (e: Throwable) {
            XposedLog.w(TAG, "Skip hook $what: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun resolveContext(host: Any?, vararg prefer: String): Context? {
        host ?: return null
        for (name in prefer) {
            try {
                val value = getObjectField(host, name)
                if (value is Context) {
                    return value
                }
            } catch (ignored: Throwable) {
            }
        }
        return findContextByFieldType(host)
    }

    private fun findContextByFieldType(host: Any): Context? {
        var clazz: Class<*>? = host.javaClass
        while (clazz != null && clazz != Any::class.java) {
            val context = readContextFromDeclaredFields(clazz, host)
            if (context != null) {
                return context
            }
            clazz = clazz.superclass
        }
        return null
    }

    private fun readContextFromDeclaredFields(clazz: Class<*>, host: Any): Context? {
        for (field in clazz.declaredFields) {
            if (Modifier.isStatic(field.modifiers) ||
                !Context::class.java.isAssignableFrom(field.type)
            ) {
                continue
            }
            val value = try {
                field.isAccessible = true
                field.get(host)
            } catch (ignored: Throwable) {
                null
            }
            if (value is Context) {
                return value
            }
        }
        return null
    }

    private fun findFirstClass(candidateNames: Array<String>): Class<*>? {
        for (name in candidateNames) {
            val clazz = findClassIfExists(name)
            if (clazz != null) {
                return clazz
            }
        }
        return null
    }

    private fun ensureRotationObserver(navigationBar: Any, context: Context?) {
        if (isListen) return
        if (context == null) {
            XposedLog.e(TAG, lpparam.packageName, "context can't is null!")
            return
        }
        val contentObserver: ContentObserver =
            object : ContentObserver(Handler(context.mainLooper)) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    val isShow = getBoolean(context)
                    val rotation = getInt(context)
                    navigationBar.callMethod("onRotationProposal", rotation, isShow)
                }
            }

        context.contentResolver.registerContentObserver(
            Settings.System.getUriFor("rotation_button_data"), false, contentObserver
        )
        isListen = true
    }

    fun getScreenOrientation(context: Context): Int {
        val display = context.display
        val rotation = display.rotation
        return when (rotation) {
            Surface.ROTATION_0, Surface.ROTATION_180 -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            Surface.ROTATION_90, Surface.ROTATION_270 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun getData(context: Context): String? {
        return Settings.System.getString(context.contentResolver, "rotation_button_data")
    }

    private fun getBoolean(context: Context): Boolean {
        val data = getData(context) ?: return false
        val sp = data.split(",")
        return sp.getOrNull(1).orEmpty().contains("true")
    }

    private fun getInt(context: Context): Int {
        val data = getData(context) ?: return -1
        val sp = data.split(",")
        return sp.getOrNull(0)?.trim()?.toIntOrNull() ?: -1
    }
}
