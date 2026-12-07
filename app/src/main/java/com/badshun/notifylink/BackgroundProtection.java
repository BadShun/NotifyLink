package com.badshun.notifylink;

import android.app.ActivityManager;
import android.content.Context;
import android.os.PowerManager;

enum BackgroundProtection {
    RESTRICTED, EXEMPT, SYSTEM_MANAGED;

    static BackgroundProtection read(Context context) {
        var activity = context.getSystemService(ActivityManager.class);
        if (activity.isBackgroundRestricted()) return RESTRICTED;

        var power = context.getSystemService(PowerManager.class);
        // An OEM's battery policy can allow an app outside Android's power allowlist.
        return power.isIgnoringBatteryOptimizations(context.getPackageName()) ? EXEMPT : SYSTEM_MANAGED;
    }
}
