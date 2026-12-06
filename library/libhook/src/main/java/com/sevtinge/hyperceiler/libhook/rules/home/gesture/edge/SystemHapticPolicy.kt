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
package com.sevtinge.hyperceiler.libhook.rules.home.gesture.edge

import android.content.Context
import android.provider.Settings

/**
 * Mirrors Android & HyperOS system haptic switches so edge gestures never vibrate when system
 * touch haptics or device vibration are disabled.
 */
object SystemHapticPolicy {

    const val KEY_VIBRATE_ON = "vibrate_on"
    @Suppress("DEPRECATION")
    const val KEY_HAPTIC_FEEDBACK_ENABLED = Settings.System.HAPTIC_FEEDBACK_ENABLED
    const val KEY_MIUI_HAPTIC_DISABLE = "haptic_feedback_disable"

    fun isSystemHapticEnabled(
        vibrateOn: Int,
        hapticFeedbackEnabled: Int,
        miuiHapticDisable: Int,
    ): Boolean = vibrateOn != 0 && hapticFeedbackEnabled != 0 && miuiHapticDisable == 0

    fun isSystemHapticEnabled(context: Context): Boolean {
        val cr = context.contentResolver ?: return true
        val vibrateOn = runCatching {
            Settings.System.getInt(cr, KEY_VIBRATE_ON, 1)
        }.getOrDefault(1)
        val hapticEnabled = runCatching {
            Settings.System.getInt(cr, KEY_HAPTIC_FEEDBACK_ENABLED, 1)
        }.getOrDefault(1)
        val miuiDisable = runCatching {
            Settings.System.getInt(cr, KEY_MIUI_HAPTIC_DISABLE, 0)
        }.getOrDefault(0)
        return isSystemHapticEnabled(vibrateOn, hapticEnabled, miuiDisable)
    }
}
