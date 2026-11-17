/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

import android.content.Context;
import android.provider.Settings;

/** The action given to each gesture of the menu button, kept where the system server reads it. */
final class MenuActions {
    private MenuActions() {}

    /** @return one of {@link MenuButton#ACTIONS} */
    static String get(Context context, int gesture) {
        return MenuButton.normalize(Settings.Secure.getString(context.getContentResolver(),
                MenuButton.SETTINGS[gesture]));
    }

    static void set(Context context, int gesture, String action) {
        if (gesture < 0 || gesture >= MenuButton.GESTURE_COUNT) {
            return;
        }
        String normalized = MenuButton.normalize(action);
        Settings.Secure.putString(context.getContentResolver(), MenuButton.SETTINGS[gesture],
                normalized.equals(MenuButton.ACTION_DEFAULT) ? null : normalized);
    }
}
