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
package com.sevtinge.hyperceiler.libhook.rules.systemui.navigation;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.provider.Settings;
import android.view.Display;
import android.view.Surface;
import android.view.View;

import androidx.annotation.Nullable;

import com.sevtinge.hyperceiler.common.log.XposedLog;
import com.sevtinge.hyperceiler.common.utils.PrefsBridge;
import com.sevtinge.hyperceiler.libhook.base.BaseHook;
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;

import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam;
import io.github.libxposed.api.XposedInterface;

public class RotationButton extends BaseHook {
    private static final ThreadLocal<Boolean> sForceAttachedToWindow = new ThreadLocal<>();

    /**
     * NavigationBar / NavigationBarView moved under the views subpackage in newer systems.
     * Try both candidate class paths instead of gating on OS version.
     */
    private static final String[] NAV_BAR_CANDIDATES = {
        "com.android.systemui.navigationbar.views.NavigationBar",
        "com.android.systemui.navigationbar.NavigationBar",
    };
    private static final String[] NAV_BAR_VIEW_CANDIDATES = {
        "com.android.systemui.navigationbar.views.NavigationBarView",
        "com.android.systemui.navigationbar.NavigationBarView",
    };
    private static final String ROTATION_CONTROLLER =
        "com.android.systemui.shared.rotation.RotationButtonController";
    /** Upper bound for desugared lambda suffix enumeration. */
    private static final int MAX_LAMBDA_INDEX = 64;
    /** Desugared synthetic lambda class prefix emitted by D8/R8. */
    private static final String DESUGARED_PREFIX = "$$ExternalSyntheticLambda";
    boolean isListen = false;
    boolean enable = PrefsBridge.getStringAsInt("system_framework_other_rotation_button_int", 0) != 1;

    @Override
    public void init() {
        Class<?> navigationBarClass = findFirstClass(NAV_BAR_CANDIDATES);
        if (navigationBarClass != null) {
            hookAllConstructors(navigationBarClass,
                new IMethodHook() {
                    @Override
                    public void after(HookParam param) {
                        if (!enable) return;
                        ensureRotationObserver(param.getThisObject(), resolveContext(param.getThisObject()));
                    }
                }
            );
        }

        hookOrientationSupplier();

        // Register each hook point independently so missing targets do not abort subsequent hooks.
        tryHook("CommandQueue#onProposedRotationChanged", () ->
            findAndHookMethod("com.android.systemui.statusbar.CommandQueue",
                "onProposedRotationChanged", int.class, boolean.class,
                new IMethodHook() {
                    @Override
                    public void before(HookParam param) {
                        if (!enable) {
                            return;
                        }
                        Context context = resolveContext(param.getThisObject());
                        if (context == null) {
                            try {
                                context = resolveContext(getObjectField(param.getThisObject(), "mDumpHandler"));
                            } catch (Throwable ignored) {
                            }
                        }
                        if (context != null) {
                            setData(context, param.getArgs()[0] + "," + param.getArgs()[1]);
                        }
                        param.setResult(null);
                    }
                }));

        // Prefer chained hook so NavigationBar.onRotationProposal still executes with forced attachment state.
        boolean attachedChained = tryHook("View#isAttachedToWindow", () ->
            findAndChainMethod(View.class, "isAttachedToWindow",
                chain -> {
                    if (Boolean.TRUE.equals(sForceAttachedToWindow.get())) {
                        return true;
                    }
                    return chain.proceed();
                }));

        boolean proposalChained = navigationBarClass != null && tryHook("NavigationBar#onRotationProposal", () ->
            findAndChainMethod(navigationBarClass,
                "onRotationProposal", int.class, boolean.class,
                (XposedInterface.Hooker) chain -> {
                    if (!enable) {
                        return null;
                    }
                    sForceAttachedToWindow.set(true);
                    try {
                        return chain.proceed();
                    } finally {
                        sForceAttachedToWindow.remove();
                    }
                }));

        if (!(attachedChained && proposalChained)) {
            // Fallback: swallow rotation proposal directly when chaining is unavailable.
            IMethodHook swallowProposal = new IMethodHook() {
                @Override
                public void before(HookParam param) {
                    if (enable) {
                        param.setResult(null);
                    }
                }
            };
            tryHook("RotationButtonController#onRotationProposal", () ->
                findAndHookMethod(ROTATION_CONTROLLER, "onRotationProposal",
                    int.class, boolean.class, swallowProposal));
            if (navigationBarClass != null) {
                tryHook("NavigationBar#onRotationProposal(swallow)", () ->
                    findAndHookMethod(navigationBarClass, "onRotationProposal",
                        int.class, boolean.class, swallowProposal));
            }
        }

        hookRotateSuggestionClick();
    }

    private void ensureRotationObserver(Object navigationBar, Context context) {
        if (isListen || navigationBar == null) {
            return;
        }
        if (context == null) {
            XposedLog.e(TAG, "context can't is null!");
            return;
        }
        ContentObserver contentObserver = new ContentObserver(new Handler(context.getMainLooper())) {
            @Override
            public void onChange(boolean selfChange, @Nullable Uri uri) {
                boolean isShow = getBoolean(context);
                int rotation = getInt(context);
                callMethod(navigationBar, "onRotationProposal", rotation, isShow);
            }
        };
        context.getContentResolver().registerContentObserver(Settings.System.getUriFor("rotation_button_data"),
            false, contentObserver);
        isListen = true;
    }

    /** Override suggested orientation based on current screen orientation when context is available. */
    private void applyForcedOrientation(HookParam param, @Nullable Object owner) {
        if (owner == null) {
            return;
        }
        Context lightContext = resolveContext(owner, "mLightContext");
        if (lightContext == null) {
            return;
        }
        int intValue = switch (getScreenOrientation(lightContext)) {
            case 0 -> 1;
            case 1 -> 0;
            default -> -1;
        };
        if (intValue == -1) {
            XposedLog.e(TAG, "Unknown parameters, unable to continue execution, execute the original method!");
            return;
        }
        param.setResult(intValue);
    }

    /**
     * Locate the orientation supplier either as an inline lambda method on NavigationBarView
     * or as a desugared Supplier lambda class using structural matching.
     */
    private void hookOrientationSupplier() {
        IMethodHook forceOrientation = new IMethodHook() {
            @Override
            public void before(HookParam param) {
                if (enable) {
                    applyForcedOrientation(param, param.getThisObject());
                }
            }
        };
        for (String candidate : NAV_BAR_VIEW_CANDIDATES) {
            if (hookOrientationFrom(candidate, forceOrientation)) {
                break;
            }
        }
    }

    /** Try inline lambda form first, then desugared Supplier class on the candidate view class. */
    private boolean hookOrientationFrom(String candidate, IMethodHook forceOrientation) {
        Class<?> viewClass = findClassIfExists(candidate);
        if (viewClass == null) {
            return false;
        }
        if (hookInlineOrientation(viewClass, forceOrientation)) {
            return true;
        }
        DesugaredLambda supplier = findDesugaredLambda(viewClass,
            java.util.function.Supplier.class, "get", new Class<?>[0]);
        if (supplier == null) {
            return false;
        }
        hookMethod(supplier.method, new IMethodHook() {
            @Override
            public void before(HookParam param) {
                if (!enable) {
                    return;
                }
                applyForcedOrientation(param, getObjectField(param.getThisObject(), supplier.capturedField));
            }
        });
        return true;
    }

    /** Inline synthetic orientation supplier: lambda$ prefix, 0 params, int/Integer/Object return type. */
    private boolean hookInlineOrientation(Class<?> viewClass, IMethodHook forceOrientation) {
        boolean hooked = false;
        for (Method method : viewClass.getDeclaredMethods()) {
            if (isInlineOrientationSupplier(method)) {
                hookMethod(method, forceOrientation);
                hooked = true;
            }
        }
        return hooked;
    }

    private static boolean isInlineOrientationSupplier(Method method) {
        Class<?> returnType = method.getReturnType();
        return method.getParameterTypes().length == 0
                && (returnType == int.class || returnType == Integer.class || returnType == Object.class)
                && method.getName().startsWith("lambda$");
    }

    /**
     * Hook rotate suggestion button click callback via direct controller method or desugared View.OnClickListener.
     */
    private void hookRotateSuggestionClick() {
        Class<?> controllerClass = findClassIfExists(ROTATION_CONTROLLER);
        if (controllerClass == null) {
            return;
        }
        IMethodHook afterClick = new IMethodHook() {
            @Override
            public void after(HookParam param) {
                if (enable) {
                    hideRotateSuggestion(param.getThisObject());
                }
            }
        };
        if (!hookInlineClickCallbacks(controllerClass, afterClick)) {
            hookDesugaredClickCallback(controllerClass);
        }
    }

    private boolean hookInlineClickCallbacks(Class<?> controllerClass, IMethodHook afterClick) {
        boolean hooked = false;
        for (Method method : controllerClass.getDeclaredMethods()) {
            if (isRotateSuggestionClick(method)) {
                hookMethod(method, afterClick);
                hooked = true;
            }
        }
        return hooked;
    }

    private static boolean isRotateSuggestionClick(Method method) {
        return method.getName().startsWith("onRotateSuggestionClick")
                && method.getParameterTypes().length > 0
                && method.getParameterTypes()[0] == View.class;
    }

    private void hookDesugaredClickCallback(Class<?> controllerClass) {
        DesugaredLambda click = findDesugaredLambda(controllerClass,
            View.OnClickListener.class, "onClick", new Class<?>[]{View.class});
        if (click == null) {
            XposedLog.w(TAG, "Rotate suggestion click callback not found (neither inline nor desugared matched)");
            return;
        }
        hookMethod(click.method, new IMethodHook() {
            @Override
            public void before(HookParam param) {
                if (!enable) {
                    return;
                }
                Object controller = getObjectField(param.getThisObject(), click.capturedField);
                if (controller != null) {
                    hideRotateSuggestion(controller);
                }
            }
        });
    }

    private static final class DesugaredLambda {
        final Class<?> clazz;
        final Method method;
        final String capturedField;

        DesugaredLambda(Class<?> clazz, Method method, String capturedField) {
            this.clazz = clazz;
            this.method = method;
            this.capturedField = capturedField;
        }
    }

    /** Enumerate desugared lambda classes matching functional interface, signature, and captured owner field. */
    private DesugaredLambda findDesugaredLambda(Class<?> ownerClass, Class<?> functionalInterface,
                                                String methodName, Class<?>[] paramTypes) {
        ClassLoader classLoader = ownerClass.getClassLoader();
        if (classLoader == null) {
            return null;
        }
        String ownerName = ownerClass.getName();
        DesugaredLambda matched = null;
        int hits = 0;
        for (int index = 0; index < MAX_LAMBDA_INDEX; index++) {
            DesugaredLambda candidate = matchDesugaredLambda(
                ownerName + DESUGARED_PREFIX + index, ownerClass, classLoader,
                functionalInterface, methodName, paramTypes);
            if (candidate != null) {
                hits++;
                if (matched == null) {
                    matched = candidate;
                }
            }
        }
        if (matched != null && hits > 1) {
            XposedLog.w(TAG, "Matched " + hits + " desugared lambda classes, using " + matched.clazz.getName());
        }
        return matched;
    }

    @Nullable
    private DesugaredLambda matchDesugaredLambda(String lambdaName, Class<?> ownerClass, ClassLoader classLoader,
                                                 @Nullable Class<?> functionalInterface,
                                                 String methodName, Class<?>[] paramTypes) {
        Class<?> lambdaClass = loadClassQuietly(lambdaName, classLoader);
        if (lambdaClass == null) {
            return null;
        }
        if (functionalInterface != null && !functionalInterface.isAssignableFrom(lambdaClass)) {
            return null;
        }
        Method target = findMethodBySignature(lambdaClass, methodName, paramTypes);
        if (target == null) {
            return null;
        }
        String capturedFieldName = findCapturedField(lambdaClass, ownerClass);
        if (capturedFieldName == null) {
            return null;
        }
        return new DesugaredLambda(lambdaClass, target, capturedFieldName);
    }

    @Nullable
    private static Class<?> loadClassQuietly(String className, ClassLoader classLoader) {
        try {
            return classLoader.loadClass(className);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static Method findMethodBySignature(Class<?> clazz, String methodName, Class<?>[] paramTypes) {
        Method matched = null;
        for (Method method : clazz.getDeclaredMethods()) {
            if (method.getName().equals(methodName)
                    && Arrays.equals(method.getParameterTypes(), paramTypes)) {
                matched = method;
            }
        }
        return matched;
    }

    private boolean tryHook(String what, Runnable register) {
        try {
            register.run();
            return true;
        } catch (Throwable e) {
            XposedLog.w(TAG, "Skip hook " + what + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return false;
        }
    }

    /** Resolve a Context field by preferred field names first, then by Context field type across superclasses. */
    private Context resolveContext(@Nullable Object host, String... prefer) {
        if (host == null) {
            return null;
        }
        for (String name : prefer) {
            try {
                Object value = getObjectField(host, name);
                if (value instanceof Context) {
                    return (Context) value;
                }
            } catch (Throwable ignored) {
            }
        }
        for (Class<?> clazz = host.getClass(); clazz != null && clazz != Object.class; clazz = clazz.getSuperclass()) {
            Context found = firstContextField(host, clazz);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    @Nullable
    private Context firstContextField(Object host, Class<?> clazz) {
        for (Field field : clazz.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || !Context.class.isAssignableFrom(field.getType())) {
                continue;
            }
            try {
                Object value = getObjectField(host, field.getName());
                if (value instanceof Context) {
                    return (Context) value;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** Hide rotate suggestion button across 1-arg and 2-arg controller overloads. */
    private void hideRotateSuggestion(Object controller) {
        try {
            callMethod(controller, "setRotateSuggestionButtonState", false, true);
        } catch (Throwable ignored) {
            try {
                callMethod(controller, "setRotateSuggestionButtonState", false);
            } catch (Throwable alsoIgnored) {
                XposedLog.e(TAG, "Neither setRotateSuggestionButtonState overload was found");
            }
        }
    }

    private String findCapturedField(Class<?> lambdaClass, Class<?> ownerClass) {
        for (Field field : lambdaClass.getDeclaredFields()) {
            if (field.getType().equals(ownerClass)) {
                return field.getName();
            }
        }
        return null;
    }

    private Class<?> findFirstClass(String... candidateNames) {
        for (String name : candidateNames) {
            Class<?> clazz = findClassIfExists(name);
            if (clazz != null) {
                return clazz;
            }
        }
        return null;
    }

    public int getScreenOrientation(Context context) {
        Display display = context.getDisplay();
        int rotation = display.getRotation();
        // 获取屏幕方向
        return switch (rotation) {
            case Surface.ROTATION_0, Surface.ROTATION_180 ->
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT; // 1 竖屏
            case Surface.ROTATION_90, Surface.ROTATION_270 ->
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE; // 0 横屏
            default -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        };
    }

    private void setData(Context context, String value) {
        Settings.System.putString(context.getContentResolver(), "rotation_button_data", value);
    }

    private String getData(Context context) {
        return Settings.System.getString(context.getContentResolver(), "rotation_button_data");
    }

    private boolean getBoolean(Context context) {
        String data = getData(context);
        if (data == null) return false;
        String[] sp = data.split(",");
        String s = new ArrayList<>(Arrays.asList(sp)).get(1);
        return s.contains("true");
    }

    private int getInt(Context context) {
        String data = getData(context);
        if (data == null) return -1;
        String[] sp = data.split(",");
        return Integer.parseInt(new ArrayList<>(Arrays.asList(sp)).get(0));
    }
}
