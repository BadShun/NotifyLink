package com.badshun.notifylink;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

public final class StatusNotification extends BroadcastReceiver {
    private static final String CHANNEL = "relay_status";
    static final int ID = 1;
    private static final String PAUSE = "pause";
    private static final String DISCONNECT = "disconnect";

    record Display(String title, String detail, boolean paused) {}

    @Override public void onReceive(Context context, Intent intent) {
        ConnectionManager relay = ConnectionManager.get(context);
        if (PAUSE.equals(intent.getAction())) relay.pauseForwarding(!relay.store.forwardingPaused());
        else if (DISCONNECT.equals(intent.getAction())) relay.disconnect(false);
    }

    static void update(Context context, ConnectionManager relay) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        var state = relay.state();
        if (!relay.store.statusEnabled() || !relay.listening() || state.device() == null
                || (state.status() != ConnectionManager.Status.CONNECTED && state.status() != ConnectionManager.Status.OFFLINE)) {
            manager.cancel(ID);
            return;
        }
        if (!manager.areNotificationsEnabled() || (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) return;

        manager.notify(ID, build(context, describe(relay)));
    }

    static Display describe(ConnectionManager relay) {
        var state = relay.state();
        boolean paused = relay.store.forwardingPaused();
        String title = switch (state.status()) {
            case CONNECTED -> "NotifyLink · 已连接电脑";
            case CONNECTING -> "NotifyLink · 正在连接电脑";
            case OFFLINE -> "NotifyLink · 等待电脑上线";
            default -> "NotifyLink";
        };
        String detail = paused ? "转发已暂停" : "后台转发服务运行中";
        if (relay.store.statusEnabled() && state.device() != null) {
            detail = state.device().label() + " · " + (paused ? "转发已暂停"
                    : "今日已转发 " + relay.store.counts().sent() + " 条通知");
        }
        return new Display(title, detail, paused);
    }

    static Notification build(Context context, Display display) {
        var manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "转发服务状态", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_status)
                .setContentTitle(display.title())
                .setContentText(display.detail())
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(null, display.paused() ? "恢复转发" : "暂停转发",
                        action(context, PAUSE, 1)).build())
                .addAction(new Notification.Action.Builder(null, "断开连接", action(context, DISCONNECT, 2)).build())
                .build();
    }

    private static PendingIntent action(Context context, String name, int id) {
        return PendingIntent.getBroadcast(context, id, new Intent(context, StatusNotification.class).setAction(name),
                PendingIntent.FLAG_IMMUTABLE);
    }
}
