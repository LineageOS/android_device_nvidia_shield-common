/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote.ir;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The table of infrared codes held by a SHIELD remote: one code per slot, each slot standing
 * for a function of the television, receiver or soundbar being controlled.
 */
public final class RemoteCodeTable {
    public static final int SLOT_POWER_OFF = 0;
    public static final int SLOT_POWER_TOGGLE = 1;
    public static final int SLOT_VOLUME_UP = 2;
    public static final int SLOT_VOLUME_DOWN = 3;
    public static final int SLOT_INPUT = 4;
    public static final int SLOT_POWER_ON = 5;
    /**
     * Slots 6 and 7 hold the volume codes with their toggle bit set, for protocols that have
     * one: the remote then alternates between them and slots 2 and 3, as the stock firmware does.
     */
    public static final int SLOT_VOLUME_UP_TOGGLED = 6;
    public static final int SLOT_VOLUME_DOWN_TOGGLED = 7;
    /** Slots 8 to 10 power a second device, such as a receiver next to a television. */
    public static final int SLOT_SECOND_POWER_OFF = 8;
    public static final int SLOT_SECOND_POWER_ON = 9;
    public static final int SLOT_SECOND_POWER_TOGGLE = 10;
    public static final int SLOT_MUTE = 11;
    public static final int SLOT_COUNT = 15;

    private RemoteCodeTable() {}

    /**
     * The checksum the remote reports for a table: CRC-16/CCITT-FALSE over the codes in slot
     * order, with its two bytes in the order the remote sends them, low byte first.
     */
    public static int checksum(Collection<byte[]> codesInSlotOrder) {
        int crc = 0xffff;
        for (byte[] code : codesInSlotOrder) {
            for (byte b : code) {
                crc ^= (b & 0xff) << 8;
                for (int bit = 0; bit < 8; bit++) {
                    crc = (crc & 0x8000) != 0 ? crc << 1 ^ 0x1021 : crc << 1;
                }
                crc &= 0xffff;
            }
        }
        return (crc & 0xff) << 8 | crc >> 8;
    }

    /** @return the slot of the toggled code of a slot, or -1 if it has none */
    public static int toggledSlot(int slot) {
        switch (slot) {
            case SLOT_VOLUME_UP:
                return SLOT_VOLUME_UP_TOGGLED;
            case SLOT_VOLUME_DOWN:
                return SLOT_VOLUME_DOWN_TOGGLED;
            default:
                return -1;
        }
    }

    /**
     * Encodes a command into its slot, and for a protocol with a toggle bit, the toggled code
     * into the slot that goes with it, if any.
     *
     * @return false if the protocol is not supported
     */
    public static boolean put(SortedMap<Integer, byte[]> table, int slot, String protocol,
            int address, int command) {
        IrSignal signal = IrProtocols.encode(protocol, address, command);
        if (signal == null) {
            return false;
        }
        int sendCount = IrProtocols.sendCount(protocol);
        table.put(slot, signal.toRemoteCode(sendCount));
        int toggledSlot = toggledSlot(slot);
        if (toggledSlot >= 0 && IrProtocols.hasToggle(protocol)) {
            table.put(toggledSlot,
                    IrProtocols.encode(protocol, address, command, true).toRemoteCode(sendCount));
        }
        return true;
    }

    /**
     * Builds a table from the signals of a Flipper IR file, matching them to slots by name.
     * Signals with an unknown name or too long for the remote are left out, and the first
     * signal found for a slot wins.
     */
    public static SortedMap<Integer, byte[]> fromFlipper(List<FlipperIrFile.Entry> entries) {
        SortedMap<Integer, byte[]> table = new TreeMap<>();
        for (FlipperIrFile.Entry entry : entries) {
            int slot = slotForName(entry.name);
            if (slot < 0 || table.containsKey(slot)) {
                continue;
            }
            try {
                table.put(slot, entry.signal.toRemoteCode(entry.sendCount));
                int toggledSlot = toggledSlot(slot);
                if (toggledSlot >= 0 && entry.toggled != null) {
                    table.put(toggledSlot, entry.toggled.toRemoteCode(entry.sendCount));
                }
            } catch (IllegalArgumentException e) {
                // Too long to store: this function stays unavailable.
            }
        }
        return table;
    }

    /** @return the slot for a Flipper signal name such as "Vol_up", or -1 if there is none */
    static int slotForName(String name) {
        String key = name.trim().toLowerCase(Locale.ROOT);
        if (key.endsWith("+")) {
            key += "up";
        } else if (key.endsWith("-")) {
            key += "down";
        }
        switch (key.replaceAll("[^a-z0-9]", "")) {
            case "power":
            case "pwr":
            case "powertoggle":
                return SLOT_POWER_TOGGLE;
            case "poweron":
            case "on":
                return SLOT_POWER_ON;
            case "poweroff":
            case "off":
                return SLOT_POWER_OFF;
            case "volup":
            case "volumeup":
                return SLOT_VOLUME_UP;
            case "voldn":
            case "voldown":
            case "volumedn":
            case "volumedown":
                return SLOT_VOLUME_DOWN;
            case "mute":
                return SLOT_MUTE;
            case "input":
            case "source":
                return SLOT_INPUT;
            default:
                return -1;
        }
    }
}
