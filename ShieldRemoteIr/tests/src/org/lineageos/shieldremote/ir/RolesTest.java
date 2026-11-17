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
import org.lineageos.shieldremote.ir.IrCodeLibrary.CodeSet;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.SortedMap;

public class RolesTest {
    private static final String LIBRARY = ""
            + "tv\tAcme\tNEC\t0x04\tpower=0x08 volume_up=0x02 volume_down=0x03 input=0x0B\n"
            + "tv\tAcme\tNEC\t0x05\tpower_on=0xC4 power_off=0xC5\n"
            + "receiver\tAcme\tRC5\t0x10\tvolume_up=0x10 volume_down=0x11 mute=0x0D\n"
            + "receiver\tOther\tNEC\t0x7A\tpower_on=0x1D power_off=0x1E\n";

    @Test
    public void supports_needsTheCodesOfTheRole() throws IOException {
        List<CodeSet> sets = library();
        assertTrue(Roles.supports(sets.get(0), Roles.VOLUME));
        assertTrue(Roles.supports(sets.get(0), Roles.INPUT));
        assertFalse(Roles.supports(sets.get(1), Roles.VOLUME));
        assertTrue(Roles.supports(sets.get(1), Roles.SECOND_POWER));
        assertTrue(Roles.hasOnlyPowerToggle(sets.get(0)));
        assertFalse(Roles.hasOnlyPowerToggle(sets.get(1)));
    }

    @Test
    public void buildTable_putsEachRoleInItsSlots() throws IOException {
        List<CodeSet> sets = library();
        int[] roles = {2, 0, 3, 0};
        SortedMap<Integer, byte[]> table = Roles.buildTable(sets, roles);
        // Volume from the receiver, with its toggled codes; power and input from the television;
        // the second device's power in slots of its own.
        assertEquals("[1, 2, 3, 4, 6, 7, 8, 9, 11]", table.keySet().toString());
        assertArrayEquals(sets.get(3).toRemoteCodes().get(RemoteCodeTable.SLOT_POWER_ON),
                table.get(RemoteCodeTable.SLOT_SECOND_POWER_ON));
        assertEquals(RemoteCodeTable.SLOT_SECOND_POWER_OFF,
                Roles.remoteSlot(Roles.SECOND_POWER, RemoteCodeTable.SLOT_POWER_OFF));
        assertTrue(Roles.buildTable(sets, new int[] {-1, -1, -1, -1}).isEmpty());
    }

    @Test
    public void describe_findsTheSameSetOnceOthersAreAdded() throws IOException {
        List<CodeSet> sets = library();
        String described = IrCodeLibrary.describe(sets, 1);
        assertEquals("tv\tAcme\t2", described);
        List<CodeSet> more = IrCodeLibrary.read(new BufferedReader(new StringReader(
                "tv\tZeta\tNEC\t0x01\tpower=0x01\n" + LIBRARY)));
        assertEquals(2, IrCodeLibrary.find(more, described));
        assertEquals(-1, IrCodeLibrary.find(more, "tv\tAcme\t3"));
        assertEquals(-1, IrCodeLibrary.find(more, null));
    }

    @Test
    public void findBrand_takesTheTypesInOrder() throws IOException {
        List<CodeSet> sets = library();
        assertEquals(2, IrCodeLibrary.findBrand(sets, "ACME", "soundbar", "receiver"));
        assertEquals(0, IrCodeLibrary.findBrand(sets, "acme", "tv"));
        assertEquals(-1, IrCodeLibrary.findBrand(sets, "Other", "tv"));
    }

    @Test
    public void parseHex_readsNumbersAndFlipperBytes() {
        assertEquals(0x1f, CustomCodes.parseHex("1F"));
        assertEquals(0x1f, CustomCodes.parseHex("0x1f"));
        assertEquals(0xbf00, CustomCodes.parseHex("00 BF 00 00"));
        assertEquals(-1, CustomCodes.parseHex(""));
        assertEquals(-1, CustomCodes.parseHex("0x"));
        assertEquals(-1, CustomCodes.parseHex("G1"));
        assertEquals(-1, CustomCodes.parseHex("100 00"));
        assertEquals(-1, CustomCodes.parseHex("01 02 03 04 05"));
        assertEquals(-1, CustomCodes.parseHex("1FFFFFFFF"));
    }

    private static List<CodeSet> library() throws IOException {
        return IrCodeLibrary.read(new BufferedReader(new StringReader(LIBRARY)));
    }
}
