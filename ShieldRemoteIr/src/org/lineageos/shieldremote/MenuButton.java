/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

/**
 * What the menu button of the remote, ≡, can be made to do, as with the stock firmware: switch
 * the input of the television, or mute the sound. The button is read by {@link RemoteKeyHandler},
 * in the system server, which hands the actions over to the app.
 */
final class MenuButton {
    /** The ways of pressing the button. */
    static final int GESTURE_PRESS = 0;
    static final int GESTURE_LONG_PRESS = 1;
    static final int GESTURE_DOUBLE_PRESS = 2;
    static final int GESTURE_COUNT = 3;

    /** The action of each gesture, kept in secure settings for the system server to read. */
    static final String[] SETTINGS = {
        "shield_remote_menu_press",
        "shield_remote_menu_long_press",
        "shield_remote_menu_double_press",
    };

    /** Actions. Any other value, or none, leaves the button to what the system does with it. */
    static final String ACTION_DEFAULT = "";
    static final String ACTION_INPUT = "input";
    static final String ACTION_MUTE = "mute";
    static final String[] ACTIONS = {ACTION_DEFAULT, ACTION_INPUT, ACTION_MUTE};

    static final String PACKAGE = "org.lineageos.shieldremote";

    /** Sent by the key handler to the app, with the action and the remote that was pressed. */
    static final String INTENT_ACTION = "org.lineageos.shieldremote.action.MENU_BUTTON";
    static final String EXTRA_ACTION = "menu_action";
    static final String EXTRA_ADDRESS = "address";

    /** Sent by the key handler with the remote that woke the system or put it to sleep. */
    static final String INTENT_REMOTE_USED = "org.lineageos.shieldremote.action.REMOTE_USED";

    private MenuButton() {}

    /** @return the action, or the default for anything unknown */
    static String normalize(String action) {
        return ACTION_INPUT.equals(action) || ACTION_MUTE.equals(action) ? action : ACTION_DEFAULT;
    }
}
