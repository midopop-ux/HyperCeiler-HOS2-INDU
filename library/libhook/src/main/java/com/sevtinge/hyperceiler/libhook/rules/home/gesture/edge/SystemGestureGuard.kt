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
 * Checks whether system full-screen edge gestures are active so edge swipe hooks step aside
 * cleanly when 3-button navigation is enabled.
 */
object SystemGestureGuard {
    const val KEY_FORCE_FSG_NAV_BAR = "force_fsg_nav_bar"
    private const val KEY_NAVIGATION_MODE = "navigation_mode"
    private const val NAV_MODE_GESTURAL = 2

    fun evaluateGestureNavState(forceFsgNavBar: Int, navigationMode: Int): Boolean = when (forceFsgNavBar) {
        1 -> true
        0 -> false
        else -> navigationMode == NAV_MODE_GESTURAL
    }

    fun isSystemGestureNavEnabled(context: Context): Boolean {
        val cr = context.contentResolver ?: return true
        val fsg = runCatching { Settings.Global.getInt(cr, KEY_FORCE_FSG_NAV_BAR, -1) }.getOrDefault(-1)
        val navMode = runCatching { Settings.Secure.getInt(cr, KEY_NAVIGATION_MODE, NAV_MODE_GESTURAL) }
            .getOrDefault(NAV_MODE_GESTURAL)
        return evaluateGestureNavState(fsg, navMode)
    }
}
