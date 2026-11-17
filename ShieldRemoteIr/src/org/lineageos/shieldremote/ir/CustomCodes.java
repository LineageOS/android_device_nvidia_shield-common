/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote.ir;

import org.lineageos.shieldremote.ir.IrCodeLibrary.CodeSet;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Stores the codes the user added for devices the library does not know, one device per line:
 * its name, then "slot=code" pairs separated by spaces, the codes encoded for the remote and
 * written in hexadecimal.
 */
public final class CustomCodes {
    /** The type of the sets of codes of the user, apart from those of the library. */
    public static final String TYPE = "custom";

    private CustomCodes() {}

    /** @return the sets of codes in file order; malformed lines are left out */
    public static List<CodeSet> read(BufferedReader reader) throws IOException {
        List<CodeSet> sets = new ArrayList<>();
        String line;
        while ((line = reader.readLine()) != null) {
            String[] fields = line.split("\t");
            if (fields.length != 2) {
                continue;
            }
            try {
                SortedMap<Integer, byte[]> codes = new TreeMap<>();
                for (String pair : fields[1].split(" ")) {
                    int equals = pair.indexOf('=');
                    codes.put(Integer.parseInt(pair.substring(0, equals)),
                            fromHex(pair.substring(equals + 1)));
                }
                sets.add(CodeSet.of(TYPE, fields[0], codes));
            } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
                // A damaged line: leave this device out, keep the others.
            }
        }
        return sets;
    }

    /** Writes code sets as {@link #read} reads them. */
    public static void write(Writer writer, List<CodeSet> sets) throws IOException {
        for (CodeSet set : sets) {
            StringBuilder line = new StringBuilder(cleanName(set.brand)).append('\t');
            for (SortedMap.Entry<Integer, byte[]> entry : set.toRemoteCodes().entrySet()) {
                if (line.charAt(line.length() - 1) != '\t') {
                    line.append(' ');
                }
                line.append(entry.getKey()).append('=').append(toHex(entry.getValue()));
            }
            writer.write(line.append('\n').toString());
        }
    }

    /**
     * Reads a value in hexadecimal: a number, "1F" or "0x1F", or bytes separated by spaces, least
     * significant first, as a Flipper IR file writes them: "00 BF 00 00".
     *
     * @return the value, or -1 if the text is not one
     */
    public static long parseHex(String text) {
        try {
            if (text.contains(" ")) {
                String[] bytes = text.split("\\s+");
                if (bytes.length > 4) {
                    return -1;
                }
                long value = 0;
                for (int i = 0; i < bytes.length; i++) {
                    int b = Integer.parseInt(bytes[i], 16);
                    if (b > 0xff) {
                        return -1;
                    }
                    value |= (long) b << (8 * i);
                }
                return value;
            }
            String digits = text.startsWith("0x") || text.startsWith("0X")
                    ? text.substring(2) : text;
            long value = Long.parseLong(digits, 16);
            return value > 0xffffffffL ? -1 : value;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** @return a name fit for a line of the file and for display, from a file name for instance */
    public static String cleanName(String name) {
        return name.replaceAll("\\.ir$", "").replaceAll("[\\s_]+", " ").trim();
    }

    private static String toHex(byte[] bytes) {
        StringBuilder hex = new StringBuilder();
        for (byte b : bytes) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }

    private static byte[] fromHex(String hex) {
        byte[] bytes = new byte[hex.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return bytes;
    }
}
