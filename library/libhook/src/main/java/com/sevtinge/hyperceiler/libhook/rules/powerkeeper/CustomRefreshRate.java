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
package com.sevtinge.hyperceiler.libhook.rules.powerkeeper;

import com.sevtinge.hyperceiler.libhook.base.BaseHook;
import com.sevtinge.hyperceiler.libhook.utils.hookapi.dexkit.IDexKit;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.base.BaseData;

import java.lang.reflect.Method;

import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam;
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook;

public class CustomRefreshRate extends BaseHook {
    private Method mFucSwitchMethod;

    @Override
    protected boolean useDexKit() {
        return true;
    }

    @Override
    protected boolean initDexKit() {
        // Target DisplayFrameSetting#parseCustomModeSwitchFromDb(String)V, the writer of static String mIsCustomFpsSwitch.
        // The previous boolean+two-string query matched 0 methods across PowerKeeper versions.
        mFucSwitchMethod = optionalMember("FucSwitchByName", new IDexKit() {
            @Override
            public BaseData dexkit(DexKitBridge bridge) throws ReflectiveOperationException {
                MethodData methodData = bridge.findMethod(FindMethod.create()
                        .matcher(MethodMatcher.create()
                                .declaredClass("com.miui.powerkeeper.statemachine.DisplayFrameSetting")
                                .name("parseCustomModeSwitchFromDb")
                                .paramTypes("java.lang.String")
                                .returnType(void.class)
                        )).singleOrNull();
                return methodData;
            }
        });
        if (mFucSwitchMethod == null) {
            mFucSwitchMethod = optionalMember("FucSwitchByString", new IDexKit() {
                @Override
                public BaseData dexkit(DexKitBridge bridge) throws ReflectiveOperationException {
                    MethodData methodData = bridge.findMethod(FindMethod.create()
                            .matcher(MethodMatcher.create()
                                    .usingStrings("custom_mode_switch")
                                    .paramTypes("java.lang.String")
                                    .returnType(void.class)
                            )).singleOrNull();
                    return methodData;
                }
            });
        }
        return mFucSwitchMethod != null;
    }

    @Override
    public void init() {
        if (mFucSwitchMethod == null) return;
        hookMethod(mFucSwitchMethod, new IMethodHook() {
            @Override
            public void before(HookParam param) {
                // Pre-set static String mIsCustomFpsSwitch before DB parsing; non-empty OEM config still overwrites it.
                com.sevtinge.hyperceiler.libhook.base.BaseHook.setObjectField(param.getThisObject(), "mIsCustomFpsSwitch", "true");
            }
        });
    }
}
