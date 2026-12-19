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
package com.sevtinge.hyperceiler.libhook.rules.securitycenter;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import com.sevtinge.hyperceiler.common.log.XposedLog;
import com.sevtinge.hyperceiler.common.utils.PrefsBridge;
import com.sevtinge.hyperceiler.libhook.base.BaseHook;
import com.sevtinge.hyperceiler.libhook.utils.api.DisplayUtils;
import com.sevtinge.hyperceiler.libhook.utils.hookapi.blur.BlurUtils;

import java.lang.reflect.Method;

import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam;
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook;

public class NewBoxBlur extends BaseHook {

    Class<?> mNewBoxCls;
    Class<?> mTurboaLayout;
    Class<?> mWindowManager;
    Class<?> mVideoBoxCls;
    Class<?> mTurboLayout;
    Class<?> mDockLayout;

    @Override
    public void init() {
        mDockLayout = findClassIfExists("com.miui.gamebooster.windowmanager.newbox.j");
        mTurboLayout = findClassIfExists("com.miui.gamebooster.windowmanager.newbox.TurboLayout");
        mNewBoxCls = findClassIfExists("com.miui.gamebooster.windowmanager.newbox.i");
        mTurboaLayout = findClassIfExists("com.miui.gamebooster.windowmanager.newbox.NewToolBoxTopView");
        mWindowManager = findClassIfExists("com.miui.gamebooster.windowmanager.j");
        mVideoBoxCls = findClassIfExists("com.miui.gamebooster.videobox.adapter.i");

        int attachedHooks = 0;

        if (mDockLayout != null && ViewGroup.class.isAssignableFrom(mDockLayout)) {
            hookAllConstructors(mDockLayout, new IMethodHook() {
                @Override
                public void after(HookParam param) {
                    if (!(param.getThisObject() instanceof ViewGroup view)) return;
                    int paddingVertical = DisplayUtils.dp2px(PrefsBridge.getInt("security_center_newbox_bg_padding_vertical", 10));
                    int paddingHorizontal = DisplayUtils.dp2px(PrefsBridge.getInt("security_center_newbox_bg_padding_horizontal", 10));
                    view.setPadding(paddingHorizontal, paddingVertical, paddingHorizontal, paddingVertical);
                    new BlurUtils(view, "security_center_newbox_bg_custom");
                }
            });
            attachedHooks++;
        }

        if (mTurboLayout != null) {
            hookAllConstructors(mTurboLayout, new IMethodHook() {
                @Override
                public void after(HookParam param) {
                    try {
                        Object dock = callMethod(param.getThisObject(), "getDockLayout");
                        if (dock instanceof ViewGroup view) {
                            new BlurUtils(view, "security_center_newbox_bg_custom");
                        }
                    } catch (Throwable t) {
                        XposedLog.w(TAG, getPackageName(), "Failed to blur TurboLayout dock", t);
                    }
                }
            });
            attachedHooks++;
        }

        if (mTurboaLayout != null) {
            Method clearBgMethod = findMethodExactIfExists(mTurboaLayout, "a", boolean.class, boolean.class);
            if (clearBgMethod != null) {
                hookMethod(clearBgMethod, new IMethodHook() {
                    @Override
                    public void after(HookParam param) {
                        try {
                            Object field = getObjectField(param.getThisObject(), "j");
                            if (field instanceof ImageView view) {
                                GradientDrawable shapeDrawable = new GradientDrawable();
                                shapeDrawable.setColor(Color.TRANSPARENT);
                                view.setImageDrawable(shapeDrawable);
                            }
                        } catch (Throwable t) {
                            XposedLog.w(TAG, getPackageName(), "Failed to clear NewToolBoxTopView background", t);
                        }
                    }
                });
                attachedHooks++;
            }

            Method onAttached = findMethodExactIfExists(mTurboaLayout, "onAttachedToWindow");
            if (onAttached != null) {
                hookMethod(onAttached, new IMethodHook() {
                    @Override
                    public void after(HookParam param) {
                        if (param.getThisObject() instanceof View view) {
                            new BlurUtils(view, "security_center_newbox_bg_custom");
                        }
                    }
                });
                attachedHooks++;
            }
        }

        if (mVideoBoxCls != null) {
            Method videoInit = findMethodExactIfExists(mVideoBoxCls, "a", Context.class, boolean.class);
            if (videoInit != null) {
                hookMethod(videoInit, new IMethodHook() {
                    @Override
                    public void after(HookParam param) {
                        try {
                            Object field = getObjectField(param.getThisObject(), "b");
                            if (field instanceof ViewGroup viewGroup) {
                                new BlurUtils(viewGroup, "security_center_newbox_bg_custom");
                            }
                        } catch (Throwable t) {
                            XposedLog.w(TAG, getPackageName(), "Failed to blur video box", t);
                        }
                    }
                });
                attachedHooks++;
            }
        }

        if (attachedHooks == 0) {
            XposedLog.w(TAG, getPackageName(), "NewBoxBlur: no compatible classes found in this SecurityCenter version");
        }
    }
}
