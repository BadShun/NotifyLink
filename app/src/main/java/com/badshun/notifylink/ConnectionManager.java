package com.badshun.notifylink;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

final class ConnectionManager {
    enum Status { IDLE, CONNECTING, CONNECTED, FAILED, OFFLINE }
    record Device(String transport, String ip, int port, String code, String name, boolean remember) {
        static final String WIFI = "wifi";
        static final String BLE = "ble";

        static Device wifi(String ip, int port, String code, String name, boolean remember) {
            return new Device(WIFI, ip, port, code, name, remember);
        }

        static Device ble(String code, String name, boolean remember) {
            return new Device(BLE, "", 0, code, name, remember);
        }

        boolean isBle() { return BLE.equals(transport); }
        String address() { return isBle() ? "蓝牙直连" : ip + ":" + port; }
        String label() { return name.isEmpty() ? address() : name; }
    }
    record State(Status status, Device device, String detail) {}
    record Event(String packageName, String app, String title, String text, long time) {}

    private static final int HEARTBEAT_MS = 8_000;
    private static final int LISTENER_REBIND_DELAY_MS = 1_500;
    private static final int MAX_EVENTS = 64;
    private static ConnectionManager instance;

    static synchronized ConnectionManager get(Context context) {
        if (instance == null) instance = new ConnectionManager(context.getApplicationContext());
        return instance;
    }

    final RelayStore store;
    private final Context context;
    private final ComponentName listener;
    private final RelayIcons relayIcons;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private final Runnable dispatch = this::dispatchChanges;
    private final Runnable resetListener = this::resetListenerBinding;
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1);
    private final AtomicInteger queued = new AtomicInteger();
    private final BleServer ble;
    private final Object transportLock = new Object();
    private volatile State state;
    private volatile boolean listening;
    private volatile int generation;
    private boolean foregroundRequested;
    private Socket transport;
    private Socket plainTransport;
    // Only the worker accesses the protocol streams and reconnect schedule.
    private Relay channel;
    private long nextAttempt;
    private int retryDelay = 3_000;

    private ConnectionManager(Context context) {
        this.context = context;
        listener = new ComponentName(context, NotificationRelay.class);
        relayIcons = new RelayIcons(context);
        store = new RelayStore(context);
        ble = new BleServer(context, new BleServer.Listener() {
            @Override public void onLinked(BleServer.Link link) {
                attached(link);
            }

            @Override public void onLost(BleServer.Link link, String reason) {
                detached(link, reason);
            }
        });
        Device saved = store.savedDevice();
        state = new State(saved != null && store.auto() && !store.paused()
                ? Status.OFFLINE : Status.IDLE, saved, "");
        worker.scheduleWithFixedDelay(this::maintain, 0, HEARTBEAT_MS, TimeUnit.MILLISECONDS);
    }

    State state() { return state; }
    boolean listening() { return listening; }

    void observe(Runnable listener) { observers.add(listener); }
    void removeObserver(Runnable listener) { observers.remove(listener); }

    void setListening(boolean enabled) {
        if (listening == enabled) return;
        listening = enabled;
        if (enabled) main.removeCallbacks(resetListener);
        else recoverListener();
        changed();
    }

    boolean listenerAuthorized() {
        return context.getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(listener);
    }

    void recoverListener() {
        if (listening || !listenerAuthorized() || main.hasCallbacks(resetListener)) return;
        try {
            NotificationListenerService.requestRebind(listener);
            if (Build.VERSION.SDK_INT >= 34) main.postDelayed(resetListener, LISTENER_REBIND_DELAY_MS);
        } catch (SecurityException ignored) {
            // The user can revoke access between the permission check and the request.
        }
    }

    private void resetListenerBinding() {
        if (Build.VERSION.SDK_INT < 34 || listening || !listenerAuthorized()) return;
        try {
            // An approved listener can be missing a live binding even when it is enabled.
            NotificationListenerService.requestUnbind(listener);
            NotificationListenerService.requestRebind(listener);
        } catch (SecurityException ignored) {
            // The system controls listener authorization and binding.
        }
    }

    private void changed() {
        main.removeCallbacks(dispatch);
        main.post(dispatch);
    }

    private void dispatchChanges() {
        if (!foregroundRequested) StatusNotification.update(context, this);
        observers.forEach(Runnable::run);
    }

    boolean needsBackgroundRelay() {
        State current = state;
        return listenerAuthorized() && (current.status == Status.CONNECTED || current.status == Status.CONNECTING
                || (current.status == Status.OFFLINE && canReconnect(current.device)));
    }

    void startBackgroundRelay() {
        if (foregroundRequested || !needsBackgroundRelay()) return;
        foregroundRequested = true;
        try {
            context.startForegroundService(new Intent(context, BackgroundRelayService.class));
        } catch (IllegalStateException | SecurityException e) {
            foregroundRequested = false;
        }
    }

    void setBackgroundRelayRunning(boolean running) {
        foregroundRequested = running;
        if (!running) changed();
    }

    void pauseForwarding(boolean pause) {
        store.setForwardingPaused(pause);
        changed();
    }

    void statusEnabled(boolean enabled) {
        store.setStatusEnabled(enabled);
        changed();
    }

    static String normalizeCode(String code) {
        return code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    static String token(String code) {
        String normalized = normalizeCode(code);
        return normalized.length() >= 96 ? normalized.substring(64) : normalized;
    }

    static boolean validCode(String normalized) {
        return normalized.matches("[0-9A-F]{96}");
    }

    void connect(Device device) {
        int id;
        synchronized (transportLock) {
            generation++;
            id = generation;
            closeTransport();
            setState(Status.CONNECTING, device, device.isBle() ? "正在等待电脑连接蓝牙" : "");
        }
        if (device.isBle()) {
            main.post(() -> startBle(id, device, false));
        } else {
            main.post(() -> ble.stop(null, false));
            worker.execute(() -> establish(id, device, false));
        }
    }

    void disconnect(boolean forget) {
        synchronized (transportLock) {
            generation++;
            closeTransport();
            if (forget) store.forget();
            store.setPaused(true);
            setState(Status.IDLE, store.savedDevice(), "");
        }
        main.post(() -> ble.stop(null, false));
    }

    void auto(boolean value) {
        store.setAuto(value);
        if (value) {
            store.setPaused(false);
            checkConnectionNow();
        }
        changed();
    }

    void forward(Event event) {
        int id = generation;
        State now = state;
        if (now.status == Status.IDLE || now.status == Status.FAILED || store.forwardingPaused()) return;
        if (queued.incrementAndGet() > MAX_EVENTS) {
            queued.decrementAndGet();
            store.record(event.app, false, "待发送队列已满");
            changed();
            return;
        }
        worker.execute(() -> {
            try {
                if (id != generation || !listening || store.forwardingPaused()
                        || !store.apps().contains(event.packageName)) return;
                State current = state;
                if (current.status == Status.OFFLINE) {
                    reconnectIfReady(id, current, false);
                    if (id != generation || !listening || store.forwardingPaused()
                            || !store.apps().contains(event.packageName)) return;
                }
                State active = state;
                if (active.status != Status.CONNECTED || channel == null) {
                    store.record(event.app, false, "电脑未连接");
                } else {
                    try {
                        JSONObject message = new JSONObject().put("type", "notification")
                                .put("app", event.app).put("package", event.packageName)
                                .put("title", event.title).put("text", event.text).put("time", event.time);
                        RelayIcons.Icon icon = channel.iconCache() ? relayIcons.find(event.packageName) : null;
                        channel.sendNotification(message, icon);
                        if (id == generation) store.record(event.app, true, "电脑已接收");
                    } catch (IOException | JSONException e) {
                        if (id == generation) store.record(event.app, false, "电脑未确认接收");
                        lost(id, active.device);
                    }
                }
                changed();
            } finally {
                queued.decrementAndGet();
            }
        });
    }

    private void maintain() {
        maintain(false);
    }

    void checkConnectionNow() {
        worker.execute(() -> maintain(true));
    }

    private void maintain(boolean immediate) {
        int id = generation;
        State now = state;
        if (now.status == Status.CONNECTED && channel != null) {
            try {
                channel.exchange(new JSONObject().put("type", "ping"), "pong");
            } catch (IOException | JSONException e) {
                if (immediate && reconnect(id, now)) return;
                lost(id, now.device);
            }
        } else {
            reconnectIfReady(id, now, immediate);
        }
    }

    private boolean canReconnect(Device device) {
        return device != null && device.remember && store.auto() && !store.paused();
    }

    private void reconnectIfReady(int id, State now, boolean immediate) {
        if ((now.status == Status.OFFLINE || now.status == Status.IDLE)
                && (immediate || SystemClock.elapsedRealtime() >= nextAttempt)) reconnect(id, now);
    }

    private boolean reconnect(int id, State now) {
        synchronized (transportLock) {
            if (id != generation || state != now || !canReconnect(now.device)) return false;
            closeTransport();
            channel = null;
            setState(Status.CONNECTING, now.device, now.device.isBle() ? "正在等待电脑连接蓝牙" : "正在重新连接");
        }
        if (now.device.isBle()) {
            main.post(() -> startBle(id, now.device, true));
        } else {
            establish(id, now.device, true);
        }
        return true;
    }

    private void startBle(int id, Device device, boolean retry) {
        if (id != generation) return;
        String problem = ble.start(device.code(), Ble.deviceName(device.code()));
        if (problem != null) failed(id, device, retry, problem);
    }

    private void attached(BleServer.Link link) {
        int id = generation;
        Device device = state.device;
        if (device == null || !device.isBle() || id != generation) {
            link.close();
            return;
        }
        worker.execute(() -> finishBle(id, device, link));
    }

    private void finishBle(int id, Device device, BleServer.Link link) {
        try {
            JSONObject response = link.exchange(new JSONObject().put("type", "hello")
                    .put("version", 1).put("token", token(device.code()))
                    .put("phone", Build.MODEL).put("icon_cache", true), "ready");
            link.iconCache(Boolean.TRUE.equals(response.opt("icon_cache")));
            String name = response.optString("name", "").replaceAll("\\p{Cntrl}", "").strip();
            if (name.length() > 100) name = name.substring(0, 100);
            Device verified = Device.ble(device.code(), name, device.remember);
            synchronized (transportLock) {
                if (id != generation) {
                    link.close();
                    return;
                }
                channel = link;
                retryDelay = 3_000;
                nextAttempt = 0;
                if (verified.remember) store.save(verified);
                else store.forget();
                store.setPaused(false);
                setState(Status.CONNECTED, verified, "");
            }
        } catch (IOException | JSONException e) {
            link.close();
            failed(id, device, false, "蓝牙配对验证失败，请重新扫码配对");
        }
    }

    private void detached(BleServer.Link link, String reason) {
        int id = generation;
        boolean retry;
        synchronized (transportLock) {
            if (id != generation) return;
            if (link != null && channel != link) return;
            channel = null;
            Device device = state.device;
            if (device == null || !device.isBle()) return;
            delayRetry();
            retry = canReconnect(device);
            setState(Status.OFFLINE, device,
                    store.auto() && device.remember ? "等待电脑通过蓝牙重新连接" : reason);
        }
        // Nobody will reconnect, so stop broadcasting now instead of letting the
        // 120 second idle timeout do it.
        if (!retry) main.post(() -> ble.stop(reason, false));
    }

    private void establish(int id, Device device, boolean retry) {
        if (id != generation) return;
        try {
            Lan.Wifi wifi = Lan.wifi(context);
            if (wifi == null) throw new IOException("请先连接 Wi‑Fi");
            Inet4Address address = Lan.ipv4(device.ip);
            if (!wifi.contains(address)) throw new IOException("电脑 IP 不在当前 Wi‑Fi 的 IPv4 网段内");

            SSLContext secure = SSLContext.getInstance("TLS");
            secure.init(null, new TrustManager[]{new CertificatePin(device.code.substring(0, 64))}, null);
            Socket plain = wifi.network().getSocketFactory().createSocket();
            synchronized (transportLock) {
                if (id != generation) {
                    plain.close();
                    return;
                }
                transport = plain;
                plainTransport = plain;
            }
            plain.connect(new InetSocketAddress(address, device.port), 3500);
            plain.setSoTimeout(4500);
            // The protocol authenticates the exact certificate copied from the desktop.
            SSLSocket tls = (SSLSocket) secure.getSocketFactory()
                    .createSocket(plain, device.ip, device.port, true);
            synchronized (transportLock) {
                if (id != generation) {
                    tls.close();
                    return;
                }
                transport = tls;
            }
            tls.startHandshake();
            Channel connected = new Channel(tls);
            JSONObject response = connected.exchange(new JSONObject().put("type", "hello")
                    .put("version", 1).put("token", device.code().substring(64))
                    .put("phone", Build.MODEL).put("icon_cache", true), "ready");
            connected.iconCache(Boolean.TRUE.equals(response.opt("icon_cache")));
            String name = response.optString("name", "").replaceAll("\\p{Cntrl}", "").strip();
            if (name.length() > 100) name = name.substring(0, 100);
            Device verified = Device.wifi(device.ip, device.port, device.code, name, device.remember);
            synchronized (transportLock) {
                if (id != generation) return;
                channel = connected;
                retryDelay = 3_000;
                nextAttempt = 0;
                if (verified.remember) store.save(verified);
                else store.forget();
                store.setPaused(false);
                setState(Status.CONNECTED, verified, "");
            }
        } catch (SocketTimeoutException e) {
            failed(id, device, retry, "连接超时。请检查电脑接收端和防火墙");
        } catch (javax.net.ssl.SSLHandshakeException e) {
            failed(id, device, retry, "电脑证书验证失败。请核对配对码和设备地址");
        } catch (GeneralSecurityException | JSONException e) {
            failed(id, device, retry, "无法创建安全连接");
        } catch (IOException | IllegalArgumentException e) {
            String message = e.getMessage();
            failed(id, device, retry, message != null && (message.startsWith("请先") || message.startsWith("电脑")
                    || message.startsWith("配对")) ? message : "无法连接。请检查电脑接收端、IP 地址和端口");
        }
    }

    private void failed(int id, Device device, boolean retry, String message) {
        synchronized (transportLock) {
            if (id != generation) return;
            closeTransport();
            channel = null;
            if (retry) delayRetry();
            setState(retry ? Status.OFFLINE : Status.FAILED, device, message);
        }
    }

    private void lost(int id, Device device) {
        synchronized (transportLock) {
            if (id != generation) return;
            closeTransport();
            channel = null;
            delayRetry();
            setState(Status.OFFLINE, device, store.auto() && device.remember ? "等待设备重新上线" : "连接已中断");
        }
    }

    private void delayRetry() {
        nextAttempt = SystemClock.elapsedRealtime() + retryDelay;
        retryDelay = Math.min(retryDelay * 2, 60_000);
    }

    private void setState(Status status, Device device, String detail) {
        state = new State(status, device, detail);
        changed();
    }

    private void closeTransport() {
        Socket tcp = plainTransport;
        Socket tls = transport;
        transport = null;
        plainTransport = null;
        Relay active = channel;
        channel = null;
        if (active != null) {
            // Closing the relay unblocks a worker waiting on a read.
            active.close();
        }
        if (tcp == null) return;
        // Closing TCP interrupts in-flight reads. TLS close may write to the network.
        closeSocket(tcp);
        if (tls != tcp) worker.execute(() -> closeSocket(tls));
    }

    private static void closeSocket(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // The transport is already detached from the active connection.
        }
    }

    private static final class Channel implements Relay {
        private final Socket socket;
        private final BufferedInputStream input;
        private final BufferedOutputStream output;
        private boolean iconCache;

        Channel(Socket socket) throws IOException {
            this.socket = socket;
            input = new BufferedInputStream(socket.getInputStream());
            output = new BufferedOutputStream(socket.getOutputStream());
        }

        @Override public boolean iconCache() {
            return iconCache;
        }

        @Override public void iconCache(boolean value) {
            iconCache = value;
        }

        @Override public void close() {
            closeSocket(socket);
        }

        @Override public JSONObject exchange(JSONObject request, String expected) throws IOException, JSONException {
            send(request);
            return expect(receive(), expected);
        }

        @Override public void sendNotification(JSONObject message, RelayIcons.Icon icon) throws IOException, JSONException {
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

        private void send(JSONObject request) throws IOException {
            output.write(request.toString().getBytes(StandardCharsets.UTF_8));
            output.write('\n');
            output.flush();
        }

        private JSONObject receive() throws IOException, JSONException {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            while (line.size() < 8192) {
                int b = input.read();
                if (b == -1) throw new IOException("电脑断开了连接");
                if (b == '\n') {
                    return new JSONObject(new String(line.toByteArray(), StandardCharsets.UTF_8));
                }
                line.write(b);
            }
            throw new IOException("电脑返回的信息过长");
        }

        private JSONObject expect(JSONObject response, String expected) throws IOException {
            if (!expected.equals(response.optString("type"))) {
                throw new IOException(expected.equals("ready") ? "配对失败，请核对接收端显示的配对码" : "电脑未确认接收");
            }
            return response;
        }
    }

    private static final class CertificatePin implements X509TrustManager {
        private final byte[] fingerprint;

        CertificatePin(String hex) {
            fingerprint = new byte[32];
            for (int i = 0; i < fingerprint.length; i++) {
                fingerprint[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
            }
        }

        @Override public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            if (chain == null || chain.length == 0) throw new CertificateException("Certificate missing");
            chain[0].checkValidity();
            try {
                byte[] actual = MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                if (!MessageDigest.isEqual(fingerprint, actual)) throw new CertificateException("Certificate mismatch");
            } catch (GeneralSecurityException e) {
                throw new CertificateException(e);
            }
        }

        @Override public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            throw new CertificateException("Unexpected client certificate");
        }

        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }
}
