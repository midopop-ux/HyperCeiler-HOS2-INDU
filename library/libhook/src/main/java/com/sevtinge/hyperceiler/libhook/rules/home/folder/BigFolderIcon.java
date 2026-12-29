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

import com.sevtinge.hyperceiler.libhook.base.BaseHook;

import io.github.lingqiqi5211.ezhooktool.xposed.common.HookParam;
import io.github.lingqiqi5211.ezhooktool.xposed.java.IMethodHook;

public class BigFolderIcon extends BaseHook {

    Class<?> mFolderIcon;

    @Override
    public void init() {
        mFolderIcon = findClassIfExists("com.miui.home.launcher.folder.FolderIcon2x2_4");
        if (mFolderIcon == null) {
            mFolderIcon = findClassIfExists("com.miui.home.folder.FolderIcon2x2_4");
        }
        if (mFolderIcon == null) return;

        Class<?> targetClass = mFolderIcon;
        if (findMethodExactIfExists(targetClass, "getPreviewCount") == null) {
            Class<?> superClass = targetClass.getSuperclass();
            if (superClass != null && findMethodExactIfExists(superClass, "getPreviewCount") != null) {
                targetClass = superClass;
            } else {
                return;
            }
        }

        final Class<?> folder2x2_4 = mFolderIcon;
        findAndHookMethod(targetClass, "getPreviewCount", new IMethodHook() {
            @Override
            public void before(HookParam param) {
                if (folder2x2_4.isInstance(param.getThisObject())) {
                    param.setResult(5);
                }
            }
        });
    }
}
