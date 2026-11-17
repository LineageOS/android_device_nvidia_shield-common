/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote.ir;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/**
 * One infrared transmission: a carrier and a list of alternating on and off times.
 *
 * Times are counted in carrier periods and the carrier is kept as a Pronto frequency word,
 * because those are the units the SHIELD remote stores. A Pronto code therefore converts without
 * any rounding.
 */
public final class IrSignal {
    /** Pronto frequency words count periods of this clock, in hertz. */
    private static final double PRONTO_CLOCK_HZ = 4145146.0;
    private static final int MAX_WORD = 0xffff;

    private static final int REMOTE_HEADER_SIZE = 14;
    private static final int REMOTE_MAX_TIMES = 16;
    /** A stored code is sent in fragments whose offset is a single byte. */
    public static final int REMOTE_MAX_SIZE = 255;

    private final int mFrequencyWord;
    private final int[] mPeriods;
    /** Whether the pairs come from the repeat sequence of a Pronto code. */
    private final boolean mRepeatSequence;

    private IrSignal(int frequencyWord, int[] periods, boolean repeatSequence) {
        if (frequencyWord <= 0 || frequencyWord > MAX_WORD) {
            throw new IllegalArgumentException("Carrier frequency out of range");
        }
        if (periods.length == 0 || periods.length % 2 != 0) {
            throw new IllegalArgumentException("A signal is a non-empty list of on/off pairs");
        }
        for (int period : periods) {
            // Some published Pronto codes carry a zero duration; the remote accepts them.
            if (period < 0 || period > MAX_WORD) {
                throw new IllegalArgumentException("Duration out of range");
            }
        }
        mFrequencyWord = frequencyWord;
        mPeriods = periods;
        mRepeatSequence = repeatSequence;
    }

    /**
     * @param frequency carrier frequency in hertz
     * @param micros alternating on and off times in microseconds, starting with on; a missing
     *        final off time is not allowed
     */
    public static IrSignal fromMicros(int frequency, int[] micros) {
        if (frequency <= 0) {
            throw new IllegalArgumentException("Carrier frequency out of range");
        }
        int[] periods = new int[micros.length];
        for (int i = 0; i < micros.length; i++) {
            periods[i] = (int) Math.max(1, Math.round(micros[i] * (double) frequency / 1e6));
        }
        return new IrSignal((int) Math.round(PRONTO_CLOCK_HZ / frequency), periods, false);
    }

    /**
     * Parses a raw ("learned", format 0000) Pronto hex code.
     *
     * A Pronto code holds a sequence sent once and a sequence repeated while the key is held.
     * Only the first one is kept, or the second one when it is the only one; this is what the
     * stock firmware gives the remote.
     */
    public static IrSignal fromPronto(String pronto) {
        String hex = pronto.replaceAll("\\s+", "");
        if (hex.length() < 16 || hex.length() % 4 != 0 || !hex.matches("[0-9a-fA-F]+")) {
            throw new IllegalArgumentException("Malformed Pronto code");
        }
        int[] words = new int[hex.length() / 4];
        for (int i = 0; i < words.length; i++) {
            words[i] = Integer.parseInt(hex.substring(i * 4, i * 4 + 4), 16);
        }
        if (words[0] != 0) {
            throw new IllegalArgumentException("Only raw (0000) Pronto codes are supported");
        }
        int oncePairs = words[2];
        int repeatPairs = words[3];
        if (words.length != 4 + 2 * (oncePairs + repeatPairs)) {
            throw new IllegalArgumentException("Pronto code length does not match its header");
        }
        int pairs = oncePairs != 0 ? oncePairs : repeatPairs;
        return new IrSignal(words[1], Arrays.copyOfRange(words, 4, 4 + 2 * pairs), oncePairs == 0);
    }

    /** Carrier frequency in hertz. */
    public int getFrequency() {
        return (int) Math.round(PRONTO_CLOCK_HZ / mFrequencyWord);
    }

    /** Alternating on and off times in carrier periods, starting with on. */
    public int[] getPeriods() {
        return mPeriods.clone();
    }

    /**
     * Encodes the signal the way the SHIELD remote stores it. All fields are big-endian:
     *
     * <pre>
     *   u16  total size in bytes, header included
     *   u16  0
     *   u8   1
     *   u8   extra sends on each key press: high nibble for the first sequence, low nibble
     *        for the repeat sequence
     *   u16  0                    } first two words of a raw Pronto code
     *   u16  frequency word       }
     *   u16  number of pairs in the first sequence
     *   u16  number of pairs in the repeat sequence
     *   ...  on/off pairs, u16 each, in carrier periods
     * </pre>
     *
     * Exactly one of the two sequences is present.
     *
     * @param times how many times the sequence is sent on each key press, usually 1
     * @throws IllegalArgumentException if the signal does not fit in the remote
     */
    public byte[] toRemoteCode(int times) {
        if (times < 1 || times > REMOTE_MAX_TIMES) {
            throw new IllegalArgumentException("Send count must be between 1 and 16");
        }
        int size = REMOTE_HEADER_SIZE + 2 * mPeriods.length;
        if (size > REMOTE_MAX_SIZE) {
            throw new IllegalArgumentException("Too long for the remote: " + size + " bytes");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(size);
        putWord(out, size);
        putWord(out, 0);
        out.write(1);
        out.write(mRepeatSequence ? times - 1 : (times - 1) << 4);
        putWord(out, 0);
        putWord(out, mFrequencyWord);
        putWord(out, mRepeatSequence ? 0 : mPeriods.length / 2);
        putWord(out, mRepeatSequence ? mPeriods.length / 2 : 0);
        for (int period : mPeriods) {
            putWord(out, period);
        }
        return out.toByteArray();
    }

    private static void putWord(ByteArrayOutputStream out, int value) {
        out.write(value >> 8);
        out.write(value);
    }
}
