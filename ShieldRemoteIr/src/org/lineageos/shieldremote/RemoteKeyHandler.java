/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.ViewConfiguration;

import com.android.internal.os.DeviceKeyHandler;

/**
 * Reads the keys of the SHIELD remote, as the stock firmware did: gives its menu button, ≡, the
 * actions the user chose for a press, a long press and a double press, keeps its volume keys from
 * the system while the remote sends the volume codes itself, and tells the app which remote woke
 * the system up or put it to sleep, so that this one sends the power codes.
 *
 * Loaded by the system server, from the app's package, through config_deviceKeyHandlerLibs. A
 * gesture left to its default gets the button back: the key is sent again, as from the system,
 * so that the system does what it always does with it.
 */
public class RemoteKeyHandler implements DeviceKeyHandler {
    private static final String TAG = "ShieldRemoteIrKeys";

    /** The SHIELD remote of 2019, and the key its menu button sends on LineageOS. */
    private static final int VENDOR_NVIDIA = 0x0955;
    private static final int PRODUCT_REMOTE_2019 = 0x7217;
    private static final int MENU_KEY = KeyEvent.KEYCODE_SETTINGS;

    /** Set to 1 by the app, in secure settings, while the remotes send the volume codes. */
    static final String SETTING_VOLUME_INFRARED = "shield_remote_volume_infrared";

    /** Longer than for a touch screen: a remote reports its keys over Bluetooth. */
    private static final long DOUBLE_PRESS_TIMEOUT_MS = 400;

    private final Context mContext;
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    // The gesture under way. Touched on the input thread and on the main one.
    private final Object mLock = new Object();
    /** The actions read when the button went down, one for each gesture. */
    private String[] mActions;
    /** Whether the button is down, and whether what it is doing has already been decided. */
    private boolean mDown;
    private boolean mDecided;
    /** Whether a press is over and a second one could still make it a double press. */
    private boolean mWaitingForSecond;
    /** Whether the button is down for the second time of a double press. */
    private boolean mSecondPress;
    private String mAddress;
    /** The press last reported by {@link #noteRemoteForPower}. */
    private long mLastNotedDownTime = -1;

    private final Runnable mLongPress = () -> {
        synchronized (mLock) {
            if (!mDown || mDecided) {
                return;
            }
            mDecided = true;
            perform(MenuButton.GESTURE_LONG_PRESS);
        }
    };

    private final Runnable mNoSecondPress = () -> {
        synchronized (mLock) {
            if (!mWaitingForSecond) {
                return;
            }
            mWaitingForSecond = false;
            perform(MenuButton.GESTURE_PRESS);
        }
    };

    public RemoteKeyHandler(Context context) {
        mContext = context;
    }

    @Override
    public KeyEvent handleKeyEvent(KeyEvent event) {
        if (isVolumeKey(event.getKeyCode()) && isRemote(event.getDevice())
                && isVolumeInfrared()) {
            // The remote has sent the code: the system would change its own volume as well.
            return null;
        }
        if (event.getKeyCode() != MENU_KEY) {
            noteRemoteForPower(event);
            return event;
        }
        if (!isRemote(event.getDevice())) {
            return event;
        }
        synchronized (mLock) {
            boolean busy = mDown || mWaitingForSecond;
            if (!busy && (event.getAction() != KeyEvent.ACTION_DOWN
                    || event.getRepeatCount() != 0 || !hasActions() || !isInteractive())) {
                return event;
            }
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                onDown(event);
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                onUp(event);
            }
            return null;
        }
    }

    private void onDown(KeyEvent event) {
        if (event.getRepeatCount() != 0 || mDown) {
            return;
        }
        mDown = true;
        mDecided = false;
        if (mWaitingForSecond) {
            mHandler.removeCallbacks(mNoSecondPress);
            mWaitingForSecond = false;
            mSecondPress = true;
            return;
        }
        mSecondPress = false;
        mAddress = event.getDevice().getBluetoothAddress();
        if (has(MenuButton.GESTURE_LONG_PRESS)) {
            mHandler.postDelayed(mLongPress, ViewConfiguration.getLongPressTimeout());
        }
    }

    private void onUp(KeyEvent event) {
        if (!mDown) {
            return;
        }
        mDown = false;
        mHandler.removeCallbacks(mLongPress);
        if (mDecided || (event.getFlags() & KeyEvent.FLAG_CANCELED) != 0) {
            return;
        }
        if (mSecondPress) {
            perform(MenuButton.GESTURE_DOUBLE_PRESS);
        } else if (has(MenuButton.GESTURE_DOUBLE_PRESS)) {
            mWaitingForSecond = true;
            mHandler.postDelayed(mNoSecondPress, DOUBLE_PRESS_TIMEOUT_MS);
        } else {
            perform(MenuButton.GESTURE_PRESS);
        }
    }

    /**
     * Tells the app about a remote that wakes the system up, or that is pressed to put it to
     * sleep. Once per press: a key the system lets through is handed over a second time.
     */
    private void noteRemoteForPower(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN || event.getRepeatCount() != 0
                || event.getDownTime() == mLastNotedDownTime) {
            return;
        }
        boolean powerKey = event.getKeyCode() == KeyEvent.KEYCODE_POWER
                || event.getKeyCode() == KeyEvent.KEYCODE_SLEEP;
        InputDevice device = event.getDevice();
        if (!isRemote(device) || (!powerKey && isInteractive())) {
            return;
        }
        mLastNotedDownTime = event.getDownTime();
        sendToApp(new Intent(MenuButton.INTENT_REMOTE_USED)
                .putExtra(MenuButton.EXTRA_ADDRESS, device.getBluetoothAddress()));
    }

    /** Reads the actions as the button goes down: they hold until the gesture is over. */
    private boolean hasActions() {
        String[] actions = new String[MenuButton.GESTURE_COUNT];
        boolean any = false;
        for (int gesture = 0; gesture < MenuButton.GESTURE_COUNT; gesture++) {
            actions[gesture] = MenuButton.normalize(Settings.Secure.getStringForUser(
                    mContext.getContentResolver(), MenuButton.SETTINGS[gesture],
                    UserHandle.USER_CURRENT));
            any |= !actions[gesture].equals(MenuButton.ACTION_DEFAULT);
        }
        mActions = actions;
        return any;
    }

    private boolean has(int gesture) {
        return !mActions[gesture].equals(MenuButton.ACTION_DEFAULT);
    }

    private void perform(int gesture) {
        String action = mActions[gesture];
        if (action.equals(MenuButton.ACTION_DEFAULT)) {
            sendKey();
            return;
        }
        sendToApp(new Intent(MenuButton.INTENT_ACTION)
                .putExtra(MenuButton.EXTRA_ACTION, action)
                .putExtra(MenuButton.EXTRA_ADDRESS, mAddress));
    }

    private void sendToApp(Intent intent) {
        // The context is that of the system server, not of the app.
        intent.setComponent(
                new ComponentName(MenuButton.PACKAGE, RemoteIrReceiver.class.getName()));
        // The app runs as the system user, being persistent.
        mContext.sendBroadcastAsUser(intent, UserHandle.SYSTEM);
    }

    /**
     * Gives the button back to the system. The key comes from no device, so that this handler
     * leaves it alone.
     */
    private void sendKey() {
        long now = SystemClock.uptimeMillis();
        InputManager inputManager = mContext.getSystemService(InputManager.class);
        for (int action : new int[] {KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
            KeyEvent key = new KeyEvent(now, now, action, MENU_KEY, 0, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM,
                    InputDevice.SOURCE_KEYBOARD);
            if (!inputManager.injectInputEvent(key,
                    InputManager.INJECT_INPUT_EVENT_MODE_ASYNC)) {
                Log.w(TAG, "Could not give the menu button back to the system");
            }
        }
    }

    private boolean isVolumeInfrared() {
        return Settings.Secure.getIntForUser(mContext.getContentResolver(),
                SETTING_VOLUME_INFRARED, 0, UserHandle.USER_SYSTEM) == 1;
    }

    private static boolean isVolumeKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN;
    }

    private boolean isInteractive() {
        return mContext.getSystemService(PowerManager.class).isInteractive();
    }

    private static boolean isRemote(InputDevice device) {
        return device != null && device.getVendorId() == VENDOR_NVIDIA
                && device.getProductId() == PRODUCT_REMOTE_2019;
    }
}
