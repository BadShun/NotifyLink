package com.badshun.notifylink;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

final class Lan {
    record Wifi(Network network, List<LinkAddress> addresses) {
        String ip() {
            return addresses.isEmpty() ? "" : addresses.get(0).getAddress().getHostAddress();
        }

        InetAddress broadcast(LinkAddress address) throws IOException {
            byte[] bytes = address.getAddress().getAddress();
            for (int bit = address.getPrefixLength(); bit < 32; bit++) {
                bytes[bit / 8] |= (byte) (1 << (7 - bit % 8));
            }
            return InetAddress.getByAddress(bytes);
        }

        boolean contains(Inet4Address address) {
            byte[] target = address.getAddress();
            return addresses.stream().anyMatch(link -> {
                byte[] local = link.getAddress().getAddress();
                for (int bit = 0; bit < link.getPrefixLength(); bit++) {
                    if (((local[bit / 8] ^ target[bit / 8]) & (1 << (7 - bit % 8))) != 0) return false;
                }
                return true;
            });
        }
    }

    static Wifi wifi(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            LinkProperties properties = manager.getLinkProperties(network);
            if (capabilities == null || properties == null
                    || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue;
            List<LinkAddress> addresses = new ArrayList<>();
            for (LinkAddress address : properties.getLinkAddresses()) {
                if (address.getAddress() instanceof Inet4Address) addresses.add(address);
            }
            if (!addresses.isEmpty()) return new Wifi(network, addresses);
        }
        return null;
    }

    static Inet4Address ipv4(String value) {
        String[] octets = value.split("\\.", -1);
        if (octets.length != 4) throw new IllegalArgumentException();
        byte[] bytes = new byte[4];
        for (int i = 0; i < 4; i++) {
            if (!octets[i].matches("[0-9]{1,3}")) throw new IllegalArgumentException();
            int octet = Integer.parseInt(octets[i]);
            if (octet > 255) throw new IllegalArgumentException();
            bytes[i] = (byte) octet;
        }
        try {
            return (Inet4Address) InetAddress.getByAddress(bytes);
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
