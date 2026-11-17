/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote.ir;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/** The bundled tables, the codes of the user, and Flipper IR files. */
public class CodeFilesTest {
    private static final String[] BAD_LINES = {
        "tv\tX\tMorse\t0x01\tpower=0x01",
        "tv\tX\tNEC\t0x01\teject=0x01",
        "tv\tX\tNEC\t0x01\tpower=0x01 power=0x02",
    };
    private static final List<String> TYPES = Arrays.asList(IrCodeLibrary.TYPE_TV,
            IrCodeLibrary.TYPE_RECEIVER, IrCodeLibrary.TYPE_SOUNDBAR, IrCodeLibrary.TYPE_PROJECTOR);

    @Test
    public void bundledCodeLibrary_readsWithoutError() throws IOException {
        List<IrCodeLibrary.CodeSet> sets = IrCodeLibrary.read(resource("ir_codes.tsv"));
        assertTrue(sets.size() >= 50);
        for (IrCodeLibrary.CodeSet set : sets) {
            assertTrue(set.brand, TYPES.contains(set.type));
            assertTrue(set.brand + " has codes", !set.toRemoteCodes().isEmpty());
            for (byte[] code : set.toRemoteCodes().values()) {
                assertTrue(code.length <= IrSignal.REMOTE_MAX_SIZE);
            }
        }
    }

    @Test
    public void bundledCecVendors_belongToBrandsOfTheLibrary() throws IOException {
        List<IrCodeLibrary.CodeSet> sets = IrCodeLibrary.read(resource("ir_codes.tsv"));
        Map<Integer, String> vendors = IrCodeLibrary.readCecVendors(resource("cec_vendors.tsv"));
        assertTrue(vendors.size() >= 19);
        for (String brand : vendors.values()) {
            assertTrue(brand, sets.stream().anyMatch(set -> set.brand.equals(brand)));
        }
    }

    @Test
    public void codeLibrary_rejectsUnknownProtocolsAndFunctions() {
        for (String line : BAD_LINES) {
            assertThrows(line, IOException.class, () -> IrCodeLibrary.read(lines(line)));
        }
    }

    @Test
    public void codeLibrary_takesAnAddressForOneFunction() throws IOException {
        IrCodeLibrary.CodeSet set = IrCodeLibrary.read(
                lines("receiver\tY\tNEC\t0x7A\tvolume_up=0x1A power_on=0x7E:0x7E")).get(0);
        assertArrayEquals(IrProtocols.encode("NEC", 0x7e, 0x7e).toRemoteCode(1),
                set.toRemoteCodes().get(RemoteCodeTable.SLOT_POWER_ON));
    }

    @Test
    public void customCodes_comeBackAsWritten() throws IOException {
        SortedMap<Integer, byte[]> codes = new TreeMap<>();
        RemoteCodeTable.put(codes, RemoteCodeTable.SLOT_POWER_ON, "NEC", 0x7e, 0x7e);
        RemoteCodeTable.put(codes, RemoteCodeTable.SLOT_VOLUME_UP, "RC6", 0, 0x10);
        StringWriter out = new StringWriter();
        CustomCodes.write(out, Arrays.asList(
                IrCodeLibrary.CodeSet.of(CustomCodes.TYPE, "Living_room amp.ir", codes)));
        List<IrCodeLibrary.CodeSet> read =
                CustomCodes.read(lines(out.toString() + "damaged line\n"));
        assertEquals(1, read.size());
        assertEquals("Living room amp", read.get(0).brand);
        assertEquals(codes.keySet(), read.get(0).toRemoteCodes().keySet());
        for (int slot : codes.keySet()) {
            assertArrayEquals(codes.get(slot), read.get(0).toRemoteCodes().get(slot));
        }
    }

    @Test
    public void flipperFile_readsParsedAndRawSignals() throws IOException {
        String file = "Filetype: IR signals file\nVersion: 1\n#\n"
                + RemoteCodeTableTest.parsed("Vol_up", "RC5", "10", "10")
                + "name: Power\ntype: raw\nfrequency: 38000\nduty_cycle: 0.330000\n"
                + "data: 9000 4500 560 560 560\n"
                + RemoteCodeTableTest.parsed("Mute", "Morse", "01", "01")
                + "name: Input\ntype: parsed\nprotocol: NEC\n";
        List<FlipperIrFile.Entry> entries = FlipperIrFile.read(lines(file));
        assertEquals(2, entries.size());
        assertEquals("Vol_up", entries.get(0).name);
        assertArrayEquals(IrProtocols.encode("RC5", 0x10, 0x10, true).getPeriods(),
                entries.get(0).toggled.getPeriods());
        assertNull(entries.get(1).toggled);
        // An odd number of times gets an off time added at the end.
        assertEquals(6, entries.get(1).signal.getPeriods().length);
    }

    private static BufferedReader resource(String name) {
        return new BufferedReader(new InputStreamReader(
                CodeFilesTest.class.getClassLoader().getResourceAsStream(name),
                StandardCharsets.UTF_8));
    }

    private static BufferedReader lines(String text) {
        return new BufferedReader(new StringReader(text));
    }
}
