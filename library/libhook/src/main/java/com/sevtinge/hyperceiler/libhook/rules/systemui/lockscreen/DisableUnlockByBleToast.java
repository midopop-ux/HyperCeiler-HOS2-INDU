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
package com.sevtinge.hyperceiler.libhook.rules.systemui.lockscreen;

import android.content.Context;
import android.content.res.Resources;
import android.widget.Toast;

import com.sevtinge.hyperceiler.libhook.base.BaseHook;
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam;

public class DisableUnlockByBleToast extends BaseHook {
    private static final String BLE_UNLOCK_MSG_RES =
        "com.android.systemui:string/miui_keyguard_ble_unlock_succeed_msg";

    private final AtomicInteger mBleUnlockDepth = new AtomicInteger(0);
    private final Set<Toast> mSuppressedToasts =
        Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    @Override
    public void init() {
        IMethodHook unlockScopeHook = new IMethodHook() {
            @Override
            public void before(HookParam param) {
                mBleUnlockDepth.incrementAndGet();
            }

            @Override
            public void after(HookParam param) {
                mBleUnlockDepth.updateAndGet(v -> v > 0 ? v - 1 : 0);
            }
        };

        // Register Toast hooks once instead of stacking new hooks on every unlock attempt
        findAndHookMethod(Toast.class, "makeText", Context.class, int.class, int.class, new IMethodHook() {
            @Override
            public void after(HookParam param) {
                if (mBleUnlockDepth.get() <= 0) return;
                Object[] args = param.getArgs();
                if (!(args[0] instanceof Context context) || !(args[1] instanceof Integer resId)) return;
                if (!(param.getResult() instanceof Toast toast)) return;
                try {
                    String resName = context.getResources().getResourceName(resId);
                    if (Objects.equals(resName, BLE_UNLOCK_MSG_RES)) {
                        mSuppressedToasts.add(toast);
                    }
                } catch (Resources.NotFoundException ignored) {
                }
            }
        });

        findAndHookMethod(Toast.class, "show", new IMethodHook() {
            @Override
            public void before(HookParam param) {
                if (param.getThisObject() instanceof Toast toast && mSuppressedToasts.remove(toast)) {
                    param.setResult(null);
                }
            }
        });

        Class<?> securityContainerCb = findClassIfExists("com.android.keyguard.KeyguardSecurityContainerController$3");
        Class<?> securityMode = findClassIfExists("com.android.keyguard.KeyguardSecurityModel$SecurityMode");
        if (securityContainerCb != null && securityMode != null) {
            findAndHookMethod(securityContainerCb, "dismiss", boolean.class, int.class, boolean.class, securityMode, unlockScopeHook);
        }

        Class<?> bleUnlockHelper = findClassIfExists("com.android.keyguard.MiuiBleUnlockHelper");
        if (bleUnlockHelper != null) {
            findAndHookMethod(bleUnlockHelper, "tryUnlockByBle", unlockScopeHook);
        }
    }
}
