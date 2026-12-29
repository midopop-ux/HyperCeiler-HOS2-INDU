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

public class BigFolderIconBlur2x1 extends BaseHook {

    Class<?> mFolderIcon2x1;

    boolean isShowEditPanel;
    Class<?> mLauncher;
    Class<?> mFolderInfo;
    Class<?> mFolderIcon;
    Class<?> mLauncherState;
    Class<?> mDragView;

    private final Set<FrameLayout> mBlurViews =
        Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final Set<ImageView> mIconViews =
        Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    @Override
    public void init() {
        if (isPad()) {
            mFolderIcon2x1 = findClassIfExists("com.miui.home.launcher.folder.FolderIcon4x2_8");
            if (mFolderIcon2x1 == null) mFolderIcon2x1 = findClassIfExists("com.miui.home.folder.FolderIcon4x2_8");
        } else {
            mFolderIcon2x1 = findClassIfExists("com.miui.home.launcher.folder.FolderIcon2x1");
            if (mFolderIcon2x1 == null) mFolderIcon2x1 = findClassIfExists("com.miui.home.folder.FolderIcon2x1");
        }
        if (mFolderIcon2x1 == null) return;

        mLauncher = findClassIfExists("com.miui.home.launcher.Launcher");
        mFolderInfo = findClassIfExists("com.miui.home.launcher.FolderInfo");
        if (mFolderInfo == null) mFolderInfo = findClassIfExists("com.miui.home.folder.FolderInfo");
        mFolderIcon = findClassIfExists("com.miui.home.launcher.FolderIcon");
        if (mFolderIcon == null) mFolderIcon = findClassIfExists("com.miui.home.folder.FolderIcon");
        mLauncherState = findClassIfExists("com.miui.home.launcher.LauncherState");
        mDragView = findClassIfExists("com.miui.home.launcher.DragView");

        registerLauncherHooksOnce();

        IMethodHook mBigFolderIconBlur = new IMethodHook() {
            @Override
            public void after(HookParam param) {
                Object target = param.getThisObject();
                if (!mFolderIcon2x1.isInstance(target)) return;
                int mFolderWidth = DisplayUtils.dp2px(PrefsBridge.getInt("home_big_folder_icon_bg_width_2x1", 145));
                int mFolderHeight = DisplayUtils.dp2px(PrefsBridge.getInt("home_big_folder_icon_bg_height_2x1", 62));
                ImageView mIconImageView = (ImageView) BaseHook.getObjectField(target, "mIconImageView");
                if (mIconImageView == null || !(mIconImageView.getParent() instanceof FrameLayout mIconContainer)) {
                    return;
                }
                FrameLayout mDockBlur = (FrameLayout) BaseHook.getAdditionalInstanceField(target, "mDockBlur");
                if (mDockBlur == null) {
                    mDockBlur = new FrameLayout(mIconImageView.getContext());
                    BaseHook.setAdditionalInstanceField(target, "mDockBlur", mDockBlur);
                }
                if (mDockBlur.getParent() != null) return;

                FrameLayout view = new FrameLayout(mIconImageView.getContext());
                mIconImageView.setVisibility(View.GONE);
                mDockBlur.addView(view);
                new BlurUtils(mDockBlur, "home_big_folder_icon_bg_2x1_custom");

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

        Method inflate = resolveMethodInHierarchy(mFolderIcon2x1, "onFinishInflate");
        if (inflate != null) {
            hookMethod(inflate, mBigFolderIconBlur);
        }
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
