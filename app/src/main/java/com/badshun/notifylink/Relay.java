package com.badshun.notifylink;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

/** One authenticated transport to the desktop, either TLS over TCP or the BLE channel. */
interface Relay {
    boolean iconCache();

    void iconCache(boolean value);

    JSONObject exchange(JSONObject request, String expected) throws IOException, JSONException;

    void sendNotification(JSONObject message, RelayIcons.Icon icon) throws IOException, JSONException;

    void close();
}
