package com.sevtinge.hyperceiler.libhook.corepatch

import android.annotation.SuppressLint
import android.os.Build
import com.sevtinge.hyperceiler.libhook.corepatch.CorePatchConfig as Config
import com.sevtinge.hyperceiler.libhook.corepatch.XposedHelper.findClassIfExists
import com.sevtinge.hyperceiler.libhook.corepatch.XposedHelper.hookAfter
import com.sevtinge.hyperceiler.libhook.corepatch.XposedHelper.log

object IdmapManagerHook : BaseHook() {
    override val name = "IdmapManagerHook"

    @SuppressLint("PrivateApi")
    override fun hook() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return

        val idmapManagerClazz = findClassIfExists("com.android.server.om.IdmapManager") ?: return
        val policySignature = runCatching {
            findClassIfExists("android.os.OverlayablePolicy")
                ?.getField("SIGNATURE")
                ?.getInt(null)
        }.getOrNull()
        if (policySignature == null) {
            log("[$name] OverlayablePolicy.SIGNATURE is unavailable")
            return
        }

        val calculateFulfilledPoliciesMethod = idmapManagerClazz.declaredMethods.firstOrNull { method ->
            method.name == "calculateFulfilledPolicies" && method.returnType == Int::class.javaPrimitiveType
        } ?: return

        hookAfter(calculateFulfilledPoliciesMethod) { callback ->
            if (!Config.isBypassOverlaySignatureEnabled() || callback.throwable != null) {
                return@hookAfter
            }
            val current = callback.result as? Int ?: return@hookAfter
            callback.result = current or policySignature
        }
    }
}
