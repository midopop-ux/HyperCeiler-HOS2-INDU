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
package com.sevtinge.hyperceiler.libhook.rules.systemsettings;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.TextUtils;

import com.sevtinge.hyperceiler.common.log.XposedLog;
import com.sevtinge.hyperceiler.libhook.base.BaseHook;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam;
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook;

public class BackLightMultiApp extends BaseHook {

    private static final String REPO_CLASS = "com.android.settings.special.backstrap.NotificationAppRepo";
    private static final String BACK_STRAP_FRAGMENT_CLASS = "com.android.settings.special.backstrap.BackStrapFragment";
    private static final int MAX_SUMMARY_LABELS = 3;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "HyperCeiler-BackLight");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicLong OP_SEQ = new AtomicLong();
    private final ConcurrentHashMap<String, Long> mLatestOpByApp = new ConcurrentHashMap<>();

    private volatile Object mNotificationManager;
    private volatile Method mSetLightMethod;
    private volatile Method mGetLightMethod;
    private volatile Method mGetEnabledAppsMethod;

    private volatile Method mGetAllPrefsMethod;
    private volatile Method mGetCheckedLdMethod;
    private volatile Method mGetUncheckedLdMethod;
    private volatile Method mGetMatchedLdMethod;

    private volatile Method mLiveDataGetValue;
    private volatile Method mLiveDataSetValue;

    private volatile Method mItemGetPkg;
    private volatile Method mItemGetUid;
    private volatile Method mItemIsChecked;
    private volatile Method mItemSetChecked;

    private volatile Method mFragmentGetContext;

    @Override
    public void init() {
        Class<?> repoClass = findClassIfExists(REPO_CLASS, getClassLoader());
        if (repoClass == null) {
            return;
        }

        findAndHookMethod(
                repoClass,
                "updatePreferenceStatus",
                String.class,
                int.class,
                boolean.class,
                new IMethodHook() {
                    @Override
                    public void before(HookParam param) {
                        handleUpdatePreferenceStatus(param);
                    }
                }
        );

        Class<?> backStrapClass = findClassIfExists(BACK_STRAP_FRAGMENT_CLASS, getClassLoader());
        if (backStrapClass != null) {
            findAndHookMethod(
                    backStrapClass,
                    "getNotificationAppSummary",
                    new IMethodHook() {
                        @Override
                        public void before(HookParam param) {
                            handleGetNotificationAppSummary(param);
                        }
                    }
            );
        }
    }

    private void handleUpdatePreferenceStatus(HookParam param) {
        try {
            Object repo = param.getThisObject();
            Object[] args = param.getArgs();
            if (repo == null || args == null || args.length < 3) return;
            if (!(args[0] instanceof String key)
                    || !(args[1] instanceof Integer uidObj)
                    || !(args[2] instanceof Boolean isCheckedObj)) {
                return;
            }
            if (!ensureRepoMethods(repo.getClass())) {
                XposedLog.w(TAG, getPackageName(), "BackLightMultiApp: required BaseRepo methods not found");
                return;
            }

            Object nm = getNotificationManager();
            Method setLightMethod = mSetLightMethod;
            if (nm == null || setLightMethod == null) {
                XposedLog.w(TAG, getPackageName(), "BackLightMultiApp: INotificationManager unavailable");
                return;
            }

            int uid = uidObj;
            boolean isChecked = isCheckedObj;

            Object checkedLd = mGetCheckedLdMethod.invoke(repo);
            Object uncheckedLd = mGetUncheckedLdMethod.invoke(repo);
            Object matchedLd = mGetMatchedLdMethod.invoke(repo);
            Object allPrefsObj = mGetAllPrefsMethod.invoke(repo);
            if (checkedLd == null || uncheckedLd == null || matchedLd == null || !(allPrefsObj instanceof List<?>)) {
                return;
            }
            if (!ensureLiveDataMethods(checkedLd.getClass())) {
                XposedLog.w(TAG, getPackageName(), "BackLightMultiApp: LiveData methods not found");
                return;
            }

            param.setResult(null);

            runOnMain(() -> applySelectionAndRefresh(repo, key, uid, isChecked, true, nm, setLightMethod));
        } catch (Throwable t) {
            XposedLog.w(TAG, getPackageName(), "BackLightMultiApp: updatePreferenceStatus failed", t);
        }
    }

    private void applySelectionAndRefresh(
            Object repo,
            String key,
            int uid,
            boolean isChecked,
            boolean persist,
            Object nm,
            Method setLightMethod
    ) {
        try {
            Object allPrefsObj = mGetAllPrefsMethod.invoke(repo);
            Object checkedLd = mGetCheckedLdMethod.invoke(repo);
            Object uncheckedLd = mGetUncheckedLdMethod.invoke(repo);
            Object matchedLd = mGetMatchedLdMethod.invoke(repo);
            if (!(allPrefsObj instanceof List<?> allPrefs)
                    || checkedLd == null
                    || uncheckedLd == null
                    || matchedLd == null) {
                return;
            }

            List<Object> checkedList = new ArrayList<>();
            List<Object> uncheckedList = new ArrayList<>();
            for (Object item : allPrefs) {
                if (item == null || !ensureItemMethods(item.getClass())) continue;
                String itemPkg = (String) mItemGetPkg.invoke(item);
                Integer itemUid = (Integer) mItemGetUid.invoke(item);
                if (key.equals(itemPkg) && itemUid != null && itemUid == uid) {
                    mItemSetChecked.invoke(item, isChecked);
                }
                Boolean checked = (Boolean) mItemIsChecked.invoke(item);
                if (Boolean.TRUE.equals(checked)) {
                    checkedList.add(item);
                } else {
                    uncheckedList.add(item);
                }
            }

            Object matchedObj = mLiveDataGetValue.invoke(matchedLd);
            if (matchedObj instanceof List<?> matchedList) {
                List<Object> updatedMatched = new ArrayList<>(matchedList.size());
                for (Object item : matchedList) {
                    if (item != null && ensureItemMethods(item.getClass())) {
                        String itemPkg = (String) mItemGetPkg.invoke(item);
                        Integer itemUid = (Integer) mItemGetUid.invoke(item);
                        if (key.equals(itemPkg) && itemUid != null && itemUid == uid) {
                            mItemSetChecked.invoke(item, isChecked);
                        }
                    }
                    updatedMatched.add(item);
                }
                mLiveDataSetValue.invoke(matchedLd, updatedMatched);
            }

            mLiveDataSetValue.invoke(checkedLd, checkedList);
            mLiveDataSetValue.invoke(uncheckedLd, uncheckedList);

            if (persist) {
                String opKey = key + ":" + uid;
                long seq = OP_SEQ.incrementAndGet();
                mLatestOpByApp.put(opKey, seq);
                IO_EXECUTOR.execute(() -> {
                    try {
                        setLightMethod.invoke(nm, key, uid, isChecked);
                    } catch (Throwable t) {
                        XposedLog.e(TAG, getPackageName(), "BackLightMultiApp: setAppNotificationLightEnabled failed", t);
                        MAIN_HANDLER.post(() -> {
                            Long latest = mLatestOpByApp.get(opKey);
                            if (latest != null && latest == seq) {
                                applySelectionAndRefresh(repo, key, uid, !isChecked, false, nm, setLightMethod);
                            }
                        });
                    }
                });
            }
        } catch (Throwable t) {
            XposedLog.e(TAG, getPackageName(), "BackLightMultiApp: refresh failed", t);
        }
    }

    private void handleGetNotificationAppSummary(HookParam param) {
        try {
            Object fragment = param.getThisObject();
            if (fragment == null) return;
            Method getContext = mFragmentGetContext;
            if (getContext == null) {
                getContext = findMethodInHierarchy(fragment.getClass(), "getContext");
                if (getContext == null) return;
                mFragmentGetContext = getContext;
            }
            Object ctxObj = getContext.invoke(fragment);
            if (!(ctxObj instanceof Context context)) return;

            Object nm = getNotificationManager();
            Method getEnabledApps = mGetEnabledAppsMethod;
            Method getLight = mGetLightMethod;
            if (nm == null || getEnabledApps == null || getLight == null) return;

            Object pkgsObj = getEnabledApps.invoke(nm);
            if (!(pkgsObj instanceof List<?> pkgs) || pkgs.isEmpty()) return;

            PackageManager pm = context.getPackageManager();
            if (pm == null) return;

            List<String> enabledLabels = new ArrayList<>();
            for (Object pkgObj : pkgs) {
                if (!(pkgObj instanceof String pkg) || TextUtils.isEmpty(pkg)) continue;
                try {
                    ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                    Object enabledObj = getLight.invoke(nm, pkg, info.uid);
                    if (Boolean.TRUE.equals(enabledObj)) {
                        CharSequence label = info.loadLabel(pm);
                        if (!TextUtils.isEmpty(label)) {
                            enabledLabels.add(label.toString());
                        }
                    }
                } catch (Exception ignored) {
                    // Skip uninstalled, hidden, or inaccessible packages.
                }
            }

            if (enabledLabels.isEmpty()) return;

            String summary;
            int count = enabledLabels.size();
            if (count == 1) {
                summary = enabledLabels.get(0);
            } else if (count <= MAX_SUMMARY_LABELS) {
                summary = TextUtils.join(", ", enabledLabels);
            } else {
                summary = TextUtils.join(", ", enabledLabels.subList(0, MAX_SUMMARY_LABELS))
                        + " (+" + (count - MAX_SUMMARY_LABELS) + ")";
            }
            param.setResult(summary);
        } catch (Throwable t) {
            XposedLog.w(TAG, getPackageName(), "BackLightMultiApp: getNotificationAppSummary failed", t);
        }
    }

    private Object getNotificationManager() {
        Object nm = mNotificationManager;
        if (nm != null) {
            return nm;
        }
        synchronized (this) {
            if (mNotificationManager != null) {
                return mNotificationManager;
            }
            try {
                Class<?> sm = Class.forName("android.os.ServiceManager");
                Method getService = sm.getMethod("getService", String.class);
                Object binder = getService.invoke(null, "notification");
                if (!(binder instanceof IBinder)) return null;
                Class<?> stub = Class.forName("android.app.INotificationManager$Stub");
                Method asInterface = stub.getMethod("asInterface", IBinder.class);
                Object service = asInterface.invoke(null, binder);
                if (service == null) return null;

                Class<?> serviceClass = service.getClass();
                try {
                    Method setLight = serviceClass.getMethod("setAppNotificationLightEnabled", String.class, int.class, boolean.class);
                    setLight.setAccessible(true);
                    mSetLightMethod = setLight;
                } catch (NoSuchMethodException ignored) {
                    mSetLightMethod = null;
                }
                try {
                    Method getLight = serviceClass.getMethod("getAppNotificationLightEnabled", String.class, int.class);
                    Method getEnabledApps = serviceClass.getMethod("getNotificationEnabledAppList");
                    getLight.setAccessible(true);
                    getEnabledApps.setAccessible(true);
                    mGetLightMethod = getLight;
                    mGetEnabledAppsMethod = getEnabledApps;
                } catch (NoSuchMethodException ignored) {
                    mGetLightMethod = null;
                    mGetEnabledAppsMethod = null;
                }

                mNotificationManager = service;
                return service;
            } catch (Throwable t) {
                XposedLog.w(TAG, getPackageName(), "BackLightMultiApp: failed to resolve INotificationManager", t);
                return null;
            }
        }
    }

    private boolean ensureRepoMethods(Class<?> repoClass) {
        if (mGetAllPrefsMethod != null
                && mGetCheckedLdMethod != null
                && mGetUncheckedLdMethod != null
                && mGetMatchedLdMethod != null) {
            return true;
        }
        Method getAll = findMethodInHierarchy(repoClass, "getAllPreferences");
        Method getChecked = findMethodInHierarchy(repoClass, "get_checkedPreferences");
        Method getUnchecked = findMethodInHierarchy(repoClass, "get_uncheckedPreferences");
        Method getMatched = findMethodInHierarchy(repoClass, "get_matchedPreferences");
        if (getAll == null || getChecked == null || getUnchecked == null || getMatched == null) {
            return false;
        }
        mGetAllPrefsMethod = getAll;
        mGetCheckedLdMethod = getChecked;
        mGetUncheckedLdMethod = getUnchecked;
        mGetMatchedLdMethod = getMatched;
        return true;
    }

    private boolean ensureLiveDataMethods(Class<?> liveDataClass) {
        if (mLiveDataGetValue != null && mLiveDataSetValue != null) {
            return true;
        }
        Method getVal = findMethodInHierarchy(liveDataClass, "getValue");
        Method setVal = findMethodInHierarchy(liveDataClass, "setValue", Object.class);
        if (getVal == null || setVal == null) {
            return false;
        }
        mLiveDataGetValue = getVal;
        mLiveDataSetValue = setVal;
        return true;
    }

    private boolean ensureItemMethods(Class<?> itemClass) {
        if (mItemGetPkg != null && mItemGetUid != null && mItemIsChecked != null && mItemSetChecked != null) {
            return true;
        }
        Method getPkg = findMethodInHierarchy(itemClass, "getPkg");
        Method getUid = findMethodInHierarchy(itemClass, "getUid");
        Method isChecked = findMethodInHierarchy(itemClass, "isChecked");
        Method setChecked = findMethodInHierarchy(itemClass, "setChecked", boolean.class);
        if (getPkg == null || getUid == null || isChecked == null || setChecked == null) {
            return false;
        }
        mItemGetPkg = getPkg;
        mItemGetUid = getUid;
        mItemIsChecked = isChecked;
        mItemSetChecked = setChecked;
        return true;
    }

    private static Method findMethodInHierarchy(Class<?> startClass, String name, Class<?>... paramTypes) {
        Class<?> current = startClass;
        while (current != null && current != Object.class) {
            try {
                Method m = current.getDeclaredMethod(name, paramTypes);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private static void runOnMain(Runnable runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run();
        } else {
            MAIN_HANDLER.post(runnable);
        }
    }
}
