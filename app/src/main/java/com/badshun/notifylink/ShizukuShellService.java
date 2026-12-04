package com.badshun.notifylink;

import android.os.RemoteException;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Executes inside the Shizuku user service process, which runs with shell (ADB) or root identity.
 * The command table is fixed here so the app side can never inject arbitrary shell text.
 */
public final class ShizukuShellService extends IShizukuShell.Stub {
    static final int COMMAND_LISTENER = 1;
    static final int COMMAND_POST_NOTIFICATIONS = 2;
    static final int COMMAND_BATTERY_WHITELIST = 3;
    static final int COMMAND_STANDBY_BUCKET = 4;
    static final int COMMAND_QUERY_STANDBY = 5;
    static final int COMMAND_BACKGROUND_OPS = 6;

    private static final long TIMEOUT_SECONDS = 10;
    private static final String PACKAGE_PATTERN = "[A-Za-z0-9._]+";

    @Override
    public String run(int command, String packageName) throws RemoteException {
        if (packageName == null || !packageName.matches(PACKAGE_PATTERN)) {
            return "-1\ninvalid package name";
        }
        String shell;
        switch (command) {
            case COMMAND_LISTENER:
                shell = "cmd notification allow_listener " + packageName + "/"
                        + packageName + ".NotificationRelay";
                break;
            case COMMAND_POST_NOTIFICATIONS:
                shell = "pm grant " + packageName + " android.permission.POST_NOTIFICATIONS";
                break;
            case COMMAND_BATTERY_WHITELIST:
                shell = "dumpsys deviceidle whitelist +" + packageName;
                break;
            case COMMAND_STANDBY_BUCKET:
                shell = "am set-standby-bucket " + packageName + " active";
                break;
            case COMMAND_QUERY_STANDBY:
                // Read-only: the app side parses the numeric bucket from stdout.
                shell = "am get-standby-bucket " + packageName;
                break;
            case COMMAND_BACKGROUND_OPS:
                shell = "cmd appops set " + packageName + " RUN_ANY_IN_BACKGROUND allow";
                break;
            default:
                return "-1\nunknown command";
        }
        return execute(shell);
    }

    private static String execute(String command) {
        Process process = null;
        try {
            process = Runtime.getRuntime().exec(new String[]{"sh", "-c", command});
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ByteArrayOutputStream error = new ByteArrayOutputStream();
            Process running = process;
            Thread drain = new Thread(() -> copy(running.getErrorStream(), error), "notifylink-shell-err");
            drain.setDaemon(true);
            drain.start();
            copy(process.getInputStream(), output);
            boolean finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            drain.join(500);
            if (!finished) {
                process.destroy();
                return "-1\n" + read(output) + "\n" + read(error) + "\ntimeout";
            }
            return process.exitValue() + "\n" + read(output) + "\n" + read(error);
        } catch (Throwable error) {
            return "-1\n\n" + error;
        } finally {
            if (process != null) {
                try {
                    process.destroy();
                } catch (Throwable ignored) {
                    // Process already exited.
                }
            }
        }
    }

    private static void copy(InputStream input, ByteArrayOutputStream output) {
        try (InputStream stream = input) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = stream.read(buffer)) != -1) output.write(buffer, 0, count);
        } catch (Throwable ignored) {
            // Output is only diagnostic.
        }
    }

    private static String read(ByteArrayOutputStream output) {
        return output.toString(StandardCharsets.UTF_8).trim();
    }
}
