package com.gvoice.air.service;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Rect;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import com.gvoice.air.core.LogStore;
import com.gvoice.air.core.OemProfileRegistry;
import com.gvoice.air.core.Prefs;
import com.gvoice.air.core.RootBridge;
import com.gvoice.air.core.ShizukuBridge;
import com.gvoice.air.engine.AiTargetCatalog;
import com.gvoice.air.engine.AssistantSetupHelper;
import com.gvoice.air.engine.CtsWindowTrace;
import com.gvoice.air.engine.GoogleTriggerEngine;
import com.gvoice.air.engine.RootPowerKeyWatcher;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 实体音量键「原生放行 + 达时长触发」状态机 + 官方语音助手拦截替换引擎（v1.7.0）：
 *
 * 核心设计原则：
 * 1. 点按（短按）音量上/下键全程 return false 100% 原生放行给系统！
 *    彻底解决「开启长按音量下键后点按无法降音量」问题，完整保留各品牌精细音量步进、媒体/铃声/通话自动音量流与零延迟手势；
 * 2. 严格对称（ACTION_DOWN / REPEAT / ACTION_UP 返回值完全一致），彻底杜绝音量条被拖住或卡死；
 * 3. 长按达到设定判定时长（如 480ms）后才触发目标 AI，并在触发瞬间与松手时静默恢复按住前的原始音量（不额外弹窗）；
 * 4. 连上无障碍瞬间同步拉起前台保活服务，断开时通知无障碍自动守护立即尝试拉回。
 */
public class VolumeKeyAccessibilityService extends AccessibilityService {
    private static volatile boolean running = false;
    private static volatile VolumeKeyAccessibilityService instance = null;
    private static volatile long captureUntilMs = 0L;
    private static volatile String lastCapturedPkg = "";
    private static volatile String lastCapturedClass = "";
    private static volatile Runnable captureCallback = null;
    private static volatile long museVoiceTapUntilMs = 0L;
    private static volatile boolean museSeenInWindow = false;
    private static volatile long lastAnyVolumeKeyAtMs = 0L;
    private static volatile boolean anyVolumeKeyHeld = false;
    private static volatile long lastGlobalActionsOrShotAtMs = 0L;
    private static volatile long lastGlobalInterceptAtMs = 0L;

    private static final long COMBO_WINDOW_MS = 280L;
    private static final long INTERCEPT_COOLDOWN_MS = 1800L;
    private static final long WINDOW_SCAN_MIN_INTERVAL_MS = 320L;
    private static final long CIRCUIT_WINDOW_MS = 10_000L;
    private static final long CIRCUIT_MUTE_MS = 25_000L;
    private static final int CIRCUIT_MAX_HITS = 3;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "gvoice-intercept");
        t.setDaemon(true);
        return t;
    });

    private volatile String foregroundPkg = "";
    private volatile long lastInterceptAtMs = 0L;
    private volatile long lastWindowScanAtMs = 0L;
    private String circuitPkg = "";
    private long circuitWindowStartMs = 0L;
    private int circuitHitCount = 0;
    private String circuitMutedPkg = "";
    private long circuitMutedUntilMs = 0L;
    private final List<Runnable> pendingVolumeRestores = new ArrayList<>();

    private final class KeySlot {
        final int keyCode;
        final String longPrefKey;
        final String doublePrefKey;
        final String longLabel;
        final String doubleLabel;

        boolean held = false;
        boolean consumedThisPress = false; // 严格保证 DOWN / REPEAT / UP 返回值完全对称
        boolean longFired = false;
        long downAtMs = 0L;
        long lastShortUpAtMs = 0L;

        int prePressMusicVol = -1;
        int prePressRingVol = -1;
        int prePressNotifVol = -1;
        int preDoubleMusicVol = -1;
        int preDoubleRingVol = -1;
        int preDoubleNotifVol = -1;

        final Runnable longTask = new Runnable() {
            @Override
            public void run() {
                if (!held || comboConsumed) return;
                String target = Prefs.getSlotTarget(VolumeKeyAccessibilityService.this, longPrefKey);
                if (Prefs.TARGET_NONE.equals(target)) return;
                lastShortUpAtMs = 0L;
                longFired = true;
                scheduleVolumeRestoreSafetyNet(prePressMusicVol, prePressRingVol, prePressNotifVol);
                fireTarget(target, longLabel);
            }
        };

        KeySlot(int keyCode, String longPrefKey, String doublePrefKey,
                String longLabel, String doubleLabel) {
            this.keyCode = keyCode;
            this.longPrefKey = longPrefKey;
            this.doublePrefKey = doublePrefKey;
            this.longLabel = longLabel;
            this.doubleLabel = doubleLabel;
        }

        void cancelPendingTimers() {
            handler.removeCallbacks(longTask);
        }
    }

    private final KeySlot upSlot = new KeySlot(
            KeyEvent.KEYCODE_VOLUME_UP,
            Prefs.SLOT_LONG_UP, Prefs.SLOT_DOUBLE_UP,
            "长按音量+", "双击音量+");

    private final KeySlot downSlot = new KeySlot(
            KeyEvent.KEYCODE_VOLUME_DOWN,
            Prefs.SLOT_LONG_DOWN, Prefs.SLOT_DOUBLE_DOWN,
            "长按音量-", "双击音量-");

    private boolean comboConsumed = false;
    private int preComboMusicVol = -1;
    private int preComboRingVol = -1;
    private int preComboNotifVol = -1;

    public static boolean isRunning() {
        return running;
    }

    public static boolean isAnyVolumeKeyActiveOrRecent(long windowMs) {
        if (anyVolumeKeyHeld) return true;
        long last = lastAnyVolumeKeyAtMs;
        return last > 0L && (SystemClock.uptimeMillis() - last) <= windowMs;
    }

    public static boolean wasRecentlyIntercepted(long windowMs) {
        long last = lastGlobalInterceptAtMs;
        return last > 0L && (SystemClock.uptimeMillis() - last) <= windowMs;
    }

    public static void markExternalAssistantInterceptNow() {
        long now = SystemClock.uptimeMillis();
        lastGlobalInterceptAtMs = now;
        VolumeKeyAccessibilityService inst = instance;
        if (inst != null) {
            inst.lastInterceptAtMs = now;
        }
    }

    public static boolean wasGlobalActionsOrScreenshotRecent(long windowMs) {
        long last = lastGlobalActionsOrShotAtMs;
        return last > 0L && (SystemClock.uptimeMillis() - last) <= windowMs;
    }

    /**
     * 动态同步无障碍事件与按键过滤标志：
     * - 未启用音量键手势时卸除 FLAG_REQUEST_FILTER_KEY_EVENTS（避免返回键/手势经过无障碍事件管线）；
     * - 未启用浮层扫描或拦截时卸除 TYPE_WINDOWS_CHANGED 与 FLAG_RETRIEVE_INTERACTIVE_WINDOWS，
     *   彻底消除 HyperOS 2 / Android 15 侧滑返回卡屏或返回键失灵风险。
     */
    public static void syncServiceInfoIfRunning(Context ctx) {
        VolumeKeyAccessibilityService inst = instance;
        if (running && inst != null) {
            inst.handler.post(inst::applyDynamicServiceInfo);
        }
    }

    /**
     * 武装一次短暂（默认 4.5s）且仅限 com.facebook.aura 前台生效的安全语音按钮点击，
     * 用于在 Muse 未开放外部直达语音 Activity 时自动点进语音通话；超时自动解除并回落为主界面。
     */
    public static boolean armAutoTapMuseVoice(long durationMs) {
        VolumeKeyAccessibilityService inst = instance;
        if (!running || inst == null) return false;
        long window = Math.max(1500L, Math.min(8000L, durationMs));
        museVoiceTapUntilMs = SystemClock.uptimeMillis() + window;
        museSeenInWindow = false;
        inst.scheduleMuseVoiceScan(280L);
        return true;
    }

    public static void disarmAutoTapMuseVoice() {
        museVoiceTapUntilMs = 0L;
        museSeenInWindow = false;
        VolumeKeyAccessibilityService inst = instance;
        if (inst != null) {
            inst.handler.removeCallbacks(inst.museVoiceScanTask);
        }
    }

    public static void startCaptureWindow(long durationMs, Runnable onCaptured) {
        captureUntilMs = SystemClock.uptimeMillis() + Math.max(3000L, durationMs);
        lastCapturedPkg = "";
        lastCapturedClass = "";
        captureCallback = onCaptured;
        VolumeKeyAccessibilityService inst = instance;
        if (inst != null) {
            inst.handler.post(inst::applyDynamicServiceInfo);
            inst.handler.postDelayed(inst::applyDynamicServiceInfo, Math.max(3000L, durationMs) + 300L);
        }
        LogStore.info("已开启官方助手窗口捕捉模式（15秒内请长按电源键唤起官方助手）");
    }

    public static boolean isCapturing() {
        return SystemClock.uptimeMillis() < captureUntilMs;
    }

    public static String getLastCapturedPkg() {
        return lastCapturedPkg;
    }

    public static String getLastCapturedClass() {
        return lastCapturedClass;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        running = true;
        instance = this;
        try {
            LogStore.init(this);
            KeepAliveService.resetCircuitBreaker();
            if (Prefs.isKeepAliveServiceEnabled(this)) {
                KeepAliveService.startSafe(this);
            }
            KeepAliveService.notifyStateChanged();
            RootPowerKeyWatcher.syncState(this);
            applyDynamicServiceInfo();
            OemProfileRegistry.OemProfile oem = OemProfileRegistry.detect(this);
            LogStore.ok("无障碍服务已连接 · 自动识别 " + oem.romName + "（官方助手: " + oem.officialAssistantName + "）");
        } catch (Throwable ignored) {}
    }

    private boolean hasAnyBoundVolumeSlot() {
        return !Prefs.TARGET_NONE.equals(Prefs.getSlotTarget(this, Prefs.SLOT_COMBO_BOTH))
                || !Prefs.TARGET_NONE.equals(Prefs.getSlotTarget(this, Prefs.SLOT_LONG_UP))
                || !Prefs.TARGET_NONE.equals(Prefs.getSlotTarget(this, Prefs.SLOT_LONG_DOWN))
                || !Prefs.TARGET_NONE.equals(Prefs.getSlotTarget(this, Prefs.SLOT_DOUBLE_UP))
                || !Prefs.TARGET_NONE.equals(Prefs.getSlotTarget(this, Prefs.SLOT_DOUBLE_DOWN));
    }

    private void applyDynamicServiceInfo() {
        if (!running) return;
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) return;

            boolean needKeyFilter = Prefs.isVolumeTriggerEnabled(this) && hasAnyBoundVolumeSlot();
            boolean voiceOn = Prefs.isInterceptOfficialEnabled(this);
            boolean circleOn = Prefs.isInterceptCircleToGoogleEnabled(this)
                    && Prefs.isGoogleTarget(Prefs.getInterceptReplaceTarget(this));
            boolean needOverlayScan = isCapturing()
                    || (Prefs.isInterceptOverlayScanEnabled(this) && (voiceOn || circleOn));

            int desiredEvents = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
            if (needOverlayScan) {
                desiredEvents |= AccessibilityEvent.TYPE_WINDOWS_CHANGED;
            }
            int desiredFlags = AccessibilityServiceInfo.DEFAULT;
            if (needKeyFilter) {
                desiredFlags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
            }
            if (needOverlayScan) {
                desiredFlags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            }

            if (info.eventTypes != desiredEvents || info.flags != desiredFlags || info.notificationTimeout != 100L) {
                info.eventTypes = desiredEvents;
                info.flags = desiredFlags;
                info.notificationTimeout = 100L;
                setServiceInfo(info);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        running = false;
        if (instance == this) instance = null;
        disarmAutoTapMuseVoice();
        cancelAllPending();
        try {
            boolean stillListed = AssistantSetupHelper.isListedInSecureSettings(this);
            LogStore.warn(stillListed
                    ? "无障碍服务已解绑（系统列表仍勾选，多为后台清理或覆盖安装待重连）"
                    : "无障碍服务已断开（已被系统移出列表，无障碍守护将尝试自动拉回）");
            KeepAliveService.notifyA11yDisconnected(this);
        } catch (Throwable ignored) {}
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        running = false;
        if (instance == this) instance = null;
        disarmAutoTapMuseVoice();
        cancelAllPending();
        handler.removeCallbacksAndMessages(null);
        try {
            bgExec.shutdownNow();
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        try {
            handleAccessibilityEventInternal(event);
        } catch (Throwable ignored) {}
    }

    private void handleAccessibilityEventInternal(AccessibilityEvent event) {
        if (event == null) return;
        int evType = event.getEventType();

        // 浮层语音窗口变化（语音唤醒“小V/小爱/小布/YOYO/小艺”时常以悬浮语音窗弹出，不触发全屏 WindowStateChanged）
        if (evType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            CtsWindowTrace trace = GoogleTriggerEngine.ctsTrace();
            if (trace != null && Build.VERSION.SDK_INT >= 28
                    && (event.getWindowChanges() & AccessibilityEvent.WINDOWS_CHANGE_REMOVED) != 0) {
                String line = trace.removed(event.getEventTime(), event.getWindowId());
                if (line != null) LogStore.info(line);
            }
            handleInteractiveWindowsScan();
            return;
        }

        CharSequence pkgCs = event.getPackageName();
        if (pkgCs == null || pkgCs.length() == 0) return;
        final String pkg = pkgCs.toString();
        final String cls = event.getClassName() != null ? event.getClassName().toString() : "";
        final String clsLow = cls.toLowerCase(Locale.ROOT);
        foregroundPkg = pkg;
        if (evType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            CtsWindowTrace.observe(pkg, event.getEventTime());
        }
        CtsWindowTrace trace = GoogleTriggerEngine.ctsTrace();
        if (trace != null && evType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            boolean google = AssistantSetupHelper.PKG_GOOGLE.equals(pkg)
                    || AssistantSetupHelper.PKG_GEMINI.equals(pkg);
            String line = trace.state(event.getEventTime(), event.getWindowId(), google, pkg, cls);
            if (line != null) LogStore.info(line);
        }

        if (museVoiceTapUntilMs > 0L && AssistantSetupHelper.PKG_MUSE.equals(pkg)) {
            scheduleMuseVoiceScan(160L);
        }

        // 系统截屏或关机菜单出现时，立即取消挂起的按键定时（使用内存缓存 OemProfile，零 Binder IPC）
        OemProfileRegistry.OemProfile oem = OemProfileRegistry.detectCached(this);
        if (clsLow.contains("globalactions") || (pkg.contains("screenshot") && !isLikelyDomesticCircleWindow(oem.romFamily, pkg, clsLow, null))) {
            lastGlobalActionsOrShotAtMs = SystemClock.uptimeMillis();
            cancelAllPending();
            upSlot.lastShortUpAtMs = 0L;
            downSlot.lastShortUpAtMs = 0L;
            return;
        }
        if (clsLow.contains("screenshot") && !isLikelyDomesticCircleWindow(oem.romFamily, pkg, clsLow, null)) {
            lastGlobalActionsOrShotAtMs = SystemClock.uptimeMillis();
            cancelAllPending();
            upSlot.lastShortUpAtMs = 0L;
            downSlot.lastShortUpAtMs = 0L;
            return;
        }

        // 捕捉模式：记录官方助手或国产圈选弹窗包名
        if (isCapturing()) {
            if (!isIgnoredCapturePackage(pkg)) {
                recordCapturedPackage(pkg, cls);
            }
            return;
        }

        // 1. 优先判断：当默认 AI 为 Google 时，国产手机圈选/识屏自动换为谷歌圈选 (CTS)
        //    严格前置过滤包名：普通应用零 getRootInActiveWindow() IPC，彻底杜绝 HyperOS 2 / Android 15 主线程阻塞与返回键失效！
        if (Prefs.isInterceptCircleToGoogleEnabled(this)
                && Prefs.isGoogleTarget(Prefs.getInterceptReplaceTarget(this))
                && isCandidateCirclePackage(oem, pkg)) {
            AccessibilityNodeInfo activeRoot = null;
            boolean needNodeInspect = isSharedOemAiCirclePkg(pkg) && !isLikelyDomesticCircleWindow(oem.romFamily, pkg, clsLow, null);
            try {
                if (needNodeInspect) {
                    activeRoot = getRootInActiveWindow();
                }
                if (tryInterceptDomesticCircleToGoogle(pkg, clsLow, activeRoot, "窗口触发")) {
                    return;
                }
            } finally {
                recycleQuietly(activeRoot);
            }
        }

        // 2. 语音唤醒 / 官方助手拦截替换
        tryInterceptDomesticAssistant(pkg, clsLow, "窗口触发");
    }

    private boolean isCandidateCirclePackage(OemProfileRegistry.OemProfile oem, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (getPackageName().equals(pkg) || isSystemSettingsPackage(pkg)) return false;
        if (AssistantSetupHelper.PKG_GOOGLE.equals(pkg) || AssistantSetupHelper.PKG_GEMINI.equals(pkg)) return false;
        if (oem.allCircleInterceptPackages(this).contains(pkg)) return true;
        String low = pkg.toLowerCase(Locale.ROOT);
        return isDedicatedCirclePkg(low) || isSharedOemAiCirclePkg(low);
    }

    private static boolean isDedicatedCirclePkg(String pkgLow) {
        return pkgLow.equals("com.vivo.contentcatcher")
                || pkgLow.equals("com.vivo.ai.vision")
                || pkgLow.equals("com.vivo.ai.circle")
                || pkgLow.equals("com.miui.contentextension")
                || pkgLow.equals("com.xiaomi.aiasst.vision")
                || pkgLow.equals("com.coloros.directui")
                || pkgLow.equals("com.oplus.directui")
                || pkgLow.equals("com.heytap.directui")
                || pkgLow.equals("com.huawei.hitouch")
                || pkgLow.equals("com.hihonor.hitouch")
                || pkgLow.equals("com.hihonor.magictext")
                || pkgLow.equals("com.meizu.aicy.vision")
                || pkgLow.equals("com.meizu.contentextension");
    }

    private static boolean isSharedOemAiCirclePkg(String pkg) {
        if (pkg == null) return false;
        String pkgLow = pkg.toLowerCase(Locale.ROOT);
        return pkgLow.startsWith("com.vivo.ai.")
                || pkgLow.equals("com.vivo.agent")
                || pkgLow.equals("com.vivo.assistant")
                || pkgLow.equals("com.vivo.smartshot")
                || pkgLow.equals("com.miui.voiceassist")
                || pkgLow.startsWith("com.xiaomi.aiasst.")
                || pkgLow.equals("com.heytap.speechassist")
                || pkgLow.equals("com.oplus.speechassist")
                || pkgLow.equals("com.coloros.speechassist")
                || pkgLow.startsWith("com.hihonor.")
                || pkgLow.startsWith("com.huawei.");
    }

    private void handleInteractiveWindowsScan() {
        long now = SystemClock.uptimeMillis();
        if (now - lastWindowScanAtMs < WINDOW_SCAN_MIN_INTERVAL_MS) return;
        lastWindowScanAtMs = now;

        boolean capturing = isCapturing();
        boolean voiceInterceptOn = Prefs.isInterceptOfficialEnabled(this) && Prefs.isInterceptOverlayScanEnabled(this);
        boolean circleInterceptOn = Prefs.isInterceptCircleToGoogleEnabled(this)
                && Prefs.isGoogleTarget(Prefs.getInterceptReplaceTarget(this))
                && Prefs.isInterceptOverlayScanEnabled(this);
        if (!capturing && !voiceInterceptOn && !circleInterceptOn) return;
        if (!capturing && (now - lastInterceptAtMs < INTERCEPT_COOLDOWN_MS)) return;

        List<AccessibilityWindowInfo> windows;
        try {
            windows = getWindows();
        } catch (Throwable ignored) {
            return;
        }
        if (windows == null || windows.isEmpty()) return;

        OemProfileRegistry.OemProfile oem = OemProfileRegistry.detectCached(this);
        Set<String> voiceTargets = oem.allInterceptPackages(this);
        Set<String> circleTargets = oem.allCircleInterceptPackages(this);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int screenW = Math.max(1, dm.widthPixels);
        int screenH = Math.max(1, dm.heightPixels);
        Rect winBounds = new Rect();

        for (AccessibilityWindowInfo win : windows) {
            if (win == null) continue;
            // 前置跳过输入法、无障碍叠层、分屏条，绝不触发无意义的 win.getRoot() IPC
            int wType = win.getType();
            if (wType == AccessibilityWindowInfo.TYPE_INPUT_METHOD
                    || wType == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
                    || wType == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER) {
                continue;
            }
            // 前置过滤 0x0 或细长边缘手势条窗口（避免 HyperOS 2 侧滑返回边缘窗或后台隐形传送门窗误触发）
            try {
                win.getBoundsInScreen(winBounds);
                if (winBounds.width() < 48 || winBounds.height() < 48) {
                    continue;
                }
            } catch (Throwable ignored) {}

            String winTitle = win.getTitle() != null ? win.getTitle().toString().toLowerCase(Locale.ROOT) : "";
            if (!capturing && isSystemGestureOrBarTitle(winTitle)) {
                continue;
            }

            AccessibilityNodeInfo root = null;
            try {
                root = win.getRoot();
                if (root == null) continue;
                CharSequence pCs = root.getPackageName();
                if (pCs == null || pCs.length() == 0) continue;
                String winPkg = pCs.toString();
                if (getPackageName().equals(winPkg) || isSystemSettingsPackage(winPkg)) continue;

                if (capturing) {
                    if (!isIgnoredCapturePackage(winPkg)
                            && (voiceTargets.contains(winPkg)
                            || circleTargets.contains(winPkg)
                            || wType == AccessibilityWindowInfo.TYPE_SYSTEM
                            || win.isActive()
                            || isLikelyOfficialAssistantWindow(oem.romFamily, winPkg, winTitle)
                            || isLikelyDomesticCircleWindow(oem.romFamily, winPkg, winTitle, root))) {
                        recordCapturedPackage(winPkg, winTitle.isEmpty() ? "overlay" : winTitle);
                        return;
                    }
                    continue;
                }

                // 优先检测国产圈选浮层 -> 自动切谷歌圈选（要求浮层具备真实可见面积，防止 HyperOS 隐藏传送门窗误触）
                if (circleInterceptOn
                        && winBounds.width() >= screenW * 0.25f
                        && winBounds.height() >= screenH * 0.12f
                        && (circleTargets.contains(winPkg)
                        || isLikelyDomesticCircleWindow(oem.romFamily, winPkg, winTitle, root))) {
                    if (tryInterceptDomesticCircleToGoogle(winPkg, winTitle, root, "圈选浮层")) {
                        return;
                    }
                }

                if (voiceInterceptOn
                        && (voiceTargets.contains(winPkg)
                        || isLikelyOfficialAssistantWindow(oem.romFamily, winPkg, winTitle))) {
                    tryInterceptDomesticAssistant(winPkg, winTitle, "语音浮层");
                    return;
                }
            } catch (Throwable ignored) {
            } finally {
                recycleQuietly(root);
            }
        }
    }

    private static boolean isSystemGestureOrBarTitle(String titleLow) {
        if (titleLow == null || titleLow.isEmpty()) return false;
        return titleLow.contains("statusbar") || titleLow.contains("navigationbar")
                || titleLow.contains("edgeback") || titleLow.contains("edge_back")
                || titleLow.contains("gesture") || titleLow.contains("inputmethod");
    }

    private static void recycleQuietly(AccessibilityNodeInfo node) {
        if (node == null) return;
        try {
            node.recycle();
        } catch (Throwable ignored) {}
    }

    private boolean isInterceptCircuitMuted(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return pkg.equals(circuitMutedPkg) && SystemClock.uptimeMillis() < circuitMutedUntilMs;
    }

    private boolean recordAndCheckCircuitBreaker(String pkg) {
        long now = SystemClock.uptimeMillis();
        if (pkg == null) return false;
        if (!pkg.equals(circuitPkg) || (now - circuitWindowStartMs) > CIRCUIT_WINDOW_MS) {
            circuitPkg = pkg;
            circuitWindowStartMs = now;
            circuitHitCount = 1;
            return false;
        }
        circuitHitCount++;
        if (circuitHitCount > CIRCUIT_MAX_HITS) {
            circuitMutedPkg = pkg;
            circuitMutedUntilMs = now + CIRCUIT_MUTE_MS;
            LogStore.warn("拦截熔断保护：[" + pkg + "] 在 10 秒内连续触发多次，已静默暂停该包拦截 25 秒以防卡屏");
            return true;
        }
        return false;
    }

    private boolean tryInterceptDomesticCircleToGoogle(String pkg, String clsLow,
                                                       AccessibilityNodeInfo rootNode, String triggerSource) {
        if (!Prefs.isInterceptCircleToGoogleEnabled(this)) return false;
        if (!Prefs.isGoogleTarget(Prefs.getInterceptReplaceTarget(this))) return false;
        if (getPackageName().equals(pkg) || isSystemSettingsPackage(pkg)) return false;
        if (AssistantSetupHelper.PKG_GOOGLE.equals(pkg) || AssistantSetupHelper.PKG_GEMINI.equals(pkg)) return false;

        long now = SystemClock.uptimeMillis();
        if (now - lastInterceptAtMs < INTERCEPT_COOLDOWN_MS) return false;
        if (isInterceptCircuitMuted(pkg)) return false;

        OemProfileRegistry.OemProfile oem = OemProfileRegistry.detectCached(this);
        Set<String> circleTargets = oem.allCircleInterceptPackages(this);
        boolean matched = circleTargets.contains(pkg)
                || isLikelyDomesticCircleWindow(oem.romFamily, pkg, clsLow, rootNode);
        if (!matched) return false;
        if (recordAndCheckCircuitBreaker(pkg)) return false;

        lastInterceptAtMs = now;
        lastGlobalInterceptAtMs = now;
        LogStore.ok("拦截国产圈选 [" + pkg + "] (" + triggerSource + ") -> 切换谷歌圈选");

        // 1. 先退出国产圈选遮罩层，避免谷歌圈选截到国产遮罩
        String backResult = "error";
        try {
            backResult = Boolean.toString(performGlobalAction(GLOBAL_ACTION_BACK));
        } catch (Throwable ignored) {}
        long backMs = SystemClock.uptimeMillis() - now;

        // 2. 安全范围内可 force-stop 独立识屏进程以瞬间消除残影（严禁强杀 smartshot/aiengine）
        boolean forceStopped = false;
        if (Prefs.isInterceptForceStopWithShizuku(this) && isSafeToForceStopCirclePkg(pkg)) {
            if (Prefs.isRootModeEnabled(this) && RootBridge.isGrantedCached()) {
                forceStopped = true;
                try { bgExec.execute(() -> RootBridge.execRoot("am force-stop " + pkg, 1500)); } catch (Throwable ignored) {}
            } else if (ShizukuBridge.isGranted()) {
                forceStopped = true;
                try { bgExec.execute(() -> ShizukuBridge.execShell("am force-stop " + pkg, 1500)); } catch (Throwable ignored) {}
            }
        }

        // 3. 留出退场动画缓冲，保证底层画面完全露出后再唤起谷歌圈选 (CTS)
        long launchDelayMs = forceStopped ? 180L : 260L;
        handler.postDelayed(() -> GoogleTriggerEngine.triggerTargetAsync(
                VolumeKeyAccessibilityService.this,
                Prefs.TARGET_CTS,
                "圈选替换" + oem.officialCircleName,
                true,
                null), launchDelayMs);
        return true;
    }

    private static boolean isSafeToForceStopCirclePkg(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return !pkg.equals("com.vivo.aiengine")
                && !pkg.equals("com.vivo.smartshot")
                && !pkg.equals("com.android.systemui");
    }

    private boolean isLikelyDomesticCircleWindow(String romFamily, String pkg, String clsLow,
                                                 AccessibilityNodeInfo rootNode) {
        if (pkg == null || pkg.isEmpty()) return false;
        String pkgLow = pkg.toLowerCase(Locale.ROOT);
        String c = clsLow == null ? "" : clsLow;

        // 排除录屏、长截屏、普通截图编辑，绝不误拦截正常截屏
        if (c.contains("screenrecord") || c.contains("scrollshot") || c.contains("longshot")
                || c.contains("recordservice") || c.contains("录屏") || c.contains("长截屏")) {
            return false;
        }

        // 专属国产识屏/圈搜包名直接命中
        if (isDedicatedCirclePkg(pkgLow)) {
            return true;
        }

        // 共享 AI / 截屏包名（如 OriginOS 小V圈搜 2.0、HyperOS 超级小爱圈屏、ColorOS 小布识屏）：
        // 必须命中圈搜类名/标题或窗口内明确的圈搜提示文案，避免误触普通语音助手或普通截屏
        if (!isSharedOemAiCirclePkg(pkgLow)) return false;

        if (c.contains("circle") || c.contains("quansou") || c.contains("screensearch")
                || c.contains("screen_search") || c.contains("vision") || c.contains("hitouch")
                || c.contains("directui") || c.contains("contentextension") || c.contains("contentcatcher")
                || c.contains("ocr") || c.contains("圈搜") || c.contains("圈选")
                || c.contains("画圈") || c.contains("识屏") || c.contains("搜屏幕")) {
            return true;
        }

        if (rootNode != null) {
            List<AccessibilityNodeInfo> sample = collectVisibleNodes(rootNode, 48);
            for (AccessibilityNodeInfo n : sample) {
                String meta = buildNodeMetaLower(n);
                if (meta.isEmpty()) continue;
                if (meta.contains("小v圈搜") || meta.contains("圈一圈") || meta.contains("画圈搜索")
                        || meta.contains("圈选搜索") || meta.contains("圈屏") || meta.contains("涂抹搜索")
                        || meta.contains("小布识屏") || meta.contains("智慧识屏") || meta.contains("超级小爱识屏")
                        || meta.contains("蓝心识屏") || meta.contains("circle_search") || meta.contains("quansou")) {
                    return true;
                }
            }
        }
        return false;
    }

    private void recordCapturedPackage(String pkg, String cls) {
        lastCapturedPkg = pkg;
        lastCapturedClass = cls == null ? "" : cls;
        captureUntilMs = 0L;
        applyDynamicServiceInfo();
        LogStore.ok("捕捉到候选窗口: " + pkg + (lastCapturedClass.isEmpty() ? "" : (" / " + lastCapturedClass)));
        Runnable cb = captureCallback;
        if (cb != null) handler.post(cb);
    }

    private void tryInterceptDomesticAssistant(String pkg, String clsLow, String triggerSource) {
        // 官方助手拦截替换（绝不拦截自身与系统设置页）
        if (!Prefs.isInterceptOfficialEnabled(this)) return;
        if (getPackageName().equals(pkg) || isSystemSettingsPackage(pkg)) return;

        long now = SystemClock.uptimeMillis();
        if (now - lastInterceptAtMs < INTERCEPT_COOLDOWN_MS) return;
        if (isInterceptCircuitMuted(pkg)) return;

        OemProfileRegistry.OemProfile oem = OemProfileRegistry.detectCached(this);
        Set<String> targets = oem.allInterceptPackages(this);
        boolean matched = targets.contains(pkg) || isLikelyOfficialAssistantWindow(oem.romFamily, pkg, clsLow);
        if (!matched) return;
        if (recordAndCheckCircuitBreaker(pkg)) return;

        String replaceTargetId = Prefs.getInterceptReplaceTarget(this);
        AiTargetCatalog.AiItem replaceItem = AiTargetCatalog.find(replaceTargetId);
        if (replaceItem.candidatePackages != null && replaceItem.candidatePackages.contains(pkg)) {
            return;
        }

        lastInterceptAtMs = now;
        lastGlobalInterceptAtMs = now;
        LogStore.ok("拦截国产语音助手 [" + pkg + "] (" + triggerSource + ") -> 转接 " + replaceItem.shortName);

        // 1. 先退掉国产助手语音窗口
        String backResult = "error";
        try {
            backResult = Boolean.toString(performGlobalAction(GLOBAL_ACTION_BACK));
        } catch (Throwable ignored) {}
        long backMs = SystemClock.uptimeMillis() - now;

        // 2. 通过瞬时独占音频焦点脉冲促使国产助手立即释放麦克风
        releaseDomesticAssistantMic();

        // 3. 若已授权 Root / Shizuku，强力 force-stop 秒清占麦与闪屏
        boolean forceStopped = false;
        if (Prefs.isInterceptForceStopWithShizuku(this)) {
            if (Prefs.isRootModeEnabled(this) && RootBridge.isGrantedCached()) {
                forceStopped = true;
                try { bgExec.execute(() -> RootBridge.execRoot("am force-stop " + pkg, 1500)); } catch (Throwable ignored) {}
            } else if (ShizukuBridge.isGranted()) {
                forceStopped = true;
                try { bgExec.execute(() -> ShizukuBridge.execShell("am force-stop " + pkg, 1500)); } catch (Throwable ignored) {}
            }
        }

        long launchDelayMs = forceStopped ? 130L : 210L;
        handler.postDelayed(() -> GoogleTriggerEngine.triggerTargetAsync(
                VolumeKeyAccessibilityService.this,
                replaceTargetId,
                "语音拦截" + oem.officialAssistantName,
                true,
                null), launchDelayMs);
    }

    private void releaseDomesticAssistantMic() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build();
                AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                        .setAudioAttributes(attrs)
                        .setOnAudioFocusChangeListener(focusChange -> {})
                        .build();
                am.requestAudioFocus(req);
                handler.postDelayed(() -> {
                    try { am.abandonAudioFocusRequest(req); } catch (Throwable ignored) {}
                }, 90L);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onInterrupt() {
        cancelAllPending();
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        try {
            return handleKeyEventInternal(event);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean handleKeyEventInternal(KeyEvent event) {
        if (event == null) return false;
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return false;
        }
        int rawAction = event.getAction();
        if (rawAction == KeyEvent.ACTION_DOWN) {
            anyVolumeKeyHeld = true;
            lastAnyVolumeKeyAtMs = SystemClock.uptimeMillis();
        } else if (rawAction == KeyEvent.ACTION_UP) {
            anyVolumeKeyHeld = false;
            lastAnyVolumeKeyAtMs = SystemClock.uptimeMillis();
        }
        if (!Prefs.isVolumeTriggerEnabled(this)) {
            return false;
        }

        final KeySlot slot = (code == KeyEvent.KEYCODE_VOLUME_UP) ? upSlot : downSlot;
        final KeySlot other = (code == KeyEvent.KEYCODE_VOLUME_UP) ? downSlot : upSlot;
        final int action = event.getAction();
        final long now = SystemClock.uptimeMillis();

        if (action == KeyEvent.ACTION_DOWN) {
            // 重复帧严格沿用首帧决定，保证 DOWN / REPEAT / UP 绝对对称
            if (event.getRepeatCount() > 0) {
                return slot.consumedThisPress;
            }

            // 场景冲突避让检查（通话 / 息屏 / 锁屏 / 相机 / 媒体播放）-> 100% 放行
            if (detectConflictReason() != null) {
                slot.held = false;
                slot.consumedThisPress = false;
                return false;
            }

            final String comboTarget = Prefs.getSlotTarget(this, Prefs.SLOT_COMBO_BOTH);
            final String longTarget = Prefs.getSlotTarget(this, slot.longPrefKey);
            final String doubleTarget = Prefs.getSlotTarget(this, slot.doublePrefKey);

            final boolean hasCombo = !Prefs.TARGET_NONE.equals(comboTarget);
            final boolean hasLong = !Prefs.TARGET_NONE.equals(longTarget);
            final boolean hasDouble = !Prefs.TARGET_NONE.equals(doubleTarget);

            if (!hasCombo && !hasLong && !hasDouble) {
                slot.held = false;
                slot.consumedThisPress = false;
                return false;
            }

            // 用户开始新一轮按键时，取消上一次未完成的延迟还原任务，绝不干扰正常手动调音量
            cancelPendingVolumeRestores();

            int curMusic = getStreamVolSafe(AudioManager.STREAM_MUSIC);
            int curRing = getStreamVolSafe(AudioManager.STREAM_RING);
            int curNotif = getStreamVolSafe(AudioManager.STREAM_NOTIFICATION);

            if (!slot.held && !other.held) {
                comboConsumed = false;
                preComboMusicVol = curMusic;
                preComboRingVol = curRing;
                preComboNotifVol = curNotif;
            }

            slot.held = true;
            slot.downAtMs = now;
            slot.longFired = false;
            slot.prePressMusicVol = curMusic;
            slot.prePressRingVol = curRing;
            slot.prePressNotifVol = curNotif;

            // 1) 优先检测「同时按 音量+ 与 音量-」：仅对称接管第 2 颗键，并用全步进精准还原第 1 颗的音量变动
            if (hasCombo && other.held && (now - other.downAtMs) <= COMBO_WINDOW_MS) {
                comboConsumed = true;
                slot.consumedThisPress = true;
                cancelAllPending();
                upSlot.lastShortUpAtMs = 0L;
                downSlot.lastShortUpAtMs = 0L;
                scheduleVolumeRestoreSafetyNet(preComboMusicVol, preComboRingVol, preComboNotifVol);
                fireTarget(comboTarget, "音量±同按");
                return true;
            }

            // 2) 根据「允许音量键正常调节音量」开关决定按键放行或完全拦截：
            //    - 开启（默认）：首帧 100% 原生放行（return false），短按正常调音量，唤起 AI 后精准还原原音量；
            //    - 关闭：首帧/重复/松手严格对称拦截（return true），已绑定手势的对应按键彻底不调音量、不弹音量条！
            boolean allowAdjust = Prefs.isVolumeKeyAdjustEnabled(this);
            slot.consumedThisPress = !allowAdjust;
            if (hasLong) {
                handler.removeCallbacks(slot.longTask);
                handler.postDelayed(slot.longTask, Prefs.getLongPressMs(this));
            }
            return slot.consumedThisPress;
        }

        if (action == KeyEvent.ACTION_UP) {
            final boolean wasConsumed = slot.consumedThisPress;
            slot.held = false;
            slot.consumedThisPress = false;
            handler.removeCallbacks(slot.longTask);

            if (comboConsumed) {
                scheduleVolumeRestoreSafetyNet(preComboMusicVol, preComboRingVol, preComboNotifVol);
                if (!upSlot.held && !downSlot.held) {
                    comboConsumed = false;
                }
                return wasConsumed;
            }

            // 截屏等系统组合键取消事件 -> 清理不误触
            int flags = event.getFlags();
            if ((flags & KeyEvent.FLAG_CANCELED) != 0 || (flags & KeyEvent.FLAG_CANCELED_LONG_PRESS) != 0) {
                slot.cancelPendingTimers();
                slot.lastShortUpAtMs = 0L;
                slot.longFired = false;
                return wasConsumed;
            }

            if (slot.longFired) {
                // 长按触发后松手，再次执行多拍异步还原，消除松手前连发按键造成的音量偏移
                scheduleVolumeRestoreSafetyNet(slot.prePressMusicVol, slot.prePressRingVol, slot.prePressNotifVol);
                slot.longFired = false;
                return wasConsumed;
            }

            // 普通短按松手：因为已全程 return false 原生放行给系统，点按音量已原生生效；仅在开启双击时做双击检测
            String doubleTarget = Prefs.getSlotTarget(this, slot.doublePrefKey);
            if (!Prefs.TARGET_NONE.equals(doubleTarget)) {
                int doubleWindow = Prefs.getDoubleTapMs(this);
                if (slot.lastShortUpAtMs > 0L && (now - slot.lastShortUpAtMs) <= doubleWindow) {
                    slot.lastShortUpAtMs = 0L;
                    scheduleVolumeRestoreSafetyNet(slot.preDoubleMusicVol, slot.preDoubleRingVol, slot.preDoubleNotifVol);
                    fireTarget(doubleTarget, slot.doubleLabel);
                } else {
                    slot.lastShortUpAtMs = now;
                    slot.preDoubleMusicVol = slot.prePressMusicVol;
                    slot.preDoubleRingVol = slot.prePressRingVol;
                    slot.preDoubleNotifVol = slot.prePressNotifVol;
                }
            }
            return wasConsumed;
        }

        return false;
    }

    private void cancelPendingVolumeRestores() {
        for (Runnable r : pendingVolumeRestores) {
            handler.removeCallbacks(r);
        }
        pendingVolumeRestores.clear();
    }

    private void scheduleVolumeRestoreSafetyNet(final int targetMusicVol, final int targetRingVol, final int targetNotifVol) {
        cancelPendingVolumeRestores();
        restoreVolumesSilently(targetMusicVol, targetRingVol, targetNotifVol, false);
        long[] delays = new long[]{90L, 220L, 420L};
        for (int i = 0; i < delays.length; i++) {
            final boolean allowShellFallback = (i == 1);
            Runnable task = () -> restoreVolumesSilently(targetMusicVol, targetRingVol, targetNotifVol, allowShellFallback);
            pendingVolumeRestores.add(task);
            handler.postDelayed(task, delays[i]);
        }
    }

    private int getStreamVolSafe(int stream) {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            return am != null ? am.getStreamVolume(stream) : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /**
     * 静默精准还原按下前音量（兼容 AOSP 15 级与 OriginOS / HyperOS / ColorOS 150 级精细音量）：
     * - 彻底移除旧版 delta<=3 限制（150 级音量单按一次步进即为 10，旧限制导致国产机完全不还原）；
     * - 若高版本 ROM 拦截后台 setStreamVolume，则在已授权 Shizuku/Root 时自动走 cmd media_session volume 兜底还原。
     */
    private void restoreVolumesSilently(int targetMusicVol, int targetRingVol, int targetNotifVol, boolean allowShellFallback) {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (targetMusicVol >= 0) {
                int maxMusic = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                if (targetMusicVol <= maxMusic && cur != targetMusicVol) {
                    try {
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, targetMusicVol, 0);
                    } catch (Throwable ignored) {}
                    if (allowShellFallback && am.getStreamVolume(AudioManager.STREAM_MUSIC) != targetMusicVol) {
                        restoreVolumeViaPrivilegedShell(AudioManager.STREAM_MUSIC, targetMusicVol);
                    }
                }
            }
            // 仅在正常响铃模式下还原铃声与通知音量，严禁干扰静音/震动或勿扰状态
            if (am.getRingerMode() == AudioManager.RINGER_MODE_NORMAL) {
                if (targetRingVol >= 0) {
                    int maxRing = am.getStreamMaxVolume(AudioManager.STREAM_RING);
                    int curRing = am.getStreamVolume(AudioManager.STREAM_RING);
                    if (targetRingVol <= maxRing && curRing != targetRingVol) {
                        try {
                            am.setStreamVolume(AudioManager.STREAM_RING, targetRingVol, 0);
                        } catch (Throwable ignored) {}
                    }
                }
                if (targetNotifVol >= 0) {
                    int maxNotif = am.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION);
                    int curNotif = am.getStreamVolume(AudioManager.STREAM_NOTIFICATION);
                    if (targetNotifVol <= maxNotif && curNotif != targetNotifVol) {
                        try {
                            am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, targetNotifVol, 0);
                        } catch (Throwable ignored) {}
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private void restoreVolumeViaPrivilegedShell(int stream, int targetVol) {
        final String cmd = "cmd media_session volume --stream " + stream + " --set " + targetVol + " 2>/dev/null || true";
        if (Prefs.isRootModeEnabled(this) && RootBridge.isGrantedCached()) {
            try { bgExec.execute(() -> RootBridge.execRoot(cmd, 1500)); } catch (Throwable ignored) {}
        } else if (ShizukuBridge.isGranted()) {
            try { bgExec.execute(() -> ShizukuBridge.execShell(cmd, 1500)); } catch (Throwable ignored) {}
        }
    }

    private boolean isSystemSettingsPackage(String pkg) {
        if (pkg == null) return false;
        String low = pkg.toLowerCase(Locale.ROOT);
        return low.equals("com.android.settings")
                || low.equals("com.vivo.settings")
                || low.equals("com.miui.securitycenter")
                || low.equals("com.coloros.settings");
    }

    private boolean isLikelyOfficialAssistantWindow(String romFamily, String pkg, String clsLow) {
        if ("OriginOS".equals(romFamily) || "FuntouchOS".equals(romFamily)) {
            if ((pkg.startsWith("com.vivo.ai.") || pkg.contains("voicewakeup"))
                    && (clsLow.contains("agent") || clsLow.contains("voice") || clsLow.contains("copilot") || clsLow.contains("assist") || pkg.contains("voicewakeup"))) {
                return true;
            }
        }
        if ("HyperOS".equals(romFamily) && (pkg.contains("voiceassist") || pkg.contains("aiasst") || pkg.contains("voicetrigger"))) {
            return true;
        }
        if ("ColorOS".equals(romFamily) && (pkg.contains("speechassist") || pkg.contains("breeno"))) {
            return true;
        }
        if (("HarmonyOS".equals(romFamily) || "MagicOS".equals(romFamily))
                && (pkg.contains("vassistant") || pkg.contains("magicvoice") || pkg.contains("voiceassistant") || pkg.contains("yoyo") || pkg.contains("voicewakeup"))) {
            return true;
        }
        if ("OneUI".equals(romFamily) && pkg.contains("bixby")) {
            return true;
        }
        if (("Flyme".equals(romFamily) || "MyOS".equals(romFamily) || "ZUI".equals(romFamily) || "HiOS".equals(romFamily))
                && (pkg.contains("voiceassistant") || pkg.contains("aivoiceassistant") || pkg.contains("motoassistant"))) {
            return true;
        }
        return false;
    }

    private boolean isIgnoredCapturePackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        if (getPackageName().equals(pkg) || isSystemSettingsPackage(pkg)) return true;
        String low = pkg.toLowerCase(Locale.ROOT);
        return low.equals("com.android.systemui")
                || low.contains("launcher")
                || low.contains("inputmethod")
                || low.contains("gboard")
                || low.contains("keyboard");
    }

    private String detectConflictReason() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int mode = am.getMode();
                if (mode == AudioManager.MODE_RINGTONE
                        || mode == AudioManager.MODE_IN_CALL
                        || mode == AudioManager.MODE_IN_COMMUNICATION) {
                    return "通话/来电中";
                }
                if (Prefs.isGuardMediaPlaying(this) && am.isMusicActive()) {
                    return "媒体播放中";
                }
            }
        } catch (Throwable ignored) {}

        if (Prefs.isGuardScreenOff(this)) {
            try {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null && !pm.isInteractive()) {
                    return "息屏状态";
                }
            } catch (Throwable ignored) {}
        }

        if (Prefs.isGuardLockscreen(this)) {
            try {
                KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
                if (km != null && km.isKeyguardLocked()) {
                    return "锁屏界面";
                }
            } catch (Throwable ignored) {}
        }

        if (Prefs.isGuardCamera(this) && isCameraPackage(foregroundPkg)) {
            return "相机拍照中";
        }
        return null;
    }

    private boolean isCameraPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String low = pkg.toLowerCase(Locale.ROOT);
        return low.contains("camera")
                || low.equals("com.vivo.cam")
                || low.equals("com.oplus.camera")
                || low.equals("com.oneplus.camera")
                || low.equals("com.hihonor.camera")
                || low.equals("com.huawei.camera")
                || low.equals("com.sec.android.app.camera")
                || low.equals("com.android.camera2")
                || low.equals("com.google.android.googlecamera")
                || low.equals("com.meizu.media.camera")
                || low.equals("com.sonyericsson.android.camera")
                || low.equals("com.sonymobile.photopro")
                || low.equals("com.motorola.camera3")
                || low.equals("com.asus.camera")
                || low.equals("com.nothing.camera")
                || low.equals("com.transsion.camera");
    }

    private final Runnable museVoiceScanTask = new Runnable() {
        @Override
        public void run() {
            long until = museVoiceTapUntilMs;
            if (until <= 0L) return;
            if (SystemClock.uptimeMillis() >= until) {
                if (museSeenInWindow) {
                    logMuseClickableNodesDiagnostic();
                } else {
                    LogStore.info("Muse 语音自动点击超时（窗口未就绪），保持主界面");
                }
                museVoiceTapUntilMs = 0L;
                museSeenInWindow = false;
                return;
            }
            if (tryAutoTapMuseVoiceOnce()) {
                museVoiceTapUntilMs = 0L;
                museSeenInWindow = false;
                return;
            }
            handler.postDelayed(this, 260L);
        }
    };

    private void scheduleMuseVoiceScan(long delayMs) {
        handler.removeCallbacks(museVoiceScanTask);
        handler.postDelayed(museVoiceScanTask, Math.max(50L, delayMs));
    }

    private boolean tryAutoTapMuseVoiceOnce() {
        AccessibilityNodeInfo root;
        try {
            root = getRootInActiveWindow();
        } catch (Throwable ignored) {
            return false;
        }
        if (root == null) return false;
        CharSequence rootPkg = root.getPackageName();
        if (rootPkg == null || !AssistantSetupHelper.PKG_MUSE.equals(rootPkg.toString())) {
            return false;
        }
        museSeenInWindow = true;

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int screenW = Math.max(1, dm.widthPixels);
        int screenH = Math.max(1, dm.heightPixels);

        List<AccessibilityNodeInfo> nodes = collectVisibleNodes(root, 240);
        // 1. 先检查是否已经处于语音通话界面，避免误挂断或误触静音
        for (AccessibilityNodeInfo n : nodes) {
            String meta = buildNodeMetaLower(n);
            if (isMuseAlreadyInCallMeta(meta)) {
                LogStore.ok("Muse 已处于语音通话界面，跳过自动点击");
                return true;
            }
        }

        // 2. 在 com.facebook.aura 内按语义 + 位置评分寻找语音/通话按钮
        AccessibilityNodeInfo bestTarget = null;
        int bestScore = 0;
        String bestLabel = "";
        Rect rect = new Rect();
        for (AccessibilityNodeInfo n : nodes) {
            String meta = buildNodeMetaLower(n);
            if (meta.isEmpty() || hasNegativeButtonKeyword(meta)) continue;
            int score = scoreMuseVoiceKeyword(meta);
            if (score <= 0) continue;

            AccessibilityNodeInfo clickable = findClickableAncestor(n, screenW, screenH);
            if (clickable == null) continue;
            clickable.getBoundsInScreen(rect);
            if (rect.width() <= 0 || rect.height() <= 0) continue;
            if (rect.width() > screenW * 0.72f || rect.height() > screenH * 0.28f) continue;

            // 右上角通话图标（Muse 官方语音入口常见位置）与右下角语音波形加权
            if (rect.top < screenH * 0.24f && rect.right > screenW * 0.55f) {
                score += 25;
            } else if (rect.bottom > screenH * 0.65f && rect.right > screenW * 0.55f) {
                score += 15;
            }
            if (score > bestScore) {
                bestScore = score;
                bestTarget = clickable;
                bestLabel = shortNodeLabel(n, rect);
            }
        }

        if (bestTarget != null && bestScore >= 45) {
            try {
                if (bestTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    LogStore.ok("Muse 语音自动点击命中 " + bestLabel + " (score=" + bestScore + ")");
                    return true;
                }
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private void logMuseClickableNodesDiagnostic() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return;
            CharSequence rootPkg = root.getPackageName();
            if (rootPkg == null || !AssistantSetupHelper.PKG_MUSE.equals(rootPkg.toString())) return;
            List<AccessibilityNodeInfo> nodes = collectVisibleNodes(root, 200);
            StringBuilder sb = new StringBuilder();
            Rect r = new Rect();
            int count = 0;
            for (AccessibilityNodeInfo n : nodes) {
                if (!n.isClickable()) continue;
                CharSequence d = n.getContentDescription();
                String rid = n.getViewIdResourceName();
                String idTail = "";
                if (rid != null) {
                    int idx = rid.indexOf(":id/");
                    idTail = idx >= 0 ? rid.substring(idx + 4) : rid;
                }
                if ((d == null || d.length() == 0) && idTail.isEmpty()) continue;
                n.getBoundsInScreen(r);
                if (count > 0) sb.append(", ");
                sb.append('[');
                if (d != null && d.length() > 0) sb.append("desc=").append(d);
                if (!idTail.isEmpty()) {
                    if (d != null && d.length() > 0) sb.append('/');
                    sb.append("id=").append(idTail);
                }
                sb.append('@').append(r.centerX()).append(',').append(r.centerY()).append(']');
                count++;
                if (count >= 10) break;
            }
            LogStore.info("Muse 语音未匹配按钮，保持主界面 | 候选控件: " + (sb.length() > 0 ? sb : "无带标签按钮"));
        } catch (Throwable ignored) {}
    }

    private static List<AccessibilityNodeInfo> collectVisibleNodes(AccessibilityNodeInfo root, int limit) {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(root);
        while (!q.isEmpty() && out.size() < limit) {
            AccessibilityNodeInfo cur = q.poll();
            if (cur == null) continue;
            if (cur.isVisibleToUser()) {
                out.add(cur);
            }
            int childCount = cur.getChildCount();
            for (int i = 0; i < childCount && out.size() + q.size() < limit * 2; i++) {
                AccessibilityNodeInfo ch = cur.getChild(i);
                if (ch != null) q.add(ch);
            }
        }
        return out;
    }

    private static AccessibilityNodeInfo findClickableAncestor(AccessibilityNodeInfo node, int screenW, int screenH) {
        AccessibilityNodeInfo cur = node;
        Rect r = new Rect();
        for (int depth = 0; depth < 3 && cur != null; depth++) {
            if (cur.isClickable() && cur.isEnabled()) {
                cur.getBoundsInScreen(r);
                if (r.width() > 0 && r.height() > 0
                        && r.width() <= screenW * 0.72f && r.height() <= screenH * 0.28f) {
                    return cur;
                }
            }
            cur = cur.getParent();
        }
        return null;
    }

    private static String buildNodeMetaLower(AccessibilityNodeInfo n) {
        StringBuilder sb = new StringBuilder();
        CharSequence desc = n.getContentDescription();
        if (desc != null && desc.length() > 0 && desc.length() <= 48) {
            sb.append(desc).append(' ');
        }
        CharSequence text = n.getText();
        if (text != null && text.length() > 0 && text.length() <= 24) {
            sb.append(text).append(' ');
        }
        String rid = n.getViewIdResourceName();
        if (rid != null && !rid.isEmpty()) {
            int idx = rid.indexOf(":id/");
            sb.append(idx >= 0 ? rid.substring(idx + 4) : rid);
        }
        return sb.toString().trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isMuseAlreadyInCallMeta(String meta) {
        if (meta.isEmpty()) return false;
        return meta.contains("end call") || meta.contains("hang up") || meta.contains("hangup")
                || meta.contains("leave call") || meta.contains("disconnect")
                || meta.contains("mute mic") || meta.contains("unmute") || meta.contains("turn off mic")
                || meta.contains("结束通话") || meta.contains("挂断") || meta.contains("退出语音")
                || meta.contains("正在聆听") || meta.contains("取消静音") || meta.contains("通話終了");
    }

    private static boolean hasNegativeButtonKeyword(String meta) {
        return meta.contains("end") || meta.contains("hang") || meta.contains("stop")
                || meta.contains("close") || meta.contains("back") || meta.contains("cancel")
                || meta.contains("mute") || meta.contains("setting") || meta.contains("menu")
                || meta.contains("more") || meta.contains("share") || meta.contains("attach")
                || meta.contains("camera") || meta.contains("photo") || meta.contains("image")
                || meta.contains("video") || meta.contains("gallery") || meta.contains("send")
                || meta.contains("keyboard") || meta.contains("delete") || meta.contains("clear")
                || meta.contains("edit") || meta.contains("search") || meta.contains("history")
                || meta.contains("new chat")
                || meta.contains("结束") || meta.contains("挂断") || meta.contains("停止")
                || meta.contains("关闭") || meta.contains("返回") || meta.contains("取消")
                || meta.contains("静音") || meta.contains("设置") || meta.contains("菜单")
                || meta.contains("更多") || meta.contains("分享") || meta.contains("相机")
                || meta.contains("图片") || meta.contains("发送") || meta.contains("搜索")
                || meta.contains("新建");
    }

    private static int scoreMuseVoiceKeyword(String meta) {
        if (meta.contains("voice mode") || meta.contains("voice call") || meta.contains("start call")
                || meta.contains("audio call") || meta.contains("realtime voice") || meta.contains("live voice")
                || meta.contains("talk to muse") || meta.contains("voice conversation")
                || meta.contains("语音模式") || meta.contains("语音通话") || meta.contains("开始通话")
                || meta.contains("语音对话") || meta.contains("实时语音")
                || meta.contains("ボイスモード") || meta.contains("音声通話")) {
            return 100;
        }
        if (meta.contains("call") || meta.contains("phone") || meta.contains("voice")
                || meta.contains("speak") || meta.contains("talk") || meta.contains("audio")
                || meta.contains("waveform") || meta.contains("电话") || meta.contains("通话")
                || meta.contains("语音") || meta.contains("说话") || meta.contains("开麦")
                || meta.contains("ボイス") || meta.contains("通話")) {
            return 75;
        }
        if (meta.contains("mic") || meta.contains("microphone") || meta.contains("dictat")
                || meta.contains("麦克风") || meta.contains("话筒")) {
            return 45;
        }
        return 0;
    }

    private static String shortNodeLabel(AccessibilityNodeInfo n, Rect r) {
        CharSequence d = n.getContentDescription();
        if (d != null && d.length() > 0) return "[" + d + "@" + r.centerX() + "," + r.centerY() + "]";
        CharSequence t = n.getText();
        if (t != null && t.length() > 0) return "[" + t + "@" + r.centerX() + "," + r.centerY() + "]";
        String rid = n.getViewIdResourceName();
        return "[" + (rid != null ? rid : "btn") + "@" + r.centerX() + "," + r.centerY() + "]";
    }

    private void fireTarget(String targetId, String source) {
        GoogleTriggerEngine.triggerTargetAsync(this, targetId, source, true, null);
    }

    private void cancelAllPending() {
        upSlot.cancelPendingTimers();
        downSlot.cancelPendingTimers();
    }
}
