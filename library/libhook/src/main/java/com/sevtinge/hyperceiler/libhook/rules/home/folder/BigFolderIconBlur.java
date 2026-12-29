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

import static com.sevtinge.hyperceiler.libhook.utils.api.DeviceHelper.Miui.isPad;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.sevtinge.hyperceiler.common.utils.PrefsBridge;
import com.sevtinge.hyperceiler.libhook.base.BaseHook;
import com.sevtinge.hyperceiler.libhook.utils.api.DisplayUtils;
import com.sevtinge.hyperceiler.libhook.utils.hookapi.blur.BlurUtils;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam;
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook;

public class BigFolderIconBlur extends BaseHook {

    boolean isShowEditPanel;
    Class<?> mLauncher;
    Class<?> mFolderInfo;
    Class<?> mFolderIcon;
    Class<?> mLauncherState;
    Class<?> mDragView;

    Class<?> mFolderIcon2x2;
    Class<?> mFolderIcon2x2_4;
    Class<?> mFolderIcon2x2_9;

    private final Set<FrameLayout> mBlurViews =
        Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final Set<ImageView> mIconViews =
        Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    @Override
    public void init() {
        mLauncher = findClassIfExists("com.miui.home.launcher.Launcher");
        mFolderInfo = findClassIfExists("com.miui.home.launcher.FolderInfo");
        if (mFolderInfo == null) mFolderInfo = findClassIfExists("com.miui.home.folder.FolderInfo");
        mFolderIcon = findClassIfExists("com.miui.home.launcher.FolderIcon");
        if (mFolderIcon == null) mFolderIcon = findClassIfExists("com.miui.home.folder.FolderIcon");
        mLauncherState = findClassIfExists("com.miui.home.launcher.LauncherState");
        mDragView = findClassIfExists("com.miui.home.launcher.DragView");
        mFolderIcon2x2 = findClassIfExists("com.miui.home.launcher.folder.FolderIcon2x2");
        if (mFolderIcon2x2 == null) mFolderIcon2x2 = findClassIfExists("com.miui.home.folder.FolderIcon2x2");

        if (isPad()) {
            mFolderIcon2x2_4 = findClassIfExists("com.miui.home.launcher.folder.FolderIcon4x4_16");
            mFolderIcon2x2_9 = findClassIfExists("com.miui.home.launcher.folder.FolderIcon3x3_9");
        } else {
            mFolderIcon2x2_4 = findClassIfExists("com.miui.home.launcher.folder.FolderIcon2x2_4");
            if (mFolderIcon2x2_4 == null) mFolderIcon2x2_4 = findClassIfExists("com.miui.home.folder.FolderIcon2x2_4");
            mFolderIcon2x2_9 = findClassIfExists("com.miui.home.launcher.folder.FolderIcon2x2_9");
            if (mFolderIcon2x2_9 == null) mFolderIcon2x2_9 = findClassIfExists("com.miui.home.folder.FolderIcon2x2_9");
        }

        if (mFolderIcon == null) return;

        hookAllConstructors(mFolderIcon, new IMethodHook() {
            @Override
            public void after(HookParam param) {
                Context mContext = (Context) getObjectField(param.getThisObject(), "mContext");
                if (mContext == null) return;
                Object mDockBlur = com.sevtinge.hyperceiler.libhook.base.BaseHook.getAdditionalInstanceField(param.getThisObject(), "mDockBlur");
                if (mDockBlur != null) return;
                mDockBlur = new FrameLayout(mContext);
                com.sevtinge.hyperceiler.libhook.base.BaseHook.setAdditionalInstanceField(param.getThisObject(), "mDockBlur", mDockBlur);
            }
        });

        registerLauncherHooksOnce();

        IMethodHook mBigFolderIconBlur = new IMethodHook() {
            @Override
            public void after(HookParam param) {
                Object target = param.getThisObject();
                if (!isTargetFolderIcon(target)) return;
                int mFolderWidth = DisplayUtils.dp2px(PrefsBridge.getInt("home_big_folder_icon_bg_width", 145));
                int mFolderHeight = DisplayUtils.dp2px(PrefsBridge.getInt("home_big_folder_icon_bg_height", 145));
                ImageView mIconImageView = (ImageView) com.sevtinge.hyperceiler.libhook.base.BaseHook.getObjectField(target, "mIconImageView");
                FrameLayout mDockBlur = (FrameLayout) com.sevtinge.hyperceiler.libhook.base.BaseHook.getAdditionalInstanceField(target, "mDockBlur");
                if (mIconImageView == null || mDockBlur == null || !(mIconImageView.getParent() instanceof FrameLayout mIconContainer)) {
                    return;
                }
                if (mDockBlur.getParent() != null) return;

                FrameLayout view = new FrameLayout(mIconImageView.getContext());
                mIconImageView.setVisibility(View.GONE);
                mDockBlur.addView(view);
                new BlurUtils(mDockBlur, "home_big_folder_icon_bg_custom");

                mIconContainer.addView(mDockBlur, 0);
                FrameLayout.LayoutParams lp1 = (FrameLayout.LayoutParams) mDockBlur.getLayoutParams();
                lp1.gravity = Gravity.CENTER;
                if (isPad()) {
                    lp1.width = mFolderWidth * 2;
                    lp1.height = mFolderHeight * 2;
                } else {
                    lp1.width = mFolderWidth;
                    lp1.height = mFolderHeight;
                }
                mBlurViews.add(mDockBlur);
                mIconViews.add(mIconImageView);
            }
        };

        Method f4Inflate = mFolderIcon2x2_4 != null ? findMethodExactIfExists(mFolderIcon2x2_4, "onFinishInflate") : null;
        Method f9Inflate = mFolderIcon2x2_9 != null ? findMethodExactIfExists(mFolderIcon2x2_9, "onFinishInflate") : null;

        if (f4Inflate != null && f9Inflate != null) {
            findAndHookMethod(mFolderIcon2x2_4, "onFinishInflate", mBigFolderIconBlur);
            findAndHookMethod(mFolderIcon2x2_9, "onFinishInflate", mBigFolderIconBlur);
        } else {
            Method inflate = resolveMethodInHierarchy(
                mFolderIcon2x2 != null ? mFolderIcon2x2 : mFolderIcon, "onFinishInflate");
            if (inflate != null) {
                hookMethod(inflate, mBigFolderIconBlur);
            }
        }

        if (mDragView != null) {
            hookAllConstructors(mDragView, new IMethodHook() {
                @Override
                public void after(HookParam param) {
                    View dragView = (View) param.getThisObject();
                    dragView.setLayerType(View.LAYER_TYPE_HARDWARE, null);

                    Object mDragInfo = com.sevtinge.hyperceiler.libhook.base.BaseHook.getObjectField(param.getThisObject(), "mDragInfo");
                    Object launcher = com.sevtinge.hyperceiler.libhook.base.BaseHook.getObjectField(param.getThisObject(), "mLauncher");
                    if (mDragInfo == null || launcher == null) return;
                    int itemType = (int) com.sevtinge.hyperceiler.libhook.base.BaseHook.getObjectField(mDragInfo, "itemType");
                    Method isFolderShowingMethod = resolveMethodInHierarchy(launcher.getClass(), "isFolderShowing");
                    if (isFolderShowingMethod == null) return;
                    boolean isFolderShowing = (boolean) com.sevtinge.hyperceiler.libhook.base.BaseHook.callMethod(launcher, "isFolderShowing");

                    if (!isFolderShowing && itemType == 21) {
                        new BlurUtils(dragView, "home_big_folder_icon_bg_custom");
                    }
                }
            });
        }
    }

    private boolean isTargetFolderIcon(Object obj) {
        if (obj == null) return false;
        if (mFolderIcon2x2_4 != null && mFolderIcon2x2_9 != null) {
            return mFolderIcon2x2_4.isInstance(obj) || mFolderIcon2x2_9.isInstance(obj);
        }
        return mFolderIcon2x2 != null && mFolderIcon2x2.isInstance(obj);
    }

    private Method resolveMethodInHierarchy(Class<?> start, String name, Class<?>... params) {
        for (Class<?> cur = start; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            Method m = findMethodExactIfExists(cur, name, params);
            if (m != null) return m;
        }
        return null;
    }

    private void registerLauncherHooksOnce() {
        if (this.mLauncher == null) return;
        Method showEditPanel = resolveMethodInHierarchy(this.mLauncher, "showEditPanel", boolean.class);
        if (showEditPanel != null) {
            hookMethod(showEditPanel, new IMethodHook() {
                @Override
                public void after(HookParam param) {
                    isShowEditPanel = (boolean) param.getArgs()[0];
                    setBlurVisibility(!isShowEditPanel, isShowEditPanel);
                }
            });
        }
        if (mFolderInfo != null) {
            Method openFolder = resolveMethodInHierarchy(this.mLauncher, "openFolder", mFolderInfo, View.class);
            if (openFolder != null) {
                hookMethod(openFolder, new IMethodHook() {
                    @Override
                    public void after(HookParam param) {
                        setBlurVisibility(false, null);
                    }
                });
            }
        }
        Method closeFolder = resolveMethodInHierarchy(this.mLauncher, "closeFolder", boolean.class);
        if (closeFolder != null) {
            hookMethod(closeFolder, new IMethodHook() {
                @Override
                public void after(HookParam param) {
                    if (!isShowEditPanel) setBlurVisibility(true, null);
                }
            });
        }
        if (mLauncherState != null) {
            Method onStateSetStart = resolveMethodInHierarchy(this.mLauncher, "onStateSetStart", mLauncherState);
            if (onStateSetStart != null) {
                hookMethod(onStateSetStart, new IMethodHook() {
                    @Override
                    public void after(HookParam param) {
                        if (param.getArgs()[0] == null) return;
                        String stateName = param.getArgs()[0].getClass().getSimpleName();
                        boolean visible = "LauncherState".equals(stateName) || "NormalState".equals(stateName);
                        setBlurVisibility(visible, null);
                    }
                });
            }
        }
    }

    private void setBlurVisibility(boolean blurVisible, Boolean iconVisible) {
        synchronized (mBlurViews) {
            for (FrameLayout blur : mBlurViews) {
                if (blur != null) blur.setVisibility(blurVisible ? View.VISIBLE : View.GONE);
            }
        }
        if (iconVisible != null) {
            synchronized (mIconViews) {
                for (ImageView icon : mIconViews) {
                    if (icon != null) icon.setVisibility(iconVisible ? View.VISIBLE : View.GONE);
                }
            }
        }
    }
}
