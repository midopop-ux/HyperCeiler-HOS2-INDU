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

import kotlin.math.roundToInt

data class IntRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

/**
 * Computes `GestureStubView` window widths and composite `TouchableRegion` rectangles so
 * configured handle bounds merge cleanly with HyperOS's native back zone without losing Z-order
 * priority or `SystemGestureExclusionListener` handling.
 */
object StubRegionCalculator {

    fun isEdgeActiveOnSide(
        handle: HandleConfig,
        masterEnabled: Boolean,
        isLandscape: Boolean,
        disableInLandscape: Boolean,
    ): Boolean = masterEnabled && handle.enabled && !(isLandscape && disableInLandscape)

    fun computeDesiredWindowWidthPx(
        nativeStubWidthPx: Int,
        handle: HandleConfig,
        masterEnabled: Boolean,
        isLandscape: Boolean,
        disableInLandscape: Boolean,
        density: Float,
    ): Int {
        val native = nativeStubWidthPx.coerceAtLeast(1)
        if (!isEdgeActiveOnSide(handle, masterEnabled, isLandscape, disableInLandscape)) {
            return native
        }
        val handleW = (handle.widthDp * density).roundToInt().coerceAtLeast(1)
        return maxOf(native, handleW)
    }

    fun computeTouchableRects(
        side: EdgeSide,
        windowLeft: Int,
        windowWidth: Int,
        screenHeight: Int,
        nativeStubWidthPx: Int,
        nativeTop: Int,
        nativeBottom: Int,
        handle: HandleConfig,
        masterEnabled: Boolean,
        isLandscape: Boolean,
        disableInLandscape: Boolean,
        density: Float,
    ): List<IntRect> {
        if (windowWidth <= 0 || screenHeight <= 0) return emptyList()

        fun edgeXRange(w: Int): Pair<Int, Int> {
            val clampedW = w.coerceIn(1, windowWidth)
            return when (side) {
                EdgeSide.LEFT -> windowLeft to (windowLeft + clampedW)
                EdgeSide.RIGHT -> (windowLeft + windowWidth - clampedW) to (windowLeft + windowWidth)
            }
        }

        val (natL, natR) = edgeXRange(nativeStubWidthPx)
        val natT = nativeTop.coerceIn(0, screenHeight)
        val natB = nativeBottom.coerceIn(natT, screenHeight)

        if (!isEdgeActiveOnSide(handle, masterEnabled, isLandscape, disableInLandscape)) {
            return if (natB > natT) listOf(IntRect(natL, natT, natR, natB)) else emptyList()
        }

        val (topF, bottomF) = handle.computeVerticalBoundsPx(screenHeight)
        val hT = topF.roundToInt().coerceIn(0, screenHeight)
        val hB = bottomF.roundToInt().coerceIn(hT, screenHeight)
        val handleW = (handle.widthDp * density).roundToInt().coerceAtLeast(1)
        val (hL, hR) = edgeXRange(handleW)

        val rects = ArrayList<IntRect>(3)
        val upperBottom = minOf(natB, hT)
        if (natT < upperBottom) {
            rects.add(IntRect(natL, natT, natR, upperBottom))
        }
        if (hB > hT) {
            rects.add(IntRect(hL, hT, hR, hB))
        }
        val lowerTop = maxOf(natT, hB)
        if (lowerTop < natB) {
            rects.add(IntRect(natL, lowerTop, natR, natB))
        }
        return rects
    }
}
