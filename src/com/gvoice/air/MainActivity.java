package com.gvoice.air;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.gvoice.air.core.AppMeta;
import com.gvoice.air.core.ChangelogRegistry;
import com.gvoice.air.core.GVoiceApp;
import com.gvoice.air.core.LogStore;
import com.gvoice.air.core.OemProfileRegistry;
import com.gvoice.air.core.Prefs;
import com.gvoice.air.core.RootBridge;
import com.gvoice.air.core.ShizukuBridge;
import com.gvoice.air.core.UpdateChecker;
import com.gvoice.air.engine.AiTargetCatalog;
import com.gvoice.air.engine.AssistantSetupHelper;
import com.gvoice.air.engine.GoogleTriggerEngine;
import com.gvoice.air.engine.RootPowerKeyWatcher;
import com.gvoice.air.engine.RootSystemPatcher;
import com.gvoice.air.service.KeepAliveService;
import com.gvoice.air.service.VolumeKeyAccessibilityService;
import com.gvoice.air.ui.DonateSheet;
import com.gvoice.air.ui.GlassUiKit;
import com.gvoice.air.ui.UpdateDialog;
import com.gvoice.air.ui.VectorIcons;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import rikka.shizuku.Shizuku;

public class MainActivity extends Activity implements LogStore.Listener {
    private static final int REQ_A11Y = 2002;
    private static final int REQ_SHIZUKU = 2001;
    private static final int REQ_POST_NOTIF = 2004;

    private GlassUiKit.ThemeState theme;
    private OemProfileRegistry.OemProfile oemProfile;
    private final List<GlassUiKit.GlassSurfaceDrawable> glassCards = new ArrayList<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExec = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "gvoice-main-bg");
        t.setDaemon(true);
        return t;
    });

    // 双页切换、二级菜单页（诊断日志 / 更新日志）与底部悬浮滑动栏
    private ScrollView featurePageScroll;
    private ScrollView settingsPageScroll;
    private LinearLayout logSubPage;
    private boolean logSubPageOpen = false;
    private LinearLayout changelogSubPage;
    private boolean changelogSubPageOpen = false;
    private Object backInvokedCallbackObj = null;
    private GlassUiKit.FloatingGlassDockView bottomDock;
    private View topStatusScrim;
    private int currentTab = 0;
    private int tabAnimSeq = 0;

    // 顶部主 AI 联动视图（带自适应矢量图标）
    private IconButtonHandle heroPrimaryBtn;
    private IconButtonHandle heroCtsBtn;
    private TextView heroModelValueBadge;
    private TextView heroStatusView;
    private final Map<String, TextView> heroAiChips = new HashMap<>();

    // 功能页 Root 模式（系统层直改）卡片引用
    private ImageView rootHeaderIconIv;
    private View rootHeaderIconBg;
    private GlassUiKit.AppleSwitchView rootModeSwitch;
    private TextView rootBadgeTv;
    private TextView rootTeleChannelTv;
    private TextView rootTelePowerTv;
    private TextView rootTeleBackupTv;
    private LinearLayout rootControlBox;
    private LinearLayout rootUnrootedBox;
    private GlassUiKit.PillSegmentView rootPowerKeySeg;
    private TextView btnRootApplySys;
    private TextView btnRootFreeze;
    private TextView rootStatusTv;
    private boolean rootSwitchBusy = false;

    // 官方助手拦截卡片引用

    private TextView interceptPkgsText;
    private TextView captureStatusText;
    private TextView btnCaptureAdd;
    private TextView btnCaptureAddCircle;

    // 按键绑定卡片引用
    private GlassUiKit.AppleSwitchView volMasterSwitch;
    private GlassUiKit.AppleSwitchView volAllowAdjustSwitch;
    private LinearLayout volSubControlsBox;
    private final Map<String, GlassUiKit.AppleSwitchView> slotSwitches = new HashMap<>();
    private GlassUiKit.CapsuleSliderView longPressSlider;
    private TextView longPressValTv;
    private GlassUiKit.CapsuleSliderView doubleTapSlider;
    private TextView doubleTapValTv;
    private TextView btnA11yAction;

    // 设置页状态与冲突避让引用
    private TextView envCompatBadge;
    private TextView envGoogleBadge;
    private TextView envAssistBadge;
    private TextView envRootBadge;
    private TextView envShizukuBadge;
    private TextView envA11yBadge;
    private TextView envBatteryBadge;
    private TextView btnShizukuAction;
    private TextView btnShizukuA11y;
    private GlassUiKit.AppleSwitchView swKeepAlive;
    private GlassUiKit.AppleSwitchView swGuardScreenOff;
    private GlassUiKit.AppleSwitchView swGuardLockscreen;
    private GlassUiKit.AppleSwitchView swGuardCamera;
    private GlassUiKit.AppleSwitchView swGuardMedia;
    private TextView logTextView;
    private TextView logEntrySubtitleTv;
    private TextView logCountBadgeTv;
    private TextView csProbeTv;

    // GitHub 自动检查更新引用
    private TextView updateEntrySubTv;
    private TextView updateEntryBadgeTv;
    private TextView updateCardStatusTv;
    private TextView updateCardBadgeTv;
    private TextView btnCheckUpdateNow;
    private TextView btnOpenReleases;
    private boolean updateCheckBusy = false;

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = () -> mainHandler.post(this::refreshEnv);
    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> mainHandler.post(this::refreshEnv);
    private final RootPowerKeyWatcher.StateListener powerWatcherListener = () -> mainHandler.post(() -> {
        if (!isFinishing() && !isDestroyed()) {
            syncRootModeViews();
            KeepAliveService.notifyStateChanged();
        }
    });
    private final Shizuku.OnRequestPermissionResultListener permResultListener = (code, grantResult) -> mainHandler.post(() -> {
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            LogStore.ok("Shizuku 授权已通过 (UID " + ShizukuBridge.getServerUid() + ")");
            if (code == REQ_A11Y && !isFinishing() && !isDestroyed() && ShizukuBridge.isGranted()) {
                handleA11yViaShizuku();
            } else {
                toast("Shizuku 已授权");
            }
        } else {
            LogStore.warn("Shizuku 授权被拒绝");
            toast("Shizuku 未授权");
        }
        refreshEnv();
    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            ShizukuBridge.ensureHiddenApiBypass();
            LogStore.init(this);
            theme = new GlassUiKit.ThemeState(this);
            oemProfile = OemProfileRegistry.detect(this);
            buildUi();
            setupEdgeToEdge();

            try {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
                Shizuku.addBinderDeadListener(binderDeadListener);
                Shizuku.addRequestPermissionResultListener(permResultListener);
            } catch (Throwable ignored) {}
            LogStore.addListener(this);
            RootPowerKeyWatcher.addStateListener(powerWatcherListener);

            syncPrimaryAiViews();
            syncRootModeViews();
            syncUpdateViews(UpdateChecker.getLastResult());
            applyExcludeFromRecents();
            KeepAliveService.syncFromPrefs(this);
            refreshEnv();
            refreshInterceptInfo();
            refreshLogs();

            mainHandler.postDelayed(this::runStartupUpdateFlow, 700L);

            if (Prefs.isRootModeEnabled(this)) {
                runBg(() -> {
                    boolean ok = RootBridge.checkAndRequestRoot();
                    if (ok) {
                        RootPowerKeyWatcher.syncState(this);
                    }
                    mainHandler.post(() -> {
                        if (!isDestroyed() && !isFinishing()) {
                            syncRootModeViews();
                            refreshEnv();
                        }
                    });
                });
            }
        } catch (Throwable t) {
            showInlineErrorFallback(t);
        }
    }

    private void showInlineErrorFallback(Throwable t) {
        String trace = GVoiceApp.formatTrace(Thread.currentThread(), t);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF0E1320);
        TextView tv = new TextView(this);
        tv.setText(trace);
        tv.setTextColor(0xFFFF8888);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setPadding(40, 100, 40, 60);
        tv.setTextIsSelectable(true);
        sv.addView(tv);
        setContentView(sv);
    }

    private final Runnable delayedRefreshEnvTask = () -> {
        if (!isFinishing() && !isDestroyed()) {
            refreshEnv();
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        applyExcludeFromRecents();
        mainHandler.removeCallbacks(delayedRefreshEnvTask);
        mainHandler.postDelayed(delayedRefreshEnvTask, 1200L);
        syncPrimaryAiViews();
        syncRootModeViews();
        refreshEnv();
        refreshInterceptInfo();
    }

    @Override
    protected void onPause() {
        applyExcludeFromRecents();
        super.onPause();
    }

    private void applyExcludeFromRecents() {
        try {
            boolean hide = Prefs.isHideFromRecents(this);
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                List<ActivityManager.AppTask> tasks = am.getAppTasks();
                if (tasks != null) {
                    for (ActivityManager.AppTask task : tasks) {
                        task.setExcludeFromRecents(hide);
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        try {
            boolean newDark = (newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            if (theme != null && newDark != theme.dark) {
                int savedTab = currentTab;
                logSubPageOpen = false;
                changelogSubPageOpen = false;
                unregisterSubPageBackCallback();
                theme = new GlassUiKit.ThemeState(this);
                currentTab = 0;
                buildUi();
                setupEdgeToEdge();
                if (savedTab != 0) {
                    currentTab = savedTab;
                    featurePageScroll.setVisibility(View.GONE);
                    settingsPageScroll.setVisibility(View.VISIBLE);
                    if (bottomDock != null) bottomDock.selectTab(savedTab, false, false);
                }
                syncPrimaryAiViews();
                syncRootModeViews();
                syncUpdateViews(UpdateChecker.getLastResult());
                refreshEnv();
                refreshInterceptInfo();
                refreshLogs();
            }
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onDestroy() {
        unregisterSubPageBackCallback();
        mainHandler.removeCallbacksAndMessages(null);
        try {
            bgExec.shutdownNow();
        } catch (Throwable ignored) {}
        LogStore.removeListener(this);
        RootPowerKeyWatcher.removeStateListener(powerWatcherListener);
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener);
            Shizuku.removeBinderDeadListener(binderDeadListener);
            Shizuku.removeRequestPermissionResultListener(permResultListener);
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private void runBg(Runnable task) {
        try {
            if (!bgExec.isShutdown()) {
                bgExec.execute(task);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == DonateSheet.REQ_WRITE_STORAGE) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                DonateSheet.saveDonateQrAsync(getApplicationContext(), ok -> {
                    if (isFinishing() || isDestroyed()) return;
                    toast(ok ? "已保存至系统相册（Pictures/GVoice Air）"
                            : "保存失败，请直接截屏后使用微信或支付宝扫一扫");
                });
            } else {
                toast("未授予存储权限，可直接截屏后用微信或支付宝扫一扫");
            }
        }
    }

    @Override
    public void onLogUpdated() {
        refreshLogs();
    }

    private void setupEdgeToEdge() {
        try {
            Window w = getWindow();
            if (w == null) return;
            w.getDecorView();
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 29) {
                w.setNavigationBarContrastEnforced(false);
                w.setStatusBarContrastEnforced(false);
            }
            if (Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                        ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                w.setAttributes(lp);
            }
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false);
                WindowInsetsController ctrl = w.getInsetsController();
                if (ctrl != null) {
                    int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ctrl.setSystemBarsAppearance(theme.dark ? 0 : mask, mask);
                }
            } else {
                int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
                if (!theme.dark) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                            | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                w.getDecorView().setSystemUiVisibility(flags);
            }
        } catch (Throwable e) {
            LogStore.warn("沉浸栏适配降级: " + e.getMessage());
        }
    }

    private void buildUi() {
        glassCards.clear();
        slotSwitches.clear();
        heroAiChips.clear();

        FrameLayout shell = new FrameLayout(this);
        shell.setBackground(new GlassUiKit.AmbientBackdropDrawable(theme));

        final int padH = dp(16);

        // === 页面 0：功能页 ===
        featurePageScroll = new ScrollView(this);
        featurePageScroll.setFillViewport(true);
        featurePageScroll.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        featurePageScroll.setVerticalScrollBarEnabled(false);

        final LinearLayout featureRoot = new LinearLayout(this);
        featureRoot.setOrientation(LinearLayout.VERTICAL);
        featureRoot.setPadding(padH, dp(52), padH, dp(104));
        featurePageScroll.addView(featureRoot, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        buildHeader(featureRoot, "GVoice Air", "Root / 免 Root 全品牌多 AI 直唤 · 官方助手拦截", true);
        buildHeroTriggerCard(featureRoot);
        buildOfficialInterceptCard(featureRoot);
        buildKeyBindingsCard(featureRoot);
        buildRootModeCard(featureRoot);

        shell.addView(featurePageScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // === 页面 1：设置页 ===
        settingsPageScroll = new ScrollView(this);
        settingsPageScroll.setFillViewport(true);
        settingsPageScroll.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        settingsPageScroll.setVerticalScrollBarEnabled(false);
        settingsPageScroll.setVisibility(View.GONE);

        final LinearLayout settingsRoot = new LinearLayout(this);
        settingsRoot.setOrientation(LinearLayout.VERTICAL);
        settingsRoot.setPadding(padH, dp(52), padH, dp(104));
        settingsPageScroll.addView(settingsRoot, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        buildHeader(settingsRoot, "设置", "权限体检、全品牌冲突避让、玻璃外观、更新日志与诊断日志", false);
        buildEnvCard(settingsRoot);
        buildKeepAliveCard(settingsRoot);
        buildConflictGuardCard(settingsRoot);
        buildEngineCard(settingsRoot);
        buildGlassAppearanceCard(settingsRoot);
        buildChangelogCard(settingsRoot);
        buildLogCard(settingsRoot);
        buildDonateCard(settingsRoot);

        TextView footer = new TextView(this);
        footer.setText("GVoice Air " + ChangelogRegistry.CURRENT_VERSION + " · Android 8–17 全品牌适配 · Root / 免 Root 双模");
        footer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        footer.setTextColor(theme.textMuted);
        footer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = dp(6);
        settingsRoot.addView(footer, flp);

        shell.addView(settingsPageScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // === 二级菜单页面：更新日志与实时诊断日志（从右侧滑入，隐藏底部栏，支持系统返回手势） ===
        changelogSubPage = buildChangelogSubPageView();
        changelogSubPage.setVisibility(View.GONE);
        shell.addView(changelogSubPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        logSubPage = buildLogSubPageView();
        logSubPage.setVisibility(View.GONE);
        shell.addView(logSubPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // === 顶部状态栏柔化渐变遮罩（防止滚动时内容与状态栏文字打架） ===
        topStatusScrim = new View(this);
        GradientDrawable scrim = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{
                        GlassUiKit.withAlpha(theme.bgBase, 235),
                        GlassUiKit.withAlpha(theme.bgBase, 150),
                        0x00000000
                });
        topStatusScrim.setBackground(scrim);
        shell.addView(topStatusScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52), Gravity.TOP));

        // === 底部水滴玻璃滑动栏（纯净中性光学玻璃 + 自绘矢量图标 + 抛物线水滴预览吸附） ===
        shell.setClipChildren(false);
        bottomDock = new GlassUiKit.FloatingGlassDockView(
                this, theme,
                new String[]{"功能", "设置"},
                new VectorIcons.Icon[]{VectorIcons.Icon.DOCK_FEATURES, VectorIcons.Icon.DOCK_SETTINGS}
        );
        final FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(
                dp(266), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dockLp.bottomMargin = dp(10);
        bottomDock.setOnTabChangeListener(this::switchToTab);
        shell.addView(bottomDock, dockLp);

        // 安全区 Insets 适配
        shell.setOnApplyWindowInsetsListener((v, insets) -> {
            int barTop = dp(24);
            int barBot = dp(16);
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                barTop = bars.top;
                barBot = bars.bottom;
            } else {
                barTop = insets.getSystemWindowInsetTop();
                barBot = insets.getSystemWindowInsetBottom();
            }
            int contentTop = barTop + dp(14);
            int contentBot = barBot + dp(96);
            featureRoot.setPadding(padH, contentTop, padH, contentBot);
            settingsRoot.setPadding(padH, contentTop, padH, contentBot);
            if (logSubPage != null) {
                logSubPage.setPadding(padH, contentTop, padH, barBot + dp(16));
            }
            if (changelogSubPage != null) {
                changelogSubPage.setPadding(padH, contentTop, padH, barBot + dp(16));
            }

            ViewGroup.LayoutParams slp = topStatusScrim.getLayoutParams();
            slp.height = barTop + dp(22);
            topStatusScrim.setLayoutParams(slp);

            FrameLayout.LayoutParams dlp = (FrameLayout.LayoutParams) bottomDock.getLayoutParams();
            dlp.bottomMargin = barBot + dp(8);
            bottomDock.setLayoutParams(dlp);
            return insets;
        });

        setContentView(shell);
    }

    private boolean isReducedMotionEnabled() {
        try {
            return Settings.Global.getFloat(getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void switchToTab(int tabIndex) {
        if (tabIndex == currentTab) return;
        final int prevTab = currentTab;
        currentTab = tabIndex;
        final int seq = ++tabAnimSeq;
        final View showView = (tabIndex == 0) ? featurePageScroll : settingsPageScroll;
        final View hideView = (tabIndex == 0) ? settingsPageScroll : featurePageScroll;
        if (showView == null || hideView == null) return;

        showView.animate().cancel();
        hideView.animate().cancel();

        if (isReducedMotionEnabled()) {
            hideView.setVisibility(View.GONE);
            hideView.setAlpha(1f);
            hideView.setTranslationX(0f);
            hideView.setScaleX(1f);
            hideView.setScaleY(1f);

            showView.setAlpha(1f);
            showView.setTranslationX(0f);
            showView.setScaleX(1f);
            showView.setScaleY(1f);
            showView.setVisibility(View.VISIBLE);
        } else {
            // 双页协同物理交错滑入（告别旧版先 GONE 再淡入的僵硬生切感）
            final float dir = (tabIndex > prevTab) ? 1f : -1f;
            final PathInterpolator outEase = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);
            final PathInterpolator inEase = new PathInterpolator(0.18f, 1.0f, 0.30f, 1.0f);

            hideView.setVisibility(View.VISIBLE);
            hideView.animate()
                    .alpha(0f)
                    .translationX(-dir * dp(28))
                    .scaleX(0.985f)
                    .scaleY(0.985f)
                    .setDuration(235)
                    .setInterpolator(outEase)
                    .withEndAction(() -> {
                        if (seq == tabAnimSeq) {
                            hideView.setVisibility(View.GONE);
                            hideView.setAlpha(1f);
                            hideView.setTranslationX(0f);
                            hideView.setScaleX(1f);
                            hideView.setScaleY(1f);
                        }
                    })
                    .start();

            showView.setVisibility(View.VISIBLE);
            showView.setAlpha(0f);
            showView.setTranslationX(dir * dp(36));
            showView.setScaleX(0.988f);
            showView.setScaleY(0.988f);
            showView.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(295)
                    .setInterpolator(inEase)
                    .start();
        }

        if (tabIndex == 1) {
            refreshEnv();
            refreshLogs();
        }
    }

    private void buildHeader(LinearLayout parent, String titleText, String subText, boolean showDeviceBadge) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = dp(14);
        parent.addView(box, blp);

        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(theme.textPrimary);
        box.addView(title);

        TextView sub = new TextView(this);
        sub.setText(subText);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        sub.setTextColor(theme.textSecondary);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(3);
        box.addView(sub, slp);

        if (showDeviceBadge) {
            LinearLayout badge = new LinearLayout(this);
            badge.setOrientation(LinearLayout.HORIZONTAL);
            badge.setGravity(Gravity.CENTER_VERTICAL);
            badge.setPadding(dp(11), dp(5), dp(12), dp(5));
            badge.setBackground(GlassUiKit.makeSoftPillBg(
                    this,
                    GlassUiKit.withAlpha(theme.accent, theme.dark ? 44 : 22),
                    GlassUiKit.withAlpha(theme.accent, theme.dark ? 96 : 64),
                    20f));

            ImageView devIc = new ImageView(this);
            devIc.setImageDrawable(VectorIcons.of(this, VectorIcons.Icon.PHONE_CHIP, theme.accent, 13.5f));
            LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(13.5f), dp(13.5f));
            icLp.rightMargin = dp(6);
            badge.addView(devIc, icLp);

            TextView badgeTv = new TextView(this);
            badgeTv.setText(theme.device.badge());
            badgeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            badgeTv.setTextColor(theme.accent);
            badgeTv.setTypeface(Typeface.DEFAULT_BOLD);
            badge.addView(badgeTv);

            LinearLayout.LayoutParams bdlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bdlp.topMargin = dp(9);
            box.addView(badge, bdlp);
        }
    }

    private void buildHeroTriggerCard(LinearLayout parent) {
        LinearLayout card = addGlassCard(
                parent,
                "首选 AI 快捷唤起",
                "主按钮、语音拦截、音量键与快捷磁贴统一联动当前默认 AI",
                null, null
        );

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(btnRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        String initialTarget = Prefs.getInterceptReplaceTarget(this);
        boolean initialShowCts = shouldShowSecondaryCtsButton(initialTarget);
        heroPrimaryBtn = makeIconActionButton(
                VectorIcons.iconForAiTarget(initialTarget),
                AiTargetCatalog.shortName(initialTarget),
                true, 13.5f, 16.5f);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(0, dp(45), 1f);
        vlp.rightMargin = initialShowCts ? dp(8) : 0;
        heroPrimaryBtn.container.setOnClickListener(v -> runTestTarget(Prefs.getInterceptReplaceTarget(this)));
        btnRow.addView(heroPrimaryBtn.container, vlp);

        heroCtsBtn = makeIconActionButton(
                VectorIcons.Icon.CIRCLE_SEARCH,
                "谷歌圈搜",
                false, 13.5f, 16.5f);
        heroCtsBtn.iconIv.setImageDrawable(VectorIcons.of(this, VectorIcons.Icon.CIRCLE_SEARCH, theme.accent, 16.5f));
        heroCtsBtn.labelTv.setTextColor(theme.accent);
        heroCtsBtn.container.setBackground(GlassUiKit.makeSoftPillBg(
                this,
                GlassUiKit.withAlpha(theme.accent, theme.dark ? 42 : 22),
                GlassUiKit.withAlpha(theme.accent, theme.dark ? 96 : 66),
                14f));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(45), 1f);
        heroCtsBtn.container.setOnClickListener(v -> runTestTarget(Prefs.TARGET_CTS));
        heroCtsBtn.container.setVisibility(initialShowCts ? View.VISIBLE : View.GONE);
        btnRow.addView(heroCtsBtn.container, clp);

        // 精致折叠模型选择器（纯净中性 Inset 触发栏 + 2列规整网格，包含「谷歌圈搜」可供一键绑定手势/磁贴）
        List<AiTargetCatalog.AiItem> selectable = AiTargetCatalog.installedQuickList(this);

        LinearLayout modelBar = new LinearLayout(this);
        modelBar.setOrientation(LinearLayout.HORIZONTAL);
        modelBar.setGravity(Gravity.CENTER_VERTICAL);
        modelBar.setPadding(dp(13), dp(10), dp(12), dp(10));
        modelBar.setBackground(GlassUiKit.makeSoftPillBg(
                this, theme.insetFill, theme.insetStroke, 15f));
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mbLp.topMargin = dp(10);
        card.addView(modelBar, mbLp);

        TextView modelLbl = new TextView(this);
        modelLbl.setText("默认 AI 模型");
        modelLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        modelLbl.setTypeface(Typeface.DEFAULT_BOLD);
        modelLbl.setTextColor(theme.textSecondary);
        modelBar.addView(modelLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        heroModelValueBadge = new TextView(this);
        heroModelValueBadge.setText(AiTargetCatalog.shortName(initialTarget));
        heroModelValueBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        heroModelValueBadge.setTypeface(Typeface.DEFAULT_BOLD);
        heroModelValueBadge.setTextColor(theme.accent);
        heroModelValueBadge.setPadding(dp(10), dp(3.5f), dp(10), dp(3.5f));
        heroModelValueBadge.setBackground(GlassUiKit.makeSoftPillBg(
                this,
                GlassUiKit.withAlpha(theme.accent, theme.dark ? 44 : 22),
                GlassUiKit.withAlpha(theme.accent, theme.dark ? 92 : 66),
                10f));
        modelBar.addView(heroModelValueBadge);

        final TextView modelChevronLabel = new TextView(this);
        modelChevronLabel.setText("切换");
        modelChevronLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        modelChevronLabel.setTypeface(Typeface.DEFAULT_BOLD);
        modelChevronLabel.setTextColor(theme.textSecondary);
        LinearLayout.LayoutParams chvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chvLp.leftMargin = dp(9);
        modelBar.addView(modelChevronLabel, chvLp);

        final ImageView modelChevronIcon = new ImageView(this);
        modelChevronIcon.setImageDrawable(VectorIcons.of(this, VectorIcons.Icon.CHEVRON_DOWN, theme.textSecondary, 14f));
        LinearLayout.LayoutParams ciLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        ciLp.leftMargin = dp(3);
        modelBar.addView(modelChevronIcon, ciLp);

        // 展开后的精致中性模型网格面板
        final LinearLayout modelDrawer = new LinearLayout(this);
        modelDrawer.setOrientation(LinearLayout.VERTICAL);
        modelDrawer.setPadding(dp(10), dp(10), dp(10), dp(10));
        modelDrawer.setBackground(GlassUiKit.makeSoftPillBg(
                this, theme.insetFill, theme.insetStroke, 15f));
        modelDrawer.setVisibility(View.GONE);
        LinearLayout.LayoutParams mdLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mdLp.topMargin = dp(8);
        card.addView(modelDrawer, mdLp);

        for (int i = 0; i < selectable.size(); i += 2) {
            LinearLayout gridRow = new LinearLayout(this);
            gridRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams grLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) grLp.topMargin = dp(7);
            modelDrawer.addView(gridRow, grLp);

            for (int col = 0; col < 2; col++) {
                int idx = i + col;
                if (idx < selectable.size()) {
                    final AiTargetCatalog.AiItem item = selectable.get(idx);
                    TextView chip = new TextView(this);
                    chip.setText(item.shortName);
                    chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                    chip.setTypeface(Typeface.DEFAULT_BOLD);
                    chip.setGravity(Gravity.CENTER);
                    chip.setSingleLine(true);
                    chip.setEllipsize(TextUtils.TruncateAt.END);
                    chip.setPadding(dp(10), dp(9), dp(10), dp(9));
                    LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
                    if (col == 0) chLp.rightMargin = dp(7);
                    chip.setOnClickListener(v -> {
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        Prefs.setInterceptReplaceTarget(this, item.id);
                        syncPrimaryAiViews();
                        heroStatusView.setText("已切换默认 AI 为「" + item.shortName + "」，点击上方主按钮或手势即可唤起");
                        heroStatusView.setTextColor(theme.accent);
                        LogStore.info("首选 AI 切换为 -> " + item.shortName);
                    });
                    chip.setOnLongClickListener(v -> {
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        Prefs.setInterceptReplaceTarget(this, item.id);
                        syncPrimaryAiViews();
                        runTestTarget(item.id);
                        return true;
                    });
                    heroAiChips.put(item.id, chip);
                    gridRow.addView(chip, chLp);
                } else {
                    View spacer = new View(this);
                    gridRow.addView(spacer, new LinearLayout.LayoutParams(0, dp(38), 1f));
                }
            }
        }

        // 网格底部「查看全部模型」精致行按钮
        LinearLayout btnAllModels = makeTrailingIconButton("查看全部模型（含未安装）", VectorIcons.Icon.CHEVRON_RIGHT);
        LinearLayout.LayoutParams amLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(37));
        amLp.topMargin = selectable.isEmpty() ? 0 : dp(9);
        btnAllModels.setOnClickListener(v -> showAiTargetPicker("选择默认 AI", false,
                Prefs.getInterceptReplaceTarget(this), id -> {
                    Prefs.setInterceptReplaceTarget(this, id);
                    syncPrimaryAiViews();
                    heroStatusView.setText("默认 AI 已切换为「" + AiTargetCatalog.shortName(id) + "」");
                    heroStatusView.setTextColor(theme.accent);
                }));
        modelDrawer.addView(btnAllModels, amLp);

        modelBar.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            boolean expand = modelDrawer.getVisibility() != View.VISIBLE;
            modelDrawer.animate().cancel();
            modelDrawer.setVisibility(expand ? View.VISIBLE : View.GONE);
            if (expand && !isReducedMotionEnabled()) {
                modelDrawer.setAlpha(0f);
                modelDrawer.setTranslationY(-dp(8));
                modelDrawer.animate().alpha(1f).translationY(0f).setDuration(210)
                        .setInterpolator(new PathInterpolator(0.20f, 1.0f, 0.32f, 1.0f)).start();
            } else {
                modelDrawer.setAlpha(1f);
                modelDrawer.setTranslationY(0f);
            }
            modelChevronLabel.setText(expand ? "收起" : "切换");
            modelChevronIcon.setImageDrawable(VectorIcons.of(
                    this,
                    expand ? VectorIcons.Icon.CHEVRON_UP : VectorIcons.Icon.CHEVRON_DOWN,
                    theme.textSecondary, 14f));
        });

        heroStatusView = new TextView(this);
        heroStatusView.setText("点上方「切换」展开本机 " + selectable.size() + " 个 AI 模型，长按模型胶囊可直接试唤。");
        heroStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        heroStatusView.setTextColor(theme.textSecondary);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(9);
        card.addView(heroStatusView, stLp);
    }

    /**
     * 仅在默认 AI 为 Google 语音 / Gemini 时于右侧并排显示「谷歌圈搜」副按钮；
     * 若主按钮本身已是「谷歌圈搜」或非 Google 模型，则自动隐藏副按钮并将主按钮通栏放大。
     */
    private static boolean shouldShowSecondaryCtsButton(String targetId) {
        return Prefs.TARGET_GOOGLE_VOICE.equals(targetId)
                || Prefs.TARGET_GEMINI_APP.equals(targetId);
    }

    private void syncPrimaryAiViews() {
        String primaryId = Prefs.getInterceptReplaceTarget(this);
        String shortName = AiTargetCatalog.shortName(primaryId);
        boolean showCts = shouldShowSecondaryCtsButton(primaryId);
        if (heroPrimaryBtn != null) {
            heroPrimaryBtn.labelTv.setText(shortName);
            heroPrimaryBtn.iconIv.setImageDrawable(
                    VectorIcons.of(this, VectorIcons.iconForAiTarget(primaryId), theme.ctaText, 16.5f));
            ViewGroup.LayoutParams rawLp = heroPrimaryBtn.container.getLayoutParams();
            if (rawLp instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) rawLp;
                lp.rightMargin = showCts ? dp(8) : 0;
                heroPrimaryBtn.container.setLayoutParams(lp);
            }
        }
        if (heroCtsBtn != null) {
            heroCtsBtn.container.setVisibility(showCts ? View.VISIBLE : View.GONE);
        }
        if (heroModelValueBadge != null) {
            heroModelValueBadge.setText(shortName);
        }
        syncRootModeViews();
        VolumeKeyAccessibilityService.syncServiceInfoIfRunning(this);
        for (Map.Entry<String, TextView> e : heroAiChips.entrySet()) {
            boolean active = e.getKey().equals(primaryId);
            TextView chip = e.getValue();
            chip.setText(AiTargetCatalog.shortName(e.getKey()));
            if (active) {
                chip.setTextColor(theme.accent);
                chip.setBackground(GlassUiKit.makeSoftPillBg(
                        this,
                        theme.dark ? GlassUiKit.withAlpha(theme.accent, 38) : 0xFFFFFFFF,
                        GlassUiKit.withAlpha(theme.accent, theme.dark ? 120 : 110),
                        12f));
            } else {
                chip.setTextColor(theme.textSecondary);
                chip.setBackground(GlassUiKit.makeSoftPillBg(
                        this,
                        theme.dark ? 0xFF20232D : 0xFFEAEDF2,
                        theme.dark ? 0x22FFFFFF : 0x1212141A,
                        12f));
            }
        }
    }

    /**
     * 功能页专属：旗舰级 Root 系统层模式中心（参考 SIM Air 提权架构设计，兼容 Magisk / KernelSU / APatch）。
     */
    private void buildRootModeCard(LinearLayout parent) {
        LinearLayout card = addGlassCard(parent, null, null, null, null);

        // 1. 顶部带矢量盾牌角标的标题行
        LinearLayout headRow = new LinearLayout(this);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(headRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout iconWrap = new FrameLayout(this);
        rootHeaderIconBg = iconWrap;
        int iconBoxSz = dp(34);
        LinearLayout.LayoutParams iwbLp = new LinearLayout.LayoutParams(iconBoxSz, iconBoxSz);
        iwbLp.rightMargin = dp(10);
        rootHeaderIconIv = new ImageView(this);
        FrameLayout.LayoutParams rhiLp = new FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER);
        iconWrap.addView(rootHeaderIconIv, rhiLp);
        headRow.addView(iconWrap, iwbLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView tvTitle = new TextView(this);
        tvTitle.setText("Root 系统层模式");
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(theme.textPrimary);
        titleCol.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setText("UID 0 直改默认助理与电源键 · 自动备份无损还原");
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvSub.setTextColor(theme.textSecondary);
        titleCol.addView(tvSub);
        headRow.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        rootBadgeTv = new TextView(this);
        rootBadgeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        rootBadgeTv.setTypeface(Typeface.DEFAULT_BOLD);
        rootBadgeTv.setPadding(dp(9), dp(3.5f), dp(9), dp(3.5f));
        headRow.addView(rootBadgeTv);

        // 2. SIM Air 风格三格实时诊断仪表条（始终可见，一眼看清通道/策略/备份状态）
        LinearLayout teleStrip = new LinearLayout(this);
        teleStrip.setOrientation(LinearLayout.HORIZONTAL);
        teleStrip.setPadding(dp(8), dp(9), dp(8), dp(9));
        teleStrip.setBackground(GlassUiKit.makeSoftPillBg(
                this, theme.insetFill, theme.insetStroke, 14f));
        LinearLayout.LayoutParams tsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tsLp.topMargin = dp(11);
        tsLp.bottomMargin = dp(6);
        card.addView(teleStrip, tsLp);

        rootTeleChannelTv = addRootTelemetryCell(teleStrip, "提权通道");
        addVerticalHairline(teleStrip);
        rootTelePowerTv = addRootTelemetryCell(teleStrip, "电源键策略");
        addVerticalHairline(teleStrip);
        rootTeleBackupTv = addRootTelemetryCell(teleStrip, "系统快照");

        // 3. 主开关
        rootModeSwitch = addSwitchRow(card,
                "启用 Root 系统层直改",
                "兼容 Magisk / KernelSU / APatch，关闭时自动无缝回退免 Root / Shizuku",
                Prefs.isRootModeEnabled(this),
                this::onRootModeSwitchChanged);

        // 4. 已启用 Root 后的专业系统层工具箱
        rootControlBox = new LinearLayout(this);
        rootControlBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rclp.topMargin = dp(8);
        card.addView(rootControlBox, rclp);

        TextView pwrLbl = new TextView(this);
        pwrLbl.setText("长按电源键写入策略（自动适配 " + oemProfile.romName + "）");
        pwrLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        pwrLbl.setTypeface(Typeface.DEFAULT_BOLD);
        pwrLbl.setTextColor(theme.textSecondary);
        LinearLayout.LayoutParams plLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plLp.bottomMargin = dp(6);
        rootControlBox.addView(pwrLbl, plLp);

        boolean patchPwr = Prefs.isRootPatchPowerKey(this);
        rootPowerKeySeg = new GlassUiKit.PillSegmentView(
                this, theme,
                new String[]{"直唤默认 AI", "仅改默认助理"},
                patchPwr ? 0 : 1);
        rootPowerKeySeg.setOnSelectListener(idx -> {
            boolean wantPwr = (idx == 0);
            Prefs.setRootPatchPowerKey(this, wantPwr);
            if (wantPwr) {
                RootPowerKeyWatcher.syncState(this);
            } else {
                RootPowerKeyWatcher.stop();
            }
            LogStore.info("Root 电源键策略设为: " + (wantPwr ? "直唤默认 AI（含底层直通）" : "仅改默认助理(保留原厂电源键)"));
            syncRootModeViews();
        });
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        segLp.bottomMargin = dp(10);
        rootControlBox.addView(rootPowerKeySeg, segLp);

        // 统一 2×2 等宽等高网格（40dp 高 · 1:1 等宽 · 8dp 间距）
        btnRootApplySys = makeGridActionButton("写入助理与电源键", true);
        btnRootApplySys.setOnClickListener(v -> runRootApplyAssistantAndPowerKey());
        TextView btnRootA11y = makeGridActionButton("Root 强开无障碍", false);
        btnRootA11y.setOnClickListener(v -> handleA11yViaShizuku());
        addUniformButtonPair(rootControlBox, btnRootApplySys, btnRootA11y, 0);

        btnRootFreeze = makeGridActionButton("冻结自带官方助手", false);
        btnRootFreeze.setOnClickListener(v -> runRootFreezeToggle());
        IconButtonHandle btnRollback = makeIconActionButton(VectorIcons.Icon.RESET, "一键无损还原", false, 12.5f, 14f);
        btnRollback.container.setOnClickListener(v -> runRootRollback());
        addUniformButtonPair(rootControlBox, btnRootFreeze, btnRollback.container, 8);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = dp(9);
        rootControlBox.addView(statusRow, srLp);

        rootStatusTv = new TextView(this);
        rootStatusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        rootStatusTv.setLineSpacing(dp(2f), 1f);
        rootStatusTv.setTextColor(theme.textSecondary);
        LinearLayout.LayoutParams rstLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rstLp.rightMargin = dp(8);
        statusRow.addView(rootStatusTv, rstLp);

        TextView btnRetestRoot = new TextView(this);
        btnRetestRoot.setText("自检授权");
        btnRetestRoot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        btnRetestRoot.setTypeface(Typeface.DEFAULT_BOLD);
        btnRetestRoot.setTextColor(theme.accent);
        btnRetestRoot.setPadding(dp(10), dp(5), dp(10), dp(5));
        btnRetestRoot.setBackground(GlassUiKit.makeSoftPillBg(
                this,
                GlassUiKit.withAlpha(theme.accent, theme.dark ? 42 : 20),
                GlassUiKit.withAlpha(theme.accent, theme.dark ? 88 : 64),
                11f));
        btnRetestRoot.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            runRootProbeCheck(false);
        });
        statusRow.addView(btnRetestRoot);

        // 5. 未开启 Root 时的紧凑状态引导栏（有内容不空洞，支持一键探测 su）
        rootUnrootedBox = new LinearLayout(this);
        rootUnrootedBox.setOrientation(LinearLayout.HORIZONTAL);
        rootUnrootedBox.setGravity(Gravity.CENTER_VERTICAL);
        rootUnrootedBox.setPadding(dp(11), dp(8), dp(10), dp(8));
        rootUnrootedBox.setBackground(GlassUiKit.makeSoftPillBg(
                this, theme.insetFill, theme.insetStroke, 13f));
        LinearLayout.LayoutParams ubLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ubLp.topMargin = dp(8);
        card.addView(rootUnrootedBox, ubLp);

        TextView unrootTip = new TextView(this);
        unrootTip.setText("免 Root 设备无需开启，可直接使用下方官方拦截、音量键与 Shizuku 通道");
        unrootTip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
        unrootTip.setLineSpacing(dp(2f), 1f);
        unrootTip.setTextColor(theme.textSecondary);
        LinearLayout.LayoutParams utLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        utLp.rightMargin = dp(8);
        rootUnrootedBox.addView(unrootTip, utLp);

        TextView btnProbeRoot = new TextView(this);
        btnProbeRoot.setText("检测 Root");
        btnProbeRoot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        btnProbeRoot.setTypeface(Typeface.DEFAULT_BOLD);
        btnProbeRoot.setTextColor(theme.accent);
        btnProbeRoot.setPadding(dp(10), dp(5), dp(10), dp(5));
        btnProbeRoot.setBackground(GlassUiKit.makeSoftPillBg(
                this,
                GlassUiKit.withAlpha(theme.accent, theme.dark ? 42 : 20),
                GlassUiKit.withAlpha(theme.accent, theme.dark ? 88 : 64),
                11f));
        btnProbeRoot.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            runRootProbeCheck(true);
        });
        rootUnrootedBox.addView(btnProbeRoot);
    }

    private TextView addRootTelemetryCell(LinearLayout parent, String label) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(4), dp(1), dp(4), dp(1));

        TextView tvLbl = new TextView(this);
        tvLbl.setText(label);
        tvLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tvLbl.setTextColor(theme.textMuted);
        tvLbl.setGravity(Gravity.CENTER);
        col.addView(tvLbl);

        TextView tvVal = new TextView(this);
        tvVal.setText("—");
        tvVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvVal.setTypeface(Typeface.DEFAULT_BOLD);
        tvVal.setTextColor(theme.textPrimary);
        tvVal.setSingleLine(true);
        tvVal.setEllipsize(TextUtils.TruncateAt.END);
        tvVal.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams vlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vlLp.topMargin = dp(2.5f);
        col.addView(tvVal, vlLp);

        parent.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return tvVal;
    }

    private void addVerticalHairline(LinearLayout parent) {
        View line = new View(this);
        line.setBackgroundColor(theme.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.max(1, dp(0.75f)), dp(24));
        lp.gravity = Gravity.CENTER_VERTICAL;
        parent.addView(line, lp);
    }

    private void runRootProbeCheck(boolean autoEnableOnGrant) {
        if (rootSwitchBusy) return;
        rootSwitchBusy = true;
        toast("正在检测 Root (UID 0) 环境…");
        runBg(() -> {
            boolean granted = RootBridge.checkAndRequestRoot();
            mainHandler.post(() -> {
                rootSwitchBusy = false;
                if (isDestroyed() || isFinishing()) return;
                if (granted) {
                    if (autoEnableOnGrant) {
                        Prefs.setRootModeEnabled(this, true);
                        if (rootModeSwitch != null) rootModeSwitch.setChecked(true, true);
                    }
                    RootPowerKeyWatcher.syncState(this);
                    LogStore.ok("Root 自检通过：" + RootBridge.getManagerLabel());
                    toast("Root 已授权：" + RootBridge.getManagerLabel());
                } else {
                    LogStore.info("Root 检测结果：当前设备未 Root 或未授予 su 权限");
                    toast("未检测到可用 Root（可直接使用 Shizuku 免 Root 通道）");
                }
                syncRootModeViews();
                refreshEnv();
            });
        });
    }

    private void onRootModeSwitchChanged(boolean enable) {
        if (rootSwitchBusy) return;
        if (!enable) {
            Prefs.setRootModeEnabled(this, false);
            RootPowerKeyWatcher.stop();
            LogStore.info("已关闭 Root 系统层模式，切回免 Root / Shizuku 通道");
            syncRootModeViews();
            refreshEnv();
            return;
        }
        rootSwitchBusy = true;
        toast("正在申请 Root (UID 0) 权限…");
        runBg(() -> {
            boolean granted = RootBridge.checkAndRequestRoot();
            if (granted) {
                Prefs.setRootModeEnabled(this, true);
                RootPowerKeyWatcher.syncState(this);
            }
            mainHandler.post(() -> {
                rootSwitchBusy = false;
                if (isDestroyed() || isFinishing()) return;
                if (granted) {
                    Prefs.setRootModeEnabled(this, true);
                    LogStore.ok("Root 模式已启用：" + RootBridge.getManagerLabel());
                    toast("Root 模式已开启：" + RootBridge.getManagerLabel());
                } else {
                    Prefs.setRootModeEnabled(this, false);
                    if (rootModeSwitch != null) rootModeSwitch.setChecked(false, true);
                    LogStore.warn("Root 申请未通过或设备未 Root，保持免 Root 模式");
                    toast("未检测到 Root 或授权被拒绝（未 Root 设备可直接用免 Root / Shizuku 模式）");
                }
                syncRootModeViews();
                refreshEnv();
            });
        });
    }

    private void syncRootModeViews() {
        if (rootBadgeTv == null || rootControlBox == null) return;
        boolean enabled = Prefs.isRootModeEnabled(this);
        boolean granted = RootBridge.isGrantedCached();
        boolean hasSu = RootBridge.hasSuBinary();
        boolean patchPwr = Prefs.isRootPatchPowerKey(this);
        boolean pwrWatcherOn = RootPowerKeyWatcher.isActive();
        Set<String> frozen = RootSystemPatcher.getEffectiveFrozenPackages(this, oemProfile);

        int iconAccent;
        if (enabled && granted) {
            iconAccent = theme.ok;
            setBadge(rootBadgeTv, "UID 0 已授权", theme.ok);
            rootControlBox.setVisibility(View.VISIBLE);
            if (rootUnrootedBox != null) rootUnrootedBox.setVisibility(View.GONE);
        } else if (enabled) {
            iconAccent = theme.warn;
            setBadge(rootBadgeTv, "待校验 Root", theme.warn);
            rootControlBox.setVisibility(View.VISIBLE);
            if (rootUnrootedBox != null) rootUnrootedBox.setVisibility(View.GONE);
        } else if (hasSu) {
            iconAccent = theme.accent;
            setBadge(rootBadgeTv, "检测到 su", theme.accent);
            rootControlBox.setVisibility(View.GONE);
            if (rootUnrootedBox != null) rootUnrootedBox.setVisibility(View.VISIBLE);
        } else {
            iconAccent = theme.accent;
            setBadge(rootBadgeTv, "免 Root", theme.textSecondary);
            rootControlBox.setVisibility(View.GONE);
            if (rootUnrootedBox != null) rootUnrootedBox.setVisibility(View.VISIBLE);
        }

        if (rootHeaderIconIv != null && rootHeaderIconBg != null) {
            rootHeaderIconIv.setImageDrawable(VectorIcons.of(this, VectorIcons.Icon.ROOT_SHIELD, iconAccent, 19f));
            rootHeaderIconBg.setBackground(GlassUiKit.makeSoftPillBg(
                    this,
                    GlassUiKit.withAlpha(iconAccent, theme.dark ? 44 : 24),
                    GlassUiKit.withAlpha(iconAccent, theme.dark ? 90 : 62),
                    11f));
        }

        if (rootTeleChannelTv != null) {
            if (enabled && granted) {
                String mgr = RootBridge.getManagerLabel();
                rootTeleChannelTv.setText(mgr.isEmpty() ? "UID 0 就绪" : mgr.replace(" (UID 0)", ""));
                rootTeleChannelTv.setTextColor(theme.ok);
            } else if (hasSu) {
                rootTeleChannelTv.setText("待授权 su");
                rootTeleChannelTv.setTextColor(theme.warn);
            } else {
                rootTeleChannelTv.setText(ShizukuBridge.isGranted() ? "Shizuku 就绪" : "免 Root");
                rootTeleChannelTv.setTextColor(ShizukuBridge.isGranted() ? theme.accent : theme.textSecondary);
            }
        }
        if (rootTelePowerTv != null) {
            if (enabled && granted && patchPwr && pwrWatcherOn) {
                rootTelePowerTv.setText("底层直通中");
                rootTelePowerTv.setTextColor(theme.ok);
            } else {
                rootTelePowerTv.setText(patchPwr ? "直唤默认 AI" : "保留原厂电源");
                rootTelePowerTv.setTextColor(patchPwr ? theme.accent : theme.textSecondary);
            }
        }
        if (rootTeleBackupTv != null) {
            if (!frozen.isEmpty()) {
                rootTeleBackupTv.setText("已冻结 " + frozen.size() + " 项");
                rootTeleBackupTv.setTextColor(theme.warn);
            } else if (Prefs.hasRootBackup(this)) {
                rootTeleBackupTv.setText("已备份可还原");
                rootTeleBackupTv.setTextColor(theme.ok);
            } else {
                rootTeleBackupTv.setText("原厂未改动");
                rootTeleBackupTv.setTextColor(theme.textSecondary);
            }
        }

        if (btnRootApplySys != null) {
            btnRootApplySys.setText(patchPwr ? "写入助理与电源键" : "仅写入默认助理");
        }
        if (btnRootFreeze != null) {
            btnRootFreeze.setText(frozen.isEmpty()
                    ? ("冻结「" + oemProfile.officialAssistantName + "」")
                    : ("恢复已冻结助手(" + frozen.size() + ")"));
        }
        if (rootStatusTv != null) {
            String target = AiTargetCatalog.shortName(Prefs.getInterceptReplaceTarget(this));
            StringBuilder sb = new StringBuilder();
            sb.append("当前联动目标：").append(target);
            sb.append(" · 适配 ").append(oemProfile.romName);
            if (enabled && granted && patchPwr) {
                if (pwrWatcherOn) {
                    sb.append("\n电源键底层直通：运行中 · ").append(RootPowerKeyWatcher.getActiveDeviceSummary());
                } else if (!RootPowerKeyWatcher.getLastStatusMessage().isEmpty()) {
                    sb.append("\n电源键底层直通：").append(RootPowerKeyWatcher.getLastStatusMessage());
                }
            }
            if (!frozen.isEmpty()) {
                sb.append("\n已冻结官方包：").append(TextUtils.join(", ", frozen));
            } else if (Prefs.hasRootBackup(this)) {
                sb.append("\n已自动备份原系统配置，随时可一键无损还原。");
            }
            rootStatusTv.setText(sb.toString());
            rootStatusTv.setTextColor(theme.textSecondary);
        }
    }

    private void runRootApplyAssistantAndPowerKey() {
        String targetId = Prefs.getInterceptReplaceTarget(this);
        toast("正在从系统层直改默认助理与长按电源键…");
        runBg(() -> {
            RootSystemPatcher.PatchResult res = RootSystemPatcher.applySystemAssistantAndPowerKey(this, targetId);
            mainHandler.post(() -> {
                if (isDestroyed() || isFinishing()) return;
                toast(res.summary);
                syncRootModeViews();
                if (rootStatusTv != null) {
                    rootStatusTv.setText((res.ok ? "✓ " : "✕ ") + res.summary);
                    rootStatusTv.setTextColor(res.ok ? theme.ok : theme.err);
                }
                refreshEnv();
            });
        });
    }

    private void runRootFreezeToggle() {
        Set<String> frozen = RootSystemPatcher.getEffectiveFrozenPackages(this, oemProfile);
        if (!frozen.isEmpty()) {
            toast("正在恢复已冻结的官方语音助手…");
            runBg(() -> {
                RootSystemPatcher.PatchResult res = RootSystemPatcher.restoreFrozenOfficialAssistants(this);
                mainHandler.post(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    toast(res.summary);
                    syncRootModeViews();
                    refreshEnv();
                });
            });
            return;
        }
        String targetName = AiTargetCatalog.shortName(Prefs.getInterceptReplaceTarget(this));
        new AlertDialog.Builder(this)
                .setTitle("冻结「" + oemProfile.officialAssistantName + "」？")
                .setMessage("将通过可逆的 pm disable-user 冻结官方自带语音助手弹窗（不删包、不影响系统底层 AI 引擎），彻底消除长按电源键闪屏。\n\n"
                        + "若上方策略为「直唤默认 AI」，GVoice Air 将自动开启 Root 底层电源键直通监听，长按电源键可直接唤起「" + targetName + "」（随时可一键恢复或还原）。")
                .setPositiveButton("确认冻结", (d, w) -> {
                    toast("正在安全冻结官方语音助手…");
                    runBg(() -> {
                        RootSystemPatcher.PatchResult res = RootSystemPatcher.toggleFreezeOfficialAssistant(this);
                        mainHandler.post(() -> {
                            if (isDestroyed() || isFinishing()) return;
                            toast(res.summary);
                            syncRootModeViews();
                            refreshEnv();
                        });
                    });
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void runRootRollback() {
        new AlertDialog.Builder(this)
                .setTitle("一键还原全部系统改动？")
                .setMessage("将恢复所有被冻结的官方语音助手，并将系统默认助理与长按电源键还原至修改前的备份值。")
                .setPositiveButton("立即还原", (d, w) -> {
                    toast("正在还原系统原始配置…");
                    runBg(() -> {
                        RootSystemPatcher.PatchResult res = RootSystemPatcher.rollbackAllRootChanges(this);
                        mainHandler.post(() -> {
                            if (isDestroyed() || isFinishing()) return;
                            toast(res.summary);
                            syncRootModeViews();
                            refreshEnv();
                        });
                    });
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void buildOfficialInterceptCard(LinearLayout parent) {
        LinearLayout card = addGlassCard(
                parent,
                "语音唤醒 · 国产助手拦截",
                "喊「" + oemProfile.wakePhrase + "」或长按电源键唤起" + oemProfile.officialAssistantName + "时，自动检测拦截、释放麦克风并秒切首选 AI（无需音量键）",
                null, null
        );

        // 自动检测状态提示条
        LinearLayout detectBanner = new LinearLayout(this);
        detectBanner.setOrientation(LinearLayout.HORIZONTAL);
        detectBanner.setGravity(Gravity.CENTER_VERTICAL);
        detectBanner.setPadding(dp(11), dp(9), dp(11), dp(9));
        detectBanner.setBackground(GlassUiKit.makeSoftPillBg(
                this,
                GlassUiKit.withAlpha(theme.accent, theme.dark ? 32 : 16),
                GlassUiKit.withAlpha(theme.accent, theme.dark ? 82 : 52),
                13f));
        ImageView waveIc = new ImageView(this);
        waveIc.setImageDrawable(VectorIcons.of(this, VectorIcons.Icon.WAVEFORM, theme.accent, 15f));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(dp(15), dp(15));
        wlp.rightMargin = dp(8);
        detectBanner.addView(waveIc, wlp);

        TextView detectTv = new TextView(this);
        int detectedCount = oemProfile.detectedInstalledOfficialPkgs.size();
        String detectMsg = detectedCount > 0
                ? ("已自动检测 " + oemProfile.romName + " · 唤醒词「" + oemProfile.wakePhrase + "」（命中 " + detectedCount + " 个官方组件）")
                : ("已适配 " + oemProfile.romName + " · 唤醒词「" + oemProfile.wakePhrase + "」（可点下方 15 秒语音捕捉精准录入）");
        detectTv.setText(detectMsg);
        detectTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        detectTv.setTypeface(Typeface.DEFAULT_BOLD);
        detectTv.setTextColor(theme.accent);
        detectBanner.addView(detectTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout.LayoutParams dblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dblp.bottomMargin = dp(8);
        card.addView(detectBanner, dblp);

        addSwitchRow(card,
                "自动检测并拦截「" + oemProfile.officialAssistantName + "」",
                "语音喊「" + oemProfile.wakePhrase + "」或长按电源键弹出时，自动退窗释麦并拉起默认 AI",
                Prefs.isInterceptOfficialEnabled(this),
                v -> {
                    Prefs.setInterceptOfficialEnabled(this, v);
                    VolumeKeyAccessibilityService.syncServiceInfoIfRunning(this);
                    LogStore.info("语音唤醒/官方助手拦截: " + (v ? "已开启" : "已关闭"));
                    if (v && !AssistantSetupHelper.isAccessibilityEnabled(this)) {
                        toast("请先开启 GVoice Air 无障碍服务");
                    }
                });

        addSwitchRow(card,
                "国产圈选自动换谷歌圈选",
                "仅当默认 AI 为 Google / Gemini 时生效：触发本机「" + oemProfile.officialCircleName + "」自动拦截并切换为谷歌圈选",
                Prefs.isInterceptCircleToGoogleEnabled(this),
                v -> {
                    Prefs.setInterceptCircleToGoogleEnabled(this, v);
                    VolumeKeyAccessibilityService.syncServiceInfoIfRunning(this);
                    LogStore.info("国产圈选自动换谷歌圈选: " + (v ? "已开启" : "已关闭"));
                    if (v && !AssistantSetupHelper.isAccessibilityEnabled(this)) {
                        toast("请先开启 GVoice Air 无障碍服务");
                    }
                });

        addSwitchRow(card,
                "悬浮语音窗深度扫描（语音唤醒推荐）",
                "捕获底部语音条 / 悬浮球 / 圈选遮罩等非全屏窗口，显著提升拦截命中率",
                Prefs.isInterceptOverlayScanEnabled(this),
                v -> {
                    Prefs.setInterceptOverlayScanEnabled(this, v);
                    VolumeKeyAccessibilityService.syncServiceInfoIfRunning(this);
                });

        addSwitchRow(card,
                "Shizuku / Root 强力释麦与减闪屏",
                "拦截瞬间 force-stop 国产助手，避免占用麦克风并显著减少闪屏",
                Prefs.isInterceptForceStopWithShizuku(this),
                v -> Prefs.setInterceptForceStopWithShizuku(this, v));

        interceptPkgsText = new TextView(this);
        interceptPkgsText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        interceptPkgsText.setTextColor(theme.textSecondary);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(8);
        card.addView(interceptPkgsText, plp);

        captureStatusText = new TextView(this);
        captureStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        captureStatusText.setTextColor(theme.accent);
        captureStatusText.setVisibility(View.GONE);
        LinearLayout.LayoutParams cslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cslp.topMargin = dp(6);
        card.addView(captureStatusText, cslp);

        LinearLayout capRow = new LinearLayout(this);
        capRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crlp.topMargin = dp(10);
        card.addView(capRow, crlp);

        TextView btnCap = makeGridActionButton("自动捕捉语音/圈选包名 (15秒)", false);
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        btnCap.setOnClickListener(v -> {
            if (!AssistantSetupHelper.isAccessibilityEnabled(this)) {
                toast("请先开启无障碍服务再捕捉");
                AssistantSetupHelper.openAccessibilitySettings(this);
                return;
            }
            VolumeKeyAccessibilityService.startCaptureWindow(15000L, () -> mainHandler.post(this::refreshInterceptInfo));
            toast("已开始捕捉：请喊「" + oemProfile.wakePhrase + "」、长按电源键或触发一次「" + oemProfile.officialCircleName + "」");
            refreshInterceptInfo();
        });
        capRow.addView(btnCap, b1);

        LinearLayout capActionRow = new LinearLayout(this);
        capActionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams carLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        carLp.topMargin = dp(8);
        card.addView(capActionRow, carLp);

        btnCaptureAdd = makeGridActionButton("加入语音拦截", true);
        btnCaptureAdd.setVisibility(View.GONE);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, dp(38), 1f);
        b2.rightMargin = dp(8);
        btnCaptureAdd.setOnClickListener(v -> {
            String pkg = VolumeKeyAccessibilityService.getLastCapturedPkg();
            if (!pkg.isEmpty()) {
                Prefs.addCustomInterceptPackage(this, pkg);
                LogStore.ok("已将 [" + pkg + "] 加入语音/官方助手拦截列表");
                toast("已加入语音拦截: " + pkg);
                refreshInterceptInfo();
            }
        });
        capActionRow.addView(btnCaptureAdd, b2);

        btnCaptureAddCircle = makeGridActionButton("加入圈选替换", false);
        btnCaptureAddCircle.setVisibility(View.GONE);
        LinearLayout.LayoutParams b3 = new LinearLayout.LayoutParams(0, dp(38), 1f);
        btnCaptureAddCircle.setOnClickListener(v -> {
            String pkg = VolumeKeyAccessibilityService.getLastCapturedPkg();
            if (!pkg.isEmpty()) {
                Prefs.addCustomCirclePackage(this, pkg);
                LogStore.ok("已将 [" + pkg + "] 加入国产圈选替换列表");
                toast("已加入圈选替换: " + pkg);
                refreshInterceptInfo();
            }
        });
        capActionRow.addView(btnCaptureAddCircle, b3);
    }

    private void buildKeyBindingsCard(LinearLayout parent) {
        LinearLayout card = addGlassCard(
                parent,
                "实体按键手势",
                "点按 100% 原生调音量 · 唤起 AI 自动精准还原原音量（适配 150 级精细音量）",
                "重置默认",
                v -> resetAllKeyBindingsWithFeedback()
        );

        LinearLayout oemBanner = new LinearLayout(this);
        oemBanner.setOrientation(LinearLayout.HORIZONTAL);
        oemBanner.setGravity(Gravity.TOP);
        oemBanner.setPadding(dp(11), dp(9), dp(11), dp(9));
        oemBanner.setBackground(GlassUiKit.makeSoftPillBg(
                this, theme.insetFill, theme.insetStroke, 13f));
        ImageView oemIc = new ImageView(this);
        oemIc.setImageDrawable(VectorIcons.of(this, VectorIcons.Icon.PHONE_CHIP, theme.accent, 14.5f));
        LinearLayout.LayoutParams oicLp = new LinearLayout.LayoutParams(dp(14.5f), dp(14.5f));
        oicLp.rightMargin = dp(7);
        oicLp.topMargin = dp(1.5f);
        oemBanner.addView(oemIc, oicLp);

        TextView oemBannerTv = new TextView(this);
        oemBannerTv.setText(oemProfile.oemSummary);
        oemBannerTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        oemBannerTv.setLineSpacing(dp(2f), 1f);
        oemBannerTv.setTextColor(theme.textSecondary);
        oemBanner.addView(oemBannerTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout.LayoutParams obLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        obLp.bottomMargin = dp(8);
        card.addView(oemBanner, obLp);

        boolean volEnabled = Prefs.isVolumeTriggerEnabled(this);
        volMasterSwitch = addSwitchRow(card, "启用实体音量键触发", "总开关：关闭后收起全部分项并将音量键交还系统",
                volEnabled, v -> {
                    Prefs.setVolumeTriggerEnabled(this, v);
                    VolumeKeyAccessibilityService.syncServiceInfoIfRunning(this);
                    setVolSubControlsVisible(v, true);
                    LogStore.info("实体音量键总开关: " + (v ? "已开启" : "已关闭"));
                });

        // 可收起分项容器：包含音量调节开关、全部 5 组音量键分开关与 2 条判定时长滑杆
        volSubControlsBox = new LinearLayout(this);
        volSubControlsBox.setOrientation(LinearLayout.VERTICAL);
        volSubControlsBox.setVisibility(volEnabled ? View.VISIBLE : View.GONE);
        card.addView(volSubControlsBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        volAllowAdjustSwitch = addSwitchRow(volSubControlsBox,
                "允许音量键正常调节音量",
                "默认开启：点按原生调音量、唤起自动还原；关闭后，已开启手势的对应按键将不再调节音量",
                Prefs.isVolumeKeyAdjustEnabled(this),
                v -> {
                    Prefs.setVolumeKeyAdjustEnabled(this, v);
                    LogStore.info("允许音量键正常调节音量: " + (v ? "已开启" : "已关闭（对应按键不再调音量）"));
                });

        addKeySlotPickerRow(volSubControlsBox, Prefs.SLOT_COMBO_BOTH, "同时按 音量+ 与 音量-");
        addKeySlotPickerRow(volSubControlsBox, Prefs.SLOT_LONG_UP, "长按 音量上键");
        addKeySlotPickerRow(volSubControlsBox, Prefs.SLOT_LONG_DOWN, "长按 音量下键");
        addKeySlotPickerRow(volSubControlsBox, Prefs.SLOT_DOUBLE_UP, "双击 音量上键");
        addKeySlotPickerRow(volSubControlsBox, Prefs.SLOT_DOUBLE_DOWN, "双击 音量下键");

        // 滑杆区（每条滑杆右侧均带快捷「重置」小按钮！）
        SliderHandle hLong = addSliderRowWithReset(volSubControlsBox, "长按判定时长", 340, 720,
                Prefs.getLongPressMs(this), Prefs.DEFAULT_LONG_PRESS_MS, "ms",
                val -> Prefs.setLongPressMs(this, val));
        longPressSlider = hLong.slider;
        longPressValTv = hLong.valueTv;

        SliderHandle hDouble = addSliderRowWithReset(volSubControlsBox, "双击判定间隔", 200, 420,
                Prefs.getDoubleTapMs(this), Prefs.DEFAULT_DOUBLE_TAP_MS, "ms",
                val -> Prefs.setDoubleTapMs(this, val));
        doubleTapSlider = hDouble.slider;
        doubleTapValTv = hDouble.valueTv;

        // 统一 2×2 等宽等高操作网格（40dp 高 · 1:1 中轴对齐 · 统一 14dp 圆角与 12.5sp 字号）
        btnA11yAction = makeGridActionButton("一键开启无障碍", false);
        btnA11yAction.setOnClickListener(v -> handleA11yQuickAction());
        TextView btnSysA11y = makeGridActionButton("打开无障碍页", false);
        btnSysA11y.setOnClickListener(v -> AssistantSetupHelper.openAccessibilitySettings(this));
        addUniformButtonPair(card, btnA11yAction, btnSysA11y, 12);

        TextView btnUnlockRestricted = makeGridActionButton("解锁受限设置", false);
        btnUnlockRestricted.setOnClickListener(v -> {
            toast("请点右上角 ⋮ → 允许受限制的设置，再返回开启无障碍");
            AssistantSetupHelper.openAppDetailsForRestrictedUnlock(this);
        });
        IconButtonHandle btnResetKeys = makeIconActionButton(VectorIcons.Icon.RESET, "恢复默认设置", false, 12.5f, 14f);
        btnResetKeys.container.setOnClickListener(v -> resetAllKeyBindingsWithFeedback());
        addUniformButtonPair(card, btnUnlockRestricted, btnResetKeys.container, 8);
    }

    private void resetAllKeyBindingsWithFeedback() {
        Prefs.resetKeyBindingsToOemDefaults(this);
        syncKeyBindingViewsFromPrefs();
        VolumeKeyAccessibilityService.syncServiceInfoIfRunning(this);
        LogStore.ok("已重置 " + oemProfile.romName + " 零冲突默认按键与时长 (480ms / 280ms)");
        toast("已恢复本机默认按键与时长 (480ms / 280ms)");
    }

    private void addKeySlotPickerRow(LinearLayout card, final String slotKey, final String title) {
        View divider = new View(this);
        divider.setBackgroundColor(theme.divider);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.7f)));
        dlp.topMargin = dp(10);
        dlp.bottomMargin = dp(9);
        card.addView(divider, dlp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        llp.rightMargin = dp(10);
        row.addView(left, llp);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(theme.textPrimary);
        left.addView(tvTitle);

        OemProfileRegistry.SlotAdvice adv = oemProfile.adviceFor(slotKey);
        int tagColor = adv.risk == OemProfileRegistry.RiskLevel.SAFE
                ? theme.ok
                : (adv.risk == OemProfileRegistry.RiskLevel.ISOLATED ? theme.warn : theme.err);

        TextView tvTag = new TextView(this);
        tvTag.setText("● " + adv.tag);
        tvTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tvTag.setTypeface(Typeface.DEFAULT_BOLD);
        tvTag.setTextColor(tagColor);
        LinearLayout.LayoutParams tglp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tglp.topMargin = dp(2);
        left.addView(tvTag, tglp);

        TextView tvDetail = new TextView(this);
        tvDetail.setText(adv.detail);
        tvDetail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tvDetail.setTextColor(theme.textSecondary);
        left.addView(tvDetail);

        GlassUiKit.AppleSwitchView pill = new GlassUiKit.AppleSwitchView(this, theme,
                !Prefs.TARGET_NONE.equals(Prefs.getSlotTarget(this, slotKey)));
        pill.setContentDescription(title);
        slotSwitches.put(slotKey, pill);
        pill.setOnCheckedChangeListener(on -> {
            Prefs.setSlotTarget(this, slotKey, on ? "default" : Prefs.TARGET_NONE);
            VolumeKeyAccessibilityService.syncServiceInfoIfRunning(this);
        });
        row.addView(pill);
    }

    private void setVolSubControlsVisible(boolean visible, boolean animate) {
        if (volSubControlsBox == null) return;
        volSubControlsBox.animate().cancel();
        if (visible) {
            volSubControlsBox.setVisibility(View.VISIBLE);
            if (animate && !isReducedMotionEnabled()) {
                volSubControlsBox.setAlpha(0f);
                volSubControlsBox.setTranslationY(-dp(8));
                volSubControlsBox.animate().alpha(1f).translationY(0f).setDuration(210)
                        .setInterpolator(new PathInterpolator(0.20f, 1.0f, 0.32f, 1.0f)).start();
            } else {
                volSubControlsBox.setAlpha(1f);
                volSubControlsBox.setTranslationY(0f);
            }
        } else {
            volSubControlsBox.setVisibility(View.GONE);
            volSubControlsBox.setAlpha(1f);
            volSubControlsBox.setTranslationY(0f);
        }
    }

    private void syncKeyBindingViewsFromPrefs() {
        boolean masterOn = Prefs.isVolumeTriggerEnabled(this);
        if (volMasterSwitch != null) {
            volMasterSwitch.setChecked(masterOn, true);
        }
        if (volAllowAdjustSwitch != null) {
            volAllowAdjustSwitch.setChecked(Prefs.isVolumeKeyAdjustEnabled(this), true);
        }
        setVolSubControlsVisible(masterOn, false);
        for (Map.Entry<String, GlassUiKit.AppleSwitchView> e : slotSwitches.entrySet()) {
            e.getValue().setChecked(!Prefs.TARGET_NONE.equals(Prefs.getSlotTarget(this, e.getKey())), true);
        }
        int lms = Prefs.getLongPressMs(this);
        int dms = Prefs.getDoubleTapMs(this);
        if (longPressSlider != null) longPressSlider.setValue(lms);
        if (longPressValTv != null) longPressValTv.setText(lms + "ms");
        if (doubleTapSlider != null) doubleTapSlider.setValue(dms);
        if (doubleTapValTv != null) doubleTapValTv.setText(dms + "ms");
    }

    private void buildConflictGuardCard(LinearLayout parent) {
        LinearLayout card = addGlassCard(
                parent,
                "系统冲突避让保护",
                "按场景自动放行音量键给系统，避免与截屏、息屏手电筒/快拍、相机或通话打架",
                "恢复默认",
                v -> {
                    Prefs.resetGuardDefaults(this);
                    if (swGuardScreenOff != null) swGuardScreenOff.setChecked(true, true);
                    if (swGuardLockscreen != null) swGuardLockscreen.setChecked(true, true);
                    if (swGuardCamera != null) swGuardCamera.setChecked(true, true);
                    if (swGuardMedia != null) swGuardMedia.setChecked(false, true);
                    toast("已恢复默认冲突避让配置");
                }
        );

        LinearLayout alwaysOnTip = new LinearLayout(this);
        alwaysOnTip.setOrientation(LinearLayout.HORIZONTAL);
        alwaysOnTip.setGravity(Gravity.TOP);
        alwaysOnTip.setPadding(dp(11), dp(9), dp(11), dp(9));
        alwaysOnTip.setBackground(GlassUiKit.makeSoftPillBg(
                this,
                GlassUiKit.withAlpha(theme.ok, theme.dark ? 28 : 16),
                GlassUiKit.withAlpha(theme.ok, theme.dark ? 64 : 48),
                13f));
        ImageView chkIc = new ImageView(this);
        chkIc.setImageDrawable(VectorIcons.of(this, VectorIcons.Icon.CHECK_CIRCLE, theme.ok, 14.5f));
        LinearLayout.LayoutParams chkLp = new LinearLayout.LayoutParams(dp(14.5f), dp(14.5f));
        chkLp.rightMargin = dp(7);
        chkLp.topMargin = dp(1.5f);
        alwaysOnTip.addView(chkIc, chkLp);

        TextView alwaysOnTv = new TextView(this);
        alwaysOnTv.setText("常驻保护：对称按键绝不拖住音量条 · 电源+音量-截屏防误触 · 来电/通话自动放行");
        alwaysOnTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        alwaysOnTv.setLineSpacing(dp(2f), 1f);
        alwaysOnTv.setTextColor(theme.ok);
        alwaysOnTip.addView(alwaysOnTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = dp(6);
        card.addView(alwaysOnTip, tlp);

        swGuardScreenOff = addSwitchRow(card, "息屏自动避让",
                "息屏时放行音量键，保留 " + oemProfile.romName + " 息屏快捷启动/快拍/切歌",
                Prefs.isGuardScreenOff(this), v -> Prefs.setGuardScreenOff(this, v));

        swGuardLockscreen = addSwitchRow(card, "锁屏界面自动避让",
                "锁屏时不触发按键，防口袋误触与锁屏快捷功能冲突",
                Prefs.isGuardLockscreen(this), v -> Prefs.setGuardLockscreen(this, v));

        swGuardCamera = addSwitchRow(card, "相机拍照自动避让",
                "打开相机时自动放行音量键，照常作为快门或变焦",
                Prefs.isGuardCamera(this), v -> Prefs.setGuardCamera(this, v));

        swGuardMedia = addSwitchRow(card, "媒体播放时自动避让",
                "听歌/看视频时放行音量键专心调音量",
                Prefs.isGuardMediaPlaying(this), v -> Prefs.setGuardMediaPlaying(this, v));
    }

    private void buildEnvCard(LinearLayout parent) {
        LinearLayout card = addGlassCard(parent, "环境与权限体检", "兼容 Android 8–17 与全主流手机系统；支持 Root、Shizuku 与免 Root 独立运行", null, null);

        envCompatBadge = addStatusRow(card, "系统兼容适配", theme.device.androidCompatTier());
        envGoogleBadge = addStatusRow(card, "Google / Gemini 组件", "检测中…");
        envAssistBadge = addStatusRow(card, "系统默认数字助理", "检测中…");
        envRootBadge = addStatusRow(card, "Root 系统层通道", "检测中…");
        envShizukuBadge = addStatusRow(card, "Shizuku 无线调试通道", "检测中…");
        envA11yBadge = addStatusRow(card, "无障碍权限（按键与拦截）", "检测中…");
        envBatteryBadge = addStatusRow(card, "后台防杀（电池白名单）", "检测中…");

        // 统一 3×2 等宽等高网格（每行严格 40dp 高 · 1:1 垂直中轴齐平 · 14dp 圆角 · 12.5sp 字号）
        btnShizukuAction = makeGridActionButton("Shizuku 设默认助理", true);
        btnShizukuAction.setOnClickListener(v -> handleShizukuOrApplyAssistant());
        TextView btnManual = makeGridActionButton("系统助理设置", false);
        btnManual.setOnClickListener(v -> {
            if (!AssistantSetupHelper.openSystemAssistantSettings(this)) {
                toast("该系统隐藏了原生助理设置，请用左侧按钮一键写入");
            }
        });
        addUniformButtonPair(card, btnShizukuAction, btnManual, 12);

        btnShizukuA11y = makeGridActionButton("一键开启无障碍", false);
        btnShizukuA11y.setOnClickListener(v -> handleA11yViaShizuku());
        TextView btnAppInfoUnlock = makeGridActionButton("解锁受限设置", false);
        btnAppInfoUnlock.setOnClickListener(v -> {
            toast("点右上角 ⋮ → 允许受限制的设置，再返回无障碍开启");
            AssistantSetupHelper.openAppDetailsForRestrictedUnlock(this);
        });
        addUniformButtonPair(card, btnShizukuA11y, btnAppInfoUnlock, 8);

        TextView btnBattery = makeGridActionButton("后台不限制(防断)", false);
        btnBattery.setOnClickListener(v -> {
            toast("请允许后台高耗电/无限制，并在最近任务加锁防杀");
            AssistantSetupHelper.openBatteryOptimizationSettings(this);
        });
        TextView btnOpenA11y = makeGridActionButton("打开无障碍页", false);
        btnOpenA11y.setOnClickListener(v -> AssistantSetupHelper.openAccessibilitySettings(this));
        addUniformButtonPair(card, btnBattery, btnOpenA11y, 8);
    }

    /**
     * 设置页专属：后台隐身卡片（最近任务消失）+ 前台常驻保活 + 无障碍掉线自动守护。
     */
    private void buildKeepAliveCard(LinearLayout parent) {
        LinearLayout card = addGlassCard(
                parent,
                "后台隐身与无障碍保活",
                "从多任务后台隐藏本应用卡片防误清，同时以前台级权限常驻保活并自动拉回被系统关闭的无障碍",
                null, null
        );

        addSwitchRow(card,
                "后台隐藏卡片（最近任务隐身）",
                "开启后本应用将从最近任务列表消失，一键清理后台也不会扫掉进程，桌面图标随时可重新打开",
                Prefs.isHideFromRecents(this),
                v -> {
                    Prefs.setHideFromRecents(this, v);
                    applyExcludeFromRecents();
                    KeepAliveService.syncFromPrefs(this);
                    KeepAliveService.notifyStateChanged();
                    LogStore.info("后台隐藏卡片(最近任务隐身): " + (v ? "已开启" : "已关闭"));
                    toast(v ? "已从最近任务隐藏卡片，进程将在后台持续保活" : "已恢复在最近任务显示卡片");
                });

        swKeepAlive = addSwitchRow(card,
                "前台常驻保活服务",
                "通过静音最小化常驻通知将进程提权至前台级，防止 OriginOS 等国产系统退出设置页即杀进程",
                Prefs.isKeepAliveServiceEnabled(this),
                v -> {
                    Prefs.setKeepAliveServiceEnabled(this, v);
                    if (v && Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_POST_NOTIF);
                    }
                    KeepAliveService.syncFromPrefs(this);
                    LogStore.info("前台常驻保活服务: " + (v ? "已开启" : "已关闭"));
                    toast(v ? "前台常驻保活已启动" : "已停止前台常驻保活");
                });

        addSwitchRow(card,
                "无障碍掉线自动守护",
                "退出设置页或后台被系统悄悄关闭无障碍时，利用持久直写 / Shizuku / Root 自动瞬间拉回",
                Prefs.isA11yAutoHealEnabled(this),
                v -> {
                    Prefs.setA11yAutoHealEnabled(this, v);
                    KeepAliveService.resetCircuitBreaker();
                    if (v && !Prefs.isKeepAliveServiceEnabled(this)) {
                        Prefs.setKeepAliveServiceEnabled(this, true);
                        if (swKeepAlive != null) swKeepAlive.setChecked(true, true);
                    }
                    KeepAliveService.syncFromPrefs(this);
                    LogStore.info("无障碍掉线自动守护: " + (v ? "已开启" : "已关闭"));
                });
    }

    private void buildEngineCard(LinearLayout parent) {
        LinearLayout card = addGlassCard(parent, "Google 底层通道与行为", "仅作用于 Google 语音与圈选搜索，其余所选 AI 会自动匹配悬浮语音或直达最佳入口", null, null);

        final String[] keys = {
                Prefs.ENGINE_AUTO, Prefs.ENGINE_CS_SERVICE, Prefs.ENGINE_VIS_DIRECT,
                Prefs.ENGINE_VIS_SHIZUKU, Prefs.ENGINE_SHIZUKU_KEY,
                Prefs.ENGINE_GOOGLE_INTENT, Prefs.ENGINE_GEMINI_DIRECT
        };
        final String[] row1Labels = {"自动智能", "CSService 15+", "VIS 直调"};
        final String[] row2Labels = {"VIS Shizuku", "按键 219"};
        final String[] row3Labels = {"Google Intent", "Gemini 直达"};

        String cur = Prefs.getEngineMode(this);
        int curIdx = 0;
        for (int i = 0; i < keys.length; i++) {
            if (keys[i].equals(cur)) { curIdx = i; break; }
        }

        final GlassUiKit.PillSegmentView seg1 = new GlassUiKit.PillSegmentView(this, theme, row1Labels, curIdx < 3 ? curIdx : -1);
        final GlassUiKit.PillSegmentView seg2 = new GlassUiKit.PillSegmentView(this, theme, row2Labels, (curIdx >= 3 && curIdx < 5) ? curIdx - 3 : -1);
        final GlassUiKit.PillSegmentView seg3 = new GlassUiKit.PillSegmentView(this, theme, row3Labels, curIdx >= 5 ? curIdx - 5 : -1);
        final TextView engineHint = new TextView(this);
        engineHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        engineHint.setTextColor(theme.accent);
        engineHint.setTypeface(Typeface.DEFAULT_BOLD);
        engineHint.setText("当前锁定：" + engineLabel(cur));

        csProbeTv = new TextView(this);
        csProbeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        csProbeTv.setTextColor(theme.textSecondary);
        csProbeTv.setLineSpacing(dp(2), 1f);
        csProbeTv.setText(GoogleTriggerEngine.inspectContextualSearchStatus(this));

        seg1.setOnSelectListener(i -> {
            seg2.select(-1, false);
            seg3.select(-1, false);
            Prefs.setEngineMode(this, keys[i]);
            engineHint.setText("当前锁定：" + engineLabel(keys[i]));
            csProbeTv.setText(GoogleTriggerEngine.inspectContextualSearchStatus(this));
            LogStore.info("Google 通道设为: " + engineLabel(keys[i]));
        });
        seg2.setOnSelectListener(i -> {
            seg1.select(-1, false);
            seg3.select(-1, false);
            Prefs.setEngineMode(this, keys[3 + i]);
            engineHint.setText("当前锁定：" + engineLabel(keys[3 + i]));
            csProbeTv.setText(GoogleTriggerEngine.inspectContextualSearchStatus(this));
            LogStore.info("Google 通道设为: " + engineLabel(keys[3 + i]));
        });
        seg3.setOnSelectListener(i -> {
            seg1.select(-1, false);
            seg2.select(-1, false);
            Prefs.setEngineMode(this, keys[5 + i]);
            engineHint.setText("当前锁定：" + engineLabel(keys[5 + i]));
            csProbeTv.setText(GoogleTriggerEngine.inspectContextualSearchStatus(this));
            LogStore.info("Google 通道设为: " + engineLabel(keys[5 + i]));
        });

        card.addView(engineHint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(csProbeTv, topMarginLp(4));
        card.addView(seg1, topMarginLp(8));
        card.addView(seg2, topMarginLp(8));
        card.addView(seg3, topMarginLp(8));

        addSwitchRow(card, "触发震动反馈", "唤起瞬间给予细腻线性微震确认",
                Prefs.isVibrateEnabled(this), v -> Prefs.setVibrateEnabled(this, v));

        addSwitchRow(card, "Shizuku 就绪自动恢复默认助理", "应对国行系统重启后重置默认助理回自带助手",
                Prefs.isAutoRestoreAssistant(this), v -> Prefs.setAutoRestoreAssistant(this, v));
    }

    private void buildGlassAppearanceCard(LinearLayout parent) {
        final GlassUiKit.GlassAppearancePanel[] holder = new GlassUiKit.GlassAppearancePanel[1];
        LinearLayout card = addGlassCard(
                parent,
                "玻璃外观",
                "磨砂玻璃与液态玻璃各自独立保存强度，实时同步页面卡片与底部滑动栏",
                "恢复默认",
                v -> {
                    if (holder[0] != null) {
                        holder[0].resetToDefaults(this);
                        toast("已恢复默认玻璃外观（液态 72% / 磨砂 65%）");
                    }
                }
        );
        GlassUiKit.GlassAppearancePanel panel = new GlassUiKit.GlassAppearancePanel(this, theme);
        holder[0] = panel;
        panel.setOnGlassChangeListener((liquid, strength) -> {
            for (GlassUiKit.GlassSurfaceDrawable d : glassCards) {
                d.updateGlass(liquid, strength);
            }
            if (bottomDock != null) {
                bottomDock.updateGlass(liquid, strength);
            }
        });
        card.addView(panel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /**
     * 设置页单行二级菜单入口：更新日志与 GitHub 自动检查更新。
     */
    private void buildChangelogCard(LinearLayout parent) {
        LinearLayout card = addGlassCard(parent, null, null, null, null);
        card.setPadding(dp(16), dp(14), dp(14), dp(14));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        llp.rightMargin = dp(10);
        row.addView(left, llp);

        TextView title = new TextView(this);
        title.setText("更新日志与检查更新");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(theme.textPrimary);
        left.addView(title);

        updateEntrySubTv = new TextView(this);
        updateEntrySubTv.setText("当前 " + ChangelogRegistry.CURRENT_VERSION + " · 自动检测 GitHub Releases");
        updateEntrySubTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        updateEntrySubTv.setTextColor(theme.textSecondary);
        updateEntrySubTv.setSingleLine(true);
        updateEntrySubTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(2);
        left.addView(updateEntrySubTv, slp);

        updateEntryBadgeTv = new TextView(this);
        updateEntryBadgeTv.setText(ChangelogRegistry.CURRENT_VERSION);
        updateEntryBadgeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        updateEntryBadgeTv.setTypeface(Typeface.DEFAULT_BOLD);
        updateEntryBadgeTv.setPadding(dp(9), dp(4), dp(9), dp(4));
        setBadge(updateEntryBadgeTv, ChangelogRegistry.CURRENT_VERSION, theme.accent);
        row.addView(updateEntryBadgeTv);

        ImageView arrow = new ImageView(this);
        arrow.setImageDrawable(VectorIcons.of(this, VectorIcons.Icon.CHEVRON_RIGHT, theme.textMuted, 16f));
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        arLp.leftMargin = dp(8);
        row.addView(arrow, arLp);

        card.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            openChangelogSubPage();
        });
    }

    private LinearLayout buildChangelogSubPageView() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackground(new GlassUiKit.AmbientBackdropDrawable(theme));
        page.setClickable(true);
        page.setFocusable(true);
        page.setPadding(dp(16), dp(52), dp(16), dp(24));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tblp.bottomMargin = dp(12);
        page.addView(topBar, tblp);

        IconButtonHandle btnBack = makeIconActionButton(VectorIcons.Icon.CHEVRON_LEFT, "设置", false, 13f, 15f);
        btnBack.container.setOnClickListener(v -> closeChangelogSubPage());
        topBar.addView(btnBack.container, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("更新日志与检查更新");
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(theme.textPrimary);
        tvTitle.setGravity(Gravity.CENTER);
        topBar.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView curPill = new TextView(this);
        curPill.setText(ChangelogRegistry.CURRENT_VERSION);
        curPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        curPill.setTypeface(Typeface.DEFAULT_BOLD);
        curPill.setTextColor(theme.accent);
        curPill.setPadding(dp(10), dp(5), dp(10), dp(5));
        curPill.setBackground(GlassUiKit.makeSoftPillBg(
                this,
                GlassUiKit.withAlpha(theme.accent, theme.dark ? 40 : 20),
                GlassUiKit.withAlpha(theme.accent, 75),
                12f));
        topBar.addView(curPill);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listBox, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 顶部：GitHub 自动更新控制卡片（API + Web 重定向双通道）
        LinearLayout updCard = addGlassCard(listBox, null, null, null, null);

        LinearLayout uHead = new LinearLayout(this);
        uHead.setOrientation(LinearLayout.HORIZONTAL);
        uHead.setGravity(Gravity.CENTER_VERTICAL);
        updCard.addView(uHead, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView uTitle = new TextView(this);
        uTitle.setText("GitHub 自动更新");
        uTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        uTitle.setTypeface(Typeface.DEFAULT_BOLD);
        uTitle.setTextColor(theme.textPrimary);
        uHead.addView(uTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        updateCardBadgeTv = new TextView(this);
        updateCardBadgeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        updateCardBadgeTv.setTypeface(Typeface.DEFAULT_BOLD);
        updateCardBadgeTv.setPadding(dp(9), dp(3), dp(9), dp(3));
        setBadge(updateCardBadgeTv, "待检查", theme.textSecondary);
        uHead.addView(updateCardBadgeTv);

        updateCardStatusTv = new TextView(this);
        updateCardStatusTv.setText("仓库：github.com/" + AppMeta.GITHUB_OWNER + "/" + AppMeta.GITHUB_REPO);
        updateCardStatusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        updateCardStatusTv.setTextColor(theme.textSecondary);
        LinearLayout.LayoutParams usLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        usLp.topMargin = dp(4);
        updCard.addView(updateCardStatusTv, usLp);

        btnCheckUpdateNow = makeGridActionButton("立即检查更新", true);
        btnCheckUpdateNow.setOnClickListener(v -> {
            UpdateChecker.CheckResult lr = UpdateChecker.getLastResult();
            if (lr != null && lr.ok && lr.hasUpdate) {
                openExternalUrl(lr.preferredDownloadUrl());
            } else {
                triggerUpdateCheck(true);
            }
        });
        btnOpenReleases = makeGridActionButton("GitHub Releases", false);
        btnOpenReleases.setOnClickListener(v -> {
            UpdateChecker.CheckResult lr = UpdateChecker.getLastResult();
            String url = (lr != null && !lr.releasePageUrl.isEmpty()) ? lr.releasePageUrl : AppMeta.GITHUB_RELEASES_URL;
            openExternalUrl(url);
        });
        addUniformButtonPair(updCard, btnCheckUpdateNow, btnOpenReleases, 12);

        addSwitchRow(updCard,
                "启动时自动检查 GitHub 更新",
                "每 6 小时静默检测一次新版本（API + Web 双通道防限流）",
                Prefs.isAutoCheckUpdateEnabled(this),
                v -> {
                    Prefs.setAutoCheckUpdateEnabled(this, v);
                    LogStore.info("启动自动检查更新: " + (v ? "已开启" : "已关闭"));
                });

        List<ChangelogRegistry.Release> releases = ChangelogRegistry.all();
        for (int idx = 0; idx < releases.size(); idx++) {
            ChangelogRegistry.Release rel = releases.get(idx);
            LinearLayout relCard = addGlassCard(listBox, null, null, null, null);

            LinearLayout relHead = new LinearLayout(this);
            relHead.setOrientation(LinearLayout.HORIZONTAL);
            relHead.setGravity(Gravity.CENTER_VERTICAL);
            relCard.addView(relHead, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView tvVer = new TextView(this);
            tvVer.setText(rel.version);
            tvVer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
            tvVer.setTypeface(Typeface.DEFAULT_BOLD);
            tvVer.setTextColor(theme.textPrimary);
            relHead.addView(tvVer, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView tvTag = new TextView(this);
            tvTag.setText(rel.date);
            tvTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            tvTag.setTypeface(Typeface.DEFAULT_BOLD);
            int tagColor = (idx == 0) ? theme.accent : theme.textSecondary;
            tvTag.setTextColor(tagColor);
            tvTag.setPadding(dp(8), dp(3), dp(8), dp(3));
            tvTag.setBackground(GlassUiKit.makeSoftPillBg(
                    this,
                    GlassUiKit.withAlpha(tagColor, theme.dark ? 36 : 18),
                    GlassUiKit.withAlpha(tagColor, 68),
                    10f));
            relHead.addView(tvTag);

            TextView tvHl = new TextView(this);
            tvHl.setText(rel.highlight);
            tvHl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tvHl.setTypeface(Typeface.DEFAULT_BOLD);
            tvHl.setTextColor(idx == 0 ? theme.accent : theme.textSecondary);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = dp(4);
            hlp.bottomMargin = dp(8);
            relCard.addView(tvHl, hlp);

            for (int j = 0; j < rel.notes.size(); j++) {
                TextView line = new TextView(this);
                line.setText("• " + rel.notes.get(j));
                line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                line.setTextColor(theme.textPrimary);
                line.setLineSpacing(dp(3f), 1f);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (j > 0) nlp.topMargin = dp(5);
                relCard.addView(line, nlp);
            }
        }
        return page;
    }

    private void animateSubPageEnter(View subPage) {
        if (subPage == null) return;
        subPage.animate().cancel();
        if (settingsPageScroll != null) settingsPageScroll.animate().cancel();
        if (bottomDock != null) bottomDock.animate().cancel();

        if (isReducedMotionEnabled()) {
            if (bottomDock != null) bottomDock.setVisibility(View.GONE);
            subPage.setAlpha(1f);
            subPage.setTranslationX(0f);
            subPage.setVisibility(View.VISIBLE);
            return;
        }
        PathInterpolator pushEase = new PathInterpolator(0.18f, 1.0f, 0.30f, 1.0f);
        if (bottomDock != null) {
            bottomDock.animate().alpha(0f).translationY(dp(24)).setDuration(180).withEndAction(() -> {
                if (changelogSubPageOpen || logSubPageOpen) {
                    bottomDock.setVisibility(View.GONE);
                }
            }).start();
        }
        if (settingsPageScroll != null && settingsPageScroll.getVisibility() == View.VISIBLE) {
            settingsPageScroll.setScaleX(1f);
            settingsPageScroll.setScaleY(1f);
            settingsPageScroll.animate().translationX(-dp(24)).alpha(0.82f)
                    .setDuration(275).setInterpolator(pushEase).start();
        }
        subPage.setVisibility(View.VISIBLE);
        subPage.setAlpha(0f);
        subPage.setTranslationX(dp(88));
        subPage.animate().alpha(1f).translationX(0f).setDuration(280)
                .setInterpolator(pushEase).start();
    }

    private void animateSubPageExit(View subPage, Runnable onHiddenCheck) {
        if (subPage == null) return;
        subPage.animate().cancel();
        if (settingsPageScroll != null) settingsPageScroll.animate().cancel();
        if (bottomDock != null) bottomDock.animate().cancel();

        if (isReducedMotionEnabled()) {
            subPage.setVisibility(View.GONE);
            subPage.setAlpha(1f);
            subPage.setTranslationX(0f);
            if (settingsPageScroll != null) {
                settingsPageScroll.setTranslationX(0f);
                settingsPageScroll.setAlpha(1f);
            }
            if (!logSubPageOpen && !changelogSubPageOpen && bottomDock != null) {
                bottomDock.setAlpha(1f);
                bottomDock.setTranslationY(0f);
                bottomDock.setVisibility(View.VISIBLE);
            }
            return;
        }
        PathInterpolator popEase = new PathInterpolator(0.24f, 1.0f, 0.36f, 1.0f);
        if (settingsPageScroll != null) {
            settingsPageScroll.animate().translationX(0f).alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(235).setInterpolator(popEase).start();
        }
        if (!logSubPageOpen && !changelogSubPageOpen && bottomDock != null) {
            bottomDock.setVisibility(View.VISIBLE);
            bottomDock.setAlpha(0f);
            bottomDock.setTranslationY(dp(20));
            bottomDock.animate().alpha(1f).translationY(0f).setDuration(240)
                    .setInterpolator(popEase).start();
        }
        subPage.animate().alpha(0f).translationX(dp(72)).setDuration(215)
                .setInterpolator(popEase)
                .withEndAction(() -> {
                    if (onHiddenCheck != null) onHiddenCheck.run();
                }).start();
    }

    private void openChangelogSubPage() {
        if (changelogSubPage == null || changelogSubPageOpen) return;
        if (logSubPageOpen) {
            logSubPageOpen = false;
            if (logSubPage != null) {
                logSubPage.animate().cancel();
                logSubPage.setVisibility(View.GONE);
            }
        }
        changelogSubPageOpen = true;
        changelogSubPage.setClickable(true);
        changelogSubPage.setFocusable(true);
        animateSubPageEnter(changelogSubPage);
        syncSubPageBackCallback();
    }

    private void closeChangelogSubPage() {
        if (changelogSubPage == null || !changelogSubPageOpen) return;
        changelogSubPageOpen = false;
        changelogSubPage.setClickable(false);
        changelogSubPage.setFocusable(false);
        animateSubPageExit(changelogSubPage, () -> {
            if (!changelogSubPageOpen) {
                changelogSubPage.setVisibility(View.GONE);
                changelogSubPage.setTranslationX(0f);
                changelogSubPage.setAlpha(1f);
            }
        });
        syncSubPageBackCallback();
    }

    /**
     * 设置页中收纳为精致单行二级菜单入口，点击滑入独立日志二级页。
     */
    private void buildLogCard(LinearLayout parent) {
        LinearLayout card = addGlassCard(parent, null, null, null, null);
        card.setPadding(dp(16), dp(14), dp(14), dp(14));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        llp.rightMargin = dp(10);
        row.addView(left, llp);

        TextView title = new TextView(this);
        title.setText("实时诊断日志");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(theme.textPrimary);
        left.addView(title);

        logEntrySubtitleTv = new TextView(this);
        logEntrySubtitleTv.setText("记录唤起、拦截与系统冲突避让详情");
        logEntrySubtitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        logEntrySubtitleTv.setTextColor(theme.textSecondary);
        logEntrySubtitleTv.setSingleLine(true);
        logEntrySubtitleTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(2);
        left.addView(logEntrySubtitleTv, slp);

        logCountBadgeTv = new TextView(this);
        logCountBadgeTv.setText("0 条");
        logCountBadgeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        logCountBadgeTv.setTypeface(Typeface.DEFAULT_BOLD);
        logCountBadgeTv.setTextColor(theme.accent);
        logCountBadgeTv.setPadding(dp(9), dp(4), dp(9), dp(4));
        logCountBadgeTv.setBackground(GlassUiKit.makeSoftPillBg(
                this,
                GlassUiKit.withAlpha(theme.accent, theme.dark ? 36 : 18),
                GlassUiKit.withAlpha(theme.accent, 72),
                12f));
        row.addView(logCountBadgeTv);

        ImageView arrow = new ImageView(this);
        arrow.setImageDrawable(VectorIcons.of(this, VectorIcons.Icon.CHEVRON_RIGHT, theme.textMuted, 16f));
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        arLp.leftMargin = dp(8);
        row.addView(arrow, arLp);

        card.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            openLogSubPage();
        });
    }

    /**
     * 设置页底部单行入口：捐赠支持（必须勾选免责声明后才展示微信/支付宝付款码）。
     */
    private void buildDonateCard(LinearLayout parent) {
        LinearLayout card = addGlassCard(parent, null, null, null, null);
        card.setPadding(dp(16), dp(14), dp(14), dp(14));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        llp.rightMargin = dp(10);
        row.addView(left, llp);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView heartIc = new ImageView(this);
        heartIc.setImageDrawable(VectorIcons.of(this, VectorIcons.Icon.HEART, DonateSheet.HEART_ROSE, 15.5f));
        LinearLayout.LayoutParams hiLp = new LinearLayout.LayoutParams(dp(15.5f), dp(15.5f));
        hiLp.rightMargin = dp(6);
        titleRow.addView(heartIc, hiLp);

        TextView title = new TextView(this);
        title.setText("捐赠支持");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(theme.textPrimary);
        titleRow.addView(title);
        left.addView(titleRow);

        TextView sub = new TextView(this);
        sub.setText("完全免费开源 · 通过免责声明后可查看付款码");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        sub.setTextColor(theme.textSecondary);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(2);
        left.addView(sub, slp);

        TextView badge = new TextView(this);
        badge.setText("赞赏");
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(DonateSheet.HEART_ROSE);
        badge.setPadding(dp(9), dp(4), dp(9), dp(4));
        badge.setBackground(GlassUiKit.makeSoftPillBg(
                this,
                GlassUiKit.withAlpha(DonateSheet.HEART_ROSE, theme.dark ? 38 : 18),
                GlassUiKit.withAlpha(DonateSheet.HEART_ROSE, 68),
                12f));
        row.addView(badge);

        ImageView arrow = new ImageView(this);
        arrow.setImageDrawable(VectorIcons.of(this, VectorIcons.Icon.CHEVRON_RIGHT, theme.textMuted, 16f));
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        arLp.leftMargin = dp(8);
        row.addView(arrow, arLp);

        card.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            DonateSheet.show(MainActivity.this, new GlassUiKit.ThemeState(MainActivity.this));
        });
    }

    private LinearLayout buildLogSubPageView() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackground(new GlassUiKit.AmbientBackdropDrawable(theme));
        page.setClickable(true);
        page.setFocusable(true);
        page.setPadding(dp(16), dp(52), dp(16), dp(24));

        // 二级页顶栏：返回 + 标题 + 清空
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tblp.bottomMargin = dp(12);
        page.addView(topBar, tblp);

        IconButtonHandle btnBack = makeIconActionButton(VectorIcons.Icon.CHEVRON_LEFT, "设置", false, 13f, 15f);
        btnBack.container.setOnClickListener(v -> closeLogSubPage());
        topBar.addView(btnBack.container, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("实时诊断日志");
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(theme.textPrimary);
        tvTitle.setGravity(Gravity.CENTER);
        topBar.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnClearTop = makeActionButton("清空", false);
        btnClearTop.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnClearTop.setOnClickListener(v -> {
            LogStore.clear();
            toast("日志已清空");
        });
        topBar.addView(btnClearTop, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));

        // 日志主体玻璃容器
        LinearLayout logCard = new LinearLayout(this);
        logCard.setOrientation(LinearLayout.VERTICAL);
        logCard.setPadding(dp(12), dp(12), dp(12), dp(12));
        GlassUiKit.GlassSurfaceDrawable bg = new GlassUiKit.GlassSurfaceDrawable(this, theme, theme.cardRadiusDp);
        glassCards.add(bg);
        logCard.setBackground(bg);
        LinearLayout.LayoutParams lcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lcLp.bottomMargin = dp(12);
        page.addView(logCard, lcLp);

        ScrollView logScroll = new ScrollView(this);
        logScroll.setFillViewport(true);
        logCard.addView(logScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        logTextView = new TextView(this);
        logTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        logTextView.setTypeface(Typeface.MONOSPACE);
        logTextView.setTextColor(theme.textSecondary);
        logTextView.setLineSpacing(dp(3.5f), 1f);
        logTextView.setTextIsSelectable(true);
        logScroll.addView(logTextView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        boolean vi = "vi".equals(com.gvoice.air.core.Lang.current());
        TextView report = makeActionButton(vi ? "Sao chép báo cáo CTS gần nhất" : "Copy latest CTS report", true);
        report.setOnClickListener(v -> copyCtsReport(vi));
        page.addView(report, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        TextView btnCopy = makeActionButton("一键复制全部诊断日志", false);
        btnCopy.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnCopy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("GVoiceAirLogs", LogStore.asText()));
                toast("已复制诊断日志");
            }
        });
        page.addView(btnCopy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));

        return page;
    }

    private void copyCtsReport(boolean vi) {
        final String report = com.gvoice.air.engine.CtsWindowTrace.latest(LogStore.snapshot());
        if (report.isEmpty()) {
            toast(vi ? "Hãy thử Khoanh để tìm kiếm trước." : "Try Circle to Search first.");
            return;
        }
        String[] choices = vi ? new String[]{"CTS dùng được · Home bình thường", "CTS dùng được · Home kẹt",
                "CTS không khả dụng · Home bình thường", "CTS không khả dụng · Home kẹt", "Chưa rõ / chỉ sao chép"}
                : new String[]{"CTS usable · Home works", "CTS usable · Home stuck",
                "CTS unavailable · Home works", "CTS unavailable · Home stuck", "Unsure / copy only"};
        String[] verdicts = {"usable home=ok", "usable home=stuck", "unavailable home=ok",
                "unavailable home=stuck", "unknown home=unknown"};
        new android.app.AlertDialog.Builder(this)
                .setTitle(vi ? "Kết quả lần thử gần nhất" : "Latest test result")
                .setItems(choices, (dialog, index) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm == null) return;
                    String text = "GVoice Air " + AppMeta.VERSION_NAME + " SDK=" + android.os.Build.VERSION.SDK_INT
                            + " user.cts=" + verdicts[index] + "\n" + report;
                    cm.setPrimaryClip(ClipData.newPlainText("GVoice CTS", text));
                    toast(vi ? "Đã sao chép báo cáo CTS" : "CTS report copied");
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void openLogSubPage() {
        if (logSubPage == null || logSubPageOpen) return;
        if (changelogSubPageOpen) {
            changelogSubPageOpen = false;
            if (changelogSubPage != null) {
                changelogSubPage.animate().cancel();
                changelogSubPage.setVisibility(View.GONE);
            }
        }
        logSubPageOpen = true;
        logSubPage.setClickable(true);
        logSubPage.setFocusable(true);
        refreshLogs();
        animateSubPageEnter(logSubPage);
        syncSubPageBackCallback();
    }

    private void closeLogSubPage() {
        if (logSubPage == null || !logSubPageOpen) return;
        logSubPageOpen = false;
        logSubPage.setClickable(false);
        logSubPage.setFocusable(false);
        animateSubPageExit(logSubPage, () -> {
            if (!logSubPageOpen) {
                logSubPage.setVisibility(View.GONE);
                logSubPage.setTranslationX(0f);
                logSubPage.setAlpha(1f);
            }
        });
        syncSubPageBackCallback();
    }

    private void syncSubPageBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            boolean anyOpen = logSubPageOpen || changelogSubPageOpen;
            if (anyOpen && backInvokedCallbackObj == null) {
                android.window.OnBackInvokedCallback cb = () -> {
                    if (logSubPageOpen) {
                        closeLogSubPage();
                    } else if (changelogSubPageOpen) {
                        closeChangelogSubPage();
                    }
                };
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                        android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
                backInvokedCallbackObj = cb;
            } else if (!anyOpen) {
                unregisterSubPageBackCallback();
            }
        } catch (Throwable ignored) {}
    }

    private void unregisterSubPageBackCallback() {
        if (Build.VERSION.SDK_INT < 33 || backInvokedCallbackObj == null) return;
        try {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                    (android.window.OnBackInvokedCallback) backInvokedCallbackObj);
        } catch (Throwable ignored) {}
        backInvokedCallbackObj = null;
    }

    @Override
    public void onBackPressed() {
        if (logSubPageOpen) {
            closeLogSubPage();
            return;
        }
        if (changelogSubPageOpen) {
            closeChangelogSubPage();
            return;
        }
        super.onBackPressed();
    }

    private interface OnTargetPickedListener {
        void onPicked(String targetId);
    }

    private void showAiTargetPicker(String title, boolean includeNone, String currentId, OnTargetPickedListener listener) {
        final List<AiTargetCatalog.AiItem> items = AiTargetCatalog.sortedList(this, includeNone);
        String[] labels = new String[items.size()];
        int checked = 0;
        for (int i = 0; i < items.size(); i++) {
            AiTargetCatalog.AiItem it = items.get(i);
            if (it.id.equals(currentId)) checked = i;
            if (Prefs.TARGET_NONE.equals(it.id)) {
                labels[i] = "关闭（不触发）";
            } else {
                String tag = it.isAvailable(this) ? " [已就绪]" : " [未安装]";
                labels[i] = it.name + tag;
            }
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle(title);
        b.setSingleChoiceItems(labels, checked, (dialog, which) -> {
            AiTargetCatalog.AiItem picked = items.get(which);
            if (listener != null) listener.onPicked(picked.id);
            dialog.dismiss();
        });
        b.setNegativeButton("取消", null);
        b.show();
    }

    private void runTestTarget(String targetId) {
        String label = AiTargetCatalog.shortName(targetId);
        if (heroStatusView != null) {
            heroStatusView.setText("正在唤起 " + label + "…");
            heroStatusView.setTextColor(theme.textSecondary);
        }
        GoogleTriggerEngine.triggerTargetAsync(this, targetId, "主界面实测", res -> {
            if (isFinishing() || isDestroyed() || heroStatusView == null) return;
            if (res.ok) {
                heroStatusView.setText("✓ " + res.targetName + " 成功 (" + res.channel + " · " + res.elapsedMs + "ms)");
                heroStatusView.setTextColor(theme.ok);
            } else {
                heroStatusView.setText("✕ " + res.targetName + " 未成功 (" + res.channel + ")，请切到「设置」页看诊断日志");
                heroStatusView.setTextColor(theme.err);
            }
        });
    }

    private void refreshInterceptInfo() {
        if (interceptPkgsText == null) return;
        Set<String> allVoice = oemProfile.allInterceptPackages(this);
        Set<String> allCircle = oemProfile.allCircleInterceptPackages(this);
        StringBuilder sb = new StringBuilder("语音拦截包（" + oemProfile.romName + "）：");
        int i = 0;
        for (String p : allVoice) {
            if (i++ > 0) sb.append(", ");
            sb.append(p);
        }
        if (!allCircle.isEmpty()) {
            sb.append("\n圈选替换包（").append(oemProfile.officialCircleName).append("）：");
            int j = 0;
            for (String p : allCircle) {
                if (j++ > 0) sb.append(", ");
                sb.append(p);
            }
        }
        interceptPkgsText.setText(sb.toString());

        if (VolumeKeyAccessibilityService.isCapturing()) {
            captureStatusText.setVisibility(View.VISIBLE);
            captureStatusText.setText("● 正在捕捉中… 请喊「" + oemProfile.wakePhrase + "」、长按电源键或触发一次「" + oemProfile.officialCircleName + "」，再返回本页");
            btnCaptureAdd.setVisibility(View.GONE);
            if (btnCaptureAddCircle != null) btnCaptureAddCircle.setVisibility(View.GONE);
        } else {
            String cap = VolumeKeyAccessibilityService.getLastCapturedPkg();
            if (!cap.isEmpty()) {
                captureStatusText.setVisibility(View.VISIBLE);
                String cls = VolumeKeyAccessibilityService.getLastCapturedClass();
                captureStatusText.setText("✓ 刚捕捉到窗口：" + cap + (cls.isEmpty() ? "" : ("\n" + cls)));
                btnCaptureAdd.setVisibility(allVoice.contains(cap) ? View.GONE : View.VISIBLE);
                if (btnCaptureAddCircle != null) {
                    btnCaptureAddCircle.setVisibility(allCircle.contains(cap) ? View.GONE : View.VISIBLE);
                }
            } else {
                captureStatusText.setVisibility(View.GONE);
                btnCaptureAdd.setVisibility(View.GONE);
                if (btnCaptureAddCircle != null) btnCaptureAddCircle.setVisibility(View.GONE);
            }
        }
    }

    private void handleA11yQuickAction() {
        AssistantSetupHelper.A11yState st = AssistantSetupHelper.getAccessibilityState(this);
        if (st == AssistantSetupHelper.A11yState.RUNNING) {
            AssistantSetupHelper.openAccessibilitySettings(this);
            return;
        }
        boolean rootReady = Prefs.isRootModeEnabled(this) && RootBridge.isGrantedCached();
        if (rootReady || ShizukuBridge.isGranted() || AssistantSetupHelper.hasWriteSecureSettings(this)) {
            handleA11yViaShizuku();
        } else {
            toast("若无障碍开关置灰，请先点下方「解锁受限设置」允许受限制的设置");
            AssistantSetupHelper.openAccessibilitySettings(this);
        }
    }

    private void handleA11yViaShizuku() {
        boolean rootEnabled = Prefs.isRootModeEnabled(this);
        boolean localWrite = AssistantSetupHelper.hasWriteSecureSettings(this);
        if (!rootEnabled && !localWrite && !ShizukuBridge.isBinderAlive()) {
            toast("Shizuku 未运行：可开启 Root 模式、点「解锁受限设置」手动放行，或启动 Shizuku");
            return;
        }
        if (!rootEnabled && !localWrite && !ShizukuBridge.isGranted()) {
            ShizukuBridge.requestPermission(REQ_A11Y);
            return;
        }
        KeepAliveService.resetCircuitBreaker();
        toast(rootEnabled
                ? "正在通过 Root (UID 0) 解锁保活并强开无障碍…"
                : (ShizukuBridge.isGranted()
                        ? "正在通过 Shizuku 解锁保活并稳定开启无障碍…"
                        : "正在通过持久直写权限重新连接无障碍…"));
        runBg(() -> {
            AssistantSetupHelper.SetupReport rep = AssistantSetupHelper.enableAccessibilityViaShizuku(this);
            mainHandler.post(() -> {
                if (isDestroyed() || isFinishing()) return;
                if (rep.ok) {
                    toast(rep.summary);
                } else {
                    new AlertDialog.Builder(this)
                            .setTitle("无障碍尚未稳定连接")
                            .setMessage(rep.summary)
                            .setPositiveButton("解锁受限设置", (d, w) -> AssistantSetupHelper.openAppDetailsForRestrictedUnlock(this))
                            .setNeutralButton("打开无障碍页", (d, w) -> AssistantSetupHelper.openAccessibilitySettings(this))
                            .setNegativeButton("关闭", null).show();
                }
                refreshEnv();
            });
        });
    }

    private void handleShizukuOrApplyAssistant() {
        boolean rootReady = Prefs.isRootModeEnabled(this) && RootBridge.isGrantedCached();
        if (!rootReady) {
            if (!ShizukuBridge.isBinderAlive()) {
                toast("未检测到运行中的 Shizuku，请启动 Shizuku 或在功能页启用 Root 模式");
                LogStore.warn("Shizuku Binder 未连接：请安装并启动 Shizuku（无线调试）或启用 Root 模式");
                return;
            }
            if (!ShizukuBridge.isGranted()) {
                ShizukuBridge.requestPermission(REQ_SHIZUKU);
                return;
            }
        }
        btnShizukuAction.setEnabled(false);
        btnShizukuAction.setText("正在写入…");
        runBg(() -> {
            AssistantSetupHelper.SetupReport rep = AssistantSetupHelper.applyGoogleAssistantViaShizuku(this);
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                btnShizukuAction.setEnabled(true);
                toast(rep.summary);
                refreshEnv();
            });
        });
    }

    private void refreshEnv() {
        if (isFinishing() || isDestroyed() || envGoogleBadge == null) return;
        try {
            AssistantSetupHelper.EnvSnapshot s = AssistantSetupHelper.inspect(this);

            if (envCompatBadge != null) {
                setBadge(envCompatBadge, theme.device.romName + " · API " + theme.device.sdkInt, theme.accent);
            }

            setBadge(envGoogleBadge,
                    (s.googleInstalled ? "Google ✓" : "缺 Google") + " · " + (s.geminiInstalled ? "Gemini ✓" : "缺 Gemini"),
                    s.googleInstalled ? theme.ok : theme.err);

            boolean assistReady = s.googleIsDefault
                    || s.currentAssistant.contains(AssistantSetupHelper.PKG_CHATGPT)
                    || s.currentVoiceService.contains(AssistantSetupHelper.PKG_CHATGPT)
                    || s.currentAssistant.contains(AssistantSetupHelper.PKG_MUSE)
                    || s.currentVoiceService.contains(AssistantSetupHelper.PKG_MUSE)
                    || s.currentAssistant.contains(AssistantSetupHelper.PKG_GROK)
                    || s.currentVoiceService.contains(AssistantSetupHelper.PKG_GROK);
            setBadge(envAssistBadge, s.assistantShortName(), assistReady ? theme.ok : theme.warn);

            if (envRootBadge != null) {
                if (s.rootModeEnabled && s.rootGranted) {
                    setBadge(envRootBadge, "已启用 · " + RootBridge.getManagerLabel(), theme.ok);
                } else if (RootBridge.hasSuBinary()) {
                    setBadge(envRootBadge, "检测到 su（未开启）", theme.accent);
                } else {
                    setBadge(envRootBadge, "未 Root（可选）", theme.textMuted);
                }
            }

            if (s.rootModeEnabled && s.rootGranted) {
                btnShizukuAction.setText("Root 设默认助理");
            } else if (s.shizukuGranted) {
                btnShizukuAction.setText("Shizuku 设默认助理");
            } else if (s.shizukuAlive) {
                btnShizukuAction.setText("点此授权 Shizuku");
            } else if (s.shizukuInstalled) {
                btnShizukuAction.setText("请先启动 Shizuku");
            } else {
                btnShizukuAction.setText("需 Shizuku / Root");
            }

            if (s.shizukuGranted) {
                setBadge(envShizukuBadge, "已授权 (UID " + s.shizukuUid + ")", theme.ok);
            } else if (s.shizukuAlive) {
                setBadge(envShizukuBadge, "运行中 · 待授权", theme.warn);
            } else if (s.shizukuInstalled) {
                setBadge(envShizukuBadge, "已安装 · 未启动", theme.warn);
            } else {
                setBadge(envShizukuBadge, "未安装（可选）", theme.textMuted);
            }

            if (s.a11yState == AssistantSetupHelper.A11yState.RUNNING) {
                setBadge(envA11yBadge, "运行中 ✓", theme.ok);
                if (btnA11yAction != null) btnA11yAction.setText("✓ 无障碍已运行");
                if (btnShizukuA11y != null) btnShizukuA11y.setText("✓ 无障碍运行中");
            } else if (s.a11yState == AssistantSetupHelper.A11yState.STALE_NEED_REBIND) {
                setBadge(envA11yBadge, "已勾选，未连接", theme.warn);
                if (btnA11yAction != null) {
                    btnA11yAction.setText(s.canAutoFixA11y() ? "一键重连无障碍" : "需重切无障碍");
                }
                if (btnShizukuA11y != null) {
                    btnShizukuA11y.setText(s.canAutoFixA11y() ? "一键重连无障碍" : "开启无障碍");
                }
            } else {
                setBadge(envA11yBadge, "未开启", theme.err);
                if (btnA11yAction != null) {
                    btnA11yAction.setText(s.canAutoFixA11y() ? "一键开启无障碍" : "开启无障碍");
                }
                if (btnShizukuA11y != null) {
                    btnShizukuA11y.setText(s.canAutoFixA11y() ? "一键开启无障碍" : "解锁开无障碍");
                }
            }

            if (envBatteryBadge != null) {
                if (s.ignoringBatteryOpt) {
                    setBadge(envBatteryBadge,
                            (KeepAliveService.isRunning() ? "保活运行 ✓" : "已放行 ✓")
                                    + (s.hasWriteSecureSettings ? " · 持久直写 ✓" : ""),
                            theme.ok);
                } else {
                    setBadge(envBatteryBadge, KeepAliveService.isRunning() ? "保活运行 · 建议电池放行" : "受限（建议放行防断开）", theme.warn);
                }
            }
            if (csProbeTv != null) {
                csProbeTv.setText(GoogleTriggerEngine.inspectContextualSearchStatus(this));
            }
        } catch (Throwable e) {
            LogStore.warn("状态刷新异常: " + e.getMessage());
        }
    }

    private void refreshLogs() {
        List<String> lines = LogStore.snapshot();
        if (logTextView != null) {
            logTextView.setText(LogStore.asText());
        }
        if (logCountBadgeTv != null) {
            logCountBadgeTv.setText(lines.size() + " 条");
        }
        if (logEntrySubtitleTv != null) {
            logEntrySubtitleTv.setText(lines.isEmpty()
                    ? "暂无记录，点击查看详情"
                    : ("最近：" + lines.get(0)));
        }
    }

    // --- UI 辅助构造 ---

    private static final class SliderHandle {
        final GlassUiKit.CapsuleSliderView slider;
        final TextView valueTv;

        SliderHandle(GlassUiKit.CapsuleSliderView slider, TextView valueTv) {
            this.slider = slider;
            this.valueTv = valueTv;
        }
    }

    private LinearLayout addGlassCard(LinearLayout parent, String title, String subtitle,
                                      String headerActionText, View.OnClickListener headerActionClick) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(15), dp(16), dp(15));
        GlassUiKit.GlassSurfaceDrawable bg = new GlassUiKit.GlassSurfaceDrawable(this, theme, theme.cardRadiusDp);
        glassCards.add(bg);
        card.setBackground(bg);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(13);
        parent.addView(card, lp);

        boolean hasTitle = (title != null && !title.isEmpty());
        boolean hasAction = (headerActionText != null && headerActionClick != null);
        if (hasTitle || hasAction) {
            LinearLayout headRow = new LinearLayout(this);
            headRow.setOrientation(LinearLayout.HORIZONTAL);
            headRow.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(headRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView tvTitle = new TextView(this);
            tvTitle.setText(hasTitle ? title : "");
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvTitle.setTextColor(theme.textPrimary);
            headRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (hasAction) {
                LinearLayout act = new LinearLayout(this);
                act.setOrientation(LinearLayout.HORIZONTAL);
                act.setGravity(Gravity.CENTER_VERTICAL);
                act.setPadding(dp(9), dp(4.5f), dp(10), dp(4.5f));
                act.setBackground(GlassUiKit.makeSoftPillBg(
                        this, theme.secFill, theme.secStroke, 12f));

                ImageView actIc = new ImageView(this);
                actIc.setImageDrawable(VectorIcons.of(this, VectorIcons.Icon.RESET, theme.textSecondary, 12f));
                LinearLayout.LayoutParams aicLp = new LinearLayout.LayoutParams(dp(12), dp(12));
                aicLp.rightMargin = dp(4);
                act.addView(actIc, aicLp);

                TextView actTv = new TextView(this);
                actTv.setText(headerActionText);
                actTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                actTv.setTypeface(Typeface.DEFAULT_BOLD);
                actTv.setTextColor(theme.textSecondary);
                act.addView(actTv);

                act.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    headerActionClick.onClick(v);
                });
                headRow.addView(act);
            }
        }

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView tvSub = new TextView(this);
            tvSub.setText(subtitle);
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvSub.setTextColor(theme.textSecondary);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(3);
            slp.bottomMargin = dp(12);
            card.addView(tvSub, slp);
        }
        return card;
    }

    private TextView addStatusRow(LinearLayout card, String label, String initialVal) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(7);
        card.addView(row, lp);

        TextView left = new TextView(this);
        left.setText(label);
        left.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        left.setTextColor(theme.textPrimary);
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView right = new TextView(this);
        right.setText(initialVal);
        right.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        right.setTypeface(Typeface.DEFAULT_BOLD);
        right.setPadding(dp(9), dp(3), dp(9), dp(3));
        row.addView(right);
        return right;
    }

    private void setBadge(TextView tv, String text, int color) {
        if (tv == null) return;
        tv.setText(text);
        tv.setTextColor(color);
        tv.setBackground(GlassUiKit.makeSoftPillBg(
                this,
                GlassUiKit.withAlpha(color, theme.dark ? 44 : 24),
                GlassUiKit.withAlpha(color, 72),
                12f));
    }

    private GlassUiKit.AppleSwitchView addSwitchRow(
            LinearLayout card, String title, String desc, boolean initial,
            GlassUiKit.AppleSwitchView.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        lp.bottomMargin = dp(4);
        card.addView(row, lp);

        LinearLayout textBox = new LinearLayout(this);
        textBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.rightMargin = dp(12);
        row.addView(textBox, tlp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(theme.textPrimary);
        textBox.addView(t);

        if (desc != null && !desc.isEmpty()) {
            TextView d = new TextView(this);
            d.setText(desc);
            d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            d.setTextColor(theme.textSecondary);
            textBox.addView(d);
        }

        GlassUiKit.AppleSwitchView sw = new GlassUiKit.AppleSwitchView(this, theme, initial);
        sw.setOnCheckedChangeListener(listener);
        row.addView(sw);
        return sw;
    }

    private SliderHandle addSliderRowWithReset(
            LinearLayout card, String label, int min, int max, int initial, final int defaultVal, String unit,
            final java.util.function.IntConsumer onChanged) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(12);
        card.addView(head, hlp);

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        l.setTextColor(theme.textSecondary);
        head.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView vTxt = new TextView(this);
        vTxt.setText(initial + unit);
        vTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        vTxt.setTypeface(Typeface.DEFAULT_BOLD);
        vTxt.setTextColor(theme.textPrimary);
        head.addView(vTxt);

        final GlassUiKit.CapsuleSliderView slider = new GlassUiKit.CapsuleSliderView(this, theme, min, max, initial);

        TextView resetPill = new TextView(this);
        resetPill.setText("重置");
        resetPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        resetPill.setTypeface(Typeface.DEFAULT_BOLD);
        resetPill.setTextColor(theme.textSecondary);
        resetPill.setPadding(dp(8), dp(3), dp(8), dp(3));
        resetPill.setBackground(GlassUiKit.makeSoftPillBg(
                this, theme.secFill, theme.secStroke, 10f));
        LinearLayout.LayoutParams rplp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rplp.leftMargin = dp(8);
        resetPill.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            slider.setValue(defaultVal);
            vTxt.setText(defaultVal + unit);
            onChanged.accept(defaultVal);
            toast(label + "已重置为 " + defaultVal + unit);
        });
        head.addView(resetPill, rplp);

        slider.setOnValueChangeListener((v, fromUser) -> {
            vTxt.setText(v + unit);
            if (fromUser) onChanged.accept(v);
        });
        card.addView(slider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return new SliderHandle(slider, vTxt);
    }

    private TextView makeGridActionButton(String text, boolean primary) {
        TextView btn = makeActionButton(text, primary);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        return btn;
    }

    private void addUniformButtonPair(LinearLayout parent, View left, View right, int topMarginDp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (topMarginDp > 0) rlp.topMargin = dp(topMarginDp);
        parent.addView(row, rlp);

        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        l1.rightMargin = dp(8);
        row.addView(left, l1);
        row.addView(right, new LinearLayout.LayoutParams(0, dp(40), 1f));
    }

    private static final class IconButtonHandle {
        final LinearLayout container;
        final ImageView iconIv;
        final TextView labelTv;

        IconButtonHandle(LinearLayout container, ImageView iconIv, TextView labelTv) {
            this.container = container;
            this.iconIv = iconIv;
            this.labelTv = labelTv;
        }
    }

    private IconButtonHandle makeIconActionButton(
            VectorIcons.Icon icon, String text, boolean primary, float textSp, float iconDp) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(12), 0, dp(12), 0);
        int fg = primary ? theme.ctaText : theme.textPrimary;
        box.setBackground(primary
                ? GlassUiKit.makePrimaryButtonBg(this, theme, 14f)
                : GlassUiKit.makeSecondaryButtonBg(this, theme, 14f));

        ImageView iv = new ImageView(this);
        iv.setImageDrawable(VectorIcons.of(this, icon, fg, iconDp));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(iconDp), dp(iconDp));
        ilp.rightMargin = dp(6.5f);
        box.addView(iv, ilp);

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(fg);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(tv);

        attachPressFeedback(box);
        return new IconButtonHandle(box, iv, tv);
    }

    private LinearLayout makeTrailingIconButton(String text, VectorIcons.Icon trailingIcon) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(12), 0, dp(12), 0);
        box.setBackground(GlassUiKit.makeSecondaryButtonBg(this, theme, 12f));

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(theme.textPrimary);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(tv);

        ImageView iv = new ImageView(this);
        iv.setImageDrawable(VectorIcons.of(this, trailingIcon, theme.textSecondary, 14f));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(14), dp(14));
        ilp.leftMargin = dp(4);
        box.addView(iv, ilp);

        attachPressFeedback(box);
        return box;
    }

    private void attachPressFeedback(View target) {
        target.setOnTouchListener((v, ev) -> {
            if (ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(85).start();
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            } else if (ev.getActionMasked() == android.view.MotionEvent.ACTION_UP
                    || ev.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
            }
            return false;
        });
    }

    private TextView makeActionButton(String text, boolean primary) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setPadding(dp(10), 0, dp(10), 0);
        if (primary) {
            btn.setTextColor(theme.ctaText);
            btn.setBackground(GlassUiKit.makePrimaryButtonBg(this, theme, 14f));
        } else {
            btn.setTextColor(theme.textPrimary);
            btn.setBackground(GlassUiKit.makeSecondaryButtonBg(this, theme, 14f));
        }
        attachPressFeedback(btn);
        return btn;
    }

    private LinearLayout.LayoutParams topMarginLp(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private String engineLabel(String key) {
        switch (key) {
            case Prefs.ENGINE_CS_SERVICE: return "CSService 圈选 (Android 15+ UID 0)";
            case Prefs.ENGINE_VIS_DIRECT: return "VIS 原生直调";
            case Prefs.ENGINE_VIS_SHIZUKU: return "VIS (Shizuku 代理)";
            case Prefs.ENGINE_SHIZUKU_KEY: return "Shizuku KEYCODE_ASSIST (219)";
            case Prefs.ENGINE_GOOGLE_INTENT: return "Google Voice Intent";
            case Prefs.ENGINE_GEMINI_DIRECT: return "Gemini 直达";
            default: return "自动智能优选";
        }
    }

    private int dp(float v) {
        return GlassUiKit.dp(this, v);
    }

    private void runStartupUpdateFlow() {
        if (isFinishing() || isDestroyed()) return;
        String lastShown = Prefs.getLastShownWhatsNewVersion(this);
        if (!AppMeta.VERSION_NAME.equals(lastShown)) {
            Prefs.setLastShownWhatsNewVersion(this, AppMeta.VERSION_NAME);
            UpdateDialog.showWhatsNewDialog(
                    this,
                    new GlassUiKit.ThemeState(this),
                    () -> {
                        if (bottomDock != null) bottomDock.selectTab(1, false, true);
                        openChangelogSubPage();
                    },
                    () -> {
                        if (UpdateChecker.shouldAutoCheckNow(this)) {
                            triggerUpdateCheck(false);
                        }
                    }
            );
        } else if (UpdateChecker.shouldAutoCheckNow(this)) {
            triggerUpdateCheck(false);
        }
    }

    private void triggerUpdateCheck(final boolean manual) {
        if (updateCheckBusy) return;
        updateCheckBusy = true;
        if (manual) {
            if (updateCardBadgeTv != null) setBadge(updateCardBadgeTv, "检查中…", theme.accent);
            if (updateCardStatusTv != null) updateCardStatusTv.setText("正在连接 GitHub Releases 检测最新版本…");
            if (btnCheckUpdateNow != null) btnCheckUpdateNow.setEnabled(false);
        }
        runBg(() -> {
            UpdateChecker.CheckResult res = UpdateChecker.checkLatest(getApplicationContext(), manual);
            mainHandler.post(() -> {
                updateCheckBusy = false;
                if (isFinishing() || isDestroyed()) return;
                if (btnCheckUpdateNow != null) btnCheckUpdateNow.setEnabled(true);
                syncUpdateViews(res);

                if (res.ok && res.hasUpdate) {
                    String ignoredVer = Prefs.getIgnoredUpdateVersion(this);
                    if (manual || !res.latestVersion.equals(ignoredVer)) {
                        UpdateDialog.showNewVersionDialog(
                                this,
                                new GlassUiKit.ThemeState(this),
                                res,
                                new UpdateDialog.ActionCallback() {
                                    @Override
                                    public void onDownloadApk(String url) {
                                        openExternalUrl(url);
                                    }

                                    @Override
                                    public void onIgnoreVersion(String version) {
                                        Prefs.setIgnoredUpdateVersion(MainActivity.this, version);
                                        toast("已忽略 v" + version + "，后续有更高版本时将再次提醒");
                                    }
                                }
                        );
                    }
                } else if (manual) {
                    if (res.ok && res.noReleaseYet) {
                        toast("已连接 GitHub 仓库，暂未发布正式 Release（当前 v" + AppMeta.VERSION_NAME + "）");
                    } else if (res.ok) {
                        toast("当前已是最新版本 v" + AppMeta.VERSION_NAME);
                    } else {
                        toast("检查更新失败：" + res.errorMsg);
                    }
                }
            });
        });
    }

    private void syncUpdateViews(UpdateChecker.CheckResult res) {
        if (res != null && res.ok && res.hasUpdate) {
            if (updateEntrySubTv != null) {
                updateEntrySubTv.setText("发现 GitHub 新版本 v" + res.latestVersion + "，点击下载更新");
            }
            if (updateEntryBadgeTv != null) setBadge(updateEntryBadgeTv, "新版 v" + res.latestVersion, theme.ok);
            if (updateCardBadgeTv != null) setBadge(updateCardBadgeTv, "发现新版", theme.ok);
            if (updateCardStatusTv != null) {
                String sz = res.apkSizeBytes > 0 ? (" · " + UpdateChecker.formatSize(res.apkSizeBytes)) : "";
                updateCardStatusTv.setText("GitHub 已发布 v" + res.latestVersion + sz + "（" + res.sourceChannel + "）");
            }
            if (btnCheckUpdateNow != null) btnCheckUpdateNow.setText("下载 v" + res.latestVersion + " APK");
        } else if (res != null && res.ok && res.noReleaseYet) {
            if (updateEntrySubTv != null) {
                updateEntrySubTv.setText("已连接 github.com/" + AppMeta.GITHUB_OWNER + "/" + AppMeta.GITHUB_REPO + " · 暂无发布");
            }
            if (updateEntryBadgeTv != null) setBadge(updateEntryBadgeTv, ChangelogRegistry.CURRENT_VERSION, theme.accent);
            if (updateCardBadgeTv != null) setBadge(updateCardBadgeTv, "暂无发布", theme.accent);
            if (updateCardStatusTv != null) {
                updateCardStatusTv.setText("已连接仓库 github.com/" + AppMeta.GITHUB_OWNER + "/" + AppMeta.GITHUB_REPO + "，尚未发布首个 Release");
            }
            if (btnCheckUpdateNow != null) btnCheckUpdateNow.setText("立即检查更新");
        } else if (res != null && res.ok) {
            if (updateEntrySubTv != null) {
                updateEntrySubTv.setText("已是最新 v" + AppMeta.VERSION_NAME + "（" + res.sourceChannel + "）");
            }
            if (updateEntryBadgeTv != null) setBadge(updateEntryBadgeTv, "已是最新", theme.ok);
            if (updateCardBadgeTv != null) setBadge(updateCardBadgeTv, "已是最新", theme.ok);
            if (updateCardStatusTv != null) {
                updateCardStatusTv.setText("已连接 GitHub（" + res.sourceChannel + "）· 当前即为最新版 v" + AppMeta.VERSION_NAME);
            }
            if (btnCheckUpdateNow != null) btnCheckUpdateNow.setText("立即检查更新");
        } else if (res != null && !res.ok) {
            if (updateCardBadgeTv != null) setBadge(updateCardBadgeTv, "检查失败", theme.warn);
            if (updateCardStatusTv != null) updateCardStatusTv.setText("上次检查失败：" + res.errorMsg);
            if (btnCheckUpdateNow != null) btnCheckUpdateNow.setText("重新检查更新");
        }
    }

    private void openExternalUrl(String url) {
        if (url == null || url.trim().isEmpty()) return;
        try {
            Intent it = new Intent(Intent.ACTION_VIEW, Uri.parse(url.trim()));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
        } catch (Throwable e) {
            toast("无法打开浏览器，请手动访问：" + AppMeta.GITHUB_RELEASES_URL);
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
