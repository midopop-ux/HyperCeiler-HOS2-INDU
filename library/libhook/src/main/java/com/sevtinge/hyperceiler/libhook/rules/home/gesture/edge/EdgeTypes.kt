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

enum class EdgeSide {
    LEFT,
    RIGHT,
}

enum class GestureDirection {
    STRAIGHT,
    DIAGONAL_UP,
    DIAGONAL_DOWN,
}

/**
 * Swipe distance tier per direction: standard [SHORT] swipe or deeper [LONG] swipe.
 */
enum class SwipeLength {
    SHORT,
    LONG,
}

enum class EdgeAction(val id: String) {
    NONE("none"),
    BACK("back"),
    HOME("home"),
    RECENTS("recents"),
    PREVIOUS_APP("previous_app"),
    NOTIFICATIONS("notifications"),
    CONTROL_CENTER("control_center"),
    FLOATING_WINDOW("floating_window"),
    ONE_HANDED("one_handed"),
    SPLIT_SCREEN("split_screen"),
    SCREEN_OFF("screen_off"),
    SCREENSHOT("screenshot"),
    LAUNCH_APP("launch_app"),
    FLASHLIGHT("flashlight"),
    PLAY_PAUSE("play_pause"),
    NEXT_TRACK("next_track"),
    PREV_TRACK("prev_track"),
    VOLUME_PANEL("volume_panel"),
    RINGER_MODE("ringer_mode"),
    AUTO_ROTATE("auto_rotate"),
    ASSISTANT("assistant"),
    CIRCLE_TO_SEARCH("circle_to_search");

    companion object {
        fun fromId(id: String?): EdgeAction =
            entries.firstOrNull { it.id == id } ?: NONE
    }
}
