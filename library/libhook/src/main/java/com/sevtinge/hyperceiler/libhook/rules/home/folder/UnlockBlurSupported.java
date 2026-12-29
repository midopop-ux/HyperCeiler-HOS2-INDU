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
package com.sevtinge.hyperceiler.libhook.rules.home.folder;

import android.graphics.Rect;
import android.view.View;

import com.sevtinge.hyperceiler.libhook.base.BaseHook;
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook;

import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam;

public class UnlockBlurSupported extends BaseHook {
    @Override
    public void init() {
        Class<?> blurUtilities = findClassIfExists("com.miui.home.launcher.common.BlurUtilities");
        if (blurUtilities == null) {
            blurUtilities = findClassIfExists("com.miui.home.common.utils.BlurUtilities");
        }
        Class<?> deviceConfig = findClassIfExists("com.miui.home.launcher.DeviceConfig");
        if (deviceConfig == null) {
            deviceConfig = findClassIfExists("com.miui.home.common.device.DeviceConfigs");
        }
        final Class<?> configClass = deviceConfig;
        final java.lang.reflect.Method isDefaultIconMethod =
            configClass != null ? findMethodExactIfExists(configClass, "isDefaultIcon") : null;
        if (blurUtilities != null && isDefaultIconMethod != null && findMethodExactIfExists(blurUtilities, "isBlurSupported") != null) {
            findAndHookMethod(blurUtilities,
                "isBlurSupported",
                new IMethodHook() {
                    @Override
                    public void before(HookParam param) {
                        Object isDefault = callStaticMethod(configClass, "isDefaultIcon");
                        if (Boolean.FALSE.equals(isDefault)) {
                            param.setResult(true);
                        }
                    }
                }
            );
        }

        Class<?> folderContainer = findClassIfExists("com.miui.home.launcher.folder.LauncherFolder2x2IconContainer");
        if (folderContainer != null && findMethodExactIfExists(folderContainer, "resolveTopPadding", Rect.class) != null) {
            findAndHookMethod(folderContainer,
                "resolveTopPadding", Rect.class, new IMethodHook() {
                    @Override
                    public void before(HookParam param) {
                        View view = (View) param.getThisObject();
                        callMethod(view,
                            "setPadding", 0,
                            callMethod(param.getThisObject(),
                                "getMContainerPaddingTop"), 0, 0);
                        param.setResult(null);
                    }
                }
            );
        } else if (deviceConfig != null) {
            if (findMethodExactIfExists(deviceConfig, "isUseDefaultIconFolder1x1") != null) {
                findAndHookMethod(deviceConfig, "isUseDefaultIconFolder1x1", new IMethodHook() {
                    @Override
                    public void before(HookParam param) {
                        param.setResult(true);
                    }
                });
            }
            if (findMethodExactIfExists(deviceConfig, "isUseDefaultIconFolderLarge") != null) {
                findAndHookMethod(deviceConfig, "isUseDefaultIconFolderLarge", new IMethodHook() {
                    @Override
                    public void before(HookParam param) {
                        param.setResult(true);
                    }
                });
            }
        }
    }
}
