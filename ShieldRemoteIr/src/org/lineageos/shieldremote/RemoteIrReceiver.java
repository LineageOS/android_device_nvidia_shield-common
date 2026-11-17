/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Carries out, off the main thread, what the rows of the settings pages fire, and the actions of
 * the key handler.
 */
public class RemoteIrReceiver extends BroadcastReceiver {
    private static final String ACTION_SET_VOLUME_CONTROL =
            "org.lineageos.shieldremote.action.SET_VOLUME_CONTROL";
    private static final String ACTION_SET_POWER_CONTROL =
            "org.lineageos.shieldremote.action.SET_POWER_CONTROL";
    private static final String ACTION_SELECT_DEVICE =
            "org.lineageos.shieldremote.action.SELECT_DEVICE";
    private static final String ACTION_TEST = "org.lineageos.shieldremote.action.TEST";
    private static final String ACTION_TRY = "org.lineageos.shieldremote.action.TRY";
    private static final String ACTION_IMPORT = "org.lineageos.shieldremote.action.IMPORT";
    private static final String ACTION_DELETE = "org.lineageos.shieldremote.action.DELETE";
    private static final String ACTION_SET_MENU_ACTION =
            "org.lineageos.shieldremote.action.SET_MENU_ACTION";
    private static final String EXTRA_GESTURE = "gesture";
    private static final String EXTRA_PATH = "path";
    private static final String EXTRA_INFRARED = "infrared";
    private static final String EXTRA_ROLE = "role";
    private static final String EXTRA_CODE_SET = "code_set";

    // Intents that differ only by their extras need distinct request codes.
    private static final int REQUEST_VOLUME_CEC = 0;
    private static final int REQUEST_VOLUME_INFRARED = 1;
    private static final int REQUEST_POWER_CEC = 3;
    private static final int REQUEST_POWER_INFRARED = 4;
    private static final int REQUEST_FIRST_TEST = 10;
    private static final int REQUEST_FIRST_TRY = 100_000;
    private static final int REQUEST_FIRST_IMPORT = 200_000;
    private static final int REQUEST_FIRST_DELETE = 300_000;
    private static final int REQUEST_FIRST_MENU_ACTION = 400_000;
    private static final int REQUEST_FIRST_DEVICE = 1000;
    private static final int REQUESTS_PER_ROLE = 1000;

    static PendingIntent volumeControlIntent(Context context, boolean infrared) {
        Intent intent = new Intent(context, RemoteIrReceiver.class)
                .setAction(ACTION_SET_VOLUME_CONTROL)
                .putExtra(EXTRA_INFRARED, infrared);
        return broadcast(context, infrared ? REQUEST_VOLUME_INFRARED : REQUEST_VOLUME_CEC, intent);
    }

    static PendingIntent powerControlIntent(Context context, boolean infrared) {
        Intent intent = new Intent(context, RemoteIrReceiver.class)
                .setAction(ACTION_SET_POWER_CONTROL)
                .putExtra(EXTRA_INFRARED, infrared);
        return broadcast(context, infrared ? REQUEST_POWER_INFRARED : REQUEST_POWER_CEC, intent);
    }

    /** @param codeSet index of a code set, or -1 for no device */
    static PendingIntent selectDeviceIntent(Context context, int role, int codeSet) {
        Intent intent = new Intent(context, RemoteIrReceiver.class)
                .setAction(ACTION_SELECT_DEVICE)
                .putExtra(EXTRA_ROLE, role)
                .putExtra(EXTRA_CODE_SET, codeSet);
        return broadcast(context,
                REQUEST_FIRST_DEVICE + role * REQUESTS_PER_ROLE + codeSet + 1, intent);
    }

    static PendingIntent testIntent(Context context, int role) {
        Intent intent = new Intent(context, RemoteIrReceiver.class)
                .setAction(ACTION_TEST)
                .putExtra(EXTRA_ROLE, role);
        return broadcast(context, REQUEST_FIRST_TEST + role, intent);
    }

    static PendingIntent tryIntent(Context context, int role, int codeSet) {
        Intent intent = new Intent(context, RemoteIrReceiver.class)
                .setAction(ACTION_TRY)
                .putExtra(EXTRA_ROLE, role)
                .putExtra(EXTRA_CODE_SET, codeSet);
        return broadcast(context, REQUEST_FIRST_TRY + role * REQUESTS_PER_ROLE + codeSet, intent);
    }

    /** @param position place of the file in the list, to tell the intents apart */
    static PendingIntent importIntent(Context context, int position, String path) {
        Intent intent = new Intent(context, RemoteIrReceiver.class)
                .setAction(ACTION_IMPORT)
                .putExtra(EXTRA_PATH, path);
        return broadcast(context, REQUEST_FIRST_IMPORT + position, intent);
    }

    static PendingIntent deleteIntent(Context context, int codeSet) {
        Intent intent = new Intent(context, RemoteIrReceiver.class)
                .setAction(ACTION_DELETE)
                .putExtra(EXTRA_CODE_SET, codeSet);
        return broadcast(context, REQUEST_FIRST_DELETE + codeSet, intent);
    }

    static PendingIntent menuActionIntent(Context context, int gesture, int action) {
        Intent intent = new Intent(context, RemoteIrReceiver.class)
                .setAction(ACTION_SET_MENU_ACTION)
                .putExtra(EXTRA_GESTURE, gesture)
                .putExtra(MenuButton.EXTRA_ACTION, MenuButton.ACTIONS[action]);
        return broadcast(context,
                REQUEST_FIRST_MENU_ACTION + gesture * MenuButton.ACTIONS.length + action, intent);
    }

    private static PendingIntent broadcast(Context context, int requestCode, Intent intent) {
        return PendingIntent.getBroadcast(context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        RemoteIrController ir = RemoteIrController.get(context);
        Runnable work;
        String action = intent.getAction();
        if (ACTION_SET_VOLUME_CONTROL.equals(action)) {
            boolean infrared = intent.getBooleanExtra(EXTRA_INFRARED, false);
            work = () -> ir.setVolumeInfrared(infrared);
        } else if (ACTION_SET_POWER_CONTROL.equals(action)) {
            boolean infrared = intent.getBooleanExtra(EXTRA_INFRARED, false);
            work = () -> ir.setPowerInfrared(infrared);
        } else if (ACTION_SELECT_DEVICE.equals(action)) {
            int role = intent.getIntExtra(EXTRA_ROLE, -1);
            int codeSet = intent.getIntExtra(EXTRA_CODE_SET, -1);
            work = () -> ir.selectDevice(role, codeSet);
        } else if (ACTION_TEST.equals(action)) {
            int role = intent.getIntExtra(EXTRA_ROLE, -1);
            work = () -> ir.testRole(role);
        } else if (ACTION_IMPORT.equals(action)) {
            String path = intent.getStringExtra(EXTRA_PATH);
            if (path == null) {
                return;
            }
            work = () -> ir.importIrFile(path);
        } else if (ACTION_DELETE.equals(action)) {
            int codeSet = intent.getIntExtra(EXTRA_CODE_SET, -1);
            work = () -> ir.deleteCustomCodeSet(codeSet);
        } else if (MenuButton.INTENT_REMOTE_USED.equals(action)) {
            // Noted now, before the power codes of this press are sent.
            ir.setLastRemote(intent.getStringExtra(MenuButton.EXTRA_ADDRESS));
            return;
        } else if (MenuButton.INTENT_ACTION.equals(action)) {
            // Sent by the key handler, in the system server: the receiver is not exported.
            String menuAction = intent.getStringExtra(MenuButton.EXTRA_ACTION);
            String address = intent.getStringExtra(MenuButton.EXTRA_ADDRESS);
            work = () -> ir.onMenuButton(menuAction, address);
        } else if (ACTION_SET_MENU_ACTION.equals(action)) {
            int gesture = intent.getIntExtra(EXTRA_GESTURE, -1);
            String menuAction = intent.getStringExtra(MenuButton.EXTRA_ACTION);
            work = () -> ir.setMenuAction(gesture, menuAction);
        } else if (ACTION_TRY.equals(action)) {
            int role = intent.getIntExtra(EXTRA_ROLE, -1);
            int codeSet = intent.getIntExtra(EXTRA_CODE_SET, -1);
            work = () -> ir.tryCodeSet(role, codeSet);
        } else {
            return;
        }
        // Not goAsync(): writing several remotes can take longer than a receiver may, and the
        // persistent process outlives the work anyway.
        ir.run(work);
    }
}
