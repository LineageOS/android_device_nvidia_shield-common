/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote.ir;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;

public class RemoteCodeTableTest {
    @Test
    public void checksum_isCrc16CcittFalseLowByteFirst() {
        byte[] check = "123456789".getBytes(StandardCharsets.US_ASCII);
        // CRC-16/CCITT-FALSE of the standard check string is 0x29b1.
        assertEquals(0xb129, RemoteCodeTable.checksum(Collections.singletonList(check)));
    }

    @Test
    public void checksum_runsOverTheCodesInOrder() {
        byte[] check = "123456789".getBytes(StandardCharsets.US_ASCII);
        byte[] first = "1234".getBytes(StandardCharsets.US_ASCII);
        byte[] second = "56789".getBytes(StandardCharsets.US_ASCII);
        assertEquals(RemoteCodeTable.checksum(Collections.singletonList(check)),
                RemoteCodeTable.checksum(java.util.Arrays.asList(first, second)));
    }

    @Test
    public void put_addsToggledVolumeCodesForPhilipsProtocols() {
        SortedMap<Integer, byte[]> table = new TreeMap<>();
        assertTrue(RemoteCodeTable.put(table, RemoteCodeTable.SLOT_VOLUME_UP, "RC5", 0x10, 0x10));
        assertTrue(RemoteCodeTable.put(table, RemoteCodeTable.SLOT_MUTE, "RC5", 0x10, 0x0d));
        assertTrue(RemoteCodeTable.put(table, RemoteCodeTable.SLOT_VOLUME_DOWN, "NEC", 0x7a, 0x1b));
        assertEquals("[2, 3, 6, 11]", table.keySet().toString());
        assertArrayEquals(IrProtocols.encode("RC5", 0x10, 0x10, true).toRemoteCode(1),
                table.get(RemoteCodeTable.SLOT_VOLUME_UP_TOGGLED));
        assertFalse(RemoteCodeTable.put(table, RemoteCodeTable.SLOT_INPUT, "Unknown", 0, 0));
    }

    @Test
    public void slotForName_readsFlipperNames() {
        assertEquals(RemoteCodeTable.SLOT_POWER_TOGGLE, RemoteCodeTable.slotForName("Power"));
        assertEquals(RemoteCodeTable.SLOT_VOLUME_UP, RemoteCodeTable.slotForName("Vol_up"));
        assertEquals(RemoteCodeTable.SLOT_VOLUME_UP, RemoteCodeTable.slotForName("VOL+"));
        assertEquals(RemoteCodeTable.SLOT_VOLUME_DOWN, RemoteCodeTable.slotForName("Vol_dn"));
        assertEquals(RemoteCodeTable.SLOT_INPUT, RemoteCodeTable.slotForName("Source"));
        assertEquals(-1, RemoteCodeTable.slotForName("Ch_next"));
    }

    @Test
    public void fromFlipper_keepsTheFirstSignalOfEachFunction() throws IOException {
        String file = "Filetype: IR signals file\nVersion: 1\n"
                + parsed("Power", "NEC", "7A", "1F")
                + parsed("POWER", "NEC", "7A", "1E")
                + parsed("Vol_up", "RC6", "00", "10")
                + parsed("Ch_next", "NEC", "7A", "54");
        SortedMap<Integer, byte[]> table = RemoteCodeTable.fromFlipper(
                FlipperIrFile.read(new BufferedReader(new StringReader(file))));
        assertEquals("[1, 2, 6]", table.keySet().toString());
        assertArrayEquals(IrProtocols.encode("NEC", 0x7a, 0x1f).toRemoteCode(1),
                table.get(RemoteCodeTable.SLOT_POWER_TOGGLE));
    }

    static String parsed(String name, String protocol, String address, String command) {
        return "name: " + name + "\ntype: parsed\nprotocol: " + protocol
                + "\naddress: " + address + " 00 00 00\ncommand: " + command + " 00 00 00\n";
    }
}
