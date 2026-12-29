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
package com.sevtinge.hyperceiler.libhook.rules.securitycenter;

import android.content.Context;

import com.sevtinge.hyperceiler.libhook.base.BaseHook;
import com.sevtinge.hyperceiler.libhook.utils.hookapi.dexkit.IDexKit;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.base.BaseData;

import java.lang.reflect.Method;

public class UnlockCarSicknessRelief extends BaseHook {
    private Method mUnlockCarSicknessReliefMethod;
    private Method mUnlockCarSicknessRemindTimingMethod;

    @Override
    protected boolean useDexKit() {
        return true;
    }

    @Override
    protected boolean initDexKit() {
        mUnlockCarSicknessReliefMethod = optionalMember("UnlockCarSicknessRelief", new IDexKit() {
            @Override
            public BaseData dexkit(DexKitBridge bridge) throws ReflectiveOperationException {
                MethodData legacy = bridge.findMethod(FindMethod.create()
                        .matcher(MethodMatcher.create()
                            .usingStrings("is_support_carsick")
                            .returnType(boolean.class)
                            .paramTypes(Context.class)))
                    .singleOrNull();
                if (legacy != null) {
                    return legacy;
                }
                return bridge.findMethod(FindMethod.create()
                        .matcher(MethodMatcher.create()
                            .usingStrings("support_travel_comfort_solution")
                            .returnType(boolean.class)
                            .paramCount(0)))
                    .singleOrNull();
            }
        });
        mUnlockCarSicknessRemindTimingMethod = optionalMember("UnlockCarSicknessRemindTiming", new IDexKit() {
            @Override
            public BaseData dexkit(DexKitBridge bridge) throws ReflectiveOperationException {
                Class<?> fragmentClass = findClassIfExists("com.miui.carsickness.ui.CarSicknessReliefSettingsActivity$MotionSicknessReliefSettingsFragment");
                if (fragmentClass == null) {
                    return null;
                }
                MethodData methodData = bridge.findMethod(FindMethod.create()
                        .matcher(MethodMatcher.create()
                            .addCaller(MethodMatcher.create()
                                .declaredClass(fragmentClass)
                                .name("onCreatePreferences"))
                            .returnType(boolean.class)
                            .paramTypes(Context.class)))
                    .singleOrNull();
                return methodData;
            }
        });
        return mUnlockCarSicknessReliefMethod != null || mUnlockCarSicknessRemindTimingMethod != null;
    }

    @Override
    public void init() {
        if (mUnlockCarSicknessReliefMethod != null) {
            hookMethod(mUnlockCarSicknessReliefMethod, returnConstant(true));
        }
        if (mUnlockCarSicknessRemindTimingMethod != null) {
            hookMethod(mUnlockCarSicknessRemindTimingMethod, returnConstant(true));
        }
    }
}

