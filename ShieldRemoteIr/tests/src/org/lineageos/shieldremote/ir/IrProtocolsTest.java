/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote.ir;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class IrProtocolsTest {
    @Test
    public void nec_sendsAddressCommandAndTheirInverses() {
        IrSignal signal = IrProtocols.encode("NEC", 0x7a, 0x1a);
        int[] micros = Signals.micros(signal);
        assertEquals(38000, signal.getFrequency(), 100);
        assertEquals(9000, micros[0], 100);
        assertEquals(4500, micros[1], 100);
        assertEquals(0xe51a857aL, Signals.pulseDistance(signal, 2, 32, 1000));
    }

    @Test
    public void necExt_takesSixteenBitAddressAndCommand() {
        IrSignal signal = IrProtocols.encode("NECext", 0xbf00, 0xf20d);
        assertEquals(0xf20dbf00L, Signals.pulseDistance(signal, 2, 32, 1000));
    }

    @Test
    public void samsung32_repeatsTheAddress() {
        IrSignal signal = IrProtocols.encode("Samsung32", 0x07, 0x02);
        assertEquals(0xfd020707L, Signals.pulseDistance(signal, 2, 32, 1000));
    }

    @Test
    public void rc5_carriesTheToggleBit() {
        assertEquals("11010000010000", rc5Bits(IrProtocols.encode("RC5", 0x10, 0x10, false)));
        assertEquals("11110000010000", rc5Bits(IrProtocols.encode("RC5", 0x10, 0x10, true)));
    }

    @Test
    public void rc5x_putsTheSeventhCommandBitInTheSecondStartBit() {
        assertEquals("10010000010000", rc5Bits(IrProtocols.encode("RC5X", 0x10, 0x50)));
    }

    @Test
    public void rc6_carriesTheToggleBitInItsDoubleLengthTrailer() {
        assertEquals("1000" + "0" + "0000000000010000",
                rc6Bits(IrProtocols.encode("RC6", 0, 0x10, false)));
        assertEquals("1000" + "1" + "0000000000010000",
                rc6Bits(IrProtocols.encode("RC6", 0, 0x10, true)));
    }

    @Test
    public void sirc_sendsCommandThenAddress() {
        IrSignal signal = IrProtocols.encode("SIRC", 0x01, 0x15);
        int[] micros = Signals.micros(signal);
        assertEquals(2400, micros[0], 100);
        long bits = 0;
        for (int i = 0; i < 12; i++) {
            if (micros[2 + 2 * i] > 900) {
                bits |= 1L << i;
            }
        }
        assertEquals(0x01 << 7 | 0x15, bits);
        assertEquals(3, IrProtocols.sendCount("SIRC"));
        assertEquals(1, IrProtocols.sendCount("NEC"));
    }

    @Test
    public void pioneer_isNecAtFortyKilohertz() {
        IrSignal signal = IrProtocols.encode("Pioneer", 0xa5, 0x1c);
        // The remote keeps the carrier as a Pronto word: 40 kHz comes out as 39.86 kHz.
        assertEquals(40000, signal.getFrequency(), 200);
        assertEquals(0xe31c5aa5L, Signals.pulseDistance(signal, 2, 32, 1000));
    }

    @Test
    public void rca_sendsAddressAndCommandThenTheirInverses() {
        IrSignal signal = IrProtocols.encode("RCA", 0xf, 0xa3);
        int[] micros = Signals.micros(signal);
        long bits = 0;
        for (int i = 0; i < 24; i++) {
            bits = bits << 1 | (micros[3 + 2 * i] > 1500 ? 1 : 0);
        }
        assertEquals(0xfa305cL, bits);
    }

    @Test
    public void jvc_sendsTheLeaderOnce() {
        IrSignal signal = IrProtocols.encode("JVC", 0x03, 0x17);
        int[] micros = Signals.micros(signal);
        assertEquals(8400, micros[0], 100);
        assertEquals(0x1703, Signals.pulseDistance(signal, 2, 16, 1000));
        // Leader, 16 bits, a final on time and the gap; then the second frame, with no leader.
        assertTrue(micros[35] > 10000);
        assertEquals(525, micros[36], 50);
        assertTrue(micros[37] < 2000);
        assertEquals(0x1703, Signals.pulseDistance(signal, 36, 16, 1000));
    }

    @Test
    public void sharpAndDenon_sendTheCommandAgainInverted() {
        IrSignal sharp = IrProtocols.encode("Sharp", 0x01, 0x16);
        assertEquals(0x01 | 0x16 << 5 | 0b01 << 13, Signals.pulseDistance(sharp, 0, 15, 1300));
        assertEquals(0x01 | 0xe9 << 5 | 0b10 << 13, Signals.pulseDistance(sharp, 32, 15, 1300));
        IrSignal denon = IrProtocols.encode("Denon", 0x02, 0xe1);
        assertEquals(0x02 | 0xe1 << 5, Signals.pulseDistance(denon, 0, 15, 1300));
        assertEquals(0x02 | 0x1e << 5 | 0b11 << 13, Signals.pulseDistance(denon, 32, 15, 1300));
    }

    @Test
    public void kaseikyo_endsWithAParityByte() {
        IrSignal signal = IrProtocols.encode("Kaseikyo", 0x200280, 0x3d0);
        int[] bytes = new int[6];
        for (int i = 0; i < 6; i++) {
            bytes[i] = (int) Signals.pulseDistance(sliceFrom(signal, 2 + 16 * i), 0, 8, 800);
        }
        assertEquals(bytes[2] ^ bytes[3] ^ bytes[4], bytes[5]);
        assertEquals(0x02, bytes[0]);
        assertEquals(0x20, bytes[1]);
    }

    @Test
    public void toggleBit_onlyExistsInPhilipsProtocols() {
        assertTrue(IrProtocols.hasToggle("RC5"));
        assertTrue(IrProtocols.hasToggle("RC5X"));
        assertTrue(IrProtocols.hasToggle("RC6"));
        assertFalse(IrProtocols.hasToggle("NEC"));
        assertArrayEquals(IrProtocols.encode("NEC", 1, 2).getPeriods(),
                IrProtocols.encode("NEC", 1, 2, true).getPeriods());
    }

    @Test
    public void unknownProtocol_givesNoSignal() {
        assertNull(IrProtocols.encode("Mitsubishi", 1, 2));
    }

    @Test
    public void everyProtocol_fitsInTheRemote() {
        for (String protocol : new String[] {"NEC", "NECext", "NEC42", "Samsung32", "RC5", "RC5X",
                "RC6", "SIRC", "SIRC15", "SIRC20", "Kaseikyo", "Pioneer", "RCA", "JVC", "Sharp",
                "Denon"}) {
            IrSignal signal = IrProtocols.encode(protocol, 0x1f, 0x7f);
            signal.toRemoteCode(IrProtocols.sendCount(protocol));
            int[] micros = Signals.micros(signal);
            assertTrue(protocol + " ends with a gap", micros[micros.length - 1] >= 5000);
        }
    }

    private static IrSignal sliceFrom(IrSignal signal, int first) {
        int[] micros = Signals.micros(signal);
        int[] rest = new int[micros.length - first];
        System.arraycopy(micros, first, rest, 0, rest.length);
        return IrSignal.fromMicros(signal.getFrequency(), rest);
    }

    private static String rc5Bits(IrSignal signal) {
        List<Boolean> half = Signals.halfBits(signal, 0, 889);
        // A signal starts with the light on: the first one has lost its off half.
        half.add(0, false);
        return manchester(half, 0, 14, false);
    }

    private static String rc6Bits(IrSignal signal) {
        List<Boolean> half = Signals.halfBits(signal, 2, 444);
        StringBuilder bits = new StringBuilder(manchester(half, 0, 4, true));
        // The trailer bit lasts twice as long.
        bits.append(half.get(8) && !half.get(10) ? '1' : '0');
        bits.append(manchester(half, 12, 16, true));
        return bits.toString();
    }

    /** @param onFirst whether a one is on then off (RC6), rather than off then on (RC5) */
    private static String manchester(List<Boolean> half, int from, int bits, boolean onFirst) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < bits; i++) {
            boolean first = half.get(from + 2 * i);
            boolean second = from + 2 * i + 1 < half.size() && half.get(from + 2 * i + 1);
            assertTrue("bi-phase bit", first != second);
            out.append(first == onFirst ? '1' : '0');
        }
        return out.toString();
    }
}
