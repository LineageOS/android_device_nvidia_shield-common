/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote.ir;

import org.lineageos.shieldremote.ir.IrCodeLibrary.CodeSet;

import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/** What the remote does with infrared, each role with its own device. */
public final class Roles {
    public static final int VOLUME = 0;
    public static final int POWER = 1;
    public static final int SECOND_POWER = 2;
    public static final int INPUT = 3;
    public static final int COUNT = 4;

    /**
     * For each role, pairs of slots: where a code is in a code set, and where it goes in the
     * remote. The second device keeps its power codes in slots of its own.
     */
    private static final int[][][] SLOTS = {
        {
            {RemoteCodeTable.SLOT_VOLUME_UP, RemoteCodeTable.SLOT_VOLUME_UP},
            {RemoteCodeTable.SLOT_VOLUME_DOWN, RemoteCodeTable.SLOT_VOLUME_DOWN},
            {RemoteCodeTable.SLOT_MUTE, RemoteCodeTable.SLOT_MUTE},
            {RemoteCodeTable.SLOT_VOLUME_UP_TOGGLED, RemoteCodeTable.SLOT_VOLUME_UP_TOGGLED},
            {RemoteCodeTable.SLOT_VOLUME_DOWN_TOGGLED, RemoteCodeTable.SLOT_VOLUME_DOWN_TOGGLED},
        },
        {
            {RemoteCodeTable.SLOT_POWER_OFF, RemoteCodeTable.SLOT_POWER_OFF},
            {RemoteCodeTable.SLOT_POWER_TOGGLE, RemoteCodeTable.SLOT_POWER_TOGGLE},
            {RemoteCodeTable.SLOT_POWER_ON, RemoteCodeTable.SLOT_POWER_ON},
        },
        {
            {RemoteCodeTable.SLOT_POWER_OFF, RemoteCodeTable.SLOT_SECOND_POWER_OFF},
            {RemoteCodeTable.SLOT_POWER_TOGGLE, RemoteCodeTable.SLOT_SECOND_POWER_TOGGLE},
            {RemoteCodeTable.SLOT_POWER_ON, RemoteCodeTable.SLOT_SECOND_POWER_ON},
        },
        {
            {RemoteCodeTable.SLOT_INPUT, RemoteCodeTable.SLOT_INPUT},
        },
    };

    private Roles() {}

    /** @return whether a role powers a device */
    public static boolean isPower(int role) {
        return role == POWER || role == SECOND_POWER;
    }

    /** @return whether a code set has the codes a role needs */
    public static boolean supports(CodeSet set, int role) {
        switch (role) {
            case VOLUME:
                return set.hasSlot(RemoteCodeTable.SLOT_VOLUME_UP)
                        && set.hasSlot(RemoteCodeTable.SLOT_VOLUME_DOWN);
            case POWER:
            case SECOND_POWER:
                return set.hasSlot(RemoteCodeTable.SLOT_POWER_TOGGLE)
                        || set.hasSlot(RemoteCodeTable.SLOT_POWER_ON)
                        || set.hasSlot(RemoteCodeTable.SLOT_POWER_OFF);
            case INPUT:
                return set.hasSlot(RemoteCodeTable.SLOT_INPUT);
            default:
                return false;
        }
    }

    /** @return whether a code set lacks separate power on and power off codes */
    public static boolean hasOnlyPowerToggle(CodeSet set) {
        return !set.hasSlot(RemoteCodeTable.SLOT_POWER_ON)
                || !set.hasSlot(RemoteCodeTable.SLOT_POWER_OFF);
    }

    /** @return the slot of the remote where a role puts a slot of its code set */
    public static int remoteSlot(int role, int codeSetSlot) {
        for (int[] slots : SLOTS[role]) {
            if (slots[0] == codeSetSlot) {
                return slots[1];
            }
        }
        throw new IllegalArgumentException("Role " + role + " does not use slot " + codeSetSlot);
    }

    /**
     * @param roles for each role, the index of its code set in {@code sets}, or -1
     * @return the table of the remote, by slot
     */
    public static SortedMap<Integer, byte[]> buildTable(List<CodeSet> sets, int[] roles) {
        SortedMap<Integer, byte[]> table = new TreeMap<>();
        for (int role = 0; role < COUNT; role++) {
            if (roles[role] < 0) {
                continue;
            }
            SortedMap<Integer, byte[]> codes = sets.get(roles[role]).toRemoteCodes();
            for (int[] slots : SLOTS[role]) {
                byte[] code = codes.get(slots[0]);
                if (code != null) {
                    table.put(slots[1], code);
                }
            }
        }
        return table;
    }
}
