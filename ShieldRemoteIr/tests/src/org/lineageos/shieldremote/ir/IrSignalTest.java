/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote.ir;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

public class IrSignalTest {
    private static final String PRONTO = "0000 006D 0002 0001 0157 00AC 0015 0040 0157 0055";

    @Test
    public void fromPronto_keepsTheFirstSequence() {
        IrSignal signal = IrSignal.fromPronto(PRONTO);
        assertArrayEquals(new int[] {0x157, 0xac, 0x15, 0x40}, signal.getPeriods());
        assertEquals(38029, signal.getFrequency());
    }

    @Test
    public void fromPronto_takesTheRepeatSequenceWhenAlone() {
        IrSignal signal = IrSignal.fromPronto("0000 006D 0000 0001 0157 0055");
        byte[] code = signal.toRemoteCode(2);
        assertEquals(0x01, code[5]);
        assertEquals(0, code[11]);
        assertEquals(1, code[13]);
    }

    @Test
    public void fromPronto_rejectsMalformedCodes() {
        assertThrows(IllegalArgumentException.class,
                () -> IrSignal.fromPronto("0100 006D 0001 0000 0157 0055"));
        assertThrows(IllegalArgumentException.class,
                () -> IrSignal.fromPronto("0000 006D 0002 0000 0157 0055"));
        assertThrows(IllegalArgumentException.class, () -> IrSignal.fromPronto("hello"));
    }

    @Test
    public void toRemoteCode_writesTheHeaderTheRemoteExpects() {
        byte[] code = IrSignal.fromPronto(PRONTO).toRemoteCode(3);
        byte[] expected = {
            0, 22, 0, 0, 1, 0x20, 0, 0, 0, 0x6d, 0, 2, 0, 0,
            0x01, 0x57, 0, (byte) 0xac, 0, 0x15, 0, 0x40,
        };
        assertArrayEquals(expected, code);
    }

    @Test
    public void toRemoteCode_refusesWhatDoesNotFit() {
        IrSignal signal = IrSignal.fromPronto(PRONTO);
        assertThrows(IllegalArgumentException.class, () -> signal.toRemoteCode(0));
        assertThrows(IllegalArgumentException.class, () -> signal.toRemoteCode(17));
        int[] micros = new int[122];
        java.util.Arrays.fill(micros, 500);
        assertThrows(IllegalArgumentException.class,
                () -> IrSignal.fromMicros(38000, micros).toRemoteCode(1));
    }

    @Test
    public void fromMicros_countsCarrierPeriods() {
        IrSignal signal = IrSignal.fromMicros(40000, new int[] {1000, 2000});
        assertArrayEquals(new int[] {40, 80}, signal.getPeriods());
        assertEquals(40000, signal.getFrequency(), 200);
    }
}
