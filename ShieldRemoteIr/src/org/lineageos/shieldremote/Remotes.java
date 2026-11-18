/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.util.Log;

import org.lineageos.shieldremote.ir.RemoteCodeTable;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;

/**
 * The paired remotes: which one to talk to, and bringing them up to date with the settings. To
 * be used from a single thread, as a remote handles one request at a time.
 */
final class Remotes {
    private static final String TAG = "ShieldRemoteIr";

    private final Context mContext;
    /** What each remote was last found or made to hold, as {@link #state} gives it. */
    private final Map<String, String> mSynced = new HashMap<>();
    private volatile String mLastUsed;

    Remotes(Context context) {
        mContext = context;
    }

    /** @return a summary of the codes and volume mode a remote holds, to compare remotes with */
    static String state(SortedMap<Integer, byte[]> table, Boolean volumeInfrared) {
        return RemoteCodeTable.checksum(table.values()) + "/" + volumeInfrared;
    }

    /** Notes the remote that woke the system up or put it to sleep. */
    void setLastUsed(String address) {
        mLastUsed = address;
    }

    /**
     * Connects to the remote of an address, or else to the one last used, or else to a
     * connected one.
     */
    RemoteConnection connect(String address) throws IOException {
        List<BluetoothDevice> remotes = RemoteConnection.findRemotes(mContext);
        if (remotes.isEmpty()) {
            throw new IOException("No SHIELD remote is paired");
        }
        for (String wanted : new String[] {address, mLastUsed}) {
            for (BluetoothDevice remote : remotes) {
                if (remote.getAddress().equalsIgnoreCase(wanted)) {
                    return RemoteConnection.open(mContext, remote);
                }
            }
        }
        return RemoteConnection.open(mContext, remotes.get(0));
    }

    /** Forgets what the remotes hold, after one was given other codes than the settings. */
    void forgetSynced() {
        mSynced.clear();
    }

    boolean isSynced(BluetoothDevice remote, String state) {
        return state.equals(mSynced.get(remote.getAddress()));
    }

    /**
     * @param force write the codes even to remotes that seem to have them
     * @return whether at least one remote was reached
     */
    boolean syncAll(SortedMap<Integer, byte[]> table, Boolean volumeInfrared, boolean force) {
        boolean reached = false;
        for (BluetoothDevice remote : RemoteConnection.findRemotes(mContext)) {
            try {
                sync(remote, table, volumeInfrared, force);
                reached = true;
            } catch (IOException | SecurityException e) {
                Log.w(TAG, "Could not bring " + remote.getAddress() + " up to date", e);
            }
        }
        return reached;
    }

    /** @param volumeInfrared null to leave the volume mode of the remote as it is */
    void sync(BluetoothDevice remote, SortedMap<Integer, byte[]> table, Boolean volumeInfrared,
            boolean force) throws IOException {
        try (RemoteConnection connection = RemoteConnection.open(mContext, remote)) {
            if (!table.isEmpty() && (force
                    || connection.getChecksum() != RemoteCodeTable.checksum(table.values()))) {
                Log.i(TAG, "Sending the codes to " + remote.getAddress());
                connection.program(table);
            }
            // Erasing the table turns the volume mode off: check it after.
            if (volumeInfrared != null
                    && connection.isVolumeInfraredEnabled() != volumeInfrared) {
                connection.setVolumeInfraredEnabled(volumeInfrared);
            }
        }
        mSynced.put(remote.getAddress(), state(table, volumeInfrared));
    }
}
