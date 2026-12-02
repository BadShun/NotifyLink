package com.badshun.notifylink;

import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

public final class BackgroundRelayService extends Service {
    private final Runnable observer = this::refresh;
    private ConnectionManager relay;
    private StatusNotification.Display display;

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    @Override public void onCreate() {
        super.onCreate();
        relay = ConnectionManager.get(this);
        relay.setBackgroundRelayRunning(true);
        relay.observe(observer);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        display = StatusNotification.describe(relay);
        int type = Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
                : ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE;
        startForeground(StatusNotification.ID, StatusNotification.build(this, display), type);
        return refresh() ? START_STICKY : START_NOT_STICKY;
    }

    private boolean refresh() {
        if (display == null) return false;
        if (!relay.needsBackgroundRelay()) {
            display = null;
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return false;
        }

        var next = StatusNotification.describe(relay);
        if (!next.equals(display)) {
            display = next;
            getSystemService(NotificationManager.class)
                    .notify(StatusNotification.ID, StatusNotification.build(this, display));
        }
        return true;
    }

    @Override public void onDestroy() {
        relay.removeObserver(observer);
        relay.setBackgroundRelayRunning(false);
        super.onDestroy();
    }
}
