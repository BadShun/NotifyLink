package com.badshun.notifylink;

import static com.badshun.notifylink.LineIcon.Mark.*;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.text.Collator;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.stream.Collectors;

public final class MainActivity extends Activity {
    private enum Page { HOME, APPS, LOGS, CONNECT, SETTINGS, BACKGROUND, BACKGROUND_POWER, BACKGROUND_LOCK }
    private enum LogFilter { ALL, SENT, FAILED }
    private record ListedApp(String name, String packageName, String sourcePath, ResolveInfo launcher) {}

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int CONTENT_WIDTH = 560;
    private static final DateTimeFormatter LOG_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private final Runnable observer = this::refresh;
    private final ExecutorService discovery = Executors.newSingleThreadExecutor();
    private final ExecutorService appQueries = Executors.newSingleThreadExecutor();
    private ConnectionManager connection;
    private Palette color;
    private Page page = Page.HOME;
    private Page beforeSettings = Page.HOME;
    private Page beforeBackground = Page.HOME;
    private BackgroundProtection backgroundProtection;
    private BackgroundGuide detectedGuide;
    private BackgroundGuide backgroundGuide;
    private LogFilter logFilter = LogFilter.ALL;
    private LinearLayout root;
    private LinearLayout content;
    private LinearLayout navigation;
    private ScrollView scroll;
    private boolean stacked;
    private boolean expanded;
    private ConnectionManager.State drawnState;
    private RelayStore.Counts drawnCounts;
    private boolean drawnListening;
    private boolean drawnAuthorized;
    private boolean drawnPaused;
    private EditText ipInput;
    private EditText portInput;
    private EditText codeInput;
    private CheckBox rememberInput;
    private LinearLayout peers;
    private Dialog connectionDialog;
    private ConnectionManager.State presentedConnection;
    private TextView networkStatus;
    private Button scanButton;
    private String ip = "";
    private String port = "8765";
    private String code = "";
    private String selectedPeer = "";
    private boolean remember = true;
    private boolean connectingOnPage;
    private int scanRequest;
    private Object backCallback;
    private String query = "";
    private ListView appList;
    private AppAdapter appAdapter;
    private TextView appSummary;
    private AppIconLoader appIcons;
    private List<ListedApp> apps = List.of();
    private boolean appsLoaded;
    private boolean queryingApps;
    private boolean started;
    private boolean resumed;
    private int restoreAppPosition = -1;
    private int restoreAppTop;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        connection = ConnectionManager.get(this);
        if (!connection.store.backgroundSetupCompleted() && !connection.store.initialBackgroundSetupPending()
                && isFirstInstall()) {
            connection.store.requestInitialBackgroundSetup();
        }
        color = Palette.current(getResources().getConfiguration());
        backgroundProtection = BackgroundProtection.read(this);
        detectedGuide = BackgroundGuide.detect();
        backgroundGuide = detectedGuide;
        String guideOverride = connection.store.backgroundGuideOverride();
        for (BackgroundGuide guide : BackgroundGuide.values()) {
            if (guide.name().equals(guideOverride)) backgroundGuide = guide;
        }
        appIcons = new AppIconLoader(getPackageManager(), () -> {
            if (appList != null) appList.invalidate();
        });
        if (state != null) {
            page = Page.valueOf(state.getString("page", Page.HOME.name()));
            beforeSettings = Page.valueOf(state.getString("beforeSettings", Page.HOME.name()));
            beforeBackground = Page.valueOf(state.getString("beforeBackground", Page.HOME.name()));
            query = state.getString("query", "");
            restoreAppPosition = state.getInt("appPosition", -1);
            restoreAppTop = state.getInt("appTop", 0);
            logFilter = LogFilter.valueOf(state.getString("filter", LogFilter.ALL.name()));
            ip = state.getString("ip", "");
            port = state.getString("port", "8765");
            remember = state.getBoolean("remember", true);
            connectingOnPage = state.getBoolean("connecting", false);
            Object draft = getLastNonConfigurationInstance();
            if (draft instanceof String retained) code = retained;
        }
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(0);
        getWindow().setNavigationBarColor(0);
        getWindow().setNavigationBarContrastEnforced(false);
        render();
        WindowInsetsController bars = getWindow().getInsetsController();
        int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        if (bars != null) bars.setSystemBarsAppearance(color.dark() ? 0 : lightBars, lightBars);
        if (state != null && scroll != null) {
            int y = state.getInt("scroll");
            ScrollView initial = scroll;
            initial.post(() -> initial.scrollTo(0, y));
        }
        if (state == null) openPairingLink(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        openPairingLink(intent);
    }

    @Override public Object onRetainNonConfigurationInstance() {
        captureForm();
        return code;
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        captureForm();
        super.onSaveInstanceState(state);
        state.putString("page", page.name());
        state.putString("beforeSettings", beforeSettings.name());
        state.putString("beforeBackground", beforeBackground.name());
        state.putString("query", query);
        state.putString("filter", logFilter.name());
        state.putString("ip", ip);
        state.putString("port", port);
        state.putBoolean("remember", remember);
        state.putBoolean("connecting", connectingOnPage);
        if (scroll != null) state.putInt("scroll", scroll.getScrollY());
        if (appList != null && appList.getChildCount() > 0) {
            state.putInt("appPosition", appList.getFirstVisiblePosition());
            state.putInt("appTop", appList.getChildAt(0).getTop() - appList.getPaddingTop());
        }
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        connection.observe(observer);
        if (page == Page.APPS) {
            loadApps();
            appList.invalidate();
        }
        refresh();
    }

    @Override protected void onStop() {
        started = false;
        appIcons.setVisible(List.of());
        connection.removeObserver(observer);
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        var previous = backgroundProtection;
        backgroundProtection = BackgroundProtection.read(this);
        if (page == Page.SETTINGS) updateBody(this::settingsPage);
        else if (backgroundProtection != previous) {
            if (page == Page.HOME) updateBody(this::home);
            else if (page == Page.BACKGROUND) updateBody(this::backgroundPage);
            else if (page == Page.BACKGROUND_POWER) updateBody(this::backgroundPowerPage);
        }
        connection.recoverListener();
        connection.checkConnectionNow();
        refresh();
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override protected void onDestroy() {
        dismissConnectionDialog();
        discovery.shutdownNow();
        appQueries.shutdownNow();
        appIcons.close();
        super.onDestroy();
    }

    @SuppressLint("GestureBackNavigation") // Fallback for Android 11 and 12.
    @Override public void onBackPressed() {
        if (page == Page.HOME) super.onBackPressed();
        else navigateBack();
    }

    private void navigateBack() {
        open(switch (page) {
            case SETTINGS -> beforeSettings;
            case BACKGROUND -> beforeBackground;
            case BACKGROUND_POWER, BACKGROUND_LOCK -> Page.BACKGROUND;
            default -> Page.HOME;
        });
    }

    @android.annotation.TargetApi(33)
    private void updateBackCallback() {
        if (page == Page.HOME && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                    (android.window.OnBackInvokedCallback) backCallback);
            backCallback = null;
        } else if (page != Page.HOME && backCallback == null) {
            android.window.OnBackInvokedCallback callback = this::navigateBack;
            backCallback = callback;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
        }
    }

    private void open(Page next) {
        if (page == next) return;
        hideKeyboard();
        if (next == Page.SETTINGS && page != Page.BACKGROUND) beforeSettings = page;
        if (next == Page.BACKGROUND && page != Page.BACKGROUND_POWER && page != Page.BACKGROUND_LOCK) {
            beforeBackground = page;
        }
        if (page == Page.APPS) appIcons.setVisible(List.of());
        if (page == Page.CONNECT) {
            scanRequest++;
            captureForm();
            dismissConnectionDialog();
        }
        page = next;
        render();
    }

    private void render() {
        var config = getResources().getConfiguration();
        stacked = config.screenWidthDp < 340 || config.fontScale >= 1.35f;
        expanded = config.screenHeightDp >= 730 && config.fontScale < 1.2f;
        root = vertical();
        root.setBackgroundColor(color.bg());
        root.setFocusableInTouchMode(true);
        navigation = null;
        appList = null;
        appAdapter = null;
        scroll = null;
        content = null;
        ipInput = null;
        codeInput = null;
        setContentView(root);
        if (android.os.Build.VERSION.SDK_INT >= 33) updateBackCallback();
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            var safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            var ime = insets.getInsets(WindowInsets.Type.ime());
            int bottom = Math.max(safe.bottom, ime.bottom);
            root.setPadding(safe.left, safe.top, safe.right, bottom);
            boolean keyboard = insets.isVisible(WindowInsets.Type.ime());
            if (navigation != null) navigation.setVisibility(keyboard ? View.GONE : View.VISIBLE);
            return insets;
        });
        root.requestApplyInsets();

        switch (page) {
            case HOME -> header("NotifyLink", "手机通知同步到电脑", false, "设置", () -> open(Page.SETTINGS));
            case APPS -> header("应用过滤", "选择要转发通知的应用", false, "设置", () -> open(Page.SETTINGS));
            case LOGS -> header("转发日志", null, false, "清空", this::confirmClear);
            case CONNECT -> header("连接设备", null, true, null, null);
            case SETTINGS -> header("设置", null, true, null, null);
            case BACKGROUND -> header("后台连接保护", null, true, null, null);
            case BACKGROUND_POWER -> header("允许后台耗电", null, true, null, null);
            case BACKGROUND_LOCK -> header("锁定最近任务", null, true, null, null);
        }

        if (page == Page.APPS) {
            appPage();
            bottomNavigation();
            return;
        }

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        content = vertical();
        content.setPadding(dp(20), dp(6), dp(20), dp(16));
        scroll.addView(centered(content));
        switch (page) {
            case HOME -> home();
            case CONNECT -> connectPage();
            case LOGS -> logPage();
            case SETTINGS -> settingsPage();
            case BACKGROUND -> backgroundPage();
            case BACKGROUND_POWER -> backgroundPowerPage();
            case BACKGROUND_LOCK -> backgroundLockPage();
        }
        if (page == Page.HOME || page == Page.LOGS) bottomNavigation();
    }

    private void refresh() {
        if (resumed) connection.startBackgroundRelay();
        if (page == Page.CONNECT) {
            updateFeedback();
        } else if (page == Page.HOME && (!connection.state().equals(drawnState)
                || !connection.store.counts().equals(drawnCounts) || drawnListening != connection.listening()
                || drawnAuthorized != authorized() || drawnPaused != connection.store.forwardingPaused())) {
            updateBody(this::home);
        } else if (page == Page.LOGS && !connection.store.counts().equals(drawnCounts)) {
            updateBody(this::logPage);
        }
    }

    private void updateBody(Runnable populate) {
        ScrollView current = scroll;
        int y = current.getScrollY();
        content.removeAllViews();
        populate.run();
        current.post(() -> current.scrollTo(0, y));
    }

    private void header(String title, String subtitle, boolean back, String action, Runnable onAction) {
        LinearLayout bar = horizontal();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(dp(68));
        bar.setPadding(dp(back ? 12 : 20), dp(10), dp(15), dp(9));
        if (back) {
            bar.addView(iconButton(BACK, "返回", this::navigateBack));
            space(bar, 4);
        }
        LinearLayout names = vertical();
        names.addView(text(title, page == Page.HOME ? 27 : 24, color.text(), true));
        if (subtitle != null) {
            margin(names, text(subtitle, 13, color.muted(), false), 3);
        }
        bar.addView(names, new LinearLayout.LayoutParams(0, WRAP, 1));
        if ("设置".equals(action)) bar.addView(iconButton(GEAR, action, onAction));
        else if (action != null) {
            space(bar, 8);
            bar.addView(button(action, false, onAction), new LinearLayout.LayoutParams(WRAP, WRAP));
        }
        root.addView(centered(bar));
    }

    private void bottomNavigation() {
        navigation = vertical();
        navigation.setBackgroundColor(color.surface());
        View top = new View(this);
        top.setBackgroundColor(color.outline());
        navigation.addView(top, new LinearLayout.LayoutParams(MATCH, dp(1)));
        LinearLayout bar = horizontal();
        bar.setPadding(dp(8), dp(3), dp(8), dp(4));
        addTab(bar, Page.HOME, HOME, "连接");
        addTab(bar, Page.APPS, APPS, "应用");
        addTab(bar, Page.LOGS, LOG, "日志");
        navigation.addView(centered(bar));
        root.addView(navigation);
    }

    private void addTab(LinearLayout bar, Page target, LineIcon.Mark mark, String label) {
        boolean selected = page == target;
        LinearLayout item = vertical();
        item.setGravity(Gravity.CENTER);
        item.setMinimumHeight(dp(56));
        item.setPadding(dp(4), dp(4), dp(4), dp(4));
        item.setSelected(selected);
        item.setContentDescription(label);
        interactive(item, android.graphics.Color.TRANSPARENT, 20, () -> open(target));
        FrameLayout pill = new FrameLayout(this);
        if (selected) pill.setBackground(round(color.blue(), 20));
        pill.addView(icon(mark, selected ? color.blueInk() : color.muted()), frame(21, 21));
        item.addView(pill, new LinearLayout.LayoutParams(dp(57), dp(27)));
        TextView caption = text(label, 12, selected ? color.blueInk() : color.muted(), selected);
        caption.setGravity(Gravity.CENTER);
        margin(item, caption, 2);
        caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        bar.addView(item, new LinearLayout.LayoutParams(0, WRAP, 1));
    }

    private void home() {
        drawnState = connection.state();
        drawnCounts = connection.store.counts();
        drawnListening = connection.listening();
        drawnAuthorized = authorized();
        drawnPaused = connection.store.forwardingPaused();
        setupNotices(drawnAuthorized);
        var device = drawnState.device();
        switch (drawnState.status()) {
            case CONNECTED -> {
                hero("已连接电脑", device.label(), "电脑已确认连接", MONITOR,
                        color.green(), color.greenInk(), null, null);
                section(content, "设备连接");
                LinearLayout card = card(color.surface(), 16);
                LinearLayout address = horizontal();
                address.addView(fieldValue("目标 IP 地址", device.ip()), new LinearLayout.LayoutParams(0, WRAP, 2));
                address.addView(fieldValue("端口", Integer.toString(device.port())), new LinearLayout.LayoutParams(0, WRAP, 1));
                card.addView(address);
                actions(card, button("修改连接", false, this::startConnect),
                        button("断开连接", true, () -> connection.disconnect(false)));
                content.addView(card);
            }
            case OFFLINE -> {
                hero("设备已离线", device.label(), drawnState.detail(), MONITOR,
                        color.amber(), color.amberInk(), null, null);
                section(content, "上次连接设备");
                LinearLayout card = card(color.surface(), 16);
                card.addView(text(device.address(), 17, color.text(), true));
                actions(card, button("更换设备", false, this::startConnect),
                        button("立即重连", true, () -> connection.connect(device)));
                content.addView(card);
            }
            case CONNECTING -> hero("正在连接", device.address(), null, WIFI, color.blue(), color.blueInk(),
                    "取消连接", () -> connection.disconnect(false));
            default -> {
                hero("未连接设备", "连接电脑后即可转发手机通知",
                        drawnState.detail(), LINK, color.blue(), color.blueInk(), "连接设备", this::startConnect);
                if (drawnState.status() == ConnectionManager.Status.IDLE && device != null) {
                    margin(content, button("重新连接 " + device.label(), false,
                            () -> connection.connect(device)), 8);
                }
            }
        }

        section(content, "服务状态");
        LinearLayout services = card(color.surface(), 14);
        if (drawnAuthorized) {
            String listenerLabel = drawnListening ? "运行中" : "等待启动，点按重试";
            services.addView(statusRow("通知监听服务", listenerLabel,
                    drawnListening ? color.greenInk() : color.amberInk(), () -> {
                        if (!connection.listening() && authorized()) connection.recoverListener();
                        else openNotificationAccess();
                    }));
            divider(services, 8);
        }
        boolean online = drawnState.status() == ConnectionManager.Status.CONNECTED;
        boolean enabled = !connection.store.apps().isEmpty();
        String forwardLabel = drawnPaused ? "已暂停" : !online ? "等待连接"
                : !drawnListening ? (drawnAuthorized ? "等待监听服务" : "等待授权")
                : !enabled ? "等待选择应用" : "运行中";
        services.addView(statusRow("消息转发服务", forwardLabel,
                online && drawnListening && enabled && !drawnPaused ? color.greenInk() : color.muted(),
                () -> open(drawnPaused ? Page.SETTINGS : Page.APPS)));
        if (online) {
            divider(services, 8);
            margin(services, toggle("后台自动重连", connection.store.auto(), connection::auto), 4);
        }
        content.addView(services);

        section(content, "今日转发");
        LinearLayout stats = horizontal();
        stats.addView(stat(drawnCounts.sent(), "成功转发", color.greenInk()), new LinearLayout.LayoutParams(0, WRAP, 1));
        space(stats, 10);
        stats.addView(stat(drawnCounts.failed(), "转发失败", color.redInk()), new LinearLayout.LayoutParams(0, WRAP, 1));
        content.addView(stats);
    }

    @SuppressWarnings("deprecation") // The int flags overload also supports Android 11 and 12.
    private boolean isFirstInstall() {
        try {
            var installed = getPackageManager().getPackageInfo(getPackageName(), 0);
            return installed.firstInstallTime > 0 && installed.firstInstallTime == installed.lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private boolean needsBackgroundSetupNotice() {
        return !connection.store.backgroundSetupCompleted()
                && (backgroundProtection == BackgroundProtection.RESTRICTED || connection.store.initialBackgroundSetupPending());
    }

    private void setupNotices(boolean listenerAuthorized) {
        boolean backgroundNotice = needsBackgroundSetupNotice();
        if (listenerAuthorized && !backgroundNotice) return;

        LinearLayout notices = vertical();
        if (!listenerAuthorized) {
            notices.addView(setupNotice(ALERT, "通知监听服务未授权",
                    "授予通知使用权后，NotifyLink 才能读取并转发手机通知。",
                    color.red(), color.redInk(), "去授权", this::openNotificationAccess));
        }
        if (backgroundNotice) {
            boolean restricted = backgroundProtection == BackgroundProtection.RESTRICTED;
            String title = restricted ? "后台运行受限" : "设置后台连接保护";
            String detail = restricted ? "Android 已限制 NotifyLink 的后台活动，熄屏后可能断开电脑连接。"
                    : "请按引导设置后台耗电和最近任务锁，降低熄屏后断连的风险。";
            margin(notices, setupNotice(restricted ? ALERT : BATTERY, title, detail,
                    color.amber(), color.amberInk(), "去设置", () -> open(Page.BACKGROUND)),
                    listenerAuthorized ? 0 : 10);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.bottomMargin = dp(12);
        content.addView(notices, params);
    }

    private LinearLayout setupNotice(LineIcon.Mark mark, String title, String detail, int shade, int ink,
                                     String action, Runnable onAction) {
        LinearLayout notice = card(shade, 14);
        GradientDrawable frame = round(shade, 17);
        frame.setStroke(dp(1), (ink & 0x00FFFFFF) | 0x66000000);
        notice.setBackground(frame);

        LinearLayout heading = horizontal();
        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(round(ink, 10));
        badge.addView(icon(mark, shade), frame(22, 22));
        heading.addView(badge, new LinearLayout.LayoutParams(dp(36), dp(36)));
        space(heading, 10);
        LinearLayout labels = vertical();
        TextView name = text(title, 17, ink, true);
        name.setAccessibilityHeading(true);
        labels.addView(name);
        margin(labels, text(detail, 14, ink, false), 4);
        heading.addView(labels, new LinearLayout.LayoutParams(0, WRAP, 1));
        notice.addView(heading);

        LinearLayout.LayoutParams actionSize = new LinearLayout.LayoutParams(WRAP, WRAP);
        actionSize.gravity = Gravity.END;
        actionSize.topMargin = dp(8);
        notice.addView(button(action, ink, shade, onAction), actionSize);
        return notice;
    }

    private void hero(String title, String subtitle, String detail, LineIcon.Mark mark, int background, int ink,
                      String caption, Runnable onTap) {
        LinearLayout hero = card(background, 24);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        int vertical = dp(expanded ? 23 : 16);
        hero.setPadding(dp(16), vertical, dp(16), vertical);
        FrameLayout symbol = new FrameLayout(this);
        symbol.setBackground(round(color.surface(), 28));
        symbol.addView(icon(mark, ink), frame(27, 27));
        hero.addView(symbol, new LinearLayout.LayoutParams(dp(54), dp(54)));
        margin(hero, centeredText(title, 22, ink, true), 10);
        if (subtitle != null && !subtitle.isBlank()) margin(hero, centeredText(subtitle, 13, color.muted(), false), 3);
        if (detail != null && !detail.isBlank()) margin(hero, centeredText(detail, 12, ink, false), 4);
        if (caption != null) {
            Button action = button(caption, true, onTap);
            if (mark == LINK) {
                // Keep the action a single accessible button at all font sizes.
                action.setText("＋  " + caption);
                action.setContentDescription(caption);
            }
            margin(hero, action, 14);
        }
        content.addView(hero);
    }

    private void openPairingLink(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) return;
        Uri link = intent.getData();
        if (link == null || !"notifylink".equals(link.getScheme()) || !"pair".equals(link.getHost())) return;

        ConnectionManager.Device device;
        try {
            if (!"pair".equals(link.getEncodedAuthority()) || !"".equals(link.getEncodedPath())
                    || link.getFragment() != null) throw new IllegalArgumentException();
            String address = pairingParameter(link, "ip");
            Lan.ipv4(address);
            int number = parsePort(pairingParameter(link, "port"));
            String normalized = ConnectionManager.normalizeCode(pairingParameter(link, "code"));
            if (!ConnectionManager.validCode(normalized)) throw new IllegalArgumentException();
            device = new ConnectionManager.Device(address, number, normalized, "", true);
        } catch (IllegalArgumentException e) {
            Toast.makeText(this, "配对链接无效，请重新扫描电脑端二维码", Toast.LENGTH_LONG).show();
            return;
        }

        var current = connection.state();
        var active = current.device();
        boolean sameConnection = (current.status() == ConnectionManager.Status.CONNECTING
                || current.status() == ConnectionManager.Status.CONNECTED) && active != null
                && device.ip().equals(active.ip()) && device.port() == active.port()
                && device.code().equals(active.code());
        ip = device.ip();
        port = Integer.toString(device.port());
        code = device.code();
        selectedPeer = sameConnection ? active.name() : "";
        remember = sameConnection ? active.remember() : device.remember();
        if (page == Page.CONNECT) {
            ipInput.setText(ip);
            portInput.setText(port);
            codeInput.setText(code);
            ipInput.setError(null);
            portInput.setError(null);
            codeInput.setError(null);
            rememberInput.setChecked(remember);
        } else {
            open(Page.CONNECT);
        }
        if (sameConnection) showConnectionFeedback();
        else connect(device);
    }

    private static String pairingParameter(Uri link, String name) {
        List<String> values = link.getQueryParameters(name);
        if (values.size() != 1) throw new IllegalArgumentException();
        return values.get(0);
    }

    private void startConnect() {
        var current = connection.state().device();
        ip = current == null ? "" : current.ip();
        port = current == null ? "8765" : Integer.toString(current.port());
        code = current == null ? "" : current.code();
        selectedPeer = current == null ? "" : current.name();
        remember = current == null || current.remember();
        connectingOnPage = false;
        open(Page.CONNECT);
    }

    private void connectPage() {
        LinearLayout intro = vertical();
        intro.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout art = new FrameLayout(this);
        art.setBackground(round(color.blue(), 26));
        art.addView(icon(LINK, color.blueInk()), frame(46, 46));
        intro.addView(art, new LinearLayout.LayoutParams(dp(73), dp(65)));
        margin(intro, centeredText("通过局域网连接电脑", 19, color.text(), true), 9);
        margin(intro, centeredText("请将手机和电脑连接到同一 Wi‑Fi 网络", 13, color.muted(), false), 4);
        content.addView(intro);

        LinearLayout network = card(color.green(), 15);
        networkStatus = text(wifiStatus(), 13, color.greenInk(), true);
        network.addView(networkStatus);
        margin(content, network, 14);

        LinearLayout heading = horizontal();
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(text("附近设备", 16, color.text(), true), new LinearLayout.LayoutParams(0, WRAP, 1));
        space(heading, 8);
        scanButton = button("重新扫描", false, this::scan);
        heading.addView(scanButton, new LinearLayout.LayoutParams(WRAP, WRAP));
        margin(content, heading, 12);
        peers = card(color.surface(), 14);
        margin(content, peers, 5);

        section(content, "手动连接");
        LinearLayout form = card(color.surface(), 16);
        LinearLayout inputs = stacked ? vertical() : horizontal();
        ipInput = field("电脑 IPv4 地址", "192.168.1.100", ip,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        portInput = field("端口", "8765", port, InputType.TYPE_CLASS_NUMBER);
        LinearLayout ipField = labeled("电脑 IPv4 地址", ipInput);
        LinearLayout portField = labeled("端口", portInput);
        if (stacked) {
            inputs.addView(ipField);
            margin(inputs, portField, 10);
        } else {
            inputs.addView(ipField, new LinearLayout.LayoutParams(0, WRAP, 2));
            space(inputs, 10);
            inputs.addView(portField, new LinearLayout.LayoutParams(0, WRAP, 1));
        }
        form.addView(inputs);
        codeInput = field("电脑端配对码", "粘贴配对码", code,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        margin(form, labeled("配对码", codeInput), 12);
        rememberInput = new CheckBox(this);
        rememberInput.setText("记住这台电脑");
        rememberInput.setTextColor(color.text());
        rememberInput.setTextSize(14);
        rememberInput.setMinHeight(dp(48));
        rememberInput.setChecked(remember);
        margin(form, rememberInput, 5);
        margin(form, button("建立连接", true, this::submit), 3);
        content.addView(form);

        margin(content, button("查看连接帮助", false, this::help), 12);
        root.post(this::updateFeedback);
        scan();
    }

    private String wifiStatus() {
        Lan.Wifi wifi = Lan.wifi(this);
        return wifi == null ? "当前未连接 Wi‑Fi" : "Wi‑Fi 已连接  ·  本机 IP  " + wifi.ip();
    }

    private void scan() {
        int request = ++scanRequest;
        scanButton.setEnabled(false);
        networkStatus.setText(wifiStatus());
        peers.removeAllViews();
        peers.addView(centeredText("正在搜索附近设备…", 13, color.muted(), false));
        discovery.execute(() -> {
            List<Discovery.Peer> found;
            String error = "";
            try {
                found = Discovery.scan(this);
            } catch (IOException | SecurityException e) {
                found = List.of();
                error = Lan.wifi(this) == null ? "连接 Wi‑Fi 后可扫描附近设备" : "扫描失败，可以手动输入电脑地址";
            }
            List<Discovery.Peer> devices = found;
            String message = error;
            runOnUiThread(() -> {
                if (isDestroyed() || page != Page.CONNECT || request != scanRequest) return;
                scanButton.setEnabled(true);
                peers.removeAllViews();
                if (devices.isEmpty()) {
                    peers.addView(centeredText(message.isEmpty() ? "未发现设备。可在下方手动输入地址" : message,
                            13, color.muted(), false));
                }
                for (Discovery.Peer peer : devices) {
                    if (peers.getChildCount() > 0) divider(peers, 6);
                    LinearLayout row = horizontal();
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setMinimumHeight(dp(52));
                    row.addView(icon(MONITOR, color.blueInk()), new LinearLayout.LayoutParams(dp(23), dp(23)));
                    space(row, 10);
                    row.addView(fieldValue(peer.name(), peer.ip() + ":" + peer.port()),
                            new LinearLayout.LayoutParams(0, WRAP, 1));
                    space(row, 8);
                    row.addView(button("选择", false, () -> choose(peer)), new LinearLayout.LayoutParams(WRAP, WRAP));
                    peers.addView(row);
                }
            });
        });
    }

    private void choose(Discovery.Peer peer) {
        if (!peer.ip().equals(ipInput.getText().toString()) || !Integer.toString(peer.port()).contentEquals(portInput.getText())) {
            codeInput.setText("");
        }
        selectedPeer = peer.name();
        ipInput.setText(peer.ip());
        portInput.setText(Integer.toString(peer.port()));
        codeInput.requestFocus();
        scroll.smoothScrollTo(0, content.getHeight());
    }

    private void captureForm() {
        if (page != Page.CONNECT || ipInput == null) return;
        ip = ipInput.getText().toString().strip();
        port = portInput.getText().toString().strip();
        code = codeInput.getText().toString();
        remember = rememberInput.isChecked();
    }

    private void submit() {
        captureForm();
        try {
            Lan.ipv4(ip);
        } catch (IllegalArgumentException e) {
            ipInput.setError("请输入有效的 IPv4 地址，例如 192.168.1.100");
            ipInput.requestFocus();
            return;
        }
        int number;
        try {
            number = parsePort(port);
        } catch (NumberFormatException e) {
            portInput.setError("端口范围是 1–65535");
            portInput.requestFocus();
            return;
        }
        String normalized = ConnectionManager.normalizeCode(code);
        if (!ConnectionManager.validCode(normalized)) {
            codeInput.setError("请粘贴电脑接收端显示的完整配对码");
            codeInput.requestFocus();
            return;
        }
        connect(new ConnectionManager.Device(ip, number, normalized, selectedPeer, remember));
    }

    private static int parsePort(String value) {
        int number = Integer.parseInt(value);
        if (number < 1 || number > 65535) throw new NumberFormatException();
        return number;
    }

    private void connect(ConnectionManager.Device device) {
        connection.connect(device);
        showConnectionFeedback();
    }

    private void showConnectionFeedback() {
        hideKeyboard();
        root.requestFocus();
        connectingOnPage = true;
        if (resumed) updateFeedback();
    }

    private void updateFeedback() {
        if (page != Page.CONNECT || isFinishing() || isDestroyed() || !connectingOnPage) return;
        var state = connection.state();
        if (state.equals(presentedConnection)) return;
        presentedConnection = state;
        String title;
        String detail;
        int background;
        int ink;
        Button action;
        switch (state.status()) {
            case CONNECTING -> {
                title = "正在连接";
                detail = state.device().address();
                background = color.blue();
                ink = color.blueInk();
                action = button("取消连接", false, () -> {
                    connection.disconnect(false);
                    connectingOnPage = false;
                    dismissConnectionDialog();
                });
            }
            case CONNECTED -> {
                title = "连接成功";
                detail = "已连接至 " + state.device().label();
                background = color.green();
                ink = color.greenInk();
                action = button("完成", true, () -> open(Page.HOME));
            }
            case FAILED, OFFLINE -> {
                title = "连接失败";
                detail = state.detail();
                background = color.red();
                ink = color.redInk();
                action = button("重试", true, this::submit);
            }
            default -> {
                dismissConnectionDialog();
                return;
            }
        }
        LinearLayout status = card(background, 17);
        LinearLayout label = horizontal();
        label.setGravity(Gravity.CENTER_VERTICAL);
        if (state.status() == ConnectionManager.Status.CONNECTING) {
            ProgressBar busy = new ProgressBar(this);
            busy.setIndeterminateTintList(ColorStateList.valueOf(ink));
            label.addView(busy, new LinearLayout.LayoutParams(dp(20), dp(20)));
        } else {
            label.addView(icon(state.status() == ConnectionManager.Status.CONNECTED ? CHECK : ALERT, ink),
                    new LinearLayout.LayoutParams(dp(23), dp(23)));
        }
        space(label, 8);
        label.addView(text(title, 16, ink, true));
        status.addView(label);
        margin(status, text(detail, 13, ink, false), 6);
        if (state.status() == ConnectionManager.Status.FAILED || state.status() == ConnectionManager.Status.OFFLINE) {
            actions(status, button("修改地址", false, () -> {
                connectingOnPage = false;
                dismissConnectionDialog();
                ipInput.requestFocus();
            }), action);
        } else {
            margin(status, action, 12);
        }
        status.setAccessibilityPaneTitle(title);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        if (connectionDialog == null) {
            connectionDialog = new Dialog(this);
            connectionDialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            connectionDialog.setOnCancelListener(dialog -> {
                if (connection.state().status() == ConnectionManager.Status.CONNECTING) connection.disconnect(false);
                connectingOnPage = false;
                dismissConnectionDialog();
            });
        }
        ScrollView sheet = new ScrollView(this);
        sheet.addView(status);
        connectionDialog.setContentView(sheet);
        if (!connectionDialog.isShowing()) connectionDialog.show();
        var window = connectionDialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            int width = Math.min(dp(CONTENT_WIDTH - 24), getWindow().getDecorView().getWidth() - dp(24));
            if (width > 0) window.setLayout(width, WRAP);
        }
    }

    private void dismissConnectionDialog() {
        if (connectionDialog != null) {
            connectionDialog.dismiss();
            connectionDialog = null;
        }
        presentedConnection = null;
    }

    private void appPage() {
        LinearLayout pane = vertical();
        pane.setPadding(dp(20), dp(6), dp(20), 0);
        LinearLayout filters = vertical();
        filters.setPadding(0, 0, 0, dp(12));
        LinearLayout summary = card(color.blue(), 18);
        summary.addView(text("白名单模式", 16, color.blueInk(), true));
        appSummary = text("", 13, color.blueInk(), false);
        margin(summary, appSummary, 4);
        filters.addView(summary);
        EditText search = field("搜索应用", "搜索应用或包名", query, InputType.TYPE_CLASS_TEXT);
        margin(filters, search, 14);
        pane.addView(filters);

        appList = new ListView(this) {
            private final ViewTreeObserver.OnPreDrawListener visibleIcons = () -> {
                if (started && appList == this && isShown()) loadVisibleIcons(this);
                return true;
            };

            @Override protected void onAttachedToWindow() {
                super.onAttachedToWindow();
                getViewTreeObserver().addOnPreDrawListener(visibleIcons);
            }

            @Override protected void onDetachedFromWindow() {
                getViewTreeObserver().removeOnPreDrawListener(visibleIcons);
                super.onDetachedFromWindow();
            }
        };
        appList.setItemsCanFocus(true);
        appList.setPadding(0, 0, 0, dp(16));
        appList.setDivider(null);
        appList.setVerticalScrollBarEnabled(false);
        appAdapter = new AppAdapter();
        appAdapter.updateResults();
        appList.setAdapter(appAdapter);
        pane.addView(appList, new LinearLayout.LayoutParams(MATCH, 0, 1));
        FrameLayout area = centered(pane);
        pane.getLayoutParams().height = MATCH;
        root.addView(area, new LinearLayout.LayoutParams(MATCH, 0, 1));
        updateAppSummary();

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString();
                appIcons.setVisible(List.of());
                appAdapter.updateResults();
            }
            @Override public void afterTextChanged(Editable editable) {}
        });
        if (started) loadApps();
    }

    private void loadApps() {
        if (queryingApps) return;
        queryingApps = true;
        appQueries.execute(() -> {
            List<ListedApp> result = availableApps();
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                queryingApps = false;
                apps = result;
                appsLoaded = true;
                if (appList == null) return;
                appAdapter.updateResults();
                if (restoreAppPosition >= 0) {
                    appList.setSelectionFromTop(restoreAppPosition, restoreAppTop);
                    restoreAppPosition = -1;
                }
            });
        });
    }

    private List<ListedApp> availableApps() {
        var pm = getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String, ListedApp> entries = new HashMap<>();
        for (ResolveInfo info : pm.queryIntentActivities(launcher, 0)) {
            String packageName = info.activityInfo.packageName;
            if (!getPackageName().equals(packageName) && !entries.containsKey(packageName)) {
                entries.put(packageName, new ListedApp(info.loadLabel(pm).toString(), packageName,
                        info.activityInfo.applicationInfo.sourceDir, info));
            }
        }
        for (String name : connection.store.apps()) {
            if (entries.containsKey(name)) continue;
            try {
                var app = pm.getApplicationInfo(name, 0);
                entries.put(name, new ListedApp(pm.getApplicationLabel(app).toString(), name, app.sourceDir, null));
            } catch (PackageManager.NameNotFoundException e) {
                entries.put(name, new ListedApp(name, name, "", null));
            }
        }
        List<ListedApp> list = new ArrayList<>(entries.values());
        Collator collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE);
        list.sort((a, b) -> {
            int compare = collator.compare(a.name, b.name);
            return compare == 0 ? a.packageName.compareTo(b.packageName) : compare;
        });
        return list;
    }

    private void loadVisibleIcons(ListView list) {
        List<AppIconLoader.Request> missing = new ArrayList<>();
        Rect visible = new Rect();
        for (int i = 0; i < list.getChildCount(); i++) {
            if (!(list.getChildAt(i) instanceof AppRow row) || row.hasIcon
                    || !row.image.getGlobalVisibleRect(visible)) continue;
            Bitmap icon = appIcons.cached(row.request.key());
            if (icon == null) {
                missing.add(row.request);
            } else {
                row.image.setImageBitmap(icon);
                row.hasIcon = true;
            }
        }
        appIcons.setVisible(missing);
    }

    private void updateAppSummary() {
        int count = connection.store.apps().size();
        appSummary.setText("仅转发已启用应用的通知 · 已启用 " + count + " 个应用");
    }

    private final class AppAdapter extends BaseAdapter {
        private final Set<String> selected = new HashSet<>(connection.store.apps());
        private List<ListedApp> filtered = List.of();
        private String emptyMessage;

        void updateResults() {
            String needle = query.strip().toLowerCase(Locale.ROOT);
            filtered = apps.stream().filter(app -> app.name.toLowerCase(Locale.ROOT).contains(needle)
                    || app.packageName.toLowerCase(Locale.ROOT).contains(needle)).collect(Collectors.toList());
            emptyMessage = !appsLoaded ? "正在读取应用…"
                    : needle.isEmpty() ? "没有可选的应用" : "没有匹配的应用";
            notifyDataSetChanged();
        }

        @Override public int getCount() { return Math.max(1, filtered.size()); }
        @Override public ListedApp getItem(int position) { return filtered.isEmpty() ? null : filtered.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) { return filtered.isEmpty() ? 0 : 1; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            ListedApp app = getItem(position);
            if (app == null) {
                TextView empty = recycled instanceof TextView reuse ? reuse
                        : centeredText("", 14, color.muted(), false);
                empty.setText(emptyMessage);
                empty.setMinHeight(dp(60));
                empty.setBackground(round(color.surface(), 17));
                return empty;
            }
            AppRow row = recycled instanceof AppRow reuse ? reuse : new AppRow();
            row.bind(app, selected, position == 0, position == filtered.size() - 1);
            return row;
        }
    }

    private final class AppRow extends LinearLayout {
        private final ImageView image;
        private final TextView name;
        private final TextView packageName;
        private final Switch enabled;
        private final View line;
        private AppIconLoader.Request request;
        private boolean hasIcon;

        AppRow() {
            super(MainActivity.this);
            setOrientation(VERTICAL);
            setPadding(dp(13), 0, dp(13), 0);
            LinearLayout row = horizontal();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(60));
            row.setPadding(0, dp(6), 0, dp(6));
            image = new ImageView(MainActivity.this);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(image, new LinearLayout.LayoutParams(dp(40), dp(40)));
            space(row, 11);
            LinearLayout labels = vertical();
            name = text("", 14, color.text(), true);
            labels.addView(name);
            packageName = text("", 12, color.muted(), false);
            margin(labels, packageName, 3);
            row.addView(labels, new LinearLayout.LayoutParams(0, WRAP, 1));
            enabled = toggle("", false, value -> {});
            row.addView(enabled, new LinearLayout.LayoutParams(WRAP, WRAP));
            addView(row);
            line = new View(MainActivity.this);
            line.setBackgroundColor(color.outline());
            addView(line, new LinearLayout.LayoutParams(MATCH, dp(1)));
        }

        void bind(ListedApp app, Set<String> selected, boolean first, boolean last) {
            int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            String activity = app.launcher == null ? "" : app.launcher.activityInfo.name;
            var key = new AppIconLoader.Key(app.packageName, activity, app.sourcePath, dp(40), mode);
            if (request == null || !request.key().equals(key)) {
                request = new AppIconLoader.Request(key, app.launcher);
                image.setImageDrawable(null);
                hasIcon = false;
            }

            name.setText(app.name);
            packageName.setText(app.packageName);
            enabled.setContentDescription(app.name);
            enabled.setOnCheckedChangeListener(null);
            enabled.setChecked(selected.contains(app.packageName));
            enabled.setOnCheckedChangeListener((view, checked) -> {
                connection.store.setApp(app.packageName, checked);
                if (checked) selected.add(app.packageName);
                else selected.remove(app.packageName);
                updateAppSummary();
            });
            float top = first ? dp(17) : 0;
            float bottom = last ? dp(17) : 0;
            GradientDrawable background = round(color.surface(), 0);
            background.setCornerRadii(new float[]{top, top, top, top, bottom, bottom, bottom, bottom});
            setBackground(background);
            line.setVisibility(last ? View.GONE : View.VISIBLE);
        }
    }

    private void logPage() {
        drawnCounts = connection.store.counts();
        LinearLayout stats = stacked ? vertical() : horizontal();
        TextView sent = stat(drawnCounts.sent(), "今日成功", color.greenInk());
        TextView failed = stat(drawnCounts.failed(), "今日失败", color.redInk());
        if (stacked) {
            stats.addView(sent);
            margin(stats, failed, 8);
        } else {
            stats.addView(sent, new LinearLayout.LayoutParams(0, WRAP, 1));
            space(stats, 10);
            stats.addView(failed, new LinearLayout.LayoutParams(0, WRAP, 1));
        }
        content.addView(stats);
        HorizontalScrollView filters = new HorizontalScrollView(this);
        filters.setHorizontalScrollBarEnabled(false);
        LinearLayout choices = horizontal();
        addFilter(choices, "全部", LogFilter.ALL);
        addFilter(choices, "成功", LogFilter.SENT);
        addFilter(choices, "失败", LogFilter.FAILED);
        filters.addView(choices);
        margin(content, filters, 13);
        LinearLayout records = card(color.surface(), 14);
        for (RelayStore.Entry entry : connection.store.entries()) {
            if (logFilter == LogFilter.SENT && !entry.success() || logFilter == LogFilter.FAILED && entry.success()) continue;
            if (records.getChildCount() != 0) divider(records, 8);
            LinearLayout row = horizontal();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(5), 0, dp(3));
            int ink = entry.success() ? color.greenInk() : color.redInk();
            row.addView(icon(entry.success() ? CHECK : ALERT, ink), new LinearLayout.LayoutParams(dp(23), dp(23)));
            space(row, 12);
            row.addView(fieldValue(entry.app(), entry.detail() + " · " + LOG_TIME.format(Instant.ofEpochMilli(entry.time()))),
                    new LinearLayout.LayoutParams(0, WRAP, 1));
            records.addView(row);
        }
        if (records.getChildCount() == 0) {
            records.addView(centeredText("暂无转发记录", 14, color.muted(), true));
            margin(records, centeredText("已启用应用的转发结果会显示在这里", 13, color.muted(), false), 5);
        }
        margin(content, records, 10);
    }

    private void addFilter(LinearLayout row, String label, LogFilter value) {
        if (row.getChildCount() > 0) space(row, 8);
        Button chip = button(label, logFilter == value, () -> {
            logFilter = value;
            updateBody(this::logPage);
        });
        chip.setSelected(logFilter == value);
        row.addView(chip, new LinearLayout.LayoutParams(WRAP, WRAP));
    }

    private void confirmClear() {
        if (connection.store.entries().isEmpty()) return;
        new AlertDialog.Builder(this).setTitle("清空转发日志？")
                .setMessage("今日转发统计会保留。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (d, which) -> {
                    connection.store.clearHistory();
                    updateBody(this::logPage);
                }).show();
    }

    private void settingsPage() {
        boolean listenerAuthorized = authorized();
        setupNotices(listenerAuthorized);
        content.addView(text("转发服务", 14, color.muted(), true));
        LinearLayout services = card(color.surface(), 14);
        if (listenerAuthorized) {
            services.addView(statusRow("通知使用权", "已授权", color.greenInk(), this::openNotificationAccess));
            divider(services, 6);
        }
        if (!needsBackgroundSetupNotice()) {
            services.addView(statusRow("后台连接保护", "查看设置", color.muted(), () -> open(Page.BACKGROUND)));
            divider(services, 6);
        }
        margin(services, toggle("后台自动重连", connection.store.auto(), connection::auto), 3);
        margin(services, text("记住电脑后，设备恢复在线时自动重新连接。", 13, color.muted(), false), 3);
        margin(services, toggle("暂停转发", connection.store.forwardingPaused(), connection::pauseForwarding), 4);
        margin(services, toggle("状态通知详情", connection.store.statusEnabled(), this::setStatusNotification), 4);
        margin(content, services, 8);

        section(content, "设备与隐私");
        LinearLayout security = card(color.surface(), 15);
        security.addView(text("局域网加密传输", 16, color.text(), true));
        margin(security, text("只有已启用应用的新通知会进入转发。手机上的日志保存应用、时间和结果。", 13,
                color.muted(), false), 5);
        if (connection.store.savedDevice() != null) {
            margin(security, button("忘记已保存的电脑", false, () -> new AlertDialog.Builder(this)
                    .setTitle("忘记这台电脑？")
                    .setMessage("再次连接时需要输入配对码。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("忘记", (dialog, which) -> {
                        connection.disconnect(true);
                        updateBody(this::settingsPage);
                    }).show()), 12);
        }
        content.addView(security);
        margin(content, button("查看连接帮助", false, this::help), 14);
    }

    private void backgroundPage() {
        content.addView(guideRow(GEAR, "手机品牌", backgroundGuide.label, color.blueInk(), this::chooseBackgroundGuide));
        section(content, "设置方法");
        content.addView(guideRow(BATTERY, "允许后台耗电", backgroundPowerLabel(),
                backgroundPowerInk(), () -> open(Page.BACKGROUND_POWER)));
        String lockStatus = connection.store.recentsLockReviewed(backgroundGuide) ? "已核对" : "查看步骤";
        margin(content, guideRow(LOCK, "锁定最近任务", lockStatus, color.muted(), () -> open(Page.BACKGROUND_LOCK)), 8);
        if (!connection.store.backgroundSetupCompleted()) {
            margin(content, button("我已完成所有设置", true, () -> {
                connection.store.completeBackgroundSetup();
                navigateBack();
            }), 18);
        }
    }

    private String backgroundPowerLabel() {
        return switch (backgroundProtection) {
            case RESTRICTED -> "Android 限制后台活动";
            case EXEMPT -> "Android 电池优化已豁免";
            case SYSTEM_MANAGED -> "由系统设置管理";
        };
    }

    private int backgroundPowerInk() {
        return switch (backgroundProtection) {
            case RESTRICTED -> color.amberInk();
            case EXEMPT -> color.greenInk();
            case SYSTEM_MANAGED -> color.blueInk();
        };
    }

    private LinearLayout guideRow(LineIcon.Mark mark, String title, String detail, int ink, Runnable onClick) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(70));
        row.setPadding(dp(14), dp(10), dp(14), dp(10));
        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(round(color.blue(), 12));
        badge.addView(icon(mark, color.blueInk()), frame(22, 22));
        row.addView(badge, new LinearLayout.LayoutParams(dp(40), dp(40)));
        space(row, 12);
        LinearLayout labels = vertical();
        labels.addView(text(title, 16, color.text(), true));
        margin(labels, text(detail, 13, ink, false), 2);
        row.addView(labels, new LinearLayout.LayoutParams(0, WRAP, 1));
        space(row, 6);
        row.addView(icon(NEXT, color.muted()), new LinearLayout.LayoutParams(dp(18), dp(18)));
        row.setScreenReaderFocusable(true);
        interactive(row, color.surface(), 17, onClick);
        return row;
    }

    private void backgroundPowerPage() {
        int background = switch (backgroundProtection) {
            case RESTRICTED -> color.amber();
            case EXEMPT -> color.green();
            case SYSTEM_MANAGED -> color.blue();
        };
        int ink = backgroundPowerInk();
        LinearLayout status = card(background, 15);
        status.addView(text(backgroundPowerLabel(), 16, ink, true));
        String detail = backgroundProtection == BackgroundProtection.RESTRICTED
                ? "打开系统设置，允许 NotifyLink 在后台活动。"
                : "后台耗电模式以手机系统设置中的显示为准。";
        margin(status, text(detail, 13, ink, false), 5);
        content.addView(status);

        LinearLayout instructions = card(color.surface(), 15);
        instructions.addView(text(backgroundGuide.label, 14, color.muted(), true));
        TextView path = text(backgroundGuide.powerPath, 14, color.blueInk(), true);
        path.setBackground(round(color.blue(), 12));
        path.setPadding(dp(11), dp(9), dp(11), dp(9));
        margin(instructions, path, 8);
        margin(instructions, text(backgroundGuide.powerInstruction, 14, color.text(), false), 8);
        Button settings = switch (backgroundGuide) {
            case VIVO -> button("打开后台耗电管理", true, this::openBatteryOptimizations);
            case ANDROID, XIAOMI, OPPO -> button("打开应用设置", true, this::openAppBatterySettings);
            default -> button("打开手机设置", true, this::openPhoneSettings);
        };
        margin(instructions, settings, 12);
        margin(instructions, text("返回此页时，NotifyLink 会重新读取 Android 的后台限制状态。", 13, color.muted(), false), 8);
        margin(content, instructions, 10);
    }

    private void backgroundLockPage() {
        BackgroundGuide guide = backgroundGuide;
        LinearLayout tutorial = card(color.surface(), 15);
        TextView openRecents = text("先打开最近任务", 16, color.text(), true);
        openRecents.setAccessibilityHeading(true);
        tutorial.addView(openRecents);
        margin(tutorial, text("从屏幕底部上滑并停顿，或点系统导航栏的最近任务键，然后找到 NotifyLink。",
                14, color.muted(), false), 5);

        recentsScreenshotGuide(tutorial, guide);
        content.addView(tutorial);

        if (!guide.hasVendorLock()) return;
        CheckBox confirmed = new CheckBox(this);
        confirmed.setText("已核对最近任务锁");
        confirmed.setTextColor(color.text());
        confirmed.setTextSize(14);
        confirmed.setMinHeight(dp(48));
        confirmed.setChecked(connection.store.recentsLockReviewed(guide));
        confirmed.setOnCheckedChangeListener((view, checked) -> connection.store.setRecentsLockReviewed(guide, checked));
        margin(content, confirmed, 8);
    }

    private void recentsScreenshotGuide(LinearLayout tutorial, BackgroundGuide guide) {
        if (guide != BackgroundGuide.VIVO) {
            margin(tutorial, text("实机截图示例来自 vivo / iQOO", 13, color.muted(), false), 10);
        }
        LinearLayout gallery = horizontal();
        for (VivoRecentsScreenshot.Step step : VivoRecentsScreenshot.Step.values()) {
            if (gallery.getChildCount() > 0) space(gallery, 8);
            LinearLayout tile = vertical();
            var screenshot = new VivoRecentsScreenshot(this, step, true);
            screenshot.setMaxHeight(dp(235));
            tile.addView(screenshot, new LinearLayout.LayoutParams(MATCH, WRAP));
            String caption = (step.ordinal() + 1) + "  " + step.title;
            TextView label = centeredText(caption, 13, color.text(), true);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            margin(tile, label, 7);
            tile.setContentDescription(caption + "，点按放大图片");
            interactive(tile, android.graphics.Color.TRANSPARENT, 8, () -> showVivoRecentsScreenshot(step));
            gallery.addView(tile, new LinearLayout.LayoutParams(0, WRAP, 1));
        }
        margin(tutorial, gallery, 12);
        String confirmation = switch (guide) {
            case SAMSUNG -> "菜单里出现「停止保持打开」，表示已设置。";
            case ANDROID -> "通过卡片上的锁标或菜单状态核对结果。";
            default -> "卡片旁出现小锁，表示已锁定。";
        };
        margin(tutorial, text(guide.lockInstruction + confirmation + "点图片可放大。", 14, color.muted(), false), 9);
    }

    private void showVivoRecentsScreenshot(VivoRecentsScreenshot.Step step) {
        LinearLayout preview = vertical();
        preview.setPadding(dp(16), dp(8), dp(16), 0);
        var screenshot = new VivoRecentsScreenshot(this, step, false);
        screenshot.setMaxHeight(dp(getResources().getConfiguration().screenHeightDp * 2 / 3));
        preview.addView(screenshot, new LinearLayout.LayoutParams(MATCH, WRAP));
        margin(preview, text(step.instruction, 14, color.text(), false), 9);
        String title = backgroundGuide == BackgroundGuide.VIVO ? step.title : "vivo / iQOO 示例 · " + step.title;
        new AlertDialog.Builder(this).setTitle(title).setView(preview).setPositiveButton("关闭", null).show();
    }

    private void chooseBackgroundGuide() {
        BackgroundGuide[] guides = BackgroundGuide.values();
        String[] choices = new String[guides.length + 1];
        choices[0] = "自动识别（" + detectedGuide.label + "）";
        String override = connection.store.backgroundGuideOverride();
        int selected = 0;
        for (int i = 0; i < guides.length; i++) {
            choices[i + 1] = guides[i].label;
            if (guides[i].name().equals(override)) selected = i + 1;
        }
        new AlertDialog.Builder(this).setTitle("选择手机品牌")
                .setSingleChoiceItems(choices, selected, (dialog, which) -> {
                    backgroundGuide = which == 0 ? detectedGuide : guides[which - 1];
                    connection.store.setBackgroundGuideOverride(which == 0 ? "" : backgroundGuide.name());
                    dialog.dismiss();
                    updateBody(this::backgroundPage);
                })
                .setNegativeButton("取消", null).show();
    }

    private void openBatteryOptimizations() {
        if (!tryOpenSettings(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) openAppBatterySettings();
    }

    private void openAppBatterySettings() {
        Intent appInfo = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null));
        if (!tryOpenSettings(appInfo)) openPhoneSettings();
    }

    private void openPhoneSettings() {
        if (!tryOpenSettings(new Intent(Settings.ACTION_SETTINGS))) {
            Toast.makeText(this, "请手动打开手机设置，搜索 NotifyLink", Toast.LENGTH_LONG).show();
        }
    }

    private boolean tryOpenSettings(Intent intent) {
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            return false;
        }
    }

    private void setStatusNotification(boolean enabled) {
        if (enabled && android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            return;
        }
        connection.statusEnabled(enabled);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 1) {
            connection.statusEnabled(results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED);
            if (page == Page.SETTINGS) updateBody(this::settingsPage);
        }
    }

    private void help() {
        new AlertDialog.Builder(this).setTitle("连接帮助")
                .setMessage("1. 在电脑上运行 NotifyLink 接收端。\n\n"
                        + "2. 让手机和电脑连接到同一局域网。选择扫描到的电脑，或输入电脑的 Wi‑Fi IPv4 和端口。\n\n"
                        + "3. 从电脑接收端复制完整配对码，粘贴后建立连接。\n\n"
                        + "4. 在首页授权通知使用权，在「应用」中启用需要转发的应用。\n\n"
                        + "若无法发现电脑，可以手动输入地址。请确认防火墙允许接收端使用 TCP 端口和 UDP 8765。")
                .setPositiveButton("知道了", null).show();
    }

    private boolean authorized() {
        return connection.listenerAuthorized();
    }

    private void openNotificationAccess() {
        Intent detail = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
        detail.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                new ComponentName(this, NotificationRelay.class).flattenToString());
        if (detail.resolveActivity(getPackageManager()) != null) startActivity(detail);
        else startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) getSystemService(InputMethodManager.class).hideSoftInputFromWindow(focus.getWindowToken(), 0);
    }

    private LinearLayout labeled(String label, EditText input) {
        LinearLayout field = vertical();
        TextView caption = text(label, 13, color.muted(), true);
        if (input.getId() == View.NO_ID) input.setId(View.generateViewId());
        caption.setLabelFor(input.getId());
        field.addView(caption);
        margin(field, input, 5);
        return field;
    }

    private EditText field(String label, String placeholder, String value, int type) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setInputType(type);
        field.setTextSize(15);
        field.setTextColor(color.text());
        field.setHintTextColor(color.muted());
        field.setHint(placeholder);
        field.setContentDescription(label);
        field.setText(value);
        field.setMinHeight(dp(49));
        field.setPadding(dp(12), dp(9), dp(12), dp(9));
        GradientDrawable background = round(color.bg(), 12);
        background.setStroke(dp(1), color.outline());
        field.setBackground(background);
        field.setSaveEnabled(false);
        return field;
    }

    private LinearLayout fieldValue(String title, String detail) {
        LinearLayout result = vertical();
        result.addView(text(title, 14, color.text(), true));
        margin(result, text(detail, 12, color.muted(), false), 3);
        return result;
    }

    private LinearLayout statusRow(String label, String status, int ink, Runnable onClick) {
        LinearLayout row = stacked ? vertical() : horizontal();
        row.setMinimumHeight(dp(48));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(4), dp(4), dp(4));
        TextView caption = text(label, 14, color.text(), true);
        TextView state = text("●  " + status, 12, ink, false);
        if (stacked) {
            row.addView(caption);
            margin(row, state, 4);
        } else {
            row.addView(caption, new LinearLayout.LayoutParams(0, WRAP, 1));
            space(row, 7);
            row.addView(state, new LinearLayout.LayoutParams(WRAP, WRAP));
        }
        interactive(row, android.graphics.Color.TRANSPARENT, 10, onClick);
        return row;
    }

    private Switch toggle(String title, boolean checked, Consumer<Boolean> onChange) {
        Switch toggle = new Switch(this);
        toggle.setText(title);
        toggle.setTextColor(color.text());
        toggle.setTextSize(14);
        toggle.setMinHeight(dp(48));
        toggle.setSwitchPadding(dp(9));
        toggle.setShowText(false);
        toggle.setChecked(checked);
        toggle.setOnCheckedChangeListener((view, value) -> onChange.accept(value));
        return toggle;
    }

    private TextView stat(int value, String label, int ink) {
        TextView stat = text("", 13, color.muted(), false);
        android.text.SpannableString display = new android.text.SpannableString(value + "\n" + label);
        int end = display.toString().indexOf('\n');
        display.setSpan(new android.text.style.ForegroundColorSpan(ink), 0, end, 0);
        display.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, end, 0);
        display.setSpan(new android.text.style.RelativeSizeSpan(1.75f), 0, end, 0);
        stat.setText(display);
        stat.setPadding(dp(15), dp(11), dp(15), dp(11));
        stat.setBackground(round(color.surface(), 16));
        return stat;
    }

    private void actions(LinearLayout container, Button first, Button second) {
        if (stacked) {
            margin(container, first, 12);
            margin(container, second, 8);
        } else {
            LinearLayout row = horizontal();
            row.addView(first, new LinearLayout.LayoutParams(0, WRAP, 1));
            space(row, 8);
            row.addView(second, new LinearLayout.LayoutParams(0, WRAP, 1));
            margin(container, row, 12);
        }
    }

    private void section(LinearLayout panel, String label) {
        TextView title = text(label, 14, color.muted(), true);
        title.setAccessibilityHeading(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.topMargin = dp(expanded ? 18 : 13);
        params.bottomMargin = dp(7);
        panel.addView(title, params);
    }

    private void divider(LinearLayout panel, int buffer) {
        View divider = new View(this);
        divider.setBackgroundColor(color.outline());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, dp(1));
        params.topMargin = dp(buffer);
        params.bottomMargin = dp(buffer);
        panel.addView(divider, params);
    }

    private Button button(String title, boolean primary, Runnable onClick) {
        return button(title, primary ? color.primary() : color.blue(), primary ? color.onPrimary() : color.blueInk(), onClick);
    }

    private Button button(String title, int background, int ink, Runnable onClick) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(title);
        button.setTextSize(14);
        button.setTextColor(ink);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setMinHeight(dp(48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(12), dp(7), dp(12), dp(7));
        button.setStateListAnimator(null);
        interactive(button, background, 20, onClick);
        return button;
    }

    private FrameLayout iconButton(LineIcon.Mark mark, String description, Runnable onClick) {
        FrameLayout button = new FrameLayout(this);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        button.setContentDescription(description);
        button.addView(icon(mark, color.muted()), frame(25, 25));
        interactive(button, android.graphics.Color.TRANSPARENT, 24, onClick);
        return button;
    }

    private FrameLayout.LayoutParams frame(int width, int height) {
        return new FrameLayout.LayoutParams(dp(width), dp(height), Gravity.CENTER);
    }

    private LineIcon icon(LineIcon.Mark mark, int ink) {
        return new LineIcon(this, mark, ink);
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

    private LinearLayout card(int shade, int padding) {
        LinearLayout card = vertical();
        card.setBackground(round(shade, 17));
        int inset = dp(padding);
        card.setPadding(inset, inset, inset, inset);
        return card;
    }

    private FrameLayout centered(View panel) {
        FrameLayout center = new FrameLayout(this) {
            @Override protected void onMeasure(int width, int height) {
                int available = MeasureSpec.getSize(width);
                int max = dp(CONTENT_WIDTH);
                View child = getChildAt(0);
                child.getLayoutParams().width = Math.min(available, max);
                super.onMeasure(width, height);
            }
        };
        center.addView(panel, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        center.setLayoutParams(new LinearLayout.LayoutParams(MATCH, WRAP));
        return center;
    }

    private LinearLayout vertical() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout horizontal() {
        return new LinearLayout(this);
    }

    private TextView text(String value, int size, int ink, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(ink);
        view.setTextSize(size);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private TextView centeredText(String value, int size, int ink, boolean bold) {
        TextView view = text(value, size, ink, bold);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    private void margin(LinearLayout column, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.topMargin = dp(top);
        column.addView(child, params);
    }

    private void space(LinearLayout row, int width) {
        row.addView(new View(this), new LinearLayout.LayoutParams(dp(width), 1));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
