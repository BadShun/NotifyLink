package com.badshun.notifylink;

import java.io.ByteArrayOutputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The NotifyLink BLE channel: a GATT service carrying length-delimited JSON messages.
 *
 * <p>Every GATT write/notify value is one fragment with a 9 byte header. A message is split
 * across fragments and reassembled by sequence number, so the channel works with any MTU.
 * The handshake is plain text; everything after it is AES-256-GCM with a key derived from the
 * pairing code, which keeps the channel confidential even without BLE link-layer bonding.
 */
final class Ble {
    static final String SERVICE = "6e6f7469-6c69-6e6b-0001-000000000000";
    static final String RX = "6e6f7469-6c69-6e6b-0002-000000000000";
    static final String TX = "6e6f7469-6c69-6e6b-0003-000000000000";
    static final String DESCRIPTOR = "00002902-0000-1000-8000-00805f9b34fb";

    static final int VERSION = 1;
    static final int HEADER = 9;
    static final int MAGIC = 0xA5A5;
    static final int FLAG_FIRST = 1;
    static final int FLAG_LAST = 2;
    static final int MAX_MESSAGE = 64 * 1024;
    static final int DEFAULT_MTU = 23;
    static final int TAG_BYTES = 16;
    static final int NONCE_BYTES = 12;

    static final String INFO = "notifylink-ble-v1";
    static final byte[] AAD = "notifylink".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

    private Ble() {}

    /**
     * The shared secret is derived from the pairing token only, so the desktop can rebuild it
     * from the device id it already stores (id = SHA-256 of the token) without keeping the token.
     */
    static byte[] preshared(String code) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(token(code).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The 128-bit pairing token is the last 32 hex characters of the pairing code. */
    static String token(String code) {
        String normalized = code.replaceAll("[\\s-]", "").toUpperCase(java.util.Locale.ROOT);
        return normalized.length() >= 96 ? normalized.substring(64) : normalized;
    }

    /** The desktop stores hex(SHA-256(token)), which is the same 32 bytes. */
    static byte[] presharedFromId(String id) {
        return hex(id);
    }

    static String deviceName(String code) {
        String normalized = token(code);
        String tail = normalized.length() >= 6 ? normalized.substring(normalized.length() - 6) : "000000";
        return "NotifyLink-" + tail;
    }

    static byte[] hex(String value) {
        String text = value.replaceAll("[^0-9A-Fa-f]", "");
        byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(text.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    static String hex(byte[] value) {
        StringBuilder out = new StringBuilder(value.length * 2);
        for (byte b : value) out.append(String.format(java.util.Locale.ROOT, "%02X", b));
        return out.toString();
    }

    // ---- fragmentation ----------------------------------------------------------------

    static List<byte[]> fragments(int seq, byte[] payload, int mtu) {
        int capacity = Math.max(4, mtu - 3 - HEADER);
        int total = Math.max(1, (payload.length + capacity - 1) / capacity);
        List<byte[]> out = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            int offset = i * capacity;
            int length = Math.min(capacity, payload.length - offset);
            int flags = (i == 0 ? FLAG_FIRST : 0) | (i == total - 1 ? FLAG_LAST : 0);
            byte[] frame = new byte[HEADER + length];
            frame[0] = (byte) 0xA5;
            frame[1] = (byte) 0xA5;
            frame[2] = (byte) VERSION;
            frame[3] = (byte) flags;
            frame[4] = (byte) seq;
            frame[5] = (byte) i;
            frame[6] = (byte) (total & 0xFF);
            frame[7] = (byte) ((total >> 8) & 0xFF);
            frame[8] = (byte) length;
            System.arraycopy(payload, offset, frame, HEADER, length);
            out.add(frame);
        }
        return out;
    }

    /** Reassembles fragments; returns the message once the last fragment of a sequence arrives. */
    static final class Assembler {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private int sequence = -1;
        private int total;
        private int next;

        byte[] offer(byte[] value) {
            if (value == null || value.length < HEADER) return null;
            if (((value[0] & 0xFF) << 8 | (value[1] & 0xFF)) != MAGIC) return null;
            if ((value[2] & 0xFF) != VERSION) return null;
            int flags = value[3] & 0xFF;
            int seq = value[4] & 0xFF;
            int index = value[5] & 0xFF;
            int count = (value[6] & 0xFF) | ((value[7] & 0xFF) << 8);
            int length = value[8] & 0xFF;
            if (length < 0 || HEADER + length > value.length) return null;
            if (count <= 0 || index >= count) return null;

            if (index == 0 || (flags & FLAG_FIRST) != 0) {
                buffer.reset();
                sequence = seq;
                total = count;
                next = 0;
            }
            if (seq != sequence || index != next) {
                buffer.reset();
                sequence = -1;
                return null;
            }
            buffer.write(value, HEADER, length);
            next++;
            if (buffer.size() > MAX_MESSAGE) {
                buffer.reset();
                sequence = -1;
                return null;
            }
            if ((flags & FLAG_LAST) != 0 && index == total - 1) {
                byte[] message = buffer.toByteArray();
                buffer.reset();
                sequence = -1;
                return message;
            }
            return null;
        }

        void reset() {
            buffer.reset();
            sequence = -1;
        }
    }

    // ---- crypto -----------------------------------------------------------------------

    static byte[] hkdf(byte[] ikm, byte[] salt, byte[] info, int length) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(salt.length == 0 ? new byte[32] : salt, "HmacSHA256"));
            byte[] prk = mac.doFinal(ikm);
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] block = new byte[0];
            for (int counter = 1; out.size() < length; counter++) {
                mac.update(block);
                mac.update(info);
                mac.update((byte) counter);
                block = mac.doFinal();
                out.write(block, 0, block.length);
            }
            return Arrays.copyOf(out.toByteArray(), length);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] mac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static String proof(byte[] psk, String label) {
        byte[] digest = mac(psk, label.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        return hex(Arrays.copyOf(digest, 8));
    }

    static boolean verify(byte[] psk, String label, String expected) {
        if (expected == null) return false;
        return MessageDigest.isEqual(
                proof(psk, label).getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                expected.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    static byte[] nonce(int counter, byte[] prefix) {
        byte[] nonce = new byte[NONCE_BYTES];
        System.arraycopy(prefix, 0, nonce, 0, 4);
        nonce[4] = (byte) (counter >>> 24);
        nonce[5] = (byte) (counter >>> 16);
        nonce[6] = (byte) (counter >>> 8);
        nonce[7] = (byte) counter;
        return nonce;
    }

    static byte[] seal(byte[] key, byte[] prefix, int counter, byte[] plain) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BYTES * 8, nonce(counter, prefix)));
            cipher.updateAAD(AAD);
            return cipher.doFinal(plain);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] open(byte[] key, byte[] prefix, int counter, byte[] sealed) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BYTES * 8, nonce(counter, prefix)));
            cipher.updateAAD(AAD);
            return cipher.doFinal(sealed);
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    static byte[] random(int length) {
        byte[] bytes = new byte[length];
        new java.security.SecureRandom().nextBytes(bytes);
        return bytes;
    }
}
