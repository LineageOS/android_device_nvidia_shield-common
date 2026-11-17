/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

import android.app.Application;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.PowerManager;

/**
 * Powers the devices as the system wakes up and sleeps, and updates remotes as they connect.
 * Persistent, as these broadcasts only reach receivers registered at run time.
 */
public class RemoteIrApplication extends Application {
    /** Long enough to reach a remote and send every power code. */
    private static final long WAKE_LOCK_TIMEOUT_MS = 30_000;

    private RemoteIrController mController;

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            switch (intent.getAction()) {
                case Intent.ACTION_SCREEN_OFF:
                    int reason = readSleepReason();
                    runAwake(() -> mController.onSleep(reason));
                    break;
                case Intent.ACTION_SCREEN_ON:
                    runAwake(mController::onWake);
                    break;
                case BluetoothDevice.ACTION_ACL_CONNECTED:
                    BluetoothDevice device = intent.getParcelableExtra(
                            BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
                    if (device != null && RemoteConnection.isRemote(device)) {
                        mController.run(() -> mController.onRemoteConnected(device));
                    }
                    break;
                default:
                    break;
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        mController = RemoteIrController.get(this);
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        registerReceiver(mReceiver, filter);
        mController.run(mController::onStart);
    }

    /** @return the last sleep reason, or an unknown one without the platform signature */
    private int readSleepReason() {
        try {
            return getSystemService(PowerManager.class).getLastSleepReason();
        } catch (SecurityException e) {
            return RemoteActions.SLEEP_REASON_UNKNOWN;
        }
    }

    /** Keeps the system awake until the work is done, else it suspends before reaching a remote. */
    private void runAwake(Runnable work) {
        PowerManager.WakeLock wakeLock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ShieldRemoteIr:power");
        wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS);
        mController.run(() -> {
            try {
                work.run();
            } finally {
                if (wakeLock.isHeld()) {
                    wakeLock.release();
                }
            }
        });
    }
}
