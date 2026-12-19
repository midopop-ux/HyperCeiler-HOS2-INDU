package com.sevtinge.hyperceiler.libhook.rules.systemframework.others;

import static com.sevtinge.hyperceiler.libhook.base.BaseHook.deoptimizeMethods;

import android.hardware.display.DisplayManager;
import android.os.Build;
import android.view.SurfaceControl;

import com.sevtinge.hyperceiler.common.log.XposedLog;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModuleInterface;

public class FlagSecure {

    private static final String TAG = "FlagSecure";

    private static Field captureSecureLayersField;

    @FunctionalInterface
    private interface ChainHooker {
        Object intercept(XposedInterface.Chain chain) throws Throwable;
    }

    public void onLoad(XposedModuleInterface.SystemServerStartingParam lpparam) {
        var classLoader = lpparam.getClassLoader();

        try {
            deoptimizeSystemServer(classLoader);
        } catch (Throwable t) {
            XposedLog.e(TAG, "system", "deoptimize system server failed", t);
        }

        // Screen record detection (V~Baklava)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            try {
                hookWindowManagerService(classLoader);
            } catch (Throwable t) {
                XposedLog.e(TAG, "system", "hook WindowManagerService failed", t);
            }
        }

        // Screenshot detection (U~Baklava)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                hookActivityTaskManagerService(classLoader);
            } catch (Throwable t) {
                XposedLog.e(TAG, "system", "hook ActivityTaskManagerService failed", t);
            }

            // Xiaomi HyperOS (U~Baklava)
            try {
                hookHyperOS(classLoader);
            } catch (ClassNotFoundException ignored) {
            } catch (Throwable t) {
                XposedLog.e(TAG, "system", "hook HyperOS failed", t);
            }
        }

        // ScreenCapture in WindowManagerService (S~Baklava)
        try {
            hookScreenCapture(classLoader);
        } catch (Throwable t) {
            XposedLog.e(TAG, "system", "hook ScreenCapture failed", t);
        }

        // WifiDisplay / OverlayDisplay / VirtualDisplay (S~Baklava)
        try {
            hookDisplayControl(classLoader);
        } catch (Throwable t) {
            XposedLog.e(TAG, "system", "hook DisplayControl failed", t);
        }

        // VirtualDisplay with MediaProjection or system caller (S~Baklava)
        try {
            hookVirtualDisplayAdapter(classLoader);
        } catch (Throwable t) {
            XposedLog.e(TAG, "system", "hook VirtualDisplayAdapter failed", t);
        }

        // Clear containsSecureLayers on returned ScreenshotHardwareBuffer instances
        try {
            hookScreenshotHardwareBuffer(classLoader);
        } catch (ClassNotFoundException ignored) {
        } catch (Throwable t) {
            XposedLog.e(TAG, "system", "hook ScreenshotHardwareBuffer failed", t);
        }

        // secureLocked flag (allow SurfaceControl creation to keep original behavior)
        try {
            hookWindowState(classLoader);
        } catch (Throwable t) {
            XposedLog.e(TAG, "system", "hook WindowState failed", t);
        }
    }

    private final ChainHooker createDisplayHooker = new ChainHooker() {
        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            Object[] args = chain.getArgs().toArray();
            if (args.length > 1) {
                args[1] = true;
                return chain.proceed(args);
            }
            return chain.proceed();
        }
    };

    private final ChainHooker screenCaptureHooker = new ChainHooker() {
        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            var captureArgs = chain.getArg(0);
            if (captureSecureLayersField != null && captureArgs != null) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && isAtLeastBaklava1()) {
                        captureSecureLayersField.set(captureArgs, 1);
                    } else {
                        captureSecureLayersField.set(captureArgs, true);
                    }
                } catch (IllegalAccessException t) {
                    XposedLog.e(TAG, "system", "ScreenCaptureHooker failed", t);
                }
            }
            return chain.proceed();
        }
    };

    private final ChainHooker createVirtualDisplayLockedHooker = new ChainHooker() {
        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            Object callerArg = chain.getArg(2);
            if (callerArg instanceof Integer caller && caller >= 10000 && chain.getArg(1) == null) {
                // Skip non-OS callers without MediaProjection.
                return chain.proceed();
            }
            for (int i = 3; i < chain.getArgs().size(); i++) {
                var arg = chain.getArg(i);
                if (arg instanceof Integer flags) {
                    Object[] args = chain.getArgs().toArray();
                    args[i] = flags | DisplayManager.VIRTUAL_DISPLAY_FLAG_SECURE;
                    return chain.proceed(args);
                }
            }
            XposedLog.e(TAG, "system", "flag not found in CreateVirtualDisplayLockedHooker");
            return chain.proceed();
        }
    };

    private final ChainHooker returnFalseHooker = new ChainHooker() {
        @Override
        public Object intercept(XposedInterface.Chain chain) {
            return false;
        }
    };

    private final ChainHooker returnNullHooker = new ChainHooker() {
        @Override
        public Object intercept(XposedInterface.Chain chain) {
            return null;
        }
    };

    private void deoptimizeSystemServer(ClassLoader classLoader) throws ClassNotFoundException {
        deoptimizeMethods(
            classLoader.loadClass("com.android.server.wm.WindowStateAnimator"),
            "createSurfaceLocked");

        deoptimizeMethods(
            classLoader.loadClass("com.android.server.wm.WindowManagerService"),
            "relayoutWindow");

        for (int i = 0; i < 20; i++) {
            try {
                var clazz = classLoader.loadClass("com.android.server.wm.RootWindowContainer$$ExternalSyntheticLambda" + i);
                if (BiConsumer.class.isAssignableFrom(clazz)) {
                    deoptimizeMethods(clazz, "accept");
                }
            } catch (ClassNotFoundException ignored) {
            }
            try {
                var clazz = classLoader.loadClass("com.android.server.wm.DisplayContent$" + i);
                if (BiPredicate.class.isAssignableFrom(clazz)) {
                    deoptimizeMethods(clazz, "test");
                }
            } catch (ClassNotFoundException ignored) {
            }
        }
    }

    private void hookWindowState(ClassLoader classLoader) throws ClassNotFoundException, NoSuchMethodException {
        var windowStateClazz = classLoader.loadClass("com.android.server.wm.WindowState");
        final ClassLoader systemServerCl = windowStateClazz.getClassLoader();
        var isSecureLockedMethod = windowStateClazz.getDeclaredMethod("isSecureLocked");
        hook(isSecureLockedMethod, chain -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                var walker = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
                boolean match = walker.walk(frames -> frames.anyMatch(frame -> {
                    Class<?> declaring = frame.getDeclaringClass();
                    String name = frame.getMethodName();
                    return declaring != null
                        && declaring.getClassLoader() == systemServerCl
                        && ("setInitialSurfaceControlProperties".equals(name)
                            || "createSurfaceLocked".equals(name));
                }));
                if (match) return chain.proceed();
            } else {
                for (var frame : new Throwable().getStackTrace()) {
                    String name = frame.getMethodName();
                    if ("setInitialSurfaceControlProperties".equals(name)
                        || "createSurfaceLocked".equals(name)) {
                        try {
                            if (classLoader.loadClass(frame.getClassName()).getClassLoader() == systemServerCl) {
                                return chain.proceed();
                            }
                        } catch (ClassNotFoundException ignored) {
                        }
                    }
                }
            }
            return false;
        });
    }

    private void hookScreenCapture(ClassLoader classLoader) throws ClassNotFoundException, NoSuchFieldException {
        Class<?> screenCaptureClazz;
        Class<?> captureArgsClazz;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && isAtLeastBaklava1()) {
            screenCaptureClazz = classLoader.loadClass("android.window.ScreenCaptureInternal");
            captureArgsClazz = classLoader.loadClass("android.window.ScreenCaptureInternal$CaptureArgs");
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            screenCaptureClazz = classLoader.loadClass("android.window.ScreenCapture");
            captureArgsClazz = classLoader.loadClass("android.window.ScreenCapture$CaptureArgs");
        } else {
            screenCaptureClazz = SurfaceControl.class;
            captureArgsClazz = classLoader.loadClass("android.view.SurfaceControl$CaptureArgs");
        }
        captureSecureLayersField = captureArgsClazz.getDeclaredField(Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            isAtLeastBaklava1() ? "mSecureContentPolicy" : "mCaptureSecureLayers");
        captureSecureLayersField.setAccessible(true);
        hookMethods(screenCaptureClazz, screenCaptureHooker, "nativeCaptureDisplay");
        hookMethods(screenCaptureClazz, screenCaptureHooker, "nativeCaptureLayers");
    }

    private void hookDisplayControl(ClassLoader classLoader) throws ClassNotFoundException, NoSuchMethodException {
        Class<?> displayControlClazz = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            ? classLoader.loadClass("com.android.server.display.DisplayControl")
            : SurfaceControl.class;
        final ClassLoader systemServerCl = displayControlClazz.getClassLoader();
        String methodName = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
            ? "createVirtualDisplay"
            : "createDisplay";
        Method method = displayControlClazz.getDeclaredMethod(methodName, String.class, boolean.class);
        hook(method, chain -> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                for (var frame : new Throwable().getStackTrace()) {
                    if ("createVirtualDisplayLocked".equals(frame.getMethodName())) {
                        try {
                            if (classLoader.loadClass(frame.getClassName()).getClassLoader() == systemServerCl) {
                                return chain.proceed();
                            }
                        } catch (ClassNotFoundException ignored) {
                        }
                    }
                }
            }
            return createDisplayHooker.intercept(chain);
        });
    }

    private void hookScreenshotHardwareBuffer(ClassLoader classLoader) throws ClassNotFoundException, NoSuchMethodException {
        Class<?> screenshotHardwareBufferClazz;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && isAtLeastBaklava1()) {
            screenshotHardwareBufferClazz = classLoader.loadClass("android.window.ScreenCaptureInternal$ScreenshotHardwareBuffer");
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            screenshotHardwareBufferClazz = classLoader.loadClass("android.window.ScreenCapture$ScreenshotHardwareBuffer");
        } else {
            screenshotHardwareBufferClazz = classLoader.loadClass("android.view.SurfaceControl$ScreenshotHardwareBuffer");
        }
        Method method = screenshotHardwareBufferClazz.getDeclaredMethod("containsSecureLayers");
        hook(method, returnFalseHooker);
    }

    private void hookVirtualDisplayAdapter(ClassLoader classLoader) throws ClassNotFoundException {
        var displayControlClazz = classLoader.loadClass("com.android.server.display.VirtualDisplayAdapter");
        hookMethods(displayControlClazz, createVirtualDisplayLockedHooker, "createVirtualDisplayLocked");
    }

    private void hookActivityTaskManagerService(ClassLoader classLoader) throws ClassNotFoundException, NoSuchMethodException {
        var activityTaskManagerServiceClazz = classLoader.loadClass("com.android.server.wm.ActivityTaskManagerService");
        var iBinderClazz = classLoader.loadClass("android.os.IBinder");
        var iScreenCaptureObserverClazz = classLoader.loadClass("android.app.IScreenCaptureObserver");
        var method = activityTaskManagerServiceClazz.getDeclaredMethod("registerScreenCaptureObserver", iBinderClazz, iScreenCaptureObserverClazz);
        hook(method, returnNullHooker);
    }

    private void hookWindowManagerService(ClassLoader classLoader) throws ClassNotFoundException, NoSuchMethodException {
        var windowManagerServiceClazz = classLoader.loadClass("com.android.server.wm.WindowManagerService");
        var iScreenRecordingCallbackClazz = classLoader.loadClass("android.window.IScreenRecordingCallback");
        var method = windowManagerServiceClazz.getDeclaredMethod("registerScreenRecordingCallback", iScreenRecordingCallbackClazz);
        hook(method, returnFalseHooker);
    }

    private void hookHyperOS(ClassLoader classLoader) throws ClassNotFoundException {
        var windowManagerServiceImplClazz = classLoader.loadClass("com.android.server.wm.WindowManagerServiceImpl");
        hookMethods(windowManagerServiceImplClazz, returnFalseHooker, "notAllowCaptureDisplay");
    }

    private void hookMethods(Class<?> clazz, ChainHooker hooker, String... names) {
        List<String> list = Arrays.asList(names);
        Arrays.stream(clazz.getDeclaredMethods())
            .filter(method -> list.contains(method.getName()))
            .forEach(method -> hook(method, hooker));
    }

    private void hook(Method method, ChainHooker hooker) {
        com.sevtinge.hyperceiler.libhook.base.BaseHook.chain(method, new XposedInterface.Hooker() {
            @Override
            public Object intercept(XposedInterface.Chain chain) throws Throwable {
                return hooker.intercept(chain);
            }
        });
    }

    private static boolean isAtLeastBaklava1() {
        try {
            int sdkFull = -1;
            try {
                Field f = Build.VERSION.class.getDeclaredField("SDK_INT_FULL");
                f.setAccessible(true);
                sdkFull = f.getInt(null);
            } catch (Throwable ignored) {
            }

            int baklava1 = Integer.MAX_VALUE;
            try {
                Class<?> codesFull = Class.forName("android.os.Build$VERSION_CODES_FULL");
                Field f2 = codesFull.getDeclaredField("BAKLAVA_1");
                f2.setAccessible(true);
                baklava1 = f2.getInt(null);
            } catch (Throwable ignored) {
            }

            return sdkFull >= 0 && baklava1 != Integer.MAX_VALUE && sdkFull >= baklava1;
        } catch (Throwable t) {
            return false;
        }
    }
}
