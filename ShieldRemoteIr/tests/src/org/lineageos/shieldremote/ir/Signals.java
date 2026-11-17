/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote.ir;

import java.util.ArrayList;
import java.util.List;

/** Reads signals back, to check what the encoders produce. */
final class Signals {
    private Signals() {}

    /** @return the on and off times of a signal in microseconds */
    static int[] micros(IrSignal signal) {
        int[] periods = signal.getPeriods();
        int[] micros = new int[periods.length];
        for (int i = 0; i < periods.length; i++) {
            micros[i] = (int) Math.round(periods[i] * 1e6 / signal.getFrequency());
        }
        return micros;
    }

    /**
     * Decodes pulse distance bits, least significant first: each bit is an on time followed by
     * a short or long off time.
     *
     * @param first index of the on time of the first bit
     */
    static long pulseDistance(IrSignal signal, int first, int bits, int threshold) {
        int[] micros = micros(signal);
        long value = 0;
        for (int i = 0; i < bits; i++) {
            if (micros[first + 2 * i + 1] > threshold) {
                value |= 1L << i;
            }
        }
        return value;
    }

    /**
     * Expands a signal into half bits of a bi-phase code, true for on.
     *
     * @param skip on and off times to leave out at the start, such as a leader
     */
    static List<Boolean> halfBits(IrSignal signal, int skip, int halfBitMicros) {
        int[] micros = micros(signal);
        List<Boolean> half = new ArrayList<>();
        for (int i = skip; i < micros.length - 1; i++) {
            for (int n = Math.round(micros[i] / (float) halfBitMicros); n > 0; n--) {
                half.add(i % 2 == 0);
            }
        }
        return half;
    }
}
