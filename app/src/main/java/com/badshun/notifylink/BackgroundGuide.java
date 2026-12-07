package com.badshun.notifylink;

import android.os.Build;

import java.util.Locale;

enum BackgroundGuide {
    VIVO("vivo / iQOO",
            "设置 → 电池 → 后台耗电管理 → NotifyLink",
            "选择「允许后台耗电」，部分版本显示为「允许后台高耗电」。找不到时，在设置中搜索「后台耗电管理」。",
            "按住卡片下滑，或点应用名称旁的小三角后选「锁定」。"),
    XIAOMI("小米 / Redmi / POCO",
            "设置 → 电池 → 应用省电 → NotifyLink",
            "将省电策略改为「无限制」。找不到时，在 NotifyLink 的应用信息中查找「省电策略」或「电池」。",
            "长按卡片并点小锁。也可在「手机管家 → 设置 → 优化加速 → 锁定应用」中查找。"),
    OPPO("OPPO / 一加 / realme",
            "设置 → 电池 → 应用耗电管理 → NotifyLink",
            "打开「允许后台活动」。找不到时，在 NotifyLink 的应用信息中查找「耗电管理」或「电池用量」。",
            "打开卡片菜单并点「锁定」。部分机型下拉卡片即可加锁。"),
    HUAWEI("华为",
            "设置 → 搜索「应用启动管理」→ NotifyLink",
            "关闭自动管理，在手动管理中开启「允许后台活动」。还可以在手机设置中搜索「电池优化」，为 NotifyLink 选择「不允许」优化。",
            "按住 NotifyLink 卡片，向下滑动一次。"),
    HONOR("荣耀",
            "设置 → 搜索「应用启动管理」→ NotifyLink",
            "关闭自动管理，在手动管理中开启「允许后台活动」。还可以在手机设置中搜索「电池优化」，为 NotifyLink 选择「不允许」优化。",
            "按住 NotifyLink 卡片，向下滑动一次。"),
    SAMSUNG("三星 Galaxy",
            "设置 → 电池 → 后台使用限制 → 从不自动休眠的应用程序",
            "把 NotifyLink 加入从不休眠列表。也可以在应用信息的电池设置中选择「无限制」。",
            "点卡片上方的应用图标，在菜单里选择「保持打开」。"),
    ANDROID("Pixel / 其他 Android",
            "设置 → 应用 → NotifyLink → 应用电池用量",
            "开启「允许后台使用」，点该项进入并选择「无限制」。找不到时，在设置中搜索「电池优化」，为 NotifyLink 选择「不优化」。",
            "打开卡片的菜单，查找「锁定」或「保持打开」。");

    final String label;
    final String powerPath;
    final String powerInstruction;
    final String lockInstruction;

    BackgroundGuide(String label, String powerPath, String powerInstruction, String lockInstruction) {
        this.label = label;
        this.powerPath = powerPath;
        this.powerInstruction = powerInstruction;
        this.lockInstruction = lockInstruction;
    }

    boolean hasVendorLock() {
        return this != ANDROID;
    }

    static BackgroundGuide detect() {
        String device = (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(Locale.ROOT);
        if (device.contains("vivo") || device.contains("iqoo")) return VIVO;
        if (device.contains("xiaomi") || device.contains("redmi") || device.contains("poco")) return XIAOMI;
        if (device.contains("oppo") || device.contains("oneplus") || device.contains("realme")) return OPPO;
        if (device.contains("honor")) return HONOR;
        if (device.contains("huawei")) return HUAWEI;
        if (device.contains("samsung")) return SAMSUNG;
        return ANDROID;
    }
}
