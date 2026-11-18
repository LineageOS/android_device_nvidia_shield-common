/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.net.Uri;
import android.provider.Settings;
import android.util.Log;

import org.lineageos.shieldremote.ir.CustomCodes;
import org.lineageos.shieldremote.ir.FlipperIrFile;
import org.lineageos.shieldremote.ir.IrCodeLibrary;
import org.lineageos.shieldremote.ir.IrCodeLibrary.CodeSet;
import org.lineageos.shieldremote.ir.RemoteCodeTable;
import org.lineageos.shieldremote.ir.Roles;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/**
 * Keeps the infrared settings and applies them to every paired remote. The settings are the
 * source of truth: a remote that cannot be reached is brought up to date when it next connects.
 *
 * Methods that talk to a remote block; callers run them through {@link #run}.
 */
final class RemoteIrController {
    private static final String TAG = "ShieldRemoteIr";

    static final Uri ROOT_SLICE_URI = Uri.parse("content://org.lineageos.shieldremote.slices/ir");

    private static final String PREFERENCES = "remote_ir";
    private static final String KEY_VOLUME_INFRARED = "volume_infrared";
    private static final String KEY_POWER_INFRARED = "power_infrared";
    /** Each role is stored as {@link IrCodeLibrary#describe} names its code set. */
    private static final String[] KEY_ROLES = {
        "volume_device", "power_device", "second_power_device", "input_device",
    };

    private static RemoteIrController sInstance;

    private final Context mContext;
    private final SharedPreferences mPreferences;
    private final ExecutorService mWorker = Executors.newSingleThreadExecutor();
    private final DeviceLibrary mLibrary;
    private final HdmiDevices mHdmi;
    private final Remotes mRemotes;

    // Read by the settings pages, which must not touch the disk; replaced, never changed in place.
    private volatile boolean mLoaded;
    /** Null until the user chooses, so that a remote set up elsewhere is left alone. */
    private volatile Boolean mVolumeInfrared;
    private volatile boolean mPowerInfrared;
    private volatile int[] mRoles = {-1, -1, -1, -1};
    private volatile boolean mBusy;
    private volatile boolean mUnreachable;
    private volatile int mTriedRole = -1;
    private volatile int mTriedCodeSet = -1;
    private volatile String mImportedName;
    private volatile boolean mImportFailed;
    private volatile List<IrFileFinder.IrFile> mIrFiles = Collections.emptyList();
    private volatile List<HdmiDevices.Detected> mDetected = Collections.emptyList();

    private RemoteIrController(Context context) {
        mContext = context;
        mPreferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
        mLibrary = new DeviceLibrary(context);
        mHdmi = new HdmiDevices(context, mPreferences);
        mRemotes = new Remotes(context);
    }

    static synchronized RemoteIrController get(Context context) {
        if (sInstance == null) {
            sInstance = new RemoteIrController(context.getApplicationContext());
        }
        return sInstance;
    }

    /** Runs work in order on a thread of its own, as a remote handles one request at a time. */
    void run(Runnable work) {
        mWorker.execute(work);
    }

    /** Reads the library and the settings, once. Blocks on the disk. */
    synchronized void load() {
        if (mLoaded) {
            return;
        }
        mLibrary.load();
        mHdmi.load();
        mVolumeInfrared = mPreferences.contains(KEY_VOLUME_INFRARED)
                ? mPreferences.getBoolean(KEY_VOLUME_INFRARED, false) : null;
        if (mVolumeInfrared != null) {
            publishVolumeInfrared(mVolumeInfrared);
        }
        mPowerInfrared = mPreferences.getBoolean(KEY_POWER_INFRARED, false);
        int[] roles = new int[Roles.COUNT];
        for (int role = 0; role < Roles.COUNT; role++) {
            roles[role] = IrCodeLibrary.find(mLibrary.getSets(),
                    mPreferences.getString(KEY_ROLES[role], null));
        }
        mRoles = roles;
        mLoaded = true;
    }

    boolean isLoaded() {
        return mLoaded;
    }

    boolean isVolumeInfrared() {
        return Boolean.TRUE.equals(mVolumeInfrared);
    }

    boolean isPowerInfrared() {
        return mPowerInfrared;
    }

    /** @return whether codes are being sent to the remotes */
    boolean isBusy() {
        return mBusy;
    }

    /** @return whether the last change could not be sent to any remote */
    boolean isRemoteUnreachable() {
        return mUnreachable;
    }

    List<CodeSet> getCodeSets() {
        return mLibrary.getSets();
    }

    /** @return the index of the code set of a role, or -1 */
    int getCodeSet(int role) {
        return mRoles[role];
    }

    List<Integer> getCustomCodeSets() {
        return mLibrary.getCustomIndexes();
    }

    /** @return the code set last tried for a role, or -1 */
    int getTriedCodeSet(int role) {
        return mTriedRole == role ? mTriedCodeSet : -1;
    }

    List<HdmiDevices.Detected> getDetectedDevices() {
        return mDetected;
    }

    List<IrFileFinder.IrFile> getIrFiles() {
        return mIrFiles;
    }

    /** @return the name of the last file imported or codes entered, or null */
    String getImportedName() {
        return mImportedName;
    }

    /** @return whether the last file imported had no code the remote can use */
    boolean isImportFailed() {
        return mImportFailed;
    }

    String getMenuAction(int gesture) {
        return MenuActions.get(mContext, gesture);
    }

    /** Brings the remotes up to date, and notes the devices on HDMI-CEC before they are needed. */
    void onStart() {
        load();
        mHdmi.refresh();
        mRemotes.syncAll(table(), mVolumeInfrared, false);
    }

    void onRemoteConnected(BluetoothDevice remote) {
        load();
        if (!hasSettingsForRemotes() || mRemotes.isSynced(remote, Remotes.state(table(),
                mVolumeInfrared))) {
            return;
        }
        try {
            mRemotes.sync(remote, table(), mVolumeInfrared, false);
        } catch (IOException | SecurityException e) {
            Log.w(TAG, "Could not bring " + remote.getAddress() + " up to date", e);
        }
    }

    /**
     * Makes the volume keys act through either infrared, sent by the remote itself, or the system.
     * With infrared, the key handler keeps the keys from the system, which would change its own
     * volume or that of HDMI-CEC as well. Nothing changes if no remote can be reached.
     */
    void setVolumeInfrared(boolean infrared) {
        load();
        Boolean previous = mVolumeInfrared;
        mVolumeInfrared = infrared;
        boolean reached = mRemotes.syncAll(table(), infrared, false);
        mUnreachable = !reached;
        if (reached) {
            publishVolumeInfrared(infrared);
            mPreferences.edit().putBoolean(KEY_VOLUME_INFRARED, infrared).apply();
        } else {
            mVolumeInfrared = previous;
        }
        notifyChange();
    }

    /** Tells the key handler, in the system server, whether to keep the volume keys. */
    private void publishVolumeInfrared(boolean infrared) {
        Settings.Secure.putInt(mContext.getContentResolver(),
                RemoteKeyHandler.SETTING_VOLUME_INFRARED, infrared ? 1 : 0);
    }

    /** Has the remote power the devices as the system wakes up and sleeps, on top of HDMI-CEC. */
    void setPowerInfrared(boolean infrared) {
        load();
        mPowerInfrared = infrared;
        mPreferences.edit().putBoolean(KEY_POWER_INFRARED, infrared).apply();
        notifyChange();
    }

    /**
     * Gives a role to a code set, or to none with -1. The first device chosen also takes the
     * roles still free, so that a single television is set up in one step.
     */
    void selectDevice(int role, int codeSet) {
        load();
        List<CodeSet> sets = mLibrary.getSets();
        if (role < 0 || role >= Roles.COUNT || codeSet < -1 || codeSet >= sets.size()) {
            return;
        }
        int[] roles = mRoles.clone();
        roles[role] = codeSet;
        if (codeSet >= 0 && role != Roles.SECOND_POWER) {
            for (int other : new int[] {Roles.VOLUME, Roles.POWER, Roles.INPUT}) {
                if (roles[other] < 0 && Roles.supports(sets.get(codeSet), other)) {
                    roles[other] = codeSet;
                }
            }
        }
        setRoles(roles);
        whileBusy(() -> mRemotes.syncAll(table(), mVolumeInfrared, true));
    }

    /** Has the remote in hand send the test of a role, for up to some ten seconds. */
    void testRole(int role) {
        load();
        if (role < 0 || role >= Roles.COUNT || mRoles[role] < 0) {
            return;
        }
        CodeSet set = mLibrary.getSets().get(mRoles[role]);
        whileBusy(() -> {
            try (RemoteConnection connection = mRemotes.connect(null)) {
                RemoteActions.test(connection, role, set);
                return true;
            } catch (IOException | SecurityException e) {
                Log.w(TAG, "Could not make the remote send the test", e);
                return false;
            }
        });
    }

    /**
     * Gives the remote in hand the settings with another code set for a role, then sends the
     * test of the role. The remote takes no code without its whole table written again.
     */
    void tryCodeSet(int role, int codeSet) {
        load();
        List<CodeSet> sets = mLibrary.getSets();
        if (role < 0 || role >= Roles.COUNT || codeSet < 0 || codeSet >= sets.size()) {
            return;
        }
        int[] roles = mRoles.clone();
        roles[role] = codeSet;
        whileBusy(() -> {
            try (RemoteConnection connection = mRemotes.connect(null)) {
                mRemotes.forgetSynced();
                connection.program(Roles.buildTable(sets, roles));
                if (isVolumeInfrared()) {
                    connection.setVolumeInfraredEnabled(true);
                }
                mTriedRole = role;
                mTriedCodeSet = codeSet;
                notifyChange();
                RemoteActions.test(connection, role, sets.get(codeSet));
                return true;
            } catch (IOException | SecurityException e) {
                Log.w(TAG, "Could not try the codes", e);
                return false;
            }
        });
    }

    void onSleep(int sleepReason) {
        load();
        if (!mPowerInfrared) {
            return;
        }
        if (!RemoteActions.isUserSleep(sleepReason)) {
            Log.i(TAG, "Going to sleep for reason " + sleepReason + ": devices left alone");
            return;
        }
        sendPower(false);
    }

    void onWake() {
        load();
        if (mPowerInfrared) {
            sendPower(true);
        }
    }

    private void sendPower(boolean on) {
        int[] roles = mRoles;
        if (roles[Roles.POWER] < 0 && roles[Roles.SECOND_POWER] < 0) {
            return;
        }
        try (RemoteConnection connection = mRemotes.connect(null)) {
            RemoteActions.power(connection, mLibrary.getSets(), roles, on, mHdmi::isOnCec);
        } catch (IOException | SecurityException e) {
            Log.w(TAG, "Could not make the remote send the power codes", e);
            mUnreachable = true;
        }
    }

    void setLastRemote(String address) {
        mRemotes.setLastUsed(address);
    }

    void setMenuAction(int gesture, String action) {
        MenuActions.set(mContext, gesture, action);
        notifyChange();
    }

    /**
     * Carries out an action of the menu button, as stock does: the remote pressed sends the input
     * code, or the mute code with infrared for the volume. Otherwise the system mutes the sound.
     *
     * @param address Bluetooth address of the remote pressed, possibly null
     */
    void onMenuButton(String action, String address) {
        load();
        int[] roles = mRoles;
        int slot;
        if (MenuButton.ACTION_INPUT.equals(action)) {
            if (roles[Roles.INPUT] < 0) {
                Log.i(TAG, "No device chosen for the input: nothing to switch");
                return;
            }
            slot = RemoteCodeTable.SLOT_INPUT;
        } else if (MenuButton.ACTION_MUTE.equals(action)) {
            if (!isVolumeInfrared() || roles[Roles.VOLUME] < 0 || !mLibrary.getSets()
                    .get(roles[Roles.VOLUME]).hasSlot(RemoteCodeTable.SLOT_MUTE)) {
                Log.i(TAG, "Menu button: muting through the system");
                mContext.getSystemService(AudioManager.class).adjustSuggestedStreamVolume(
                        AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.USE_DEFAULT_STREAM_TYPE,
                        AudioManager.FLAG_SHOW_UI);
                return;
            }
            slot = RemoteCodeTable.SLOT_MUTE;
        } else {
            return;
        }
        try (RemoteConnection connection = mRemotes.connect(address)) {
            Log.i(TAG, "Menu button: sending the code of slot " + slot);
            connection.emit(slot);
        } catch (IOException | SecurityException e) {
            Log.w(TAG, "Could not make the remote send the code of the menu button", e);
        }
    }

    /** Blocks on a system call. */
    void detectDevices() {
        load();
        List<HdmiDevices.Detected> detected = mHdmi.detect(mLibrary);
        if (!detected.equals(mDetected)) {
            mDetected = Collections.unmodifiableList(detected);
            notifyChange();
        }
    }

    /** Blocks while reading the folders. */
    void findIrFiles() {
        List<IrFileFinder.IrFile> found = IrFileFinder.find(mContext);
        if (!IrFileFinder.same(found, mIrFiles)) {
            mIrFiles = Collections.unmodifiableList(found);
            notifyChange();
        }
    }

    /** Adds the codes of a Flipper IR file as a device of the user, named after the file. */
    void importIrFile(String path) {
        load();
        File file = new File(path);
        String name = CustomCodes.cleanName(file.getName());
        SortedMap<Integer, byte[]> codes;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            codes = RemoteCodeTable.fromFlipper(FlipperIrFile.read(reader));
        } catch (IOException | SecurityException e) {
            Log.w(TAG, "Could not read " + path, e);
            codes = new TreeMap<>();
        }
        if (codes.isEmpty()) {
            mImportedName = name;
            mImportFailed = true;
            notifyChange();
            return;
        }
        addCustomCodeSet(name, codes);
    }

    /** Adds codes of the user as a device, replacing one of the same name. */
    void addCustomCodeSet(String name, SortedMap<Integer, byte[]> codes) {
        load();
        mImportedName = name;
        mImportFailed = false;
        List<CodeSet> sets = mLibrary.getSets();
        List<CodeSet> custom = new ArrayList<>();
        for (int index : mLibrary.getCustomIndexes()) {
            if (!sets.get(index).brand.equals(name)) {
                custom.add(sets.get(index));
            }
        }
        custom.add(CodeSet.of(CustomCodes.TYPE, name, codes));
        replaceCustomCodes(custom);
    }

    /** Removes a device of the user; its roles are left without a device. */
    void deleteCustomCodeSet(int index) {
        load();
        if (!mLibrary.isCustom(index)) {
            return;
        }
        List<CodeSet> sets = mLibrary.getSets();
        List<CodeSet> custom = new ArrayList<>();
        for (int i : mLibrary.getCustomIndexes()) {
            if (i != index) {
                custom.add(sets.get(i));
            }
        }
        replaceCustomCodes(custom);
    }

    /** Keeps each role on its device, and updates the remotes if one of these changed. */
    private void replaceCustomCodes(List<CodeSet> custom) {
        List<CodeSet> sets = mLibrary.getSets();
        String before = Remotes.state(table(), mVolumeInfrared);
        String[] described = new String[Roles.COUNT];
        for (int role = 0; role < Roles.COUNT; role++) {
            described[role] = mRoles[role] >= 0 ? IrCodeLibrary.describe(sets, mRoles[role]) : null;
        }
        mLibrary.setCustom(custom);
        int[] roles = new int[Roles.COUNT];
        for (int role = 0; role < Roles.COUNT; role++) {
            roles[role] = IrCodeLibrary.find(mLibrary.getSets(), described[role]);
        }
        setRoles(roles);
        notifyChange();
        if (!Remotes.state(table(), mVolumeInfrared).equals(before)) {
            whileBusy(() -> mRemotes.syncAll(table(), mVolumeInfrared, true));
        }
    }

    private void setRoles(int[] roles) {
        List<CodeSet> sets = mLibrary.getSets();
        SharedPreferences.Editor editor = mPreferences.edit();
        for (int role = 0; role < Roles.COUNT; role++) {
            if (roles[role] >= 0) {
                editor.putString(KEY_ROLES[role], IrCodeLibrary.describe(sets, roles[role]));
            } else {
                editor.remove(KEY_ROLES[role]);
            }
        }
        editor.apply();
        mRoles = roles;
        mTriedRole = -1;
        mTriedCodeSet = -1;
    }

    /** Shows that the remotes are being written to while work runs, then whether it got through. */
    private void whileBusy(BooleanSupplier work) {
        mBusy = true;
        notifyChange();
        mUnreachable = !work.getAsBoolean();
        mBusy = false;
        notifyChange();
    }

    private SortedMap<Integer, byte[]> table() {
        return Roles.buildTable(mLibrary.getSets(), mRoles);
    }

    private boolean hasSettingsForRemotes() {
        for (int codeSet : mRoles) {
            if (codeSet >= 0) {
                return true;
            }
        }
        return mVolumeInfrared != null;
    }

    /** Has every settings page, all under the root one, built again. */
    private void notifyChange() {
        mContext.getContentResolver().notifyChange(ROOT_SLICE_URI, null);
    }
}
