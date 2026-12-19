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

package com.sevtinge.hyperceiler.libhook.rules.analytics;

import android.content.Context;

import com.sevtinge.hyperceiler.common.log.XposedLog;
import com.sevtinge.hyperceiler.libhook.base.BaseHook;
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook;
import com.sevtinge.hyperceiler.libhook.utils.hookapi.dexkit.IDexKit;
import com.sevtinge.hyperceiler.libhook.utils.hookapi.dexkit.IDexKitList;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.BaseDataList;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.MethodDataList;
import org.luckypray.dexkit.result.base.BaseData;

import java.lang.reflect.Method;
import java.util.List;

import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam;

// from https://github.com/gykkuo/MIUI_NoGuard/blob/master/app/src/main/java/cn/fyyr/noguardpls/MainHook.java
public class FuckMiuiUpload extends BaseHook {

    private List<Method> mUsageJsonProcessers;

    private Class<?> mNetworkUtil;

    private Method mNetworkA;
    private Method mNetworkB;
    private Method mNetworkC;

    @Override
    protected boolean useDexKit() {
        return true;
    }

    @Override
    protected boolean initDexKit() {
        mUsageJsonProcessers = requiredMemberList("UsageJsonProcesser", new IDexKitList() {
            @Override
            public BaseDataList<MethodData> dexkit(DexKitBridge bridge) throws ReflectiveOperationException {
                MethodDataList methodData = bridge.findMethod(FindMethod.create()
                    .matcher(MethodMatcher.create()
                        .usingStrings("Don't collect usage below Android KK 4.4")
                    )
                );
                return methodData;
            }
        });

        // Use the exact log string anchor and optional lookups so UsageJsonProcesser stays active on R8-merged builds.
        mNetworkUtil = optionalMember("NetworkUtil", new IDexKit() {
            @Override
            public BaseData dexkit(DexKitBridge bridge) throws ReflectiveOperationException {
                ClassData clazzData = bridge.findClass(FindClass.create()
                    .matcher(ClassMatcher.create()
                        .usingStrings("isNetworkConnected exception")
                    )).singleOrNull();
                return clazzData;
            }
        });

        // Require "2G" so R8-merged builds do not misidentify getCoreVersionCode() as the network type getter.
        mNetworkA = mNetworkUtil == null ? null : optionalMember("NetworkA", new IDexKit() {
            @Override
            public BaseData dexkit(DexKitBridge bridge) throws ReflectiveOperationException {
                MethodData methodData = bridge.findMethod(FindMethod.create()
                    .matcher(MethodMatcher.create()
                        .declaredClass(mNetworkUtil)
                        .paramTypes(Context.class)
                        .returnType(int.class)
                        .usingStrings("2G")
                    )).singleOrNull();
                return methodData;
            }
        });

        mNetworkB = mNetworkUtil == null ? null : optionalMember("NetworkB", new IDexKit() {
            @Override
            public BaseData dexkit(DexKitBridge bridge) throws ReflectiveOperationException {
                MethodData methodData = bridge.findMethod(FindMethod.create()
                    .matcher(MethodMatcher.create()
                        .declaredClass(mNetworkUtil)
                        .paramTypes(Context.class)
                        .returnType(String.class)
                        .usingStrings("2G")
                    )).singleOrNull();
                return methodData;
            }
        });

        mNetworkC = mNetworkUtil == null ? null : optionalMember("NetworkC", new IDexKit() {
            @Override
            public BaseData dexkit(DexKitBridge bridge) throws ReflectiveOperationException {
                MethodData methodData = bridge.findMethod(FindMethod.create()
                    .matcher(MethodMatcher.create()
                        .declaredClass(mNetworkUtil)
                        .paramCount(0)
                        .returnType(boolean.class)
                        .usingStrings("isNetworkConnected exception")
                    )).singleOrNull();
                return methodData;
            }
        });

        return true;
    }

    private static void hookIfPresent(Method method, IMethodHook callback) {
        if (method != null) {
            hookMethod(method, callback);
        }
    }

    @Override
    public void init() {

        for (Method method : mUsageJsonProcessers) {
            try {
                hookMethod(method, new IMethodHook() {
                    @Override
                    public void before(HookParam param) {
                        param.setResult(null);
                    }
                });
            } catch (Exception e) {
                XposedLog.e(TAG, getPackageName(), e);
            }
        }

        hookIfPresent(mNetworkA, new IMethodHook() {
            @Override
            public void before(HookParam param) {
                param.setResult(0);
            }
        });

        hookIfPresent(mNetworkB, new IMethodHook() {
            @Override
            public void before(HookParam param) {
                param.setResult("NONE");
            }
        });

        hookIfPresent(mNetworkC, new IMethodHook() {
            @Override
            public void before(HookParam param) {
                param.setResult(false);
            }
        });

        /*int needmod = 0;
        Class<?> classs = null;
        // com.miui.analytics.onetrack.p.x.w
        // com.miui.analytics.onetrack.p.f0.x(JJZ)
        try {
            classs = findClass("com.miui.analytics.onetrack.p.u");
            findAndHookMethod(classs, "w", long.class, long.class, new IMethodHook() {
                @Override
                public void before(HookParam param) {
                    param.setResult(null);
                }
            });

            needmod++;
        } catch (NoSuchMethodError err) {
            XposedLog.e(TAG, getPackageName(), err.toString());
        }
        // com.miui.analytics.c.f.l.y
        // com.miui.analytics.d.f.o.y
        try {
            classs = findClass("com.miui.analytics.c.f.k");
            findAndHookMethod(classs, "y", long.class, long.class, new IMethodHook() {
                @Override
                public void before(HookParam param) {
                    // XposedBridge.log("com.miui.analytics:执行拦截！ --- 2");
                    param.setResult(null);
                }
            });
            needmod++;
        } catch (NoSuchMethodError err) {
            XposedLog.e(TAG, getPackageName(), err.toString());
        }
        try {
            classs = findClass("com.miui.analytics.onetrack.q.c");
            // com.miui.analytics.onetrack.q.c.a
            try {
                findAndHookMethod(classs, "a", Context.class, new IMethodHook() {
                    @Override
                    public void before(HookParam param) {
                        // XposedBridge.log("com.miui.analytics:执行拦截！ --- 3");
                        param.setResult(0);
                    }
                });
                needmod++;
            } catch (NoSuchMethodError err) {
                XposedLog.e(TAG, getPackageName(), err.toString());
            }
            // com.miui.analytics.onetrack.q.c.b
            try {
                findAndHookMethod(classs, "b", Context.class, new IMethodHook() {
                    @Override
                    public void before(HookParam param) {
                        // XposedBridge.log("com.miui.analytics:执行拦截！ --- 4");
                        param.setResult("NONE");
                    }
                });
                needmod++;
            } catch (NoSuchMethodError err) {
                XposedLog.e(TAG, getPackageName(), err.toString());
            }
            // com.miui.analytics.onetrack.q.c.c
            try {
                findAndHookMethod(classs, "c", new IMethodHook() {
                    @Override
                    public void before(HookParam param) {
                        // XposedBridge.log("com.miui.analytics:执行拦截！ --- 5");
                        param.setResult(false);
                    }
                });
                needmod++;
            } catch (NoSuchMethodError err) {
                XposedLog.e(TAG, getPackageName(), err.toString());
            }
        } catch (NoSuchMethodError err) {
            XposedLog.e(TAG, getPackageName(), err.toString());
        }*/
    }
}

