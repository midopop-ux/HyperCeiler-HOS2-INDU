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
package com.sevtinge.hyperceiler.libhook.rules.thememanager;

import com.sevtinge.hyperceiler.common.log.XposedLog;
import com.sevtinge.hyperceiler.libhook.base.BaseHook;

import java.lang.reflect.Method;

public class UnlockSuperIcons extends BaseHook {

    @Override
    public void init() {
        int attachedHooks = 0;

        // Only force Large/Super Icon support flags here; China store spoofing belongs in ThemeServerSwitch.
        attachedHooks += hookBooleanTrue(
                "com.android.thememanager.largeicon.LargeIconRuntimeManager",
                "supportLargeIcon"
        );
        attachedHooks += hookBooleanTrue(
                "com.android.thememanager.largeicon.LargeIconRuntimeManager",
                "isSupportLargeIcon"
        );
        attachedHooks += hookBooleanTrue(
                "com.android.thememanager.basemodule.utils.LargeIconHelper",
                "isSupportLargeIcon"
        );

        if (attachedHooks == 0) {
            XposedLog.w(TAG, getPackageName(), "No Super Icons support methods matched in this ThemeManager version");
        } else {
            XposedLog.i(TAG, getPackageName(), "UnlockSuperIcons active (" + attachedHooks + " hook points)");
        }
    }

    private int hookBooleanTrue(String className, String methodName) {
        Class<?> clazz = findClassIfExists(className);
        if (clazz == null) return 0;
        Method method = findMethodExactIfExists(clazz, methodName);
        if (method == null) return 0;
        try {
            hookMethod(method, returnConstant(true));
            return 1;
        } catch (Throwable t) {
            XposedLog.w(TAG, getPackageName(), "Failed to hook " + className + "#" + methodName, t);
            return 0;
        }
    }
}
