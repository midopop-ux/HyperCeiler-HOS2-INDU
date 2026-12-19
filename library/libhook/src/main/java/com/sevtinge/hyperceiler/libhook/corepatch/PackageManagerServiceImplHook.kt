package com.sevtinge.hyperceiler.libhook.corepatch

import android.content.Context
import com.sevtinge.hyperceiler.libhook.corepatch.CorePatchConfig as Config
import com.sevtinge.hyperceiler.libhook.corepatch.XposedHelper.findClassIfExists
import com.sevtinge.hyperceiler.libhook.corepatch.XposedHelper.hookBefore

object PackageManagerServiceImplHook : BaseHook() {
    override val name = "PackageManagerServiceImplHook"

    override fun hook() {
        val packageManagerServiceImplClazz =
            findClassIfExists("com.android.server.pm.PackageManagerServiceImpl") ?: return
        val verifyInstallFromShellMethod =
            packageManagerServiceImplClazz.declaredMethods.firstOrNull { method ->
                method.name == "verifyInstallFromShell" &&
                    method.parameterTypes.contentEquals(
                        arrayOf(Context::class.java, Int::class.javaPrimitiveType, String::class.java)
                    )
            } ?: return
        hookBefore(verifyInstallFromShellMethod) { callback ->
            if (Config.isDisableHyperOsAdbInstallRestrictionsEnabled()) {
                callback.returnAndSkip(null)
            }
        }
    }
}
