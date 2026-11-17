/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote.ir;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds the signal of one key press from a protocol name, an address and a command.
 *
 * Protocol names and the meaning of the address and command fields follow the Flipper IR file
 * format, which is what the bundled code database uses. Sharp, Denon and JVC, which that format
 * has no name for, are named after the brands that made them.
 */
public final class IrProtocols {
    private IrProtocols() {}

    /**
     * @return the signal of a single frame, ending with the gap that separates it from the next
     *         frame, or null if the protocol is not supported
     */
    public static IrSignal encode(String protocol, int address, int command) {
        return encode(protocol, address, command, false);
    }

    /**
     * Some protocols carry a toggle bit that changes on each key press, so that two presses are
     * not taken for a key held down. See {@link #hasToggle}.
     *
     * @param toggled whether the toggle bit is set; ignored by protocols without one
     * @return the signal of a single frame, or null if the protocol is not supported
     */
    public static IrSignal encode(String protocol, int address, int command, boolean toggled) {
        switch (protocol) {
            case "NEC":
                return nec(new int[] {
                    address & 0xff, ~address & 0xff, command & 0xff, ~command & 0xff,
                });
            case "NECext":
                return nec(new int[] {
                    address & 0xff, address >> 8 & 0xff, command & 0xff, command >> 8 & 0xff,
                });
            case "NEC42":
                return nec42(address, command);
            case "Samsung32":
                return samsung32(address, command);
            case "RC5":
                return rc5(true, toggled, address, command);
            case "RC5X":
                return rc5((command & 0x40) == 0, toggled, address, command);
            case "RC6":
                return rc6(toggled, address, command);
            case "SIRC":
                return sirc(5, address, command);
            case "SIRC15":
                return sirc(8, address, command);
            case "SIRC20":
                return sirc(13, address, command);
            case "Kaseikyo":
                return kaseikyo(address, command);
            case "Pioneer":
                return pioneer(address, command);
            case "RCA":
                return rca(address, command);
            case "JVC":
                return jvc(address, command);
            case "Sharp":
                return sharp(0b01, address, command);
            case "Denon":
                return sharp(0b00, address, command);
            default:
                return null;
        }
    }

    /** @return whether the protocol has a toggle bit, which the remote can alternate */
    public static boolean hasToggle(String protocol) {
        return protocol.equals("RC5") || protocol.equals("RC5X") || protocol.equals("RC6");
    }

    /**
     * How many times a frame has to be sent for a device to act on a single key press. Sony
     * devices ignore a command they have not received three times in a row.
     */
    public static int sendCount(String protocol) {
        return protocol.startsWith("SIRC") ? 3 : 1;
    }

    private static IrSignal nec(int[] bytes) {
        Frame frame = necFrame();
        for (int b : bytes) {
            frame.pulseDistanceLsbFirst(b, 8, 560, 560, 1690);
        }
        return frame.mark(560).finish(108000);
    }

    private static IrSignal nec42(int address, int command) {
        return necFrame()
                .pulseDistanceLsbFirst(address & 0x1fff, 13, 560, 560, 1690)
                .pulseDistanceLsbFirst(~address & 0x1fff, 13, 560, 560, 1690)
                .pulseDistanceLsbFirst(command & 0xff, 8, 560, 560, 1690)
                .pulseDistanceLsbFirst(~command & 0xff, 8, 560, 560, 1690)
                .mark(560).finish(108000);
    }

    private static Frame necFrame() {
        return new Frame(38000).mark(9000).space(4500);
    }

    private static IrSignal samsung32(int address, int command) {
        Frame frame = new Frame(38000).mark(4500).space(4500);
        for (int b : new int[] {address & 0xff, address & 0xff, command & 0xff, ~command & 0xff}) {
            frame.pulseDistanceLsbFirst(b, 8, 550, 550, 1650);
        }
        return frame.mark(550).finish(108000);
    }

    /**
     * Bi-phase, 889 us half bits: a one is off then on, a zero is on then off. Two start bits,
     * the toggle bit, five address bits and six command bits.
     */
    private static IrSignal rc5(boolean secondStartBit, boolean toggled, int address,
            int command) {
        int bits = 1 << 13 | (secondStartBit ? 1 : 0) << 12 | (toggled ? 1 : 0) << 11
                | (address & 0x1f) << 6 | command & 0x3f;
        Frame frame = new Frame(36000);
        for (int i = 13; i >= 0; i--) {
            if ((bits >> i & 1) != 0) {
                frame.space(889).mark(889);
            } else {
                frame.mark(889).space(889);
            }
        }
        return frame.finish(114000);
    }

    /**
     * Mode 0. Bi-phase with the opposite polarity of RC5, 444 us half bits, and a toggle bit
     * twice as long as the others.
     */
    private static IrSignal rc6(boolean toggled, int address, int command) {
        Frame frame = new Frame(36000).mark(2666).space(889);
        frame.mark(444).space(444);
        for (int i = 0; i < 3; i++) {
            frame.space(444).mark(444);
        }
        if (toggled) {
            frame.mark(889).space(889);
        } else {
            frame.space(889).mark(889);
        }
        int bits = (address & 0xff) << 8 | command & 0xff;
        for (int i = 15; i >= 0; i--) {
            if ((bits >> i & 1) != 0) {
                frame.mark(444).space(444);
            } else {
                frame.space(444).mark(444);
            }
        }
        return frame.finish(107000);
    }

    /** Pulse width: the on time carries the bit. Seven command bits, then the address. */
    private static IrSignal sirc(int addressBits, int address, int command) {
        Frame frame = new Frame(40000).mark(2400).space(600);
        int bits = command & 0x7f | (address & (1 << addressBits) - 1) << 7;
        for (int i = 0; i < 7 + addressBits; i++) {
            frame.mark((bits >> i & 1) != 0 ? 1200 : 600).space(600);
        }
        return frame.finish(45000);
    }

    /**
     * The address packs the manufacturer code and the two genre nibbles, with the frame's two
     * identifier bits on top.
     */
    private static IrSignal kaseikyo(int address, int command) {
        int id = address >> 24 & 0x3;
        int vendor = address >> 8 & 0xffff;
        int genre1 = address >> 4 & 0xf;
        int genre2 = address & 0xf;
        int[] bytes = new int[6];
        bytes[0] = vendor & 0xff;
        bytes[1] = vendor >> 8;
        int parity = bytes[0] ^ bytes[1];
        bytes[2] = (parity ^ parity >> 4) & 0xf | genre1 << 4;
        bytes[3] = genre2 | (command & 0xf) << 4;
        bytes[4] = id << 6 | command >> 4 & 0x3f;
        bytes[5] = bytes[2] ^ bytes[3] ^ bytes[4];
        Frame frame = new Frame(37000).mark(3456).space(1728);
        for (int b : bytes) {
            frame.pulseDistanceLsbFirst(b, 8, 432, 432, 1296);
        }
        return frame.mark(432).finish(130000);
    }

    /** NEC at 40 kHz, with Pioneer's slightly shorter leader. Address and command as with NEC. */
    private static IrSignal pioneer(int address, int command) {
        Frame frame = new Frame(40000).mark(8500).space(4250);
        for (int b : new int[] {address & 0xff, ~address & 0xff, command & 0xff, ~command & 0xff}) {
            frame.pulseDistanceLsbFirst(b, 8, 530, 530, 1590);
        }
        return frame.mark(530).finish(108000);
    }

    /**
     * 56 kHz, most significant bit first: a four bit address and an eight bit command, then both
     * again inverted.
     */
    private static IrSignal rca(int address, int command) {
        Frame frame = new Frame(56000).mark(4000).space(4000);
        int bits = (address & 0xf) << 20 | (command & 0xff) << 12
                | (~address & 0xf) << 8 | ~command & 0xff;
        for (int i = 23; i >= 0; i--) {
            frame.mark(500).space((bits >> i & 1) != 0 ? 2000 : 1000);
        }
        return frame.mark(500).finish(64000);
    }

    /**
     * An eight bit address and an eight bit command, least significant bit first. The leader
     * comes once; the frame is then sent again without it, as a held key would be.
     */
    private static IrSignal jvc(int address, int command) {
        Frame frame = new Frame(38000).mark(8400).space(4200);
        jvcBits(frame, address, command);
        frame.space(JVC_GAP_MICROS);
        jvcBits(frame, address, command);
        return frame.space(JVC_GAP_MICROS).finish(0);
    }

    /** The off time after a JVC frame, which repeats every 50 to 60 ms. */
    private static final int JVC_GAP_MICROS = 22000;

    private static void jvcBits(Frame frame, int address, int command) {
        frame.pulseDistanceLsbFirst(address & 0xff, 8, 525, 525, 1575)
                .pulseDistanceLsbFirst(command & 0xff, 8, 525, 525, 1575)
                .mark(525);
    }

    /**
     * Sharp, and Denon which only differs by two bits: a five bit address, an eight bit command
     * and two extra bits, least significant bit first; then the same with the command and the
     * extra bits inverted, which the device checks the first frame against.
     */
    private static IrSignal sharp(int extra, int address, int command) {
        Frame frame = new Frame(38000);
        sharpBits(frame, address, command, extra);
        frame.space(43000);
        sharpBits(frame, address, ~command, ~extra);
        return frame.space(43000).finish(0);
    }

    private static void sharpBits(Frame frame, int address, int command, int extra) {
        int bits = address & 0x1f | (command & 0xff) << 5 | (extra & 0x3) << 13;
        frame.pulseDistanceLsbFirst(bits, 15, 264, 792, 1848).mark(264);
    }

    /** Accumulates on and off times in microseconds, merging consecutive ones of the same kind. */
    private static final class Frame {
        private final int mFrequency;
        private final List<Integer> mMicros = new ArrayList<>();
        private boolean mLastIsMark;
        private int mElapsed;

        Frame(int frequency) {
            mFrequency = frequency;
        }

        Frame mark(int micros) {
            return add(true, micros);
        }

        Frame space(int micros) {
            return add(false, micros);
        }

        /** Each bit is a fixed on time followed by an off time that carries its value. */
        Frame pulseDistanceLsbFirst(int value, int bits, int mark, int zeroSpace, int oneSpace) {
            for (int i = 0; i < bits; i++) {
                mark(mark).space((value >> i & 1) != 0 ? oneSpace : zeroSpace);
            }
            return this;
        }

        private Frame add(boolean isMark, int micros) {
            mElapsed += micros;
            if (mMicros.isEmpty()) {
                // A signal starts when the light first comes on.
                if (!isMark) {
                    mElapsed -= micros;
                    return this;
                }
            } else if (mLastIsMark == isMark) {
                int last = mMicros.size() - 1;
                mMicros.set(last, mMicros.get(last) + micros);
                return this;
            }
            mMicros.add(micros);
            mLastIsMark = isMark;
            return this;
        }

        /** Ends with whatever off time is left until the next frame may start. */
        IrSignal finish(int periodMicros) {
            space(Math.max(periodMicros - mElapsed, 5000));
            int[] micros = new int[mMicros.size()];
            for (int i = 0; i < micros.length; i++) {
                micros[i] = mMicros.get(i);
            }
            return IrSignal.fromMicros(mFrequency, micros);
        }
    }
}
