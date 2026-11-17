/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote.ir;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The bundled code sets, read from a tab separated file with one set per line: type, brand,
 * protocol, address, then "function=command" pairs separated by spaces. A function that uses
 * another address than the rest of its set is written "function=address:command".
 */
public final class IrCodeLibrary {
    public static final String TYPE_TV = "tv";
    public static final String TYPE_RECEIVER = "receiver";
    public static final String TYPE_SOUNDBAR = "soundbar";
    public static final String TYPE_PROJECTOR = "projector";

    private IrCodeLibrary() {}

    /** The codes one kind of device of one brand answers to. */
    public static final class CodeSet {
        /** A TYPE_* constant, or {@link CustomCodes#TYPE} for codes of the user. */
        public final String type;
        /** The brand, or for codes of the user the name they gave. */
        public final String brand;
        private final SortedMap<Integer, byte[]> mCodes;

        private CodeSet(String type, String brand, SortedMap<Integer, byte[]> codes) {
            this.type = type;
            this.brand = brand;
            mCodes = codes;
        }

        /** @param codes codes encoded for the remote, by slot of {@link RemoteCodeTable} */
        public static CodeSet of(String type, String brand, SortedMap<Integer, byte[]> codes) {
            return new CodeSet(type, brand, copy(codes));
        }

        /** @return whether the set has a code for a slot of {@link RemoteCodeTable} */
        public boolean hasSlot(int slot) {
            return mCodes.containsKey(slot);
        }

        /** @return the codes encoded for the remote, by slot of {@link RemoteCodeTable} */
        public SortedMap<Integer, byte[]> toRemoteCodes() {
            return copy(mCodes);
        }

        private static SortedMap<Integer, byte[]> copy(SortedMap<Integer, byte[]> codes) {
            SortedMap<Integer, byte[]> copy = new TreeMap<>();
            for (SortedMap.Entry<Integer, byte[]> entry : codes.entrySet()) {
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            return copy;
        }
    }

    /**
     * @throws IOException if a line is malformed or uses an unknown protocol or function
     */
    public static List<CodeSet> read(BufferedReader reader) throws IOException {
        List<CodeSet> sets = new ArrayList<>();
        String line;
        for (int number = 1; (line = reader.readLine()) != null; number++) {
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            try {
                sets.add(parse(line));
            } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
                throw new IOException("Bad code set on line " + number + ": " + e.getMessage(), e);
            }
        }
        return Collections.unmodifiableList(sets);
    }

    /**
     * Reads the HDMI-CEC vendor IDs of the brands of the library: a vendor ID and a brand per
     * line, separated by a tab.
     *
     * @return the brand of each vendor ID
     */
    public static Map<Integer, String> readCecVendors(BufferedReader reader) throws IOException {
        Map<Integer, String> brands = new HashMap<>();
        String line;
        for (int number = 1; (line = reader.readLine()) != null; number++) {
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] fields = line.split("\t");
            try {
                brands.put(Integer.decode(fields[0]), fields[1]);
            } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
                throw new IOException("Bad vendor on line " + number, e);
            }
        }
        return brands;
    }

    /**
     * Names a code set by type, brand and rank among the sets of that brand, so that the name
     * still finds it once sets are added.
     */
    public static String describe(List<CodeSet> sets, int index) {
        CodeSet set = sets.get(index);
        return set.type + "\t" + set.brand + "\t" + rankInBrand(sets, index);
    }

    /** @return the index of the code set {@link #describe} gave this name, or -1 */
    public static int find(List<CodeSet> sets, String described) {
        for (int i = 0; described != null && i < sets.size(); i++) {
            if (described.equals(describe(sets, i))) {
                return i;
            }
        }
        return -1;
    }

    /** @return the index of the first code set of a brand among some types, or -1 */
    public static int findBrand(List<CodeSet> sets, String brand, String... types) {
        for (String type : types) {
            for (int i = 0; i < sets.size(); i++) {
                if (sets.get(i).type.equals(type) && sets.get(i).brand.equalsIgnoreCase(brand)) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** @return the position, from 1, of a code set among those of its type and brand */
    public static int rankInBrand(List<CodeSet> sets, int index) {
        CodeSet set = sets.get(index);
        int rank = 1;
        for (int i = 0; i < index; i++) {
            if (sets.get(i).type.equals(set.type) && sets.get(i).brand.equals(set.brand)) {
                rank++;
            }
        }
        return rank;
    }

    private static CodeSet parse(String line) {
        String[] fields = line.split("\t");
        if (fields.length != 5) {
            throw new IllegalArgumentException("expected 5 tab separated fields");
        }
        String protocol = fields[2];
        int address = Integer.decode(fields[3]);
        SortedMap<Integer, byte[]> codes = new TreeMap<>();
        for (String pair : fields[4].split(" ")) {
            int equals = pair.indexOf('=');
            int slot = RemoteCodeTable.slotForName(pair.substring(0, equals));
            String[] value = pair.substring(equals + 1).split(":");
            int functionAddress = value.length == 1 ? address : Integer.decode(value[0]);
            int command = Integer.decode(value[value.length - 1]);
            if (slot < 0 || codes.containsKey(slot)) {
                throw new IllegalArgumentException("unknown or repeated function " + pair);
            }
            if (!RemoteCodeTable.put(codes, slot, protocol, functionAddress, command)) {
                throw new IllegalArgumentException("unknown protocol " + protocol);
            }
        }
        return new CodeSet(fields[0], fields[1], codes);
    }
}
