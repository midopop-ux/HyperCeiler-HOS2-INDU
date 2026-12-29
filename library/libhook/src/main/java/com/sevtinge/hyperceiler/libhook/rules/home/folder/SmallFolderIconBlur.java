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

import static com.sevtinge.hyperceiler.libhook.base.BaseHook.getAdditionalInstanceField;
import static com.sevtinge.hyperceiler.libhook.base.BaseHook.setAdditionalInstanceField;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.sevtinge.hyperceiler.common.utils.PrefsBridge;
import com.sevtinge.hyperceiler.libhook.base.BaseHook;
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook;
import com.sevtinge.hyperceiler.libhook.utils.api.DisplayUtils;
import com.sevtinge.hyperceiler.libhook.utils.hookapi.blur.BlurUtils;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam;

public class SmallFolderIconBlur extends BaseHook {

    boolean isShowEditPanel;
    Class<?> mLauncher;
    Class<?> mFolderInfo;
    Class<?> mFolderIcon;
    Class<?> mFolderIcon1x1;
    Class<?> mLauncherState;
    Class<?> mDragView;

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
        mFolderIcon1x1 = findClassIfExists("com.miui.home.launcher.folder.FolderIcon1x1");
        if (mFolderIcon1x1 == null) mFolderIcon1x1 = findClassIfExists("com.miui.home.folder.FolderIcon1x1");
        mLauncherState = findClassIfExists("com.miui.home.launcher.LauncherState");
        mDragView = findClassIfExists("com.miui.home.launcher.DragView");

        if (mFolderIcon == null) return;

        hookAllConstructors(mFolderIcon, new IMethodHook() {
            @Override
            public void after(HookParam param) {
                Context mContext = (Context) getObjectField(param.getThisObject(), "mContext");
                if (mContext == null) return;
                Object existing = getAdditionalInstanceField(param.getThisObject(), "mDockBlur");
                if (existing != null) return;
                setAdditionalInstanceField(param.getThisObject(), "mDockBlur", new FrameLayout(mContext));
            }
        });

        registerLauncherHooksOnce();

        final Class<?> targetIconClass = mFolderIcon1x1 != null ? mFolderIcon1x1 : mFolderIcon;
        IMethodHook mDockBlur = new IMethodHook() {
            @Override
            public void after(HookParam param) {
                Object target = param.getThisObject();
                if (!targetIconClass.isInstance(target)) return;
                ImageView iconView = findIconImageView(target);
                if (iconView == null || !(iconView.getParent() instanceof FrameLayout mIconContainer)) {
                    return;
                }
                FrameLayout blurView = (FrameLayout) getAdditionalInstanceField(target, "mDockBlur");
                if (blurView == null) {
                    blurView = new FrameLayout(iconView.getContext());
                    setAdditionalInstanceField(target, "mDockBlur", blurView);
                }
                if (blurView.getParent() != null) return;

                Context mContext = iconView.getContext();
                int folderIconSize = DisplayUtils.dp2px(PrefsBridge.getInt("home_small_folder_icon_bg_size", 56));
                FrameLayout view = new FrameLayout(mContext);

                iconView.setVisibility(View.GONE);
                blurView.addView(view);
                new BlurUtils(blurView, "home_small_folder_icon_bg_custom");
                mIconContainer.addView(blurView, 0);
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) blurView.getLayoutParams();
                lp.gravity = Gravity.CENTER;
                lp.height = folderIconSize;
                lp.width = folderIconSize;
                mBlurViews.add(blurView);
                mIconViews.add(iconView);
            }
        };

        Method inflate = resolveMethodInHierarchy(targetIconClass, "onFinishInflate");
        if (inflate != null) {
            hookMethod(inflate, mDockBlur);
        }
    }

    private ImageView findIconImageView(Object target) {
        try {
            Object v = getObjectField(target, "mImageView");
            if (v instanceof ImageView iv) return iv;
        } catch (Throwable ignored) {
        }
        try {
            Object v = getObjectField(target, "mIconImageView");
            if (v instanceof ImageView iv) return iv;
        } catch (Throwable ignored) {
        }
        return null;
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
