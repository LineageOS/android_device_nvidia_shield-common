/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

import android.content.Context;
import android.util.Log;

import org.lineageos.shieldremote.ir.CustomCodes;
import org.lineageos.shieldremote.ir.IrCodeLibrary;
import org.lineageos.shieldremote.ir.IrCodeLibrary.CodeSet;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** The code sets of the bundled library, followed by those the user added. */
final class DeviceLibrary {
    private static final String TAG = "ShieldRemoteIr";
    private static final String CUSTOM_CODES_FILE = "custom_codes.tsv";

    private final Context mContext;
    // Replaced, never changed in place: readers take a consistent copy without locking.
    private volatile List<CodeSet> mSets = Collections.emptyList();
    private volatile int mLibrarySize;
    private volatile Map<Integer, String> mCecVendors = Collections.emptyMap();

    DeviceLibrary(Context context) {
        mContext = context;
    }

    /** Reads the library and the codes of the user. Blocks on the disk. */
    void load() {
        List<CodeSet> sets = new ArrayList<>();
        try (BufferedReader codes = openRaw(R.raw.ir_codes);
                BufferedReader vendors = openRaw(R.raw.cec_vendors)) {
            sets.addAll(IrCodeLibrary.read(codes));
            mCecVendors = IrCodeLibrary.readCecVendors(vendors);
        } catch (IOException e) {
            Log.e(TAG, "Could not read the code library", e);
        }
        mLibrarySize = sets.size();
        sets.addAll(readCustomCodes());
        mSets = Collections.unmodifiableList(sets);
    }

    List<CodeSet> getSets() {
        return mSets;
    }

    /** @return the indexes in {@link #getSets} of the code sets of the user */
    List<Integer> getCustomIndexes() {
        List<Integer> custom = new ArrayList<>();
        for (int i = mLibrarySize; i < mSets.size(); i++) {
            custom.add(i);
        }
        return custom;
    }

    boolean isCustom(int index) {
        return index >= mLibrarySize && index < mSets.size();
    }

    /** @return the brand of an HDMI-CEC vendor ID, or null */
    String getCecBrand(int vendorId) {
        return mCecVendors.get(vendorId);
    }

    /** Replaces the code sets of the user, on disk too. */
    void setCustom(List<CodeSet> custom) {
        try (Writer writer = new OutputStreamWriter(mContext.openFileOutput(
                CUSTOM_CODES_FILE, Context.MODE_PRIVATE), StandardCharsets.UTF_8)) {
            CustomCodes.write(writer, custom);
        } catch (IOException e) {
            Log.e(TAG, "Could not save the codes of the user", e);
        }
        List<CodeSet> sets = new ArrayList<>(mSets.subList(0, mLibrarySize));
        sets.addAll(custom);
        mSets = Collections.unmodifiableList(sets);
    }

    private List<CodeSet> readCustomCodes() {
        File file = new File(mContext.getFilesDir(), CUSTOM_CODES_FILE);
        if (!file.exists()) {
            return Collections.emptyList();
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            return CustomCodes.read(reader);
        } catch (IOException e) {
            Log.e(TAG, "Could not read the codes of the user", e);
            return Collections.emptyList();
        }
    }

    private BufferedReader openRaw(int resource) {
        return new BufferedReader(new InputStreamReader(
                mContext.getResources().openRawResource(resource), StandardCharsets.UTF_8));
    }
}
