package com.badshun.notifylink;

/**
 * Runs a fixed command in the Shizuku user service (shell or root identity).
 * Callers only pass a command id and a package name, never raw shell text.
 */
interface IShizukuShell {
    String run(int command, String packageName);
}
