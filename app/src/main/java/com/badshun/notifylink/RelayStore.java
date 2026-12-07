package com.badshun.notifylink;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class RelayStore {
    record Entry(String app, long time, boolean success, String detail) {}
    record Counts(int sent, int failed) {}

    private final SharedPreferences prefs;

    RelayStore(Context context) {
        prefs = context.getSharedPreferences("relay", Context.MODE_PRIVATE);
    }

    Set<String> apps() {
        return new HashSet<>(prefs.getStringSet("apps", Set.of()));
    }

    synchronized void setApp(String packageName, boolean enabled) {
        Set<String> apps = apps();
        if (enabled) apps.add(packageName);
        else apps.remove(packageName);
        prefs.edit().putStringSet("apps", apps).apply();
    }

    synchronized void record(String app, boolean success, String detail) {
        JSONArray existing = history();
        JSONArray updated = new JSONArray();
        try {
            updated.put(new JSONObject().put("app", app).put("time", System.currentTimeMillis())
                    .put("success", success).put("detail", detail));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        for (int i = 0; i < Math.min(299, existing.length()); i++) updated.put(existing.opt(i));
        Counts counts = counts();
        prefs.edit().putString("history", updated.toString())
                .putString("day", LocalDate.now().toString())
                .putInt("sent", counts.sent + (success ? 1 : 0))
                .putInt("failed", counts.failed + (success ? 0 : 1)).apply();
    }

    synchronized Counts counts() {
        if (!LocalDate.now().toString().equals(prefs.getString("day", ""))) return new Counts(0, 0);
        return new Counts(prefs.getInt("sent", 0), prefs.getInt("failed", 0));
    }

    synchronized List<Entry> entries() {
        JSONArray history = history();
        List<Entry> result = new ArrayList<>();
        for (int i = 0; i < history.length(); i++) {
            JSONObject item = history.optJSONObject(i);
            if (item != null) result.add(new Entry(item.optString("app"), item.optLong("time"),
                    item.optBoolean("success"), item.optString("detail")));
        }
        return result;
    }

    synchronized void clearHistory() {
        prefs.edit().remove("history").apply();
    }

    private JSONArray history() {
        try {
            return new JSONArray(prefs.getString("history", "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    boolean auto() {
        return prefs.getBoolean("auto", true);
    }

    void setAuto(boolean value) {
        prefs.edit().putBoolean("auto", value).apply();
    }

    boolean forwardingPaused() {
        return prefs.getBoolean("forwardingPaused", false);
    }

    void setForwardingPaused(boolean value) {
        prefs.edit().putBoolean("forwardingPaused", value).apply();
    }

    boolean statusEnabled() {
        return prefs.getBoolean("statusEnabled", false);
    }

    void setStatusEnabled(boolean value) {
        prefs.edit().putBoolean("statusEnabled", value).apply();
    }

    String backgroundGuideOverride() {
        return prefs.getString("backgroundGuideOverride", "");
    }

    void setBackgroundGuideOverride(String name) {
        prefs.edit().putString("backgroundGuideOverride", name).apply();
    }

    boolean initialBackgroundSetupPending() {
        return prefs.getBoolean("initialBackgroundSetupPending", false);
    }

    void requestInitialBackgroundSetup() {
        prefs.edit().putBoolean("initialBackgroundSetupPending", true).apply();
    }

    boolean backgroundSetupCompleted() {
        return prefs.getBoolean("backgroundSetupCompleted", false);
    }

    void completeBackgroundSetup() {
        prefs.edit().putBoolean("backgroundSetupCompleted", true).remove("initialBackgroundSetupPending").apply();
    }

    boolean recentsLockReviewed(BackgroundGuide guide) {
        // The previous confirmation covered the recent-task lock as well.
        return prefs.getBoolean("backgroundGuideConfirmed." + guide.name(), false);
    }

    void setRecentsLockReviewed(BackgroundGuide guide, boolean value) {
        prefs.edit().putBoolean("backgroundGuideConfirmed." + guide.name(), value).apply();
    }

    boolean paused() {
        return prefs.getBoolean("paused", false);
    }

    void setPaused(boolean value) {
        prefs.edit().putBoolean("paused", value).apply();
    }

    ConnectionManager.Device savedDevice() {
        String ip = prefs.getString("ip", "");
        if (ip.isEmpty()) return null;
        return new ConnectionManager.Device(ip, prefs.getInt("port", 8765),
                prefs.getString("code", ""), prefs.getString("name", ""), true);
    }

    void save(ConnectionManager.Device device) {
        prefs.edit().putString("ip", device.ip()).putInt("port", device.port())
                .putString("code", device.code()).putString("name", device.name()).apply();
    }

    void forget() {
        prefs.edit().remove("ip").remove("port").remove("code").remove("name").apply();
    }

    static String appLabel(PackageManager pm, String name) {
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(name, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return name;
        }
    }
}
