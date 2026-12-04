package com.badshun.notifylink;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Advertises a GATT service the desktop connects to. The phone is the peripheral because
 * Android's {@link BluetoothGattServer} is a stable public API, while a Windows BLE peripheral
 * would need hand-written WinRT interop.
 */
final class BleServer {
    private static final String TAG = "NotifyLinkBle";
    private static final int COMPANY_ID = 0xFFFF;
    private static final long IDLE_TIMEOUT_MS = 120_000;

    interface Listener {
        void onLinked(Link link);

        void onLost(Link link, String reason);
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final AtomicBoolean running = new AtomicBoolean();
    // GATT callbacks share one Binder thread; blocking a write confirmation there would deadlock.
    private final ExecutorService receiver = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "notifylink-ble-rx");
        thread.setDaemon(true);
        return thread;
    });
    private final Runnable idle = () -> stop("蓝牙等待超时", true);

    private BluetoothLeAdvertiser advertiser;
    private BluetoothGattServer server;
    private BluetoothGattCharacteristic tx;
    private byte[] fingerprint = new byte[4];
    private volatile String code = "";
    private Link link;

    BleServer(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    static boolean supported(Context context) {
        if (!context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            return false;
        }
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        return manager != null && manager.getAdapter() != null;
    }

    boolean listening() {
        return running.get();
    }

    /** Starts advertising for the pairing code; safe to call repeatedly. */
    synchronized String start(String pairingCode, String deviceName) {
        // Re-serving the same pairing code while a session is already running must not
        // tear the GattServer down: that closes the window the desktop is connecting to.
        if (running.get() && pairingCode.equals(code)) return null;
        stop(null, false);
        if (!supported(context)) return "这台手机不支持蓝牙 LE";
        if (Build.VERSION.SDK_INT >= 31
                && context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
                != PackageManager.PERMISSION_GRANTED) {
            return "需要附近设备权限才能通过蓝牙连接";
        }
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) return "请先打开手机蓝牙";
        advertiser = adapter.getBluetoothLeAdvertiser();
        if (advertiser == null) return "这台手机不支持蓝牙广播";

        code = pairingCode;
        byte[] psk = Ble.preshared(pairingCode);
        System.arraycopy(psk, 0, fingerprint, 0, fingerprint.length);

        BluetoothGattService service = new BluetoothGattService(UUID.fromString(Ble.SERVICE),
                BluetoothGattService.SERVICE_TYPE_PRIMARY);
        BluetoothGattCharacteristic rx = new BluetoothGattCharacteristic(UUID.fromString(Ble.RX),
                BluetoothGattCharacteristic.PROPERTY_WRITE
                        | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE);
        tx = new BluetoothGattCharacteristic(UUID.fromString(Ble.TX),
                BluetoothGattCharacteristic.PROPERTY_NOTIFY
                        | BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ);
        BluetoothGattDescriptor cccd = new BluetoothGattDescriptor(UUID.fromString(Ble.DESCRIPTOR),
                BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE);
        cccd.setValue(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE);
        tx.addDescriptor(cccd);
        service.addCharacteristic(rx);
        service.addCharacteristic(tx);

        server = manager.openGattServer(context, callback);
        if (server == null) return "无法打开蓝牙服务";
        if (!server.addService(service)) {
            closeServer();
            return "无法注册蓝牙服务";
        }
        running.set(true);
        main.removeCallbacks(idle);
        main.postDelayed(idle, IDLE_TIMEOUT_MS);
        String problem = advertise();
        if (problem != null) stop(problem, true);
        return problem;
    }

    private String advertise() {
        BluetoothLeAdvertiser current = advertiser;
        if (current == null) return "蓝牙广播不可用";
        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true)
                .setTimeout(0)
                .build();
        AdvertiseData data = new AdvertiseData.Builder()
                .addServiceUuid(new ParcelUuid(UUID.fromString(Ble.SERVICE)))
                .addManufacturerData(COMPANY_ID, fingerprint)
                .setIncludeDeviceName(false)
                .build();
        try {
            current.startAdvertising(settings, data, advertiseCallback);
        } catch (SecurityException e) {
            return "没有蓝牙广播权限";
        } catch (IllegalStateException e) {
            return "蓝牙广播启动失败，请确认蓝牙已打开";
        }
        return null;
    }

    /**
     * Stops advertising only. The GattServer and any live link stay up, so an already
     * connected desktop keeps working while the phone is no longer discoverable.
     */
    private void stopAdvertising() {
        BluetoothLeAdvertiser current = advertiser;
        if (current == null) return;
        try {
            current.stopAdvertising(advertiseCallback);
        } catch (RuntimeException ignored) {
            // Bluetooth was switched off while the link was up.
        }
    }

    private final AdvertiseCallback advertiseCallback = new AdvertiseCallback() {
        @Override public void onStartFailure(int errorCode) {
            Log.w(TAG, "advertise failed: " + errorCode);
        }
    };

    synchronized void stop(String reason, boolean notify) {
        if (!running.getAndSet(false)) return;
        main.removeCallbacks(idle);
        Link active = link;
        link = null;
        if (active != null) {
            active.close();
            if (notify) listener.onLost(active, reason == null ? "蓝牙已停止" : reason);
        } else if (notify && reason != null) {
            // Nothing was connected yet: report the timeout so the UI leaves "connecting".
            listener.onLost(null, reason);
        }
        try {
            if (advertiser != null) advertiser.stopAdvertising(advertiseCallback);
        } catch (RuntimeException ignored) {
            // The advertiser is already gone when Bluetooth was switched off.
        }
        closeServer();
    }

    private void closeServer() {
        if (server != null) {
            try {
                server.clearServices();
            } catch (RuntimeException ignored) {
                // Clearing is best effort once the connection dropped.
            }
            try {
                server.close();
            } catch (RuntimeException ignored) {
                // The stack may have released the server when Bluetooth turned off.
            }
        }
        server = null;
        tx = null;
        advertiser = null;
    }

    private final BluetoothGattServerCallback callback = new BluetoothGattServerCallback() {
        @Override public void onMtuChanged(BluetoothDevice device, int mtu) {
            Link active = link;
            if (active != null && active.device.equals(device)) active.onMtu(mtu);
        }

        @Override public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                main.removeCallbacks(idle);
                // Only one desktop owns this link; stop broadcasting so a second one
                // cannot scan us and tear the active session down.
                stopAdvertising();
                synchronized (BleServer.this) {
                    if (!running.get()) return;
                    if (link != null) link.close();
                    link = new Link(device, BleServer.this);
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Link active;
                synchronized (BleServer.this) {
                    active = link;
                    if (active == null || !active.device.equals(device)) return;
                    link = null;
                }
                active.close();
                listener.onLost(active, "电脑断开了蓝牙连接");
                if (running.get()) {
                    main.removeCallbacks(idle);
                    main.postDelayed(idle, IDLE_TIMEOUT_MS);
                    advertise();
                }
            }
        }

        @Override public void onDescriptorWriteRequest(BluetoothDevice device, int requestId,
                BluetoothGattDescriptor descriptor, boolean preparedWrite, boolean responseNeeded,
                int offset, byte[] value) {
            Link active = link;
            if (active != null && active.device.equals(device)
                    && Ble.DESCRIPTOR.equalsIgnoreCase(descriptor.getUuid().toString())) {
                active.subscribed = value != null && value.length > 0 && value[0] != 0;
            }
            if (responseNeeded) {
                respond(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null);
            }
        }

        @Override public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId,
                BluetoothGattCharacteristic characteristic, boolean preparedWrite, boolean responseNeeded,
                int offset, byte[] value) {
            Link active = link;
            boolean accepted = active != null && active.device.equals(device)
                    && Ble.RX.equalsIgnoreCase(characteristic.getUuid().toString())
                    && !preparedWrite && offset == 0;
            if (responseNeeded) {
                respond(device, requestId, accepted ? BluetoothGatt.GATT_SUCCESS
                        : BluetoothGatt.GATT_FAILURE, offset, null);
            }
            if (accepted) receiver.execute(() -> active.receive(value));
        }

        @Override public void onNotificationSent(BluetoothDevice device, int status) {
            Link active = link;
            if (active != null && active.device.equals(device)) active.sent();
        }
    };

    @SuppressLint("MissingPermission")
    private void respond(BluetoothDevice device, int requestId, int status, int offset, byte[] value) {
        if (server == null) return;
        try {
            server.sendResponse(device, requestId, status, offset, value);
        } catch (RuntimeException ignored) {
            // The peer can disappear between the request and the response.
        }
    }

    /**
     * One connected desktop. Fragments are reassembled and authenticated into the same JSON
     * messages used over TLS, so the relay logic above the transport is shared.
     */
    static final class Link implements Relay {
        private static final JSONObject CLOSED = new JSONObject();

        private final BluetoothDevice device;
        private final BleServer owner;
        private final Ble.Assembler assembler = new Ble.Assembler();
        private final LinkedBlockingQueue<JSONObject> inbox = new LinkedBlockingQueue<>();
        private final Object writeLock = new Object();

        private byte[] psk;
        private byte[] key;
        private byte[] prefixPhone;
        private byte[] prefixDesktop;
        private volatile boolean secure;
        private volatile boolean closed;
        private volatile boolean iconCache;
        volatile boolean subscribed;
        private volatile int mtu = Ble.DEFAULT_MTU;
        private int sendSequence;
        private int sendCounter;
        private int receiveCounter;

        Link(BluetoothDevice device, BleServer owner) {
            this.device = device;
            this.owner = owner;
        }

        @Override public boolean iconCache() {
            return iconCache;
        }

        @Override public void iconCache(boolean value) {
            iconCache = value;
        }

        void onMtu(int value) {
            if (value <= mtu) return;
            mtu = value;
            if (!secure) return;
            try {
                send(new JSONObject().put("type", "mtu").put("value", value));
            } catch (IOException | JSONException ignored) {
                // The desktop keeps its conservative fragment size if this never arrives.
            }
        }

        void sent() {
            // Flow control uses the return value of notifyCharacteristicChanged instead.
        }

        void receive(byte[] value) {
            byte[] message = assembler.offer(value);
            if (message == null) return;
            try {
                if (!secure) {
                    handshake(new JSONObject(new String(message, StandardCharsets.UTF_8)));
                    return;
                }
                byte[] plain = Ble.open(key, prefixDesktop, receiveCounter++, message);
                if (plain == null) return;
                inbox.offer(new JSONObject(new String(plain, StandardCharsets.UTF_8)));
            } catch (JSONException ignored) {
                // A malformed fragment is dropped; the desktop retries on the next heartbeat.
            }
        }

        private void handshake(JSONObject hello) throws JSONException {
            String peerNonce = hello.optString("n");
            if (!"hello".equals(hello.optString("t")) || peerNonce.length() != 16) {
                close();
                return;
            }
            if (psk == null) psk = Ble.preshared(owner.code);
            if (!Ble.verify(psk, "hello|" + peerNonce, hello.optString("m"))) {
                Log.w(TAG, "handshake proof rejected");
                close();
                return;
            }
            String nonce = Ble.hex(Ble.random(8));
            byte[] salt = (peerNonce + nonce).getBytes(StandardCharsets.US_ASCII);
            key = Ble.hkdf(psk, salt, Ble.INFO.getBytes(StandardCharsets.US_ASCII), 32);
            prefixDesktop = Arrays.copyOfRange(key, 0, 4);
            prefixPhone = Arrays.copyOfRange(key, 4, 8);

            sendRaw(new JSONObject()
                    .put("t", "ready").put("v", 1).put("n", nonce)
                    .put("m", Ble.proof(psk, "ready|" + peerNonce + "|" + nonce))
                    .put("mtu", mtu)
                    .toString().getBytes(StandardCharsets.UTF_8));
            secure = true;
            owner.main.post(() -> owner.listener.onLinked(this));
        }

        /**
         * Queues every fragment back to back. The GATT stack accepts notifications until its
         * buffer is full and then returns false, which is a cheaper flow control signal than
         * waiting for {@code onNotificationSent} after each fragment.
         */
        private void sendRaw(byte[] payload) {
            synchronized (writeLock) {
                List<byte[]> frames = Ble.fragments(sendSequence++ & 0xFF, payload, mtu);
                long deadline = SystemClock.elapsedRealtime() + 8_000;
                for (byte[] frame : frames) {
                    while (!closed) {
                        boolean queued;
                        try {
                            queued = notify(frame);
                        } catch (RuntimeException e) {
                            queued = false;
                        }
                        if (queued) break;
                        if (SystemClock.elapsedRealtime() > deadline) {
                            close();
                            return;
                        }
                        try {
                            Thread.sleep(25);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                }
            }
        }

        @SuppressLint("MissingPermission")
        private boolean notify(byte[] frame) {
            BluetoothGattServer server = owner.server;
            BluetoothGattCharacteristic characteristic = owner.tx;
            if (server == null || characteristic == null || !subscribed) return false;
            if (Build.VERSION.SDK_INT >= 33) {
                return server.notifyCharacteristicChanged(device, characteristic, false, frame)
                        == BluetoothStatusCodes.SUCCESS;
            }
            characteristic.setValue(frame);
            return server.notifyCharacteristicChanged(device, characteristic, false);
        }

        private void send(JSONObject message) throws IOException {
            if (closed) throw new IOException("蓝牙连接已断开");
            byte[] plain = message.toString().getBytes(StandardCharsets.UTF_8);
            if (plain.length > Ble.MAX_MESSAGE) throw new IOException("消息超过蓝牙限制");
            if (!secure) {
                sendRaw(plain);
                return;
            }
            sendRaw(Ble.seal(key, prefixPhone, sendCounter++, plain));
        }

        @Override public JSONObject exchange(JSONObject request, String expected)
                throws IOException, JSONException {
            send(request);
            return expect(receive(), expected);
        }

        @Override public void sendNotification(JSONObject message, RelayIcons.Icon icon)
                throws IOException, JSONException {
            if (icon != null) message.put("icon_id", icon.id());
            send(message);
            JSONObject response = receive();
            if (icon != null && "icon_request".equals(response.optString("type"))
                    && icon.id().equals(response.optString("icon_id"))) {
                exchange(new JSONObject().put("type", "app_icon")
                        .put("icon_id", icon.id()).put("png", icon.encoded()), "ack");
            } else {
                expect(response, "ack");
            }
        }

        private JSONObject receive() throws IOException {
            if (closed) throw new IOException("蓝牙连接已断开");
            JSONObject message;
            try {
                message = inbox.poll(12, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("蓝牙连接已中断");
            }
            if (message == null) throw new IOException("电脑没有响应蓝牙消息");
            if (message == CLOSED) throw new IOException("蓝牙连接已断开");
            return message;
        }

        private JSONObject expect(JSONObject response, String expected) throws IOException {
            if (!expected.equals(response.optString("type"))) {
                throw new IOException(expected.equals("ready")
                        ? "配对失败，请核对接收端显示的配对码" : "电脑未确认接收");
            }
            return response;
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            assembler.reset();
            inbox.offer(CLOSED);
        }

        @SuppressLint("MissingPermission")
        void disconnect() {
            close();
            BluetoothGattServer server = owner.server;
            if (server != null) {
                try {
                    server.cancelConnection(device);
                } catch (RuntimeException ignored) {
                    // Already disconnected.
                }
            }
        }
    }
}
