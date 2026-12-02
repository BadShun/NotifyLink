package com.badshun.notifylink;

import android.content.Context;
import android.os.SystemClock;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class Discovery {
    record Peer(String name, String ip, int port) {}
    static final int PORT = 8765;

    static List<Peer> scan(Context context) throws IOException {
        Lan.Wifi wifi = Lan.wifi(context);
        if (wifi == null) throw new IOException("请先连接 Wi‑Fi");
        String nonce = UUID.randomUUID().toString();
        byte[] message = ("NotifyLink/1 " + nonce).getBytes(StandardCharsets.UTF_8);
        Map<String, Peer> peers = new LinkedHashMap<>();
        try (DatagramSocket socket = new DatagramSocket(null)) {
            wifi.network().bindSocket(socket);
            socket.setBroadcast(true);
            socket.bind(new InetSocketAddress(0));
            for (android.net.LinkAddress link : wifi.addresses()) {
                InetAddress broadcast = wifi.broadcast(link);
                socket.send(new DatagramPacket(message, message.length, broadcast, PORT));
            }

            long end = SystemClock.elapsedRealtime() + 1800;
            while (peers.size() < 24) {
                int remaining = (int) (end - SystemClock.elapsedRealtime());
                if (remaining <= 0) break;
                socket.setSoTimeout(remaining);
                DatagramPacket packet = new DatagramPacket(new byte[1024], 1024);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException e) {
                    break;
                }
                if (!(packet.getAddress() instanceof Inet4Address address) || !wifi.contains(address)) continue;
                try {
                    JSONObject reply = new JSONObject(new String(packet.getData(), 0, packet.getLength(),
                            StandardCharsets.UTF_8));
                    if (!nonce.equals(reply.optString("nonce")) || reply.optInt("version") != 1) continue;
                    int port = reply.optInt("port");
                    String ip = address.getHostAddress();
                    String name = reply.optString("name", ip).replaceAll("\\p{Cntrl}", "").strip();
                    if (port >= 1 && port <= 65535 && name.length() <= 100) {
                        peers.put(ip + ":" + port, new Peer(name.isEmpty() ? ip : name, ip, port));
                    }
                } catch (JSONException ignored) {
                    // Other LAN traffic can arrive while discovery is running.
                }
            }
        }
        return List.copyOf(peers.values());
    }
}
