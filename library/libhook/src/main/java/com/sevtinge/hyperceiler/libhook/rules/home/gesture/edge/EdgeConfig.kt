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

import com.sevtinge.hyperceiler.common.utils.PrefsBridge

object EdgePrefs {
    const val ACTION_EXECUTE_ACTION = "com.sevtinge.hyperceiler.module.action.EdgeExecuteAction"
    const val EXTRA_ACTION_ID = "action_id"
    const val EXTRA_APP_PACKAGE = "app_package"
    const val PKG_SYSTEMUI = "com.android.systemui"
}

data class HandleConfig(
    val enabled: Boolean = true,
    val widthDp: Float = 20f,
    val heightPercent: Float = 33f,
    val positionPercent: Float = 50f,
    val alpha: Float = 0f,
    val straightAction: EdgeAction = EdgeAction.BACK,
    val diagonalUpAction: EdgeAction = EdgeAction.RECENTS,
    val diagonalDownAction: EdgeAction = EdgeAction.CONTROL_CENTER,
    val straightAppPackage: String? = null,
    val diagonalUpAppPackage: String? = null,
    val diagonalDownAppPackage: String? = null,
    val longStraightAction: EdgeAction = EdgeAction.NONE,
    val longDiagonalUpAction: EdgeAction = EdgeAction.NONE,
    val longDiagonalDownAction: EdgeAction = EdgeAction.NONE,
    val longStraightAppPackage: String? = null,
    val longDiagonalUpAppPackage: String? = null,
    val longDiagonalDownAppPackage: String? = null,
) {
    fun actionFor(
        direction: GestureDirection,
        length: SwipeLength = SwipeLength.SHORT,
    ): EdgeAction = when (length) {
        SwipeLength.SHORT -> when (direction) {
            GestureDirection.STRAIGHT -> straightAction
            GestureDirection.DIAGONAL_UP -> diagonalUpAction
            GestureDirection.DIAGONAL_DOWN -> diagonalDownAction
        }
        SwipeLength.LONG -> when (direction) {
            GestureDirection.STRAIGHT -> longStraightAction
            GestureDirection.DIAGONAL_UP -> longDiagonalUpAction
            GestureDirection.DIAGONAL_DOWN -> longDiagonalDownAction
        }
    }

    fun hasLongActionFor(direction: GestureDirection): Boolean =
        actionFor(direction, SwipeLength.LONG) != EdgeAction.NONE

    fun appPackageFor(
        direction: GestureDirection,
        length: SwipeLength = SwipeLength.SHORT,
    ): String? {
        val raw = when (length) {
            SwipeLength.SHORT -> when (direction) {
                GestureDirection.STRAIGHT -> straightAppPackage
                GestureDirection.DIAGONAL_UP -> diagonalUpAppPackage
                GestureDirection.DIAGONAL_DOWN -> diagonalDownAppPackage
            }
            SwipeLength.LONG -> when (direction) {
                GestureDirection.STRAIGHT -> longStraightAppPackage
                GestureDirection.DIAGONAL_UP -> longDiagonalUpAppPackage
                GestureDirection.DIAGONAL_DOWN -> longDiagonalDownAppPackage
            }
        }
        return raw?.takeIf { actionFor(direction, length) == EdgeAction.LAUNCH_APP && it.isNotBlank() }
    }

    /**
     * Computes clamped [topPx, bottomPx] vertical touch bounds in screen coordinates.
     * [positionPercent] defines the center of the handle along the screen height.
     */
    fun computeVerticalBoundsPx(screenHeightPx: Int): Pair<Float, Float> {
        if (screenHeightPx <= 0) return 0f to 0f
        val clampedHeightPct = heightPercent.coerceIn(10f, 95f)
        val clampedPosPct = positionPercent.coerceIn(5f, 95f)
        val hPx = screenHeightPx * (clampedHeightPct / 100f)
        val centerPx = screenHeightPx * (clampedPosPct / 100f)
        var top = centerPx - hPx / 2f
        var bottom = centerPx + hPx / 2f
        if (top < 0f) {
            bottom -= top
            top = 0f
        }
        if (bottom > screenHeightPx) {
            val overflow = bottom - screenHeightPx
            top = (top - overflow).coerceAtLeast(0f)
            bottom = screenHeightPx.toFloat()
        }
        return top to bottom
    }

    fun sanitized(): HandleConfig = copy(
        widthDp = widthDp.coerceIn(10f, 56f),
        heightPercent = heightPercent.coerceIn(10f, 95f),
        positionPercent = positionPercent.coerceIn(5f, 95f),
        alpha = alpha.coerceIn(0f, 0.9f),
        straightAppPackage = cleanPackageFor(straightAction, straightAppPackage),
        diagonalUpAppPackage = cleanPackageFor(diagonalUpAction, diagonalUpAppPackage),
        diagonalDownAppPackage = cleanPackageFor(diagonalDownAction, diagonalDownAppPackage),
        longStraightAppPackage = cleanPackageFor(longStraightAction, longStraightAppPackage),
        longDiagonalUpAppPackage = cleanPackageFor(longDiagonalUpAction, longDiagonalUpAppPackage),
        longDiagonalDownAppPackage = cleanPackageFor(longDiagonalDownAction, longDiagonalDownAppPackage),
    )

    private fun cleanPackageFor(action: EdgeAction, pkg: String?): String? =
        if (action == EdgeAction.LAUNCH_APP) pkg?.trim()?.takeIf { it.isNotEmpty() } else null

    companion object {
        fun defaultLeft(): HandleConfig = HandleConfig(
            enabled = true,
            widthDp = 20f,
            heightPercent = 33f,
            positionPercent = 50f,
            alpha = 0f,
            straightAction = EdgeAction.BACK,
            diagonalUpAction = EdgeAction.PREVIOUS_APP,
            diagonalDownAction = EdgeAction.NOTIFICATIONS,
        )

        fun defaultRight(): HandleConfig = HandleConfig(
            enabled = true,
            widthDp = 20f,
            heightPercent = 33f,
            positionPercent = 50f,
            alpha = 0f,
            straightAction = EdgeAction.BACK,
            diagonalUpAction = EdgeAction.RECENTS,
            diagonalDownAction = EdgeAction.CONTROL_CENTER,
        )
    }
}

data class EdgeConfig(
    val masterEnabled: Boolean = false,
    val triggerDistancePercent: Float = 14f,
    val longSwipeEnabled: Boolean = false,
    val longSwipeDistancePercent: Float = 38f,
    val diagonalAngleDeg: Float = 32f,
    val hapticEnabled: Boolean = true,
    val disableInLandscape: Boolean = true,
    val showActionBadge: Boolean = false,
    val leftHandle: HandleConfig = HandleConfig.defaultLeft(),
    val rightHandle: HandleConfig = HandleConfig.defaultRight(),
) {
    fun handleFor(side: EdgeSide): HandleConfig = when (side) {
        EdgeSide.LEFT -> leftHandle
        EdgeSide.RIGHT -> rightHandle
    }

    fun sanitized(): EdgeConfig = copy(
        triggerDistancePercent = triggerDistancePercent.coerceIn(8f, 45f),
        longSwipeDistancePercent = longSwipeDistancePercent.coerceIn(20f, 80f),
        diagonalAngleDeg = diagonalAngleDeg.coerceIn(15f, 65f),
        leftHandle = leftHandle.sanitized(),
        rightHandle = rightHandle.sanitized(),
    )

    companion object {
        fun fromPrefsBridge(): EdgeConfig {
            val left = HandleConfig(
                enabled = PrefsBridge.getBoolean("home_edge_left_enable", true),
                widthDp = PrefsBridge.getInt("home_edge_left_width", 20).toFloat(),
                heightPercent = PrefsBridge.getInt("home_edge_left_height", 33).toFloat(),
                positionPercent = PrefsBridge.getInt("home_edge_left_position", 50).toFloat(),
                alpha = PrefsBridge.getInt("home_edge_left_alpha", 0) / 100f,
                straightAction = EdgeAction.fromId(PrefsBridge.getString("home_edge_left_straight", "back")),
                diagonalUpAction = EdgeAction.fromId(PrefsBridge.getString("home_edge_left_up", "previous_app")),
                diagonalDownAction = EdgeAction.fromId(PrefsBridge.getString("home_edge_left_down", "notifications")),
                straightAppPackage = extractPackage(PrefsBridge.getString("home_edge_left_straight_app", "")),
                diagonalUpAppPackage = extractPackage(PrefsBridge.getString("home_edge_left_up_app", "")),
                diagonalDownAppPackage = extractPackage(PrefsBridge.getString("home_edge_left_down_app", "")),
                longStraightAction = EdgeAction.fromId(PrefsBridge.getString("home_edge_left_long_straight", "none")),
                longDiagonalUpAction = EdgeAction.fromId(PrefsBridge.getString("home_edge_left_long_up", "none")),
                longDiagonalDownAction = EdgeAction.fromId(PrefsBridge.getString("home_edge_left_long_down", "none")),
                longStraightAppPackage = extractPackage(PrefsBridge.getString("home_edge_left_long_straight_app", "")),
                longDiagonalUpAppPackage = extractPackage(PrefsBridge.getString("home_edge_left_long_up_app", "")),
                longDiagonalDownAppPackage = extractPackage(PrefsBridge.getString("home_edge_left_long_down_app", "")),
            )
            val right = HandleConfig(
                enabled = PrefsBridge.getBoolean("home_edge_right_enable", true),
                widthDp = PrefsBridge.getInt("home_edge_right_width", 20).toFloat(),
                heightPercent = PrefsBridge.getInt("home_edge_right_height", 33).toFloat(),
                positionPercent = PrefsBridge.getInt("home_edge_right_position", 50).toFloat(),
                alpha = PrefsBridge.getInt("home_edge_right_alpha", 0) / 100f,
                straightAction = EdgeAction.fromId(PrefsBridge.getString("home_edge_right_straight", "back")),
                diagonalUpAction = EdgeAction.fromId(PrefsBridge.getString("home_edge_right_up", "recents")),
                diagonalDownAction = EdgeAction.fromId(PrefsBridge.getString("home_edge_right_down", "control_center")),
                straightAppPackage = extractPackage(PrefsBridge.getString("home_edge_right_straight_app", "")),
                diagonalUpAppPackage = extractPackage(PrefsBridge.getString("home_edge_right_up_app", "")),
                diagonalDownAppPackage = extractPackage(PrefsBridge.getString("home_edge_right_down_app", "")),
                longStraightAction = EdgeAction.fromId(PrefsBridge.getString("home_edge_right_long_straight", "none")),
                longDiagonalUpAction = EdgeAction.fromId(PrefsBridge.getString("home_edge_right_long_up", "none")),
                longDiagonalDownAction = EdgeAction.fromId(PrefsBridge.getString("home_edge_right_long_down", "none")),
                longStraightAppPackage = extractPackage(PrefsBridge.getString("home_edge_right_long_straight_app", "")),
                longDiagonalUpAppPackage = extractPackage(PrefsBridge.getString("home_edge_right_long_up_app", "")),
                longDiagonalDownAppPackage = extractPackage(PrefsBridge.getString("home_edge_right_long_down_app", "")),
            )
            return EdgeConfig(
                masterEnabled = PrefsBridge.getBoolean("home_edge_gesture_enable", false),
                triggerDistancePercent = PrefsBridge.getInt("home_edge_trigger_distance_pct", 14).toFloat(),
                longSwipeEnabled = PrefsBridge.getBoolean("home_edge_long_swipe_enable", false),
                longSwipeDistancePercent = PrefsBridge.getInt("home_edge_long_distance_pct", 38).toFloat(),
                diagonalAngleDeg = PrefsBridge.getInt("home_edge_diagonal_angle", 32).toFloat(),
                hapticEnabled = PrefsBridge.getBoolean("home_edge_haptic", true),
                disableInLandscape = PrefsBridge.getBoolean("home_edge_disable_landscape", true),
                showActionBadge = PrefsBridge.getBoolean("home_edge_show_badge", false),
                leftHandle = left,
                rightHandle = right,
            ).sanitized()
        }

        private fun extractPackage(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val pkg = (if ('|' in raw) raw.substringBefore('|') else raw).trim()
            return if (pkg.isEmpty() || pkg.equals("None", ignoreCase = true)) null else pkg
        }
    }
}
