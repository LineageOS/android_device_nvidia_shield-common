/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.shieldremote;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.content.Context;

import org.lineageos.shieldremote.ir.RemoteCodeTable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.SortedMap;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A connection to the infrared service of a SHIELD Remote (2019).
 *
 * The remote exposes a vendor GATT service next to its HID one. A request is a series of 18 byte
 * frames written to one characteristic, {@code [command, transaction, slot, offset, 14 bytes of
 * data]}; the remote answers each frame with a notification on another characteristic that
 * repeats the command and the transaction.
 *
 * Every call blocks, so this must not be used from the main thread.
 */
public final class RemoteConnection extends BluetoothGattCallback implements AutoCloseable {
    private static final UUID SERVICE = UUID.fromString("00001000-b89b-11e5-9912-ba0be0483c18");
    private static final UUID RESPONSE = UUID.fromString("00002000-b89b-11e5-9912-ba0be0483c18");
    private static final UUID REQUEST = UUID.fromString("00002001-b89b-11e5-9912-ba0be0483c18");
    private static final UUID CLIENT_CONFIG =
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private static final String NAME_HINT = "shield remote";

    /** Puts the code of a slot in working memory. */
    private static final int COMMAND_SET = 39;
    /** Reads or changes which keys the remote sends infrared for by itself. */
    private static final int COMMAND_MODE = 40;
    private static final int COMMAND_CHECKSUM = 41;
    /** Commits the codes in working memory to flash. */
    private static final int COMMAND_STORE = 42;
    private static final int COMMAND_ERASE = 43;
    /** Sends the code of the slot given as the first data byte. */
    private static final int COMMAND_EMIT = 44;

    private static final int FRAME_SIZE = 18;
    private static final int HEADER_SIZE = 4;
    private static final int CHUNK_SIZE = FRAME_SIZE - HEADER_SIZE;

    /** The remote is busy, for instance erasing its flash: the request has to be sent again. */
    private static final int STATUS_DSP_BUSY = 3;
    private static final int STATUS_VM_BUSY = 7;
    private static final int STATUS_PENDING = 100;
    private static final int STATUS_PENDING_LONG = 101;
    private static final int MAX_ATTEMPTS = 30;

    private static final long GATT_TIMEOUT_MS = 8000;
    /** Gap between repeated sends of a code; the stock firmware spaces them about this much. */
    private static final long REPEAT_GAP_MS = 300;
    private static final long RESPONSE_TIMEOUT_MS = 11000;

    private enum Event { CONNECTED, DISCONNECTED, SERVICES, WRITTEN, SUBSCRIBED, FAILED }

    private final LinkedBlockingQueue<Event> mEvents = new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<byte[]> mNotifications = new LinkedBlockingQueue<>();
    private BluetoothGatt mGatt;
    private BluetoothGattCharacteristic mRequest;
    private int mTransaction;

    private RemoteConnection() {}

    /**
     * @return the bonded SHIELD remotes, those connected first; empty if Bluetooth is off or the
     *         permission to use it is missing
     */
    public static List<BluetoothDevice> findRemotes(Context context) {
        List<BluetoothDevice> connected = new ArrayList<>();
        List<BluetoothDevice> others = new ArrayList<>();
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager != null ? manager.getAdapter() : null;
        if (adapter == null || !adapter.isEnabled()) {
            return connected;
        }
        try {
            for (BluetoothDevice device : adapter.getBondedDevices()) {
                if (isRemote(device)) {
                    (device.isConnected() ? connected : others).add(device);
                }
            }
        } catch (SecurityException e) {
            return new ArrayList<>();
        }
        connected.addAll(others);
        return connected;
    }

    /** @return whether a device is a SHIELD remote, as told by its name */
    public static boolean isRemote(BluetoothDevice device) {
        String name = device.getName();
        return name != null && name.toLowerCase(Locale.ROOT).contains(NAME_HINT);
    }

    /**
     * Connects to the remote's infrared service. The remote stays connected to the system as an
     * input device; this adds a second GATT client on the same link.
     */
    public static RemoteConnection open(Context context, BluetoothDevice device)
            throws IOException {
        RemoteConnection connection = new RemoteConnection();
        boolean connected = false;
        try {
            connection.connect(context, device);
            connected = true;
        } finally {
            if (!connected) {
                connection.close();
            }
        }
        return connection;
    }

    private void connect(Context context, BluetoothDevice device) throws IOException {
        mGatt = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE);
        if (mGatt == null) {
            throw new IOException("Bluetooth is unavailable");
        }
        await(Event.CONNECTED, "connect");
        if (!mGatt.discoverServices()) {
            throw new IOException("Service discovery refused");
        }
        await(Event.SERVICES, "discover services");

        BluetoothGattService service = mGatt.getService(SERVICE);
        mRequest = service != null ? service.getCharacteristic(REQUEST) : null;
        BluetoothGattCharacteristic response =
                service != null ? service.getCharacteristic(RESPONSE) : null;
        if (mRequest == null || response == null) {
            throw new IOException("This remote has no infrared service");
        }
        BluetoothGattDescriptor config = response.getDescriptor(CLIENT_CONFIG);
        if (!mGatt.setCharacteristicNotification(response, true) || config == null
                || mGatt.writeDescriptor(config, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                        != BluetoothStatusCodes.SUCCESS) {
            throw new IOException("Cannot subscribe to the remote's answers");
        }
        await(Event.SUBSCRIBED, "subscribe");
    }

    /** @return whether the remote itself sends infrared when a volume key is pressed */
    public boolean isVolumeInfraredEnabled() throws IOException {
        // A first data byte of 1 reads the mode; the answer repeats it, then gives the flags.
        return request(COMMAND_MODE, 0, new byte[] {1})[5] == 1;
    }

    /** Has the remote itself send infrared, or not, when a volume key is pressed. */
    public void setVolumeInfraredEnabled(boolean enabled) throws IOException {
        // A first data byte of 0 writes the mode: volume flag, then power flag.
        request(COMMAND_MODE, 0, new byte[] {0, (byte) (enabled ? 1 : 0), 0});
    }

    /** @return the checksum of the stored table, as {@link RemoteCodeTable#checksum} gives it */
    public int getChecksum() throws IOException {
        byte[] response = request(COMMAND_CHECKSUM, 0, new byte[0]);
        return (response[4] & 0xff) << 8 | response[5] & 0xff;
    }

    /** Has the remote send the code of a slot. */
    public void emit(int slot) throws IOException {
        request(COMMAND_EMIT, 0, new byte[] {(byte) slot});
    }

    /**
     * Makes the remote send the code stored in a slot several times, as the stock firmware does
     * for power codes, to make up for a flash the device may miss.
     */
    public void emit(int slot, int times) throws IOException {
        for (int i = 0; i < times; i++) {
            if (i > 0) {
                try {
                    Thread.sleep(REPEAT_GAP_MS);
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
            }
            emit(slot);
        }
    }

    /**
     * Replaces the whole table of the remote and checks what it stored. Erasing also turns off
     * the remote's own infrared for the volume keys. The previous codes cannot be read back.
     */
    public void program(SortedMap<Integer, byte[]> codesBySlot) throws IOException {
        request(COMMAND_ERASE, 0, new byte[0]);
        if (codesBySlot.isEmpty()) {
            return;
        }
        for (SortedMap.Entry<Integer, byte[]> entry : codesBySlot.entrySet()) {
            request(COMMAND_SET, entry.getKey(), entry.getValue());
        }
        request(COMMAND_STORE, 0, new byte[0]);
        if (getChecksum() != RemoteCodeTable.checksum(codesBySlot.values())) {
            throw new IOException("The remote did not store the codes it was sent");
        }
    }

    /**
     * Sends a request, in several frames if the data does not fit in one, and returns the answer
     * to the last frame. While the remote reports being busy the whole request is sent again.
     */
    private byte[] request(int command, int slot, byte[] data) throws IOException {
        if (data.length == 0) {
            data = new byte[1];
        }
        for (int attempt = 1; ; attempt++) {
            byte[] response = send(command, slot, data);
            int status = status(command, response);
            if (status == 0) {
                return response;
            }
            long delay = retryDelay(status);
            if (delay == 0 || attempt == MAX_ATTEMPTS) {
                throw new IOException("Command " + command + " failed with status " + status);
            }
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
        }
    }

    private byte[] send(int command, int slot, byte[] data) throws IOException {
        byte[] response = null;
        for (int offset = 0; offset < data.length; offset += CHUNK_SIZE) {
            byte[] frame = new byte[FRAME_SIZE];
            frame[0] = (byte) command;
            frame[1] = (byte) ++mTransaction;
            frame[2] = (byte) slot;
            frame[3] = (byte) offset;
            System.arraycopy(data, offset, frame, HEADER_SIZE,
                    Math.min(CHUNK_SIZE, data.length - offset));
            if (mGatt.writeCharacteristic(mRequest, frame,
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                    != BluetoothStatusCodes.SUCCESS) {
                throw new IOException("Write refused");
            }
            await(Event.WRITTEN, "write");
            response = awaitResponse(frame);
        }
        return response;
    }

    /**
     * Where the status sits depends on the command: byte 3 for an emit; byte 4 for a set, a
     * store or an erase, whose bytes 2 and 3 repeat the slot and the offset. Reads have none,
     * their payload starts at byte 4. Only the answer to the last frame of a request carries it.
     */
    private static int status(int command, byte[] response) {
        switch (command) {
            case COMMAND_EMIT:
                return response[3] & 0xff;
            case COMMAND_SET:
            case COMMAND_STORE:
            case COMMAND_ERASE:
                return response[4] & 0xff;
            default:
                return 0;
        }
    }

    /** @return how long to wait before sending a request again, or 0 if the status is final */
    private static long retryDelay(int status) {
        switch (status) {
            case STATUS_DSP_BUSY:
            case STATUS_VM_BUSY:
            case STATUS_PENDING:
                return 500;
            case STATUS_PENDING_LONG:
                return 3000;
            default:
                return 0;
        }
    }

    private byte[] awaitResponse(byte[] frame) throws IOException {
        long deadline = System.currentTimeMillis() + RESPONSE_TIMEOUT_MS;
        long left;
        try {
            while ((left = deadline - System.currentTimeMillis()) > 0) {
                byte[] notification = mNotifications.poll(left, TimeUnit.MILLISECONDS);
                if (notification != null && notification.length > 6
                        && notification[0] == frame[0] && notification[1] == frame[1]) {
                    return notification;
                }
            }
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
        throw new IOException("The remote did not answer");
    }

    private void await(Event expected, String what) throws IOException {
        long deadline = System.currentTimeMillis() + GATT_TIMEOUT_MS;
        try {
            while (true) {
                Event event = mEvents.poll(deadline - System.currentTimeMillis(),
                        TimeUnit.MILLISECONDS);
                if (event == expected) {
                    return;
                }
                if (event == null || event == Event.DISCONNECTED || event == Event.FAILED) {
                    String reason = event == null
                            ? "timed out" : event.name().toLowerCase(Locale.ROOT);
                    throw new IOException("Could not " + what + ": " + reason);
                }
            }
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
    }

    @Override
    public void close() {
        if (mGatt != null) {
            mGatt.disconnect();
            mGatt.close();
            mGatt = null;
        }
    }

    @Override
    public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
        if (newState == BluetoothProfile.STATE_CONNECTED) {
            mEvents.add(Event.CONNECTED);
        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
            mEvents.add(Event.DISCONNECTED);
        }
    }

    @Override
    public void onServicesDiscovered(BluetoothGatt gatt, int status) {
        mEvents.add(status == BluetoothGatt.GATT_SUCCESS ? Event.SERVICES : Event.FAILED);
    }

    @Override
    public void onCharacteristicWrite(BluetoothGatt gatt,
            BluetoothGattCharacteristic characteristic, int status) {
        mEvents.add(status == BluetoothGatt.GATT_SUCCESS ? Event.WRITTEN : Event.FAILED);
    }

    @Override
    public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor,
            int status) {
        mEvents.add(status == BluetoothGatt.GATT_SUCCESS ? Event.SUBSCRIBED : Event.FAILED);
    }

    @Override
    public void onCharacteristicChanged(BluetoothGatt gatt,
            BluetoothGattCharacteristic characteristic, byte[] value) {
        mNotifications.add(value);
    }
}
