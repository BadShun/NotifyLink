package com.badshun.notifylink;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

public final class NotificationRelay extends NotificationListenerService {
    @Override public void onListenerConnected() {
        super.onListenerConnected();
        ConnectionManager.get(this).setListening(true);
    }

    @Override public void onListenerDisconnected() {
        ConnectionManager.get(this).setListening(false);
        super.onListenerDisconnected();
    }

    @Override public void onDestroy() {
        ConnectionManager.get(this).setListening(false);
        super.onDestroy();
    }

    @Override public void onNotificationPosted(StatusBarNotification posted) {
        String app = posted.getPackageName();
        ConnectionManager connection = ConnectionManager.get(this);
        if (!connection.listening() || getPackageName().equals(app) || !connection.store.apps().contains(app)) return;

        Notification notification = posted.getNotification();
        if ((notification.flags & (Notification.FLAG_GROUP_SUMMARY | Notification.FLAG_ONGOING_EVENT)) != 0) return;
        Bundle extras = notification.extras;
        if (extras == null) return;
        String title = limit(extras.getCharSequence(Notification.EXTRA_TITLE), 160);
        CharSequence body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (body == null || body.length() == 0) body = extras.getCharSequence(Notification.EXTRA_TEXT);
        String text = limit(body, 2000);
        if (title.isBlank() && text.isBlank()) return;
        connection.forward(new ConnectionManager.Event(app, RelayStore.appLabel(getPackageManager(), app),
                title, text, posted.getPostTime()));
    }

    private static String limit(CharSequence value, int length) {
        if (value == null) return "";
        return value.subSequence(0, Math.min(value.length(), length)).toString();
    }
}
