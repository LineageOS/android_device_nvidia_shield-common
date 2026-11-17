/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote.ir;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the signals of a Flipper "IR signals file", the format of the Flipper-IRDB database.
 *
 * A file is a list of key/value lines; each signal starts at its "name" line and is either
 * "parsed" (protocol, address, command) or "raw" (carrier frequency and timings).
 */
public final class FlipperIrFile {
    /** Off time added after a raw signal, which is recorded without one. */
    private static final int RAW_GAP_MICROS = 40000;

    private FlipperIrFile() {}

    /** One named signal of a file. */
    public static final class Entry {
        public final String name;
        public final IrSignal signal;
        /** The signal with its toggle bit set, for a protocol that has one; null otherwise. */
        public final IrSignal toggled;
        /** How many times the signal has to be sent on each key press. */
        public final int sendCount;

        Entry(String name, IrSignal signal, IrSignal toggled, int sendCount) {
            this.name = name;
            this.signal = signal;
            this.toggled = toggled;
            this.sendCount = sendCount;
        }
    }

    /**
     * @return the signals that could be decoded, in file order; signals in an unsupported
     *         protocol or with malformed values are left out
     */
    public static List<Entry> read(BufferedReader reader) throws IOException {
        List<Entry> entries = new ArrayList<>();
        Map<String, String> fields = new HashMap<>();
        String line;
        while ((line = reader.readLine()) != null) {
            line = line.trim();
            int colon = line.indexOf(':');
            if (line.startsWith("#") || colon < 0) {
                continue;
            }
            String key = line.substring(0, colon).trim();
            if (key.equals("name")) {
                addEntry(entries, fields);
                fields.clear();
            }
            fields.put(key, line.substring(colon + 1).trim());
        }
        addEntry(entries, fields);
        return entries;
    }

    private static void addEntry(List<Entry> entries, Map<String, String> fields) {
        String name = fields.get("name");
        String type = fields.get("type");
        if (name == null || type == null) {
            return;
        }
        String protocol = fields.get("protocol");
        String data = fields.get("data");
        String frequency = fields.get("frequency");
        try {
            if (type.equals("parsed") && protocol != null && fields.containsKey("address")
                    && fields.containsKey("command")) {
                int address = littleEndian(fields.get("address"));
                int command = littleEndian(fields.get("command"));
                IrSignal signal = IrProtocols.encode(protocol, address, command);
                if (signal != null) {
                    IrSignal toggled = IrProtocols.hasToggle(protocol)
                            ? IrProtocols.encode(protocol, address, command, true) : null;
                    entries.add(new Entry(name, signal, toggled, IrProtocols.sendCount(protocol)));
                }
            } else if (type.equals("raw") && data != null && frequency != null) {
                String[] values = data.split("\\s+");
                int[] micros = new int[values.length + values.length % 2];
                for (int i = 0; i < values.length; i++) {
                    micros[i] = Integer.parseInt(values[i]);
                }
                if (values.length % 2 != 0) {
                    micros[values.length] = RAW_GAP_MICROS;
                }
                entries.add(new Entry(name,
                        IrSignal.fromMicros(Integer.parseInt(frequency), micros), null, 1));
            }
        } catch (IllegalArgumentException e) {
            // A malformed value: skip this signal, keep the rest of the file.
        }
    }

    /** Parses up to four space separated hex bytes, least significant first. */
    private static int littleEndian(String bytes) {
        String[] parts = bytes.split("\\s+");
        int value = 0;
        for (int i = 0; i < parts.length && i < 4; i++) {
            value |= Integer.parseInt(parts[i], 16) << 8 * i;
        }
        return value;
    }
}
