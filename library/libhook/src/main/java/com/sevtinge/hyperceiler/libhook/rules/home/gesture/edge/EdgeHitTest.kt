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

/**
 * Pure-Kotlin handle bounds hit-testing shared by [GestureEngine] and [EdgeSwipeGestures].
 */
object EdgeHitTest {

    fun isPointInHandle(
        side: EdgeSide,
        x: Float,
        y: Float,
        screenWidthPx: Int,
        screenHeightPx: Int,
        density: Float,
        config: EdgeConfig,
    ): Boolean {
        if (screenWidthPx <= 0 || screenHeightPx <= 0 || density <= 0f) return false
        val handle = config.handleFor(side)
        if (!handle.enabled) return false

        val widthPx = handle.widthDp * density
        val xMatch = when (side) {
            EdgeSide.LEFT -> x in 0f..widthPx
            EdgeSide.RIGHT -> x in (screenWidthPx - widthPx)..screenWidthPx.toFloat()
        }
        if (!xMatch) return false

        val (top, bottom) = handle.computeVerticalBoundsPx(screenHeightPx)
        return y in top..bottom
    }

    fun isPointInActiveHandle(
        side: EdgeSide?,
        x: Float,
        y: Float,
        screenWidthPx: Int,
        screenHeightPx: Int,
        density: Float,
        isLandscape: Boolean,
        config: EdgeConfig,
        extraBlocked: Boolean = false,
    ): Boolean {
        if (side == null || extraBlocked) return false
        if (!StubRegionCalculator.isEdgeActiveOnSide(
                handle = config.handleFor(side),
                masterEnabled = config.masterEnabled,
                isLandscape = isLandscape,
                disableInLandscape = config.disableInLandscape,
            )
        ) {
            return false
        }
        return isPointInHandle(
            side = side,
            x = x,
            y = y,
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            density = density,
            config = config,
        )
    }
}
