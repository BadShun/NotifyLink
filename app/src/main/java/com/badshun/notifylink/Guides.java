package com.badshun.notifylink;

import java.util.List;
import java.util.Locale;

/**
 * 「保持后台运行」的机型文案。
 *
 * <p>这里只写路径，不碰跳转：各家的设置页类名每个大版本都在改，硬跳很容易跳空，
 * 让用户照着文字自己找反而更稳。第一步固定是省电模式，可以直接由系统状态判断；
 * 其余几步系统没有公开接口可读，交给用户自己确认。
 */
final class Guides {

    /** 一个步骤：做什么 + 在系统里的路径。 */
    record Step(String title, String path) {}

    /** 一套机型文案。steps 的第 0 项固定是省电模式。 */
    record Model(String key, String label, String intro, List<Step> steps) {}

    /** 用户没选过机型时的占位。 */
    static final String AUTO = "";

    private static final String OTHER = "other";

    private static final Model XIAOMI = new Model("xiaomi", "小米 / Redmi / POCO",
            "小米在熄屏后会给后台应用限电。把省电策略设为「无限制」并允许自启动，转发才不会被掐断。",
            List.of(
                    new Step("关闭省电模式", "设置 › 电池 › 当前模式 › 关闭「省电模式」和「超级省电」"),
                    new Step("后台设为无限制", "设置 › 应用 › 应用管理 › NotifyLink › 省电策略 › 无限制"),
                    new Step("允许自启动", "设置 › 应用 › 权限 › 后台自动启动 › 打开 NotifyLink"),
                    new Step("后台加锁", "打开最近任务 › 长按 NotifyLink 卡片 › 点右上角的锁")));

    private static final Model HONOR = new Model("honor", "荣耀",
            "荣耀的「应用启动管理」默认会自动收紧后台，需要关掉自动管理，再手动放开三项。",
            List.of(
                    new Step("关闭省电模式", "设置 › 电池 › 关闭「省电模式」"),
                    new Step("关掉自动管理", "设置 › 应用 › 应用启动管理 › 关闭 NotifyLink 的「自动管理」"),
                    new Step("打开三项开关", "在弹出的窗口里打开「允许自启动」「允许关联启动」「允许后台活动」"),
                    new Step("后台加锁", "多任务界面把 NotifyLink 卡片下滑 › 右上角出现小锁")));

    private static final Model OPPO = new Model("oppo", "OPPO / realme / 一加",
            "ColorOS 的耗电管理会限制后台行为，后台行为和自启动要分别放开。",
            List.of(
                    new Step("关闭省电模式", "设置 › 电池 › 关闭「省电模式」"),
                    new Step("允许后台行为", "设置 › 电池 › 省电设置 › 应用耗电管理 › NotifyLink › 完全允许后台行为"),
                    new Step("允许自启动", "长按桌面图标 › 应用信息 › 打开「自启动」和「关联启动」"),
                    new Step("后台加锁", "多任务界面 › 把 NotifyLink 卡片下拉 › 点锁定")));

    private static final Model VIVO = new Model("vivo", "vivo / iQOO",
            "OriginOS 会限制后台高耗电应用，这一项最影响转发，其次是自启动。",
            List.of(
                    new Step("关闭省电模式", "设置 › 电池 › 关闭「省电模式」"),
                    new Step("允许后台高耗电", "设置 › 电池 › 后台耗电管理 › NotifyLink › 允许后台高耗电"),
                    new Step("允许自启动", "i管家 › 应用管理 › 权限管理 › 自启动 › 打开 NotifyLink"),
                    new Step("后台加锁", "卡片式后台 › 按住 NotifyLink 卡片下拉 › 加入白名单")));

    private static final Model OTHER_MODEL = new Model(OTHER, "其他安卓手机",
            "不同品牌的入口名字不一样，最快的方法是在设置顶部的搜索框里直接搜关键词。",
            List.of(
                    new Step("关闭省电模式", "设置 › 电池 › 关闭「省电模式」或「低电模式」"),
                    new Step("电池设为不限制", "设置 › 应用 › NotifyLink › 电池 › 选择「不受限制」"),
                    new Step("允许自启动", "在设置顶部搜索「自启动」「自动启动」或「后台启动」"),
                    new Step("后台加锁", "多任务界面长按 NotifyLink 卡片 › 加锁，部分机型没有这一项")));

    private Guides() {}

    /** 按厂商名猜一套文案，猜不到就落到通用那套。 */
    static String detect(String manufacturer, String brand) {
        String both = (manufacturer == null ? "" : manufacturer).toLowerCase(Locale.ROOT)
                + " " + (brand == null ? "" : brand).toLowerCase(Locale.ROOT);
        if (both.contains("xiaomi") || both.contains("redmi") || both.contains("poco")) return "xiaomi";
        if (both.contains("honor") || both.contains("hihonor")) return "honor";
        if (both.contains("oppo") || both.contains("realme") || both.contains("oneplus")) return "oppo";
        if (both.contains("vivo") || both.contains("iqoo")) return "vivo";
        return OTHER;
    }

    static Model of(String key) {
        if (key == null || key.isEmpty()) return OTHER_MODEL;
        return switch (key) {
            case "xiaomi" -> XIAOMI;
            case "honor" -> HONOR;
            case "oppo" -> OPPO;
            case "vivo" -> VIVO;
            default -> OTHER_MODEL;
        };
    }

    /** 选择器里按这个顺序排。 */
    static List<Model> all() {
        return List.of(XIAOMI, HONOR, OPPO, VIVO, OTHER_MODEL);
    }
}
