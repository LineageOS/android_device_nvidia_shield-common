/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

import android.content.Context;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Finds Flipper IR files on USB drives and in the download folder. Android TV has no document
 * picker to let the user choose one.
 */
final class IrFileFinder {
    private static final int MAX_DEPTH = 4;
    private static final int MAX_FILES = 100;

    static final class IrFile {
        public final File file;
        public final boolean onUsbDrive;

        IrFile(File file, boolean onUsbDrive) {
            this.file = file;
            this.onUsbDrive = onUsbDrive;
        }
    }

    private IrFileFinder() {}

    /** Blocks while reading the folders. */
    static List<IrFile> find(Context context) {
        List<IrFile> found = new ArrayList<>();
        StorageManager storage = context.getSystemService(StorageManager.class);
        if (storage != null) {
            for (StorageVolume volume : storage.getStorageVolumes()) {
                File directory = volume.getDirectory();
                if (volume.isRemovable() && directory != null
                        && Environment.MEDIA_MOUNTED.equals(volume.getState())) {
                    find(directory, MAX_DEPTH, true, found);
                }
            }
        }
        find(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                MAX_DEPTH, false, found);
        return found;
    }

    /** @return whether two lists hold the same files */
    static boolean same(List<IrFile> a, List<IrFile> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).file.equals(b.get(i).file)) {
                return false;
            }
        }
        return true;
    }

    private static void find(File directory, int depth, boolean onUsbDrive, List<IrFile> found) {
        File[] entries = directory != null ? directory.listFiles() : null;
        if (entries == null) {
            return;
        }
        Arrays.sort(entries);
        for (File entry : entries) {
            if (found.size() >= MAX_FILES) {
                return;
            }
            String name = entry.getName();
            if (name.startsWith(".") || name.equals("Android")) {
                continue;
            }
            if (entry.isDirectory()) {
                if (depth > 1) {
                    find(entry, depth - 1, onUsbDrive, found);
                }
            } else if (name.toLowerCase(Locale.ROOT).endsWith(".ir")) {
                found.add(new IrFile(entry, onUsbDrive));
            }
        }
    }
}
