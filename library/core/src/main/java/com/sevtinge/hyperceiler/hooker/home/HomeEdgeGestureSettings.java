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
package com.sevtinge.hyperceiler.hooker.home;

import static com.sevtinge.hyperceiler.sub.SubPickerActivity.CALLBACK_MODE;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.text.TextUtils;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.preference.Preference;

import com.sevtinge.hyperceiler.common.utils.PrefsBridge;
import com.sevtinge.hyperceiler.core.R;
import com.sevtinge.hyperceiler.dashboard.DashboardFragment;
import com.sevtinge.hyperceiler.sub.SubPickerActivity;

import fan.preference.DropDownPreference;

/**
 * Settings fragment for 3-direction edge swipe gestures (`EdgeSwipeGestures`).
 */
public class HomeEdgeGestureSettings extends DashboardFragment {

    private static final String ACTION_LAUNCH_APP = "launch_app";

    private static final String[][] ACTION_APP_PAIRS = {
        {"prefs_key_home_edge_right_straight", "prefs_key_home_edge_right_straight_app"},
        {"prefs_key_home_edge_right_up", "prefs_key_home_edge_right_up_app"},
        {"prefs_key_home_edge_right_down", "prefs_key_home_edge_right_down_app"},
        {"prefs_key_home_edge_left_straight", "prefs_key_home_edge_left_straight_app"},
        {"prefs_key_home_edge_left_up", "prefs_key_home_edge_left_up_app"},
        {"prefs_key_home_edge_left_down", "prefs_key_home_edge_left_down_app"},
    };

    private String mPendingAppPrefKey;

    private final ActivityResultLauncher<Intent> mAppPickerLauncher =
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == 1 && result.getData() != null && !TextUtils.isEmpty(mPendingAppPrefKey)) {
                String pkg = result.getData().getStringExtra("appPackageName");
                if (!TextUtils.isEmpty(pkg)) {
                    PrefsBridge.putByApp(mPendingAppPrefKey, pkg);
                    Preference appPref = findPreference(mPendingAppPrefKey);
                    if (appPref != null) {
                        updateAppSummary(appPref, mPendingAppPrefKey);
                    }
                }
            }
            mPendingAppPrefKey = null;
        });

    @Override
    public int getPreferenceScreenResId() {
        return R.xml.home_edge_gesture;
    }

    @Override
    public void initPrefs() {
        for (String[] pair : ACTION_APP_PAIRS) {
            bindActionAppPair(pair[0], pair[1]);
        }
    }

    private void bindActionAppPair(String actionKey, String appKey) {
        DropDownPreference actionPref = findPreference(actionKey);
        Preference appPref = findPreference(appKey);
        if (actionPref == null || appPref == null) {
            return;
        }

        boolean showApp = ACTION_LAUNCH_APP.equals(actionPref.getValue());
        appPref.setVisible(showApp);
        updateAppSummary(appPref, appKey);

        actionPref.setOnPreferenceChangeListener((preference, newValue) -> {
            boolean launchApp = ACTION_LAUNCH_APP.equals(String.valueOf(newValue));
            appPref.setVisible(launchApp);
            return true;
        });

        appPref.setOnPreferenceClickListener(preference -> {
            mPendingAppPrefKey = appKey;
            Intent intent = new Intent(getActivity(), SubPickerActivity.class);
            intent.putExtra("mode", CALLBACK_MODE);
            intent.putExtra("key", appKey);
            mAppPickerLauncher.launch(intent);
            return true;
        });
    }

    private void updateAppSummary(Preference appPref, String appKey) {
        String raw = PrefsBridge.getString(appKey, "");
        if (TextUtils.isEmpty(raw)) {
            appPref.setSummary(R.string.home_edge_pick_app_summary);
            return;
        }
        String pkg = raw.contains("|") ? raw.substring(0, raw.indexOf('|')).trim() : raw.trim();
        if (TextUtils.isEmpty(pkg) || "None".equalsIgnoreCase(pkg)) {
            appPref.setSummary(R.string.home_edge_pick_app_summary);
            return;
        }

        Context context = getContext();
        if (context == null) {
            appPref.setSummary(pkg);
            return;
        }
        try {
            PackageManager pm = context.getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            appPref.setSummary(label + " (" + pkg + ")");
        } catch (Throwable ignored) {
            appPref.setSummary(pkg);
        }
    }
}
