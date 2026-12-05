package com.badshun.notifylink;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * 「保持后台运行」的图文引导。
 *
 * <p>做成主界面里的一个页面而不是单独的 Activity：页内切换本来就没有转场，
 * 和设置页翻页的观感一致，也不必和各家 ROM 的默认推入动画较劲。
 *
 * <p>只写路径不做跳转。只有省电模式能由系统直接判断，其余几步系统没有公开接口可读，
 * 交给用户勾选并在本地记住。
 */
final class BackgroundGuidePage {

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final Activity host;
    private final Palette color;
    private final LinearLayout content;
    private final Runnable rebuild;
    private final SharedPreferences prefs;
    private String modelKey;

    BackgroundGuidePage(Activity host, Palette color, LinearLayout content, Runnable rebuild) {
        this.host = host;
        this.color = color;
        this.content = content;
        this.rebuild = rebuild;
        this.prefs = host.getSharedPreferences("bg_guide", Activity.MODE_PRIVATE);
        String saved = prefs.getString("model", Guides.AUTO);
        this.modelKey = (saved == null || saved.isEmpty())
                ? Guides.detect(Build.MANUFACTURER, Build.BRAND)
                : saved;
    }

    void fill() {
        margin(content, text("系统熄屏后可能清掉后台应用，转发会随之中断。按下面的路径设置一次即可，不需要开发者选项。",
                13, color.muted(), false), 4);

        modelRow();

        Guides.Model model = Guides.of(modelKey);
        margin(content, text(model.intro(), 13, color.muted(), false), 18);

        boolean saving = powerSaving();
        List<Guides.Step> steps = model.steps();
        for (int i = 0; i < steps.size(); i++) stepCard(steps.get(i), i, saving);

        margin(content, text("系统版本的文案可能略有差别。找不到对应开关时，可以在设置顶部的搜索框里搜关键词。",
                12, color.muted(), false), 18);
    }

    private void modelRow() {
        LinearLayout card = card(color.surface(), 14);
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        row.addView(text("你的手机", 14, color.text(), true), new LinearLayout.LayoutParams(0, WRAP, 1));
        row.addView(text(Guides.of(modelKey).label() + "  ›", 14, color.blueInk(), false));
        interactive(row, android.graphics.Color.TRANSPARENT, 12, this::chooseModel);
        card.addView(row);
        margin(content, card, 18);
    }

    private void chooseModel() {
        List<Guides.Model> models = Guides.all();
        String[] labels = new String[models.size()];
        int checked = models.size() - 1;
        for (int i = 0; i < models.size(); i++) {
            labels[i] = models.get(i).label();
            if (models.get(i).key().equals(modelKey)) checked = i;
        }
        new AlertDialog.Builder(host)
                .setTitle("选择手机品牌")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    modelKey = models.get(which).key();
                    prefs.edit().putString("model", modelKey).apply();
                    dialog.dismiss();
                    rebuild.run();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void stepCard(Guides.Step step, int index, boolean saving) {
        boolean detectable = index == 0;
        boolean done = detectable ? !saving : prefs.getBoolean(key(index), false);

        LinearLayout card = card(color.surface(), 14);

        LinearLayout head = horizontal();
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView number = text(String.valueOf(index + 1), 13, color.blueInk(), true);
        number.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(color.blue());
        number.setBackground(circle);
        head.addView(number, new LinearLayout.LayoutParams(dp(24), dp(24)));
        space(head, 10);
        head.addView(text(step.title(), 16, color.text(), true), new LinearLayout.LayoutParams(0, WRAP, 1));

        TextView state = text(stateText(detectable, done), 12,
                done ? color.greenInk() : color.amberInk(), false);
        head.addView(state);
        card.addView(head);

        margin(card, text(step.path(), 13, color.muted(), false), 8);

        if (detectable) {
            margin(card, text("这一项可以判断当前状态，其余几项需要你自己确认。", 12, color.muted(), false), 6);
        } else {
            CheckBox check = new CheckBox(host);
            check.setText("我已完成");
            check.setTextSize(13);
            check.setTextColor(color.muted());
            check.setChecked(done);
            check.setOnCheckedChangeListener((view, checked) -> {
                prefs.edit().putBoolean(key(index), checked).apply();
                state.setText(stateText(false, checked));
                state.setTextColor(checked ? color.greenInk() : color.amberInk());
            });
            margin(card, check, 4);
        }

        margin(content, card, 10);
    }

    private String stateText(boolean detectable, boolean done) {
        if (detectable) return done ? "已关闭" : "已开启";
        return done ? "已设置" : "未设置";
    }

    private String key(int index) {
        return "done." + modelKey + "." + index;
    }

    private boolean powerSaving() {
        PowerManager power = host.getSystemService(PowerManager.class);
        return power != null && power.isPowerSaveMode();
    }

    private LinearLayout card(int shade, int padding) {
        LinearLayout card = vertical();
        card.setBackground(round(shade, 17));
        int inset = dp(padding);
        card.setPadding(inset, inset, inset, inset);
        return card;
    }

    private void interactive(View view, int shade, int radius, Runnable onClick) {
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(color.dark() ? 0x26FFFFFF : 0x26000000),
                round(shade, radius), round(0xFFFFFFFF, radius)));
        view.setFocusable(true);
        view.setOnClickListener(clicked -> onClick.run());
    }

    private GradientDrawable round(int shade, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(shade);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private LinearLayout vertical() {
        LinearLayout view = new LinearLayout(host);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout horizontal() {
        return new LinearLayout(host);
    }

    private TextView text(String value, int size, int ink, boolean bold) {
        TextView view = new TextView(host);
        view.setText(value);
        view.setTextColor(ink);
        view.setTextSize(size);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private void margin(LinearLayout column, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.topMargin = dp(top);
        column.addView(child, params);
    }

    private void space(LinearLayout row, int width) {
        row.addView(new View(host), new LinearLayout.LayoutParams(dp(width), 1));
    }

    private int dp(int value) {
        return Math.round(value * host.getResources().getDisplayMetrics().density);
    }
}
