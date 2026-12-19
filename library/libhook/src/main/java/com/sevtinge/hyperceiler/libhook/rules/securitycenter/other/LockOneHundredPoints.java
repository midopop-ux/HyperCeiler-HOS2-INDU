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
package com.sevtinge.hyperceiler.libhook.rules.securitycenter.other;

import android.view.View;

import com.sevtinge.hyperceiler.common.log.XposedLog;
import com.sevtinge.hyperceiler.libhook.base.BaseHook;

import java.lang.reflect.Method;

import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam;
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook;

/**
 * Locks SecurityCenter scan score at 100 points and disables deduction / risk penalties.
 */
public class LockOneHundredPoints extends BaseHook {

    @Override
    public void init() {
        int attachedHooks = 0;

        // Disable "Optimize" button click.
        Class<?> mainContentFrame = findClassIfExists("com.miui.securityscan.ui.main.MainContentFrame");
        Method onClickMethod = mainContentFrame != null
                ? findMethodExactIfExists(mainContentFrame, "onClick", View.class)
                : null;
        if (onClickMethod != null) {
            hookMethod(onClickMethod, returnConstant(null));
            attachedHooks++;
        }

        Class<?> scoreManagerClass = findClassIfExists("com.miui.securityscan.scanner.ScoreManager");
        if (scoreManagerClass == null) {
            XposedLog.w(TAG, getPackageName(), "ScoreManager not found; attached=" + attachedHooks);
            return;
        }

        // Only hook no-arg int getters so obfuscation changes never return ints from unrelated methods.
        attachedHooks += hookIntGetters(scoreManagerClass, new String[]{"getScore", "getPredictScore", "i", "r"}, 100);
        attachedHooks += hookIntGetters(scoreManagerClass, new String[]{"getMinusScore", "getMinusPredictScore", "p", "k", "y"}, 0);

        // Only hook known semantic risk-app mutators instead of every void(String) method in ScoreManager.
        for (String name : new String[]{"addRiskApp", "addDangerApp", "addVirus"}) {
            Method m = findMethodExactIfExists(scoreManagerClass, name, String.class);
            if (m != null && m.getReturnType() == void.class) {
                hookMethod(m, returnConstant(null));
                attachedHooks++;
            }
        }

        if (attachedHooks == 0) {
            XposedLog.w(TAG, getPackageName(), "No ScoreManager hooks matched in this SecurityCenter version");
        } else {
            XposedLog.i(TAG, getPackageName(), "LockOneHundredPoints active (" + attachedHooks + " hook points)");
        }
    }

    private int hookIntGetters(Class<?> clazz, String[] names, int value) {
        int count = 0;
        for (String methodName : names) {
            Method m = findMethodExactIfExists(clazz, methodName);
            if (m != null && m.getReturnType() == int.class && m.getParameterCount() == 0) {
                try {
                    hookMethod(m, new IMethodHook() {
                        @Override
                        public void before(HookParam param) {
                            param.setResult(value);
                        }
                    });
                    count++;
                } catch (Throwable t) {
                    XposedLog.w(TAG, getPackageName(), "Failed to hook " + clazz.getName() + "#" + methodName, t);
                }
            }
        }
        return count;
    }
}
