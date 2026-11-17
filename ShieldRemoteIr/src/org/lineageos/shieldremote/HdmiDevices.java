/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.hdmi.HdmiControlManager;
import android.hardware.hdmi.HdmiDeviceInfo;

import org.lineageos.shieldremote.ir.IrCodeLibrary;
import org.lineageos.shieldremote.ir.IrCodeLibrary.CodeSet;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The devices on HDMI-CEC, to suggest code sets and to know which devices the system powers. */
final class HdmiDevices {
    private static final String KEY_TYPES = "cec_device_types";

    /** A device on HDMI that the library has codes for. */
    static final class Detected {
        public final int codeSet;
        /** The name it announces over HDMI-CEC, possibly empty. */
        public final String name;

        Detected(int codeSet, String name) {
            this.codeSet = codeSet;
            this.name = name;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Detected && ((Detected) other).codeSet == codeSet
                    && ((Detected) other).name.equals(name);
        }

        @Override
        public int hashCode() {
            return 31 * codeSet + name.hashCode();
        }
    }

    private final Context mContext;
    private final SharedPreferences mPreferences;
    // Kept, as the list of devices stays empty for a while after waking up.
    private volatile Set<Integer> mTypes = Collections.emptySet();

    HdmiDevices(Context context, SharedPreferences preferences) {
        mContext = context;
        mPreferences = preferences;
    }

    void load() {
        Set<Integer> types = new HashSet<>();
        for (String type : mPreferences.getString(KEY_TYPES, "").split(",")) {
            if (!type.isEmpty()) {
                types.add(Integer.parseInt(type));
            }
        }
        mTypes = types;
    }

    /** Notes the types of the devices on HDMI-CEC now. Blocks on a system call. */
    void refresh() {
        update(connectedDevices());
    }

    /** @return whether HDMI-CEC reaches the kind of device a code set is for */
    boolean isOnCec(String type) {
        refresh();
        return mTypes.contains(cecType(type));
    }

    /** Blocks on a system call. */
    List<Detected> detect(DeviceLibrary library) {
        List<HdmiDeviceInfo> devices = connectedDevices();
        update(devices);
        List<CodeSet> sets = library.getSets();
        List<Detected> detected = new ArrayList<>();
        for (HdmiDeviceInfo info : devices) {
            String brand = library.getCecBrand(info.getVendorId());
            int codeSet = brand != null ? findCodeSet(sets, brand, info.getDeviceType()) : -1;
            if (codeSet >= 0) {
                String name = info.getDisplayName();
                detected.add(new Detected(codeSet, name != null ? name : ""));
            }
        }
        return detected;
    }

    private List<HdmiDeviceInfo> connectedDevices() {
        HdmiControlManager hdmi = mContext.getSystemService(HdmiControlManager.class);
        return hdmi != null ? hdmi.getConnectedDevices() : Collections.emptyList();
    }

    private void update(List<HdmiDeviceInfo> devices) {
        Set<Integer> types = new HashSet<>();
        for (HdmiDeviceInfo info : devices) {
            types.add(info.getDeviceType());
        }
        if (types.isEmpty() || types.equals(mTypes)) {
            return;
        }
        mTypes = types;
        StringBuilder stored = new StringBuilder();
        for (int type : types) {
            stored.append(stored.length() > 0 ? "," : "").append(type);
        }
        mPreferences.edit().putString(KEY_TYPES, stored.toString()).apply();
    }

    private static int findCodeSet(List<CodeSet> sets, String brand, int cecType) {
        if (cecType == HdmiDeviceInfo.DEVICE_TV) {
            return IrCodeLibrary.findBrand(sets, brand, IrCodeLibrary.TYPE_TV);
        }
        if (cecType == HdmiDeviceInfo.DEVICE_AUDIO_SYSTEM) {
            // HDMI-CEC does not tell a receiver from a soundbar.
            return IrCodeLibrary.findBrand(sets, brand,
                    IrCodeLibrary.TYPE_RECEIVER, IrCodeLibrary.TYPE_SOUNDBAR);
        }
        return -1;
    }

    private static int cecType(String type) {
        return IrCodeLibrary.TYPE_RECEIVER.equals(type) || IrCodeLibrary.TYPE_SOUNDBAR.equals(type)
                ? HdmiDeviceInfo.DEVICE_AUDIO_SYSTEM
                : HdmiDeviceInfo.DEVICE_TV;
    }
}
