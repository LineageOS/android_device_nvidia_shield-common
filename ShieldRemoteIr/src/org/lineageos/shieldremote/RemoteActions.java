/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import org.lineageos.shieldremote.ir.IrCodeLibrary.CodeSet;
import org.lineageos.shieldremote.ir.RemoteCodeTable;
import org.lineageos.shieldremote.ir.Roles;

import java.io.IOException;
import java.util.List;
import java.util.function.Predicate;

/** What the remote sends for a test and for the power, as sequences of stored codes. */
final class RemoteActions {
    private static final String TAG = "ShieldRemoteIr";

    /** The sleep reason when it cannot be read, without the platform signature. */
    static final int SLEEP_REASON_UNKNOWN = -1;

    /** As stock does, to make up for a flash the device misses. */
    private static final int POWER_REPEATS = 3;
    private static final long VOLUME_TEST_GAP_MS = 1500;
    private static final long POWER_TEST_GAP_MS = 10_000;

    private RemoteActions() {}

    /**
     * Sends the test of a role. It undoes itself: the volume goes up then down, a device turns
     * off then on. A switched input is undone by the home button, over HDMI-CEC.
     */
    static void test(RemoteConnection connection, int role, CodeSet set) throws IOException {
        Log.i(TAG, "Testing role " + role + " with " + set.brand);
        switch (role) {
            case Roles.VOLUME:
                connection.emit(RemoteCodeTable.SLOT_VOLUME_UP);
                SystemClock.sleep(VOLUME_TEST_GAP_MS);
                connection.emit(RemoteCodeTable.SLOT_VOLUME_DOWN);
                break;
            case Roles.POWER:
            case Roles.SECOND_POWER:
                if (Roles.hasOnlyPowerToggle(set)) {
                    int toggle = Roles.remoteSlot(role, RemoteCodeTable.SLOT_POWER_TOGGLE);
                    connection.emit(toggle);
                    SystemClock.sleep(POWER_TEST_GAP_MS);
                    connection.emit(toggle);
                } else {
                    connection.emit(Roles.remoteSlot(role, RemoteCodeTable.SLOT_POWER_OFF),
                            POWER_REPEATS);
                    SystemClock.sleep(POWER_TEST_GAP_MS);
                    connection.emit(Roles.remoteSlot(role, RemoteCodeTable.SLOT_POWER_ON),
                            POWER_REPEATS);
                }
                break;
            case Roles.INPUT:
                connection.emit(RemoteCodeTable.SLOT_INPUT);
                break;
            default:
                break;
        }
    }

    /**
     * Turns the devices of the power roles on or off. A toggle code is only sent to a device
     * HDMI-CEC does not reach: the system already powers the others, and toggling them would
     * undo it.
     *
     * @param onCec tells, from the type of a code set, whether HDMI-CEC reaches the device
     */
    static void power(RemoteConnection connection, List<CodeSet> sets, int[] roles, boolean on,
            Predicate<String> onCec) throws IOException {
        int codeSlot = on ? RemoteCodeTable.SLOT_POWER_ON : RemoteCodeTable.SLOT_POWER_OFF;
        for (int role : new int[] {Roles.POWER, Roles.SECOND_POWER}) {
            if (roles[role] < 0) {
                continue;
            }
            CodeSet set = sets.get(roles[role]);
            if (set.hasSlot(codeSlot)) {
                Log.i(TAG, "Turning " + set.brand + (on ? " on" : " off"));
                connection.emit(Roles.remoteSlot(role, codeSlot), POWER_REPEATS);
            } else if (!set.hasSlot(RemoteCodeTable.SLOT_POWER_TOGGLE)) {
                continue;
            } else if (onCec.test(set.type)) {
                Log.i(TAG, set.brand + " is on HDMI-CEC, which powers it: not toggling");
            } else {
                Log.i(TAG, "Toggling the power of " + set.brand);
                connection.emit(Roles.remoteSlot(role, RemoteCodeTable.SLOT_POWER_TOGGLE));
            }
        }
    }

    /**
     * @return whether the user put the system to sleep, rather than it going to sleep on its own
     *         or another device asking over HDMI-CEC, when the television may show another input
     */
    static boolean isUserSleep(int sleepReason) {
        switch (sleepReason) {
            case PowerManager.GO_TO_SLEEP_REASON_POWER_BUTTON:
            case PowerManager.GO_TO_SLEEP_REASON_SLEEP_BUTTON:
            // Among others, the sleep entry of the power menu.
            case PowerManager.GO_TO_SLEEP_REASON_APPLICATION:
            case SLEEP_REASON_UNKNOWN:
                return true;
            default:
                return false;
        }
    }
}
