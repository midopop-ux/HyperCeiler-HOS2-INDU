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

import android.net.Uri;

import com.sevtinge.hyperceiler.common.log.XposedLog;
import com.sevtinge.hyperceiler.libhook.base.BaseHook;

import java.lang.reflect.Method;
import java.net.URL;

import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam;
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook;

public class ThemeServerSwitch extends BaseHook {

    private static final String GLOBAL_THEME_HOST = "zhuti.intl.xiaomi.com";
    private static final String CHINA_THEME_HOST = "zhuti.xiaomi.com";
    private static final String GLOBAL_MARKET_HOST = "thm.market.intl.xiaomi.com";
    private static final String CHINA_MARKET_HOST = "thm.market.xiaomi.com";

    @Override
    public void init() {
        int attachedHooks = 0;

        // 1. Mark ThemeManager as a China build so it requests and renders China store features.
        Class<?> miuiBuildClass = findClassIfExists("miui.os.Build");
        if (miuiBuildClass != null) {
            try {
                setStaticBooleanField(miuiBuildClass, "IS_INTERNATIONAL_BUILD", false);
                attachedHooks++;
            } catch (Throwable t) {
                XposedLog.w(TAG, getPackageName(), "Failed to set miui.os.Build.IS_INTERNATIONAL_BUILD", t);
            }
            attachedHooks += hookMethodReturnFalse(miuiBuildClass, "isInternationalBuild");
        }

        Class<?> miuiUtilsClass = findClassIfExists("com.android.thememanager.basemodule.utils.MiuiUtils");
        if (miuiUtilsClass != null) {
            attachedHooks += hookMethodReturnFalse(miuiUtilsClass, "isInternationalBuild");
        }

        // 2. Rewrite known international theme hosts across both standard APIs and ThemeManager wrappers.
        IMethodHook redirectArgHook = new IMethodHook() {
            @Override
            public void before(HookParam param) {
                Object[] args = param.getArgs();
                if (args == null) return;
                for (int i = 0; i < args.length; i++) {
                    if (args[i] instanceof String url) {
                        String rewritten = rewriteThemeUrl(url);
                        if (rewritten != null) {
                            args[i] = rewritten;
                        }
                    }
                }
            }
        };

        IMethodHook redirectResultHook = new IMethodHook() {
            @Override
            public void after(HookParam param) {
                Object result = param.getResult();
                if (result instanceof String url) {
                    String rewritten = rewriteThemeUrl(url);
                    if (rewritten != null) {
                        param.setResult(rewritten);
                    }
                }
            }
        };

        attachedHooks += hookUrlMethod("com.thememanager.network.RequestUrl", "setBaseUrl", redirectArgHook);
        attachedHooks += hookUrlMethod("com.thememanager.network.RequestUrl", "getBaseUrl", redirectResultHook);
        attachedHooks += hookUrlMethod("com.theme.pet.net.RequestUrl", "setBaseUrl", redirectArgHook);
        attachedHooks += hookUrlMethod("com.theme.pet.net.RequestUrl", "getBaseUrl", redirectResultHook);
        attachedHooks += hookUrlMethod("com.android.thememanager.controller.online.RequestUrl", "setBaseUrl", redirectArgHook);
        attachedHooks += hookUrlMethod("com.android.thememanager.controller.online.RequestUrl", "getBaseUrl", redirectResultHook);
        attachedHooks += hookUrlMethod("okhttp3.HttpUrl", "parse", redirectArgHook);

        // Hook framework URL/Uri entry points so R8 obfuscation of OkHttp cannot bypass host redirection.
        try {
            attachedHooks += hookAllConstructors(URL.class, redirectArgHook).size();
        } catch (Throwable t) {
            XposedLog.w(TAG, getPackageName(), "Failed to hook java.net.URL constructors", t);
        }

        Method uriParse = findMethodExactIfExists(Uri.class, "parse", String.class);
        if (uriParse != null) {
            try {
                hookMethod(uriParse, redirectArgHook);
                attachedHooks++;
            } catch (Throwable t) {
                XposedLog.w(TAG, getPackageName(), "Failed to hook Uri.parse", t);
            }
        }

        XposedLog.i(TAG, getPackageName(), "ThemeServerSwitch active (" + attachedHooks + " hook points)");
    }

    private int hookMethodReturnFalse(Class<?> clazz, String methodName) {
        Method method = findMethodExactIfExists(clazz, methodName);
        if (method == null) return 0;
        try {
            hookMethod(method, returnConstant(false));
            return 1;
        } catch (Throwable t) {
            XposedLog.w(TAG, getPackageName(), "Failed to hook " + clazz.getName() + "#" + methodName, t);
            return 0;
        }
    }

    private int hookUrlMethod(String className, String methodName, IMethodHook hook) {
        Class<?> clazz = findClassIfExists(className);
        if (clazz == null) return 0;
        try {
            if ("getBaseUrl".equals(methodName)) {
                return hookAllMethods(clazz, methodName, hook).size();
            }
            Method method = findMethodExactIfExists(clazz, methodName, String.class);
            if (method == null) return 0;
            hookMethod(method, hook);
            return 1;
        } catch (Throwable t) {
            XposedLog.w(TAG, getPackageName(), "Failed to hook " + className + "#" + methodName, t);
            return 0;
        }
    }

    private static String rewriteThemeUrl(String url) {
        boolean changed = false;
        String updated = url;
        if (updated.contains(GLOBAL_THEME_HOST)) {
            updated = updated.replace(GLOBAL_THEME_HOST, CHINA_THEME_HOST);
            changed = true;
        }
        if (updated.contains(GLOBAL_MARKET_HOST)) {
            updated = updated.replace(GLOBAL_MARKET_HOST, CHINA_MARKET_HOST);
            changed = true;
        }
        return changed ? updated : null;
    }
}
