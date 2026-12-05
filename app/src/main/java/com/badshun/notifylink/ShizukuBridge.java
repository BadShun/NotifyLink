package com.badshun.notifylink;

import android.Manifest;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

import rikka.shizuku.Shizuku;

/**
 * Optional Shizuku integration.
 *
 * <p>Commands are executed by {@link ShizukuShellService} in the Shizuku user service, so this
 * class never builds shell text. Every step is verified through a public framework API instead of
 * trusting the exit code alone.</p>
 */
final class ShizukuBridge {
    static final int PERMISSION_REQUEST = 4001;

    private static final String TAG = "NotifyLinkShizuku";
    private static final String PACKAGE_PATTERN = "[A-Za-z0-9._]+";

    private ShizukuBridge() {}

    static boolean available() {
        try {
            return Shizuku.pingBinder() && !Shizuku.isPreV11();
        } catch (Throwable error) {
            return false;
        }
    }

    static boolean permitted() {
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable error) {
            return false;
        }
    }

    static void requestPermission() {
        try {
            Shizuku.requestPermission(PERMISSION_REQUEST);
        } catch (Throwable error) {
            Log.w(TAG, "无法请求 Shizuku 权限", error);
        }
    }

    static boolean listenerGranted(Context context) {
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            return manager != null && manager.isNotificationListenerAccessGranted(listener(context));
        } catch (Throwable error) {
            return false;
        }
    }

    /**
     * Runs the full optional setup through the bound user service and verifies each step.
     */
    static Report grantAll(Context context, IShizukuShell shell) {
        Context app = context.getApplicationContext();
        String packageName = app.getPackageName();
        List<String> issues = new ArrayList<>();

        boolean listener = run(shell, ShizukuShellService.COMMAND_LISTENER, packageName)
                && listenerGranted(app);
        if (!listener) issues.add("通知使用权");

        if (Build.VERSION.SDK_INT >= 33
                && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            run(shell, ShizukuShellService.COMMAND_POST_NOTIFICATIONS, packageName);
            if (app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                issues.add("通知权限");
            }
        }

        PowerManager power = app.getSystemService(PowerManager.class);
        if (power != null && !power.isIgnoringBatteryOptimizations(packageName)) {
            run(shell, ShizukuShellService.COMMAND_BATTERY_WHITELIST, packageName);
            if (!power.isIgnoringBatteryOptimizations(packageName)) {
                issues.add("电池优化白名单");
            }
        }

        if (!run(shell, ShizukuShellService.COMMAND_STANDBY_BUCKET, packageName)) {
            issues.add("待机分组");
        }

        // Best effort: some builds reject this app-op for non-system apps and there is no
        // public API to read it back, so it never counts as a failure.
        run(shell, ShizukuShellService.COMMAND_BACKGROUND_OPS, packageName);

        return new Report(listener, issues);
    }

    /**
     * Reads the current state of every optional setup step. Only the stand-by bucket needs the
     * user service; the other three come from plain framework APIs and work without Shizuku.
     */
    static Status inspect(Context context, IShizukuShell shell) {
        Context app = context.getApplicationContext();
        String packageName = app.getPackageName();
        boolean notifications = Build.VERSION.SDK_INT < 33
                || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
        PowerManager power = app.getSystemService(PowerManager.class);
        boolean battery = power != null && power.isIgnoringBatteryOptimizations(packageName);
        Boolean standby = null;
        if (shell != null) {
            Integer bucket = query(shell, ShizukuShellService.COMMAND_QUERY_STANDBY, packageName);
            if (bucket != null) standby = bucket <= 10;
        }
        return new Status(listenerGranted(app), notifications, battery, standby);
    }

    /**
     * Parses the numeric stdout of a read-only command. Returns null when the command failed or
     * produced something unexpected, so the caller can fall back to "unknown".
     */
    private static Integer query(IShizukuShell shell, int command, String packageName) {
        if (!packageName.matches(PACKAGE_PATTERN)) return null;
        try {
            String result = shell.run(command, packageName);
            if (result == null) return null;
            String[] lines = result.split("\n");
            if (lines.length < 2 || !"0".equals(lines[0].trim())) return null;
            String digits = lines[1].replaceAll("[^0-9]", "");
            return digits.isEmpty() ? null : Integer.parseInt(digits);
        } catch (Throwable error) {
            Log.w(TAG, "Shizuku 查询失败: " + command, error);
            return null;
        }
    }

    private static boolean run(IShizukuShell shell, int command, String packageName) {
        if (!packageName.matches(PACKAGE_PATTERN)) return false;
        try {
            String result = shell.run(command, packageName);
            if (result == null) return false;
            int line = result.indexOf('\n');
            String code = (line >= 0 ? result.substring(0, line) : result).trim();
            return Integer.parseInt(code) == 0;
        } catch (Throwable error) {
            Log.w(TAG, "Shizuku 命令执行失败: " + command, error);
            return false;
        }
    }

    static ComponentName listener(Context context) {
        return new ComponentName(context, NotificationRelay.class);
    }

    static Shizuku.UserServiceArgs userServiceArgs(Context context) {
        return new Shizuku.UserServiceArgs(
                new ComponentName(context.getPackageName(), ShizukuShellService.class.getName()))
                .daemon(false)
                .processNameSuffix("shell")
                .debuggable(false)
                .version(1);
    }

    /** Snapshot of the optional setup steps, used by the settings page checklist. */
    static final class Status {
        final boolean listener;
        final boolean notifications;
        final boolean battery;
        /** null when the stand-by bucket could not be read (no Shizuku permission). */
        final Boolean standby;

        Status(boolean listener, boolean notifications, boolean battery, Boolean standby) {
            this.listener = listener;
            this.notifications = notifications;
            this.battery = battery;
            this.standby = standby;
        }

        boolean ready() {
            return listener && notifications && battery && Boolean.TRUE.equals(standby);
        }
    }

    static final class Report {
        private final boolean listener;
        private final List<String> issues;

        Report(boolean listener, List<String> issues) {
            this.listener = listener;
            this.issues = List.copyOf(issues);
        }

        boolean listener() {
            return listener;
        }

        String summary() {
            if (!listener) {
                return "通知使用权未授予。请确认 Shizuku 正在运行，并在 Shizuku 中允许 NotifyLink。";
            }
            if (issues.isEmpty()) {
                return "Shizuku 配置完成：通知使用权已授予，通知权限和后台保活已检查。";
            }
            return "通知使用权已授予；以下项未完成：" + String.join("、", issues)
                    + "。可稍后重试或手动设置。";
        }
    }
}
