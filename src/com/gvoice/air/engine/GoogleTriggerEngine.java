package com.gvoice.air.engine;

import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import com.gvoice.air.core.LogStore;
import com.gvoice.air.core.Prefs;
import com.gvoice.air.core.RootBridge;
import com.gvoice.air.core.ShizukuBridge;
import com.gvoice.air.service.VolumeKeyAccessibilityService;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/**
 * 通用多 AI 触发引擎（v1.6.0 全版本 Android 8–17 + Root 穿透 + Shizuku BAL 穿透增强版）：
 * - Google 语音 / Gemini 浮层：VIS 直调 -> VIS(Shizuku) -> Root/Shizuku 按键 219 -> Google Intent -> Gemini Direct
 * - Google 圈选搜索 (CTS)：VIS omni.entry_point=1 -> VIS(Shizuku) -> Google Lens
 * - ChatGPT 语音对话：
 *   1) Root 模式已授权 -> 以 UID 0 直接穿透拉起新版 ChatGPT 私有语音 Activity（跳过 exported=false 限制）；
 *   2) ChatGPT 为系统默认数字助理 -> VIS / 按键 219 / ACTION_ASSIST 原生语音浮层；
 *   3) 免 Root 非默认助理 -> 避开 ACTION_ASSIST 8ms 静默秒退陷阱，探测导出语音入口并必达直拉主界面；
 * - 其余第三方 AI（ChatGPT 文字 / Claude / DeepSeek / Grok / 豆包 / Operit 等）：
 *   后台触发优先走 Root/Shizuku am start 穿透 Android 14–17 BAL 与全品牌国产系统后台弹窗限制。
 */
public final class GoogleTriggerEngine {

    public static final class TriggerResult {
        public final boolean ok;
        public final String targetName;
        public final String channel;
        public final String detail;
        public final long elapsedMs;

        public TriggerResult(boolean ok, String targetName, String channel, String detail, long elapsedMs) {
            this.ok = ok;
            this.targetName = targetName;
            this.channel = channel;
            this.detail = detail;
            this.elapsedMs = elapsedMs;
        }
    }

    public interface Callback {
        void onComplete(TriggerResult result);
    }

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "gvoice-trigger");
        t.setDaemon(true);
        return t;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile long lastTriggerAtMs = 0L;

    private static volatile CtsWindowTrace currentCtsTrace;

    public static CtsWindowTrace ctsTrace() {
        return currentCtsTrace;
    }

    private static final int VIS_OK = 1;
    private static final int VIS_FALSE_RETRYABLE = 0;
    private static final int VIS_ERROR_FATAL = -1;

    private GoogleTriggerEngine() {}

    /**
     * 探测本机 Android 15+ ContextualSearchManager (CSService) 状态，供设置页与日志诊断展示。
     */
    public static String inspectContextualSearchStatus(Context ctx) {
        if (Build.VERSION.SDK_INT < 35) {
            return "CSService 探测：当前 Android " + Build.VERSION.RELEASE + "（需 Android 15+），圈选将走 VIS + 冷启动重试";
        }
        ShizukuBridge.ensureHiddenApiBypass();
        IBinder rawBinder = getSystemServiceBinder("contextual_search");
        if (rawBinder == null) {
            return "CSService 探测：当前 ROM 未注册 contextual_search 服务，圈选自动走 VIS + 冷启动重试";
        }
        String pkg = readContextualSearchPackage(ctx);
        String pkgDesc = pkg.isEmpty() ? "未配置(Root 下自动临时指向 Google)"
                : (AssistantSetupHelper.PKG_GOOGLE.equals(pkg) ? "Google" : pkg + "(Root 下临时覆写为 Google)");
        boolean shizukuRoot = ShizukuBridge.isGranted() && ShizukuBridge.getServerUid() == 0;
        boolean rootReady = Prefs.isRootModeEnabled(ctx) && RootBridge.isGrantedCached();
        if (shizukuRoot) {
            return "CSService 就绪：Shizuku UID 0 直连 · 默认包 " + pkgDesc + "（免切默认助理）";
        }
        if (rootReady) {
            return "CSService 就绪：Root UID 0 通道 · 默认包 " + pkgDesc + "（免切默认助理）";
        }
        return "CSService 服务已注册（默认包 " + pkgDesc + "），开启 Root 模式或 Root 版 Shizuku 即可免切助理秒开";
    }

    public static void triggerTargetAsync(Context ctx, String targetId, String sourceTag, Callback cb) {
        triggerTargetAsync(ctx, targetId, sourceTag, false, cb);
    }

    public static void triggerTargetAsync(Context ctx, String targetId, String sourceTag,
                                          boolean fromBackground, Callback cb) {
        triggerTargetAsync(ctx, targetId, sourceTag, fromBackground, cb, -1L);
    }

    public static void triggerTargetAsync(Context ctx, String targetId, String sourceTag,
                                          boolean fromBackground, Callback cb, long interceptedAt) {
        if (targetId == null || targetId.isEmpty() || Prefs.TARGET_NONE.equals(targetId)) return;
        final Context appCtx = ctx.getApplicationContext();
        long now = SystemClock.uptimeMillis();
        long start = interceptedAt >= 0 ? interceptedAt : now;
        if (now - lastTriggerAtMs < 320L) {
            if (Prefs.TARGET_CTS.equals(targetId)) {
                LogStore.info("[CTS#" + start + "] start dropped=debounce deltaMs=" + (now - lastTriggerAtMs));
            }
            return;
        }
        lastTriggerAtMs = now;
        EXEC.execute(() -> {
            TriggerResult res = triggerTargetSync(appCtx, targetId, sourceTag, fromBackground, start, now);
            if (cb != null) {
                MAIN.post(() -> cb.onComplete(res));
            }
        });
    }

    public static TriggerResult triggerTargetSync(Context ctx, String targetId, String sourceTag) {
        return triggerTargetSync(ctx, targetId, sourceTag, false);
    }

    public static TriggerResult triggerTargetSync(Context ctx, String targetId, String sourceTag, boolean fromBackground) {
        long now = SystemClock.uptimeMillis();
        return triggerTargetSync(ctx, targetId, sourceTag, fromBackground, now, now);
    }

    private static TriggerResult triggerTargetSync(Context ctx, String targetId, String sourceTag,
                                                   boolean fromBackground, long start, long queued) {
        long worker = SystemClock.uptimeMillis();
        currentCtsTrace = null;
        long t0 = SystemClock.elapsedRealtime();
        LogStore.init(ctx);
        ShizukuBridge.ensureHiddenApiBypass();

        AiTargetCatalog.AiItem item = AiTargetCatalog.find(targetId);
        if (Prefs.isVibrateEnabled(ctx)) {
            hapticTick(ctx);
        }

        if (Prefs.TARGET_GOOGLE_VOICE.equals(targetId)) {
            return runGoogleVoice(ctx, item.shortName, sourceTag, fromBackground, t0);
        }
        if (Prefs.TARGET_CTS.equals(targetId)) {
            // Publish before invoking VIS so events delivered before its return are visible.
            CtsWindowTrace trace = new CtsWindowTrace(start, SystemClock.uptimeMillis());
            currentCtsTrace = trace;
            LogStore.info("[" + trace.label() + "] start source=" + sourceTag
                    + " enqueueMs=" + (queued - start) + " queueMs=" + (worker - queued)
                    + " engineMs=" + (SystemClock.uptimeMillis() - start)
                    + (queued == start ? " lastEvent=" + CtsWindowTrace.before("", queued) : ""));
            TriggerResult result = runCircleToSearch(ctx, item.shortName, trace.label(), fromBackground, t0);
            if (!result.ok && currentCtsTrace == trace) currentCtsTrace = null;
            return result;
        }
        if (Prefs.TARGET_CHATGPT_VOICE.equals(targetId)) {
            return runChatGptVoice(ctx, item, sourceTag, fromBackground, t0);
        }
        if (Prefs.TARGET_MUSE_VOICE.equals(targetId)) {
            return runMuseVoice(ctx, item, sourceTag, fromBackground, t0);
        }
        if (Prefs.TARGET_GROK_VOICE.equals(targetId)) {
            return runGrokVoice(ctx, item, sourceTag, fromBackground, t0);
        }
        return runThirdPartyAiApp(ctx, item, sourceTag, fromBackground, t0);
    }

    private static boolean isRootActive(Context ctx) {
        return Prefs.isRootModeEnabled(ctx) && (RootBridge.isGrantedCached() || RootBridge.checkAndRequestRoot());
    }

    private static TriggerResult runGoogleVoice(Context ctx, String name, String sourceTag,
                                                boolean fromBackground, long t0) {
        String mode = Prefs.getEngineMode(ctx);
        boolean googleDefault = AssistantSetupHelper.isGoogleDefaultAssistant(ctx);
        boolean rootReady = isRootActive(ctx);
        boolean shizukuReady = ShizukuBridge.isGranted();
        StringBuilder trace = new StringBuilder();

        if (!Prefs.ENGINE_AUTO.equals(mode)) {
            TriggerResult manual = runSingleGoogleMode(ctx, mode, false, name, fromBackground, rootReady, trace, t0);
            logResult(sourceTag, manual, trace);
            return manual;
        }

        if (!googleDefault && (rootReady || shizukuReady)
                && AssistantSetupHelper.hasPkg(ctx, AssistantSetupHelper.PKG_GOOGLE)) {
            if (AssistantSetupHelper.switchDefaultAssistantPrivileged(ctx, AssistantSetupHelper.PKG_GOOGLE)) {
                googleDefault = true;
                trace.append("热切默认助理=Google; ");
                try { Thread.sleep(180); } catch (InterruptedException ignored) {}
            }
        }

        if (googleDefault) {
            if (tryVisSessionWithRetry(false, false, 3, trace)) {
                return finishOk(sourceTag, name, "VIS 原生直调", trace, t0);
            }
            if (shizukuReady && tryVisSessionWithRetry(false, true, 2, trace)) {
                return finishOk(sourceTag, name, "VIS (Shizuku 代理)", trace, t0);
            }
            if (rootReady && tryPrivilegedKeyAssist(true, false, trace)) {
                return finishOk(sourceTag, name, "Root KEYCODE_ASSIST", trace, t0);
            }
            if (shizukuReady && tryPrivilegedKeyAssist(false, true, trace)) {
                return finishOk(sourceTag, name, "Shizuku KEYCODE_ASSIST", trace, t0);
            }
        } else {
            trace.append("默认助理非Google(跳过VIS); ");
        }

        if (tryGoogleVoiceIntent(ctx, fromBackground, rootReady, trace)) {
            return finishOk(sourceTag, name, "Google Voice Intent", trace, t0);
        }
        if (tryGeminiDirectIntent(ctx, fromBackground, rootReady, trace)) {
            return finishOk(sourceTag, name, "Gemini Direct", trace, t0);
        }
        if ((rootReady || shizukuReady) && tryPrivilegedAmStart(
                "am start --user 0 -a android.intent.action.VOICE_COMMAND -p " + AssistantSetupHelper.PKG_GOOGLE
                        + " || am start --user 0 -a android.intent.action.VOICE_COMMAND -p " + AssistantSetupHelper.PKG_GEMINI,
                rootReady, shizukuReady, trace)) {
            return finishOk(sourceTag, name, rootReady ? "Root am start" : "Shizuku am start", trace, t0);
        }
        return finishFail(sourceTag, name, "全部通道未成功", trace, t0);
    }

    private static TriggerResult runCircleToSearch(Context ctx, String name, String sourceTag,
                                                   boolean fromBackground, long t0) {
        String mode = Prefs.getEngineMode(ctx);
        boolean rootReady = isRootActive(ctx);
        boolean shizukuReady = ShizukuBridge.isGranted();
        StringBuilder trace = new StringBuilder();
        trace.append("CTS模式=").append(mode).append("; ");
        String assistant = AssistantSetupHelper.readSecure(ctx, "assistant");
        String service = AssistantSetupHelper.readSecure(ctx, "voice_interaction_service");
        boolean assistantGoogle = assistant.contains(AssistantSetupHelper.PKG_GOOGLE);
        boolean serviceGoogle = service.contains(AssistantSetupHelper.PKG_GOOGLE);
        boolean googleDefault = assistantGoogle || serviceGoogle;
        trace.append("assistantGoogle=").append(assistantGoogle).append(" serviceGoogle=").append(serviceGoogle)
                .append(" shizukuReady=").append(shizukuReady).append("; ");
        trace.append("默认助理Google=").append(googleDefault).append("; ");

        if (!Prefs.ENGINE_AUTO.equals(mode)) {
            TriggerResult manual = runSingleGoogleMode(ctx, mode, true, name, fromBackground, rootReady, trace, t0);
            logResult(sourceTag, manual, trace);
            return manual;
        }

        // Android 15+ 优先走 CSService (ContextualSearchManager)：无需切换默认数字助理，无边闪
        boolean shizukuRoot = shizukuReady && ShizukuBridge.getServerUid() == 0;
        if (Build.VERSION.SDK_INT >= 35
                && (rootReady || shizukuRoot)
                && AssistantSetupHelper.hasPkg(ctx, AssistantSetupHelper.PKG_GOOGLE)) {
            if (tryContextualSearchService(ctx, rootReady, shizukuReady, trace)) {
                return finishOk(sourceTag, name, "CSService 原生圈选 (免切助理)", trace, t0);
            }
        }

        if (!googleDefault
                && (rootReady || shizukuReady)
                && AssistantSetupHelper.hasPkg(ctx, AssistantSetupHelper.PKG_GOOGLE)) {
            if (AssistantSetupHelper.switchDefaultAssistantPrivileged(ctx, AssistantSetupHelper.PKG_GOOGLE)) {
                trace.append("热切默认助理=Google; ");
                try { Thread.sleep(180); } catch (InterruptedException ignored) {}
            }
        }

        if (tryVisSessionWithRetry(true, false, 3, trace)) {
            return finishOk(sourceTag, name, "VIS 圈选直调", trace, t0);
        }
        if (shizukuReady && tryVisSessionWithRetry(true, true, 2, trace)) {
            return finishOk(sourceTag, name, "VIS 圈选(Shizuku)", trace, t0);
        }
        if (tryGoogleLensIntent(ctx, fromBackground, rootReady, trace)) {
            return finishOk(sourceTag, name, "Google Lens 兜底", trace, t0);
        }
        return finishFail(sourceTag, name, "圈选未触发(需设为默认助理)", trace, t0);
    }

    private static TriggerResult runChatGptVoice(Context ctx, AiTargetCatalog.AiItem item,
                                                 String sourceTag, boolean fromBackground, long t0) {
        String pkg = item.findInstalledPackage(ctx);
        StringBuilder trace = new StringBuilder();
        if (pkg.isEmpty()) {
            trace.append("未安装 com.openai.chatgpt; ");
            return finishFail(sourceTag, item.shortName, "未安装 ChatGPT", trace, t0);
        }

        boolean chatGptIsDefault = AssistantSetupHelper.isPackageDefaultAssistant(ctx, pkg);
        boolean rootReady = isRootActive(ctx);
        boolean shizukuReady = ShizukuBridge.isGranted();

        // 1. 优先尝试通过 Shizuku / Root 毫秒级热切系统默认数字助理至 ChatGPT，
        //    由系统原生拉起 ChatGPT 透明悬浮语音球（不打开整个主应用！）
        if (!chatGptIsDefault && (rootReady || shizukuReady)) {
            if (AssistantSetupHelper.switchDefaultAssistantPrivileged(ctx, pkg)) {
                chatGptIsDefault = true;
                trace.append("热切默认助理=ChatGPT; ");
                try { Thread.sleep(220); } catch (InterruptedException ignored) {}
            }
        }

        // 2. ChatGPT 为当前系统默认数字助理时：按优先级触发系统级悬浮语音球
        if (chatGptIsDefault) {
            if (tryVisSessionWithRetry(false, false, 2, trace)) {
                return finishOk(sourceTag, item.shortName, "ChatGPT 悬浮语音球 (VIS)", trace, t0);
            }
            if (shizukuReady && tryVisSessionWithRetry(false, true, 2, trace)) {
                return finishOk(sourceTag, item.shortName, "ChatGPT 悬浮语音球 (Shizuku)", trace, t0);
            }
            if ((rootReady || shizukuReady) && tryPrivilegedKeyAssist(rootReady, shizukuReady, trace)) {
                return finishOk(sourceTag, item.shortName, "ChatGPT 悬浮语音球 (Assist)", trace, t0);
            }
            Intent assist = new Intent(Intent.ACTION_ASSIST).setPackage(pkg);
            if (launchActivityRobust(ctx, assist, pkg, fromBackground, rootReady, "ChatGPT ASSIST", trace)) {
                return finishOk(sourceTag, item.shortName, "ChatGPT 悬浮语音球", trace, t0);
            }
        } else {
            trace.append("无Shizuku/Root且非默认助理(跳过静默秒退的ACTION_ASSIST); ");
        }

        // 3. Root 模式兜底：UID 0 直接穿透拉起 ChatGPT 私有语音 Activity
        if (rootReady) {
            ComponentName privVoice = findAnyVoiceActivity(ctx, pkg, true);
            if (privVoice != null && tryPrivilegedAmStart(
                    "am start --user 0 -n '" + privVoice.flattenToString() + "' -f 0x10000000",
                    true, false, trace)) {
                return finishOk(sourceTag, item.shortName, "Root 穿透 ChatGPT 语音", trace, t0);
            }
        }

        // 4. 动态探测是否导出非 Assistant 语音 Activity
        ComponentName exportedVoice = findAnyVoiceActivity(ctx, pkg, false);
        if (exportedVoice != null) {
            Intent voiceIntent = new Intent().setComponent(exportedVoice);
            if (launchActivityRobust(ctx, voiceIntent, pkg, fromBackground, rootReady, "ChatGPT 导出语音入口", trace)) {
                return finishOk(sourceTag, item.shortName, "ChatGPT 语音入口", trace, t0);
            }
        }

        // 5. 必达兜底：打开 ChatGPT 主界面
        Intent launch = buildLaunchIntent(ctx, pkg);
        if (launchActivityRobust(ctx, launch, pkg, fromBackground, rootReady, "ChatGPT 主界面", trace)) {
            return finishOk(sourceTag, item.shortName, "已打开 ChatGPT（开启 Shizuku/Root 可弹悬浮语音球）", trace, t0);
        }

        return finishFail(sourceTag, item.shortName, "无法启动 ChatGPT", trace, t0);
    }

    /**
     * Meta Muse 语音多级触发引擎（全自动降级，绝不卡死）：
     * 1. 若 com.facebook.aura 声明了 VoiceInteractionService / ACTION_ASSIST -> Shizuku/Root 热切默认助理直唤语音；
     * 2. 若声明了 ACTION_VOICE_COMMAND -> 直接拉起标准语音指令入口；
     * 3. 动态探测导出语音 Activity，Root 模式下额外探测私有语音/通话 Activity 并 UID 0 穿透；
     * 4. 必达兜底：拉起 Muse 主界面；若无障碍已运行，自动武装 4.5s 单次安全语音按钮点击（带已在通话防误挂保护）。
     */
    private static TriggerResult runMuseVoice(Context ctx, AiTargetCatalog.AiItem item,
                                              String sourceTag, boolean fromBackground, long t0) {
        String pkg = item.findInstalledPackage(ctx);
        StringBuilder trace = new StringBuilder();
        if (pkg.isEmpty()) {
            trace.append("未安装 com.facebook.aura; ");
            return finishFail(sourceTag, item.shortName, "未安装 Muse", trace, t0);
        }

        boolean rootReady = isRootActive(ctx);
        boolean shizukuReady = ShizukuBridge.isGranted();
        String visComp = AssistantSetupHelper.resolveVoiceInteractionService(ctx, pkg);
        String assistComp = AssistantSetupHelper.resolveAssistActivity(ctx, pkg);
        boolean supportsAssist = !visComp.isEmpty() || !assistComp.isEmpty();
        trace.append("探测[VIS=").append(visComp.isEmpty() ? "无" : shortComp(visComp))
                .append(",ASSIST=").append(assistComp.isEmpty() ? "无" : shortComp(assistComp)).append("]; ");

        // 1. 仅当 Muse 实际声明了系统助理入口时，才尝试热切系统默认数字助理
        if (supportsAssist) {
            boolean museIsDefault = AssistantSetupHelper.isPackageDefaultAssistant(ctx, pkg);
            if (!museIsDefault && (rootReady || shizukuReady)) {
                if (AssistantSetupHelper.switchDefaultAssistantPrivileged(ctx, pkg)) {
                    museIsDefault = true;
                    trace.append("热切默认助理=Muse; ");
                    try { Thread.sleep(200); } catch (InterruptedException ignored) {}
                }
            }
            if (museIsDefault) {
                if (!visComp.isEmpty()) {
                    if (tryVisSessionWithRetry(false, false, 2, trace)) {
                        return finishOk(sourceTag, item.shortName, "Muse 语音浮层 (VIS)", trace, t0);
                    }
                    if (shizukuReady && tryVisSessionWithRetry(false, true, 2, trace)) {
                        return finishOk(sourceTag, item.shortName, "Muse 语音浮层 (Shizuku)", trace, t0);
                    }
                }
                if ((rootReady || shizukuReady) && tryPrivilegedKeyAssist(rootReady, shizukuReady, trace)) {
                    return finishOk(sourceTag, item.shortName, "Muse 语音 (Assist)", trace, t0);
                }
                if (!assistComp.isEmpty()) {
                    Intent assist = new Intent(Intent.ACTION_ASSIST).setPackage(pkg);
                    if (launchActivityRobust(ctx, assist, pkg, fromBackground, rootReady, "Muse ASSIST", trace)) {
                        return finishOk(sourceTag, item.shortName, "Muse 语音 (ACTION_ASSIST)", trace, t0);
                    }
                }
            }
        }

        // 2. 检测是否支持标准 ACTION_VOICE_COMMAND
        Intent voiceCmd = new Intent(Intent.ACTION_VOICE_COMMAND).setPackage(pkg);
        ComponentName voiceCmdCn = resolveExplicitComponent(ctx, voiceCmd);
        if (voiceCmdCn != null) {
            voiceCmd.setComponent(voiceCmdCn);
            if (launchActivityRobust(ctx, voiceCmd, pkg, fromBackground, rootReady, "Muse VOICE_COMMAND", trace)) {
                return finishOk(sourceTag, item.shortName, "Muse 语音指令入口", trace, t0);
            }
        }

        // 3. 动态探测 Muse 导出语音/通话 Activity；Root 模式下进一步尝试私有语音 Activity
        ComponentName exportedVoice = findMuseVoiceActivity(ctx, pkg, false);
        if (exportedVoice != null) {
            Intent voiceIntent = new Intent().setComponent(exportedVoice);
            if (launchActivityRobust(ctx, voiceIntent, pkg, fromBackground, rootReady,
                    "Muse 导出语音(" + exportedVoice.getShortClassName() + ")", trace)) {
                return finishOk(sourceTag, item.shortName, "Muse 语音直达", trace, t0);
            }
        }
        if (rootReady) {
            ComponentName privVoice = findMuseVoiceActivity(ctx, pkg, true);
            if (privVoice != null && tryPrivilegedAmStart(
                    "am start --user 0 -n '" + privVoice.flattenToString() + "' -f 0x10000000",
                    true, false, trace)) {
                return finishOk(sourceTag, item.shortName, "Root 穿透 Muse 语音", trace, t0);
            }
        }

        // 4. 必达兜底：打开 Muse 主界面；若无障碍已开启，自动武装 4.5s 单次安全语音按钮点击
        boolean a11yArmed = VolumeKeyAccessibilityService.armAutoTapMuseVoice(4500L);
        if (a11yArmed) {
            trace.append("A11y自动点语音=已武装(4.5s); ");
        } else {
            trace.append("A11y未连接(直开主界面); ");
        }

        Intent launch = buildLaunchIntent(ctx, pkg);
        if (launchActivityRobust(ctx, launch, pkg, fromBackground, rootReady, "Muse 主界面", trace)) {
            return finishOk(sourceTag, item.shortName,
                    a11yArmed ? "已打开 Muse（自动点进语音）" : "已打开 Muse 主界面",
                    trace, t0);
        }

        VolumeKeyAccessibilityService.disarmAutoTapMuseVoice();
        return finishFail(sourceTag, item.shortName, "无法启动 Muse", trace, t0);
    }

    /**
     * xAI Grok 语音多级触发引擎（绝不误跳转 Google 语音）：
     * 1. 若 ai.x.grok 声明了系统助理（VIS / ACTION_ASSIST）且具备 Shizuku/Root -> 热切默认助理直唤 Grok 语音；
     * 2. 检测 ACTION_VOICE_COMMAND / 导出语音 Activity（Root 下尝试私有语音 Activity）；
     * 3. 必达兜底：直接拉起 Grok 主界面（优先 ai.x.grok）。
     */
    private static TriggerResult runGrokVoice(Context ctx, AiTargetCatalog.AiItem item,
                                              String sourceTag, boolean fromBackground, long t0) {
        String pkg = item.findInstalledPackage(ctx);
        StringBuilder trace = new StringBuilder();
        if (pkg.isEmpty()) {
            trace.append("未安装 ai.x.grok; ");
            return finishFail(sourceTag, item.shortName, "未安装 Grok", trace, t0);
        }

        boolean rootReady = isRootActive(ctx);
        boolean shizukuReady = ShizukuBridge.isGranted();
        String visComp = AssistantSetupHelper.resolveVoiceInteractionService(ctx, pkg);
        String assistComp = AssistantSetupHelper.resolveAssistActivity(ctx, pkg);
        boolean supportsAssist = !visComp.isEmpty() || !assistComp.isEmpty();
        trace.append("Grok探测[pkg=").append(pkg)
                .append(",VIS=").append(visComp.isEmpty() ? "无" : shortComp(visComp))
                .append(",ASSIST=").append(assistComp.isEmpty() ? "无" : shortComp(assistComp)).append("]; ");

        if (supportsAssist) {
            boolean grokIsDefault = AssistantSetupHelper.isPackageDefaultAssistant(ctx, pkg);
            if (!grokIsDefault && (rootReady || shizukuReady)) {
                if (AssistantSetupHelper.switchDefaultAssistantPrivileged(ctx, pkg)) {
                    grokIsDefault = true;
                    trace.append("热切默认助理=Grok; ");
                    try { Thread.sleep(200); } catch (InterruptedException ignored) {}
                }
            }
            if (grokIsDefault) {
                if (!visComp.isEmpty()) {
                    if (tryVisSessionWithRetry(false, false, 2, trace)) {
                        return finishOk(sourceTag, item.shortName, "Grok 语音浮层 (VIS)", trace, t0);
                    }
                    if (shizukuReady && tryVisSessionWithRetry(false, true, 2, trace)) {
                        return finishOk(sourceTag, item.shortName, "Grok 语音浮层 (Shizuku)", trace, t0);
                    }
                }
                if (!assistComp.isEmpty()) {
                    Intent assist = new Intent(Intent.ACTION_ASSIST).setPackage(pkg);
                    if (launchActivityRobust(ctx, assist, pkg, fromBackground, rootReady, "Grok ASSIST", trace)) {
                        return finishOk(sourceTag, item.shortName, "Grok 语音 (ACTION_ASSIST)", trace, t0);
                    }
                }
            }
        }

        Intent voiceCmd = new Intent(Intent.ACTION_VOICE_COMMAND).setPackage(pkg);
        ComponentName voiceCmdCn = resolveExplicitComponent(ctx, voiceCmd);
        if (voiceCmdCn != null) {
            voiceCmd.setComponent(voiceCmdCn);
            if (launchActivityRobust(ctx, voiceCmd, pkg, fromBackground, rootReady, "Grok VOICE_COMMAND", trace)) {
                return finishOk(sourceTag, item.shortName, "Grok 语音指令入口", trace, t0);
            }
        }

        ComponentName exportedVoice = findMuseVoiceActivity(ctx, pkg, false);
        if (exportedVoice != null) {
            Intent voiceIntent = new Intent().setComponent(exportedVoice);
            if (launchActivityRobust(ctx, voiceIntent, pkg, fromBackground, rootReady,
                    "Grok 导出语音(" + exportedVoice.getShortClassName() + ")", trace)) {
                return finishOk(sourceTag, item.shortName, "Grok 语音直达", trace, t0);
            }
        }
        if (rootReady) {
            ComponentName privVoice = findMuseVoiceActivity(ctx, pkg, true);
            if (privVoice != null && tryPrivilegedAmStart(
                    "am start --user 0 -n '" + privVoice.flattenToString() + "' -f 0x10000000",
                    true, false, trace)) {
                return finishOk(sourceTag, item.shortName, "Root 穿透 Grok 语音", trace, t0);
            }
        }

        Intent launch = buildLaunchIntent(ctx, pkg);
        if (launchActivityRobust(ctx, launch, pkg, fromBackground, rootReady, "Grok 主界面", trace)) {
            return finishOk(sourceTag, item.shortName, "已打开 Grok 主界面", trace, t0);
        }
        return finishFail(sourceTag, item.shortName, "无法启动 Grok", trace, t0);
    }

    private static ComponentName findMuseVoiceActivity(Context ctx, String pkg, boolean allowNonExported) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(pkg, PackageManager.GET_ACTIVITIES);
            if (pi == null || pi.activities == null) return null;
            ComponentName best = null;
            int bestScore = 0;
            for (ActivityInfo ai : pi.activities) {
                if (ai == null || !ai.enabled || ai.name == null) continue;
                if (!allowNonExported) {
                    if (!ai.exported) continue;
                    if (ai.permission != null && !ai.permission.isEmpty()) continue;
                }
                String low = ai.name.toLowerCase(Locale.ROOT);
                // 避开设置/权限/选择/引导类 Activity
                if (low.contains("setting") || low.contains("picker") || low.contains("select")
                        || low.contains("permission") || low.contains("onboard") || low.contains("nux")
                        || low.contains("debug") || low.contains("preview") || low.contains("history")) {
                    continue;
                }
                int score = 0;
                if (low.contains("realtimevoice") || low.contains("realtime_voice")
                        || low.contains("voicemode") || low.contains("voice_mode")
                        || low.contains("voicecall") || low.contains("voice_call")
                        || low.contains("voicechat") || low.contains("livevoice")) {
                    score = 100;
                } else if (low.contains("voice") && (low.contains("call") || low.contains("live")
                        || low.contains("session") || low.contains("modal") || low.contains("assistant"))) {
                    score = 80;
                } else if (low.contains("audiocall") || low.contains("audio_call") || low.contains("rtc")) {
                    score = 60;
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = new ComponentName(pkg, ai.name);
                }
            }
            return best;
        } catch (Throwable ignored) {}
        return null;
    }

    private static String shortComp(String comp) {
        if (comp == null) return "";
        int slash = comp.indexOf('/');
        String cls = slash >= 0 ? comp.substring(slash + 1) : comp;
        int dot = cls.lastIndexOf('.');
        return dot >= 0 ? cls.substring(dot + 1) : cls;
    }

    private static TriggerResult runThirdPartyAiApp(Context ctx, AiTargetCatalog.AiItem item,
                                                    String sourceTag, boolean fromBackground, long t0) {
        String pkg = item.findInstalledPackage(ctx);
        StringBuilder trace = new StringBuilder();
        if (pkg.isEmpty()) {
            trace.append("未安装目标应用: ").append(item.candidatePackages).append("; ");
            return finishFail(sourceTag, item.shortName, "未安装 " + item.shortName, trace, t0);
        }
        boolean rootReady = isRootActive(ctx);

        if (item.voiceFirst && Prefs.TARGET_GEMINI_APP.equals(item.id)) {
            if (tryGeminiDirectIntent(ctx, fromBackground, rootReady, trace)) {
                return finishOk(sourceTag, item.shortName, "Gemini Direct", trace, t0);
            }
        }

        Intent launch = buildLaunchIntent(ctx, pkg);
        if (launchActivityRobust(ctx, launch, pkg, fromBackground, rootReady, "Launch(" + pkg + ")", trace)) {
            return finishOk(sourceTag, item.shortName, "直达 " + item.shortName, trace, t0);
        }
        return finishFail(sourceTag, item.shortName, "无法启动 " + item.shortName, trace, t0);
    }

    private static ComponentName findAnyVoiceActivity(Context ctx, String pkg, boolean allowNonExported) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(pkg, PackageManager.GET_ACTIVITIES);
            if (pi == null || pi.activities == null) return null;
            ComponentName assistantFallback = null;
            for (ActivityInfo ai : pi.activities) {
                if (ai == null || !ai.enabled) continue;
                if (!allowNonExported) {
                    if (!ai.exported) continue;
                    if (ai.permission != null && !ai.permission.isEmpty()) continue;
                }
                String low = ai.name != null ? ai.name.toLowerCase(Locale.ROOT) : "";
                if (low.contains("voicemode") || low.contains("voicechat") || low.contains("voice_mode")) {
                    return new ComponentName(pkg, ai.name);
                }
                if (allowNonExported && low.contains("voice") && low.contains("assistant")) {
                    assistantFallback = new ComponentName(pkg, ai.name);
                }
            }
            return assistantFallback;
        } catch (Throwable ignored) {}
        return null;
    }

    private static Intent buildLaunchIntent(Context ctx, String pkg) {
        PackageManager pm = ctx.getPackageManager();
        Intent launch = null;
        try {
            launch = pm.getLaunchIntentForPackage(pkg);
        } catch (Throwable ignored) {}
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            return launch;
        }
        Intent fallback = new Intent(Intent.ACTION_MAIN);
        fallback.addCategory(Intent.CATEGORY_LAUNCHER);
        fallback.setPackage(pkg);
        fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            ResolveInfo ri = pm.resolveActivity(fallback, 0);
            if (ri != null && ri.activityInfo != null) {
                fallback.setComponent(new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name));
            }
        } catch (Throwable ignored) {}
        return fallback;
    }

    private static boolean launchActivityRobust(Context ctx, Intent intent, String pkg,
                                                boolean fromBackground, boolean rootReady,
                                                String label, StringBuilder trace) {
        if (intent == null) {
            trace.append(label).append(":nullIntent; ");
            return false;
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        ComponentName cn = resolveExplicitComponent(ctx, intent);
        boolean shizukuReady = ShizukuBridge.isGranted();

        if (fromBackground && (rootReady || shizukuReady)) {
            if (launchViaPrivilegedComponentOrPkg(cn, pkg, intent, rootReady, shizukuReady, trace)) {
                trace.append(label).append(rootReady ? "(Root)=OK; " : "(Shizuku)=OK; ");
                return true;
            }
        }

        if (fromBackground && Build.VERSION.SDK_INT >= 34) {
            try {
                Bundle opts = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(
                                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                        .toBundle();
                PendingIntent pi = PendingIntent.getActivity(
                        ctx,
                        (pkg != null ? pkg.hashCode() : 17) & 0x7FFF,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                pi.send(ctx, 0, null, null, null, null, opts);
                trace.append(label).append("(BAL-PI)=OK; ");
                return true;
            } catch (Throwable e) {
                trace.append(label).append("(PI):").append(e.getClass().getSimpleName()).append("; ");
            }
        }

        try {
            ctx.startActivity(intent);
            trace.append(label).append("=OK; ");
            return true;
        } catch (Throwable e) {
            trace.append(label).append(":").append(e.getClass().getSimpleName()).append("; ");
        }

        if ((rootReady || shizukuReady)
                && launchViaPrivilegedComponentOrPkg(cn, pkg, intent, rootReady, shizukuReady, trace)) {
            trace.append(label).append(rootReady ? "(Root兜底)=OK; " : "(Shizuku兜底)=OK; ");
            return true;
        }
        return false;
    }

    private static ComponentName resolveExplicitComponent(Context ctx, Intent intent) {
        if (intent.getComponent() != null) return intent.getComponent();
        try {
            ResolveInfo ri = ctx.getPackageManager().resolveActivity(intent, 0);
            if (ri != null && ri.activityInfo != null) {
                return new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static boolean launchViaPrivilegedComponentOrPkg(ComponentName cn, String pkg, Intent intent,
                                                             boolean rootReady, boolean shizukuReady,
                                                             StringBuilder trace) {
        if (cn != null) {
            String comp = cn.flattenToString();
            if (tryPrivilegedAmStart("am start --user 0 -n '" + comp + "' -f 0x10200000", rootReady, shizukuReady, trace)) {
                return true;
            }
        }
        if (pkg != null && !pkg.isEmpty()) {
            String action = intent != null ? intent.getAction() : null;
            if (action != null && !action.isEmpty() && !Intent.ACTION_MAIN.equals(action)) {
                if (tryPrivilegedAmStart("am start --user 0 -a '" + action + "' -p '" + pkg + "' -f 0x10000000",
                        rootReady, shizukuReady, trace)) {
                    return true;
                }
            }
            if (tryPrivilegedAmStart("monkey -p '" + pkg + "' -c android.intent.category.LAUNCHER 1",
                    rootReady, shizukuReady, trace)) {
                return true;
            }
        }
        return false;
    }

    private static TriggerResult runSingleGoogleMode(
            Context ctx, String mode, boolean isCts, String name,
            boolean fromBackground, boolean rootReady, StringBuilder trace, long t0) {
        boolean ok;
        String label;
        switch (mode) {
            case Prefs.ENGINE_CS_SERVICE:
                if (isCts) {
                    label = "CSService (Android 15+)";
                    ok = tryContextualSearchService(ctx, rootReady, ShizukuBridge.isGranted(), trace);
                } else {
                    label = "VIS 原生直调 (CSService 仅用于圈选)";
                    trace.append("CSService仅用于圈选,语音自动走VIS; ");
                    ok = tryVisSessionWithRetry(false, false, 3, trace)
                            || (ShizukuBridge.isGranted() && tryVisSessionWithRetry(false, true, 2, trace));
                }
                break;
            case Prefs.ENGINE_VIS_DIRECT:
                label = "VIS 直调";
                ok = tryVisSessionWithRetry(isCts, false, 3, trace);
                break;
            case Prefs.ENGINE_VIS_SHIZUKU:
                label = "VIS (Shizuku)";
                ok = tryVisSessionWithRetry(isCts, true, 2, trace);
                break;
            case Prefs.ENGINE_SHIZUKU_KEY:
                label = rootReady ? "Root/Shizuku 按键(219)" : "Shizuku 按键(219)";
                ok = tryPrivilegedKeyAssist(rootReady, ShizukuBridge.isGranted(), trace);
                break;
            case Prefs.ENGINE_GOOGLE_INTENT:
                label = isCts ? "Google Lens Intent" : "Google Voice Intent";
                ok = isCts ? tryGoogleLensIntent(ctx, fromBackground, rootReady, trace)
                        : tryGoogleVoiceIntent(ctx, fromBackground, rootReady, trace);
                break;
            case Prefs.ENGINE_GEMINI_DIRECT:
                label = "Gemini Direct";
                ok = tryGeminiDirectIntent(ctx, fromBackground, rootReady, trace);
                break;
            default:
                label = "Google Voice Intent";
                ok = tryGoogleVoiceIntent(ctx, fromBackground, rootReady, trace);
                break;
        }
        return new TriggerResult(ok, name, label, trace.toString(), elapsed(t0));
    }

    /**
     * Android 15+ (API 35+) ContextualSearchManager (CSService) 圈选直通：
     * - IContextualSearchManager.startContextualSearch(int) 为 oneway 调用，权限不足会在服务端静默丢弃；
     *   因此严格要求系统已注册 contextual_search 且具备 UID 0（Shizuku Root 模式或 GVoice Air Root 模式）。
     * - 若厂商默认包为空或非 Google，自动执行 cmd contextual_search set temporary-package 临时指向 Google 5 秒（自动恢复，不改系统文件）。
     */
    private static boolean tryContextualSearchService(Context ctx, boolean rootReady,
                                                      boolean shizukuReady, StringBuilder trace) {
        if (Build.VERSION.SDK_INT < 35) {
            trace.append("CSService:需Android15+; ");
            return false;
        }
        IBinder rawBinder = getSystemServiceBinder("contextual_search");
        if (rawBinder == null) {
            trace.append("CSService:无contextual_search服务; ");
            return false;
        }
        boolean shizukuIsRoot = shizukuReady && ShizukuBridge.getServerUid() == 0;
        if (!shizukuIsRoot && !rootReady) {
            trace.append("CSService:需UID0(当前非Root); ");
            return false;
        }

        String curPkg = readContextualSearchPackage(ctx);
        boolean needTempOverride = !AssistantSetupHelper.PKG_GOOGLE.equals(curPkg);
        String tempCmd = "cmd contextual_search set temporary-package "
                + AssistantSetupHelper.PKG_GOOGLE + " 5000";

        // 通道 1：Shizuku UID 0 进程内 Binder 直连（<5ms，无需 fork 子进程）
        if (shizukuIsRoot) {
            try {
                if (needTempOverride) {
                    ShizukuBridge.ExecResult tr = ShizukuBridge.execShell(tempCmd, 2500);
                    boolean tempOk = tr.ok || tr.stdout.contains("temporarily set");
                    trace.append("CS_TempPkg=").append(tempOk ? "Google(5s)" : shortMsg(tr.summary())).append("; ");
                    if (!tempOk && curPkg.isEmpty()) {
                        trace.append("CSService:目标包为空且临时覆写失败; ");
                        return false;
                    }
                }
                IBinder wrapped = ShizukuBridge.wrapBinder(rawBinder);
                Class<?> stubClass = Class.forName("android.app.contextualsearch.IContextualSearchManager$Stub");
                Class<?> icsmClass = Class.forName("android.app.contextualsearch.IContextualSearchManager");
                Object icsm = stubClass.getMethod("asInterface", IBinder.class).invoke(null, wrapped);
                if (icsm == null) {
                    trace.append("CS_Shizuku:asInterface=null; ");
                } else {
                    try {
                        HiddenApiBypass.invoke(icsmClass, icsm, "startContextualSearch", 1);
                    } catch (Throwable fallbackRef) {
                        Method m = icsmClass.getMethod("startContextualSearch", int.class);
                        m.invoke(icsm, 1);
                    }
                    trace.append("CS_ShizukuUID0=OK; ");
                    return true;
                }
            } catch (Throwable e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                trace.append("CS_ShizukuErr:").append(cause.getClass().getSimpleName())
                        .append("(").append(shortMsg(cause.getMessage())).append("); ");
            }
        }

        // 通道 2：GVoice Air Root 模式 (UID 0 su 单次调用临时覆写 + service call)
        if (rootReady) {
            int txCode = resolveContextualSearchTxCode();
            StringBuilder cmd = new StringBuilder();
            if (needTempOverride) {
                if (curPkg.isEmpty()) {
                    cmd.append("(").append(tempCmd).append(" || { echo CS_TEMP_FAIL; exit 1; }); ");
                } else {
                    cmd.append("(").append(tempCmd).append(" >/dev/null 2>&1 || true); ");
                }
            }
            cmd.append("service call contextual_search ").append(txCode).append(" i32 1");
            RootBridge.ExecResult r = RootBridge.execRoot(cmd.toString(), 3000);
            String combined = ((r.stdout == null ? "" : r.stdout) + " " + (r.stderr == null ? "" : r.stderr)).toLowerCase(Locale.ROOT);
            boolean ok = r.ok
                    && !combined.contains("cs_temp_fail")
                    && !combined.contains("exception")
                    && !combined.contains("permission denial")
                    && !combined.contains("does not exist")
                    && !combined.contains("error:");
            trace.append("CS_Root(tx=").append(txCode).append(")=")
                    .append(ok ? "OK" : shortMsg(r.summary())).append("; ");
            if (ok) return true;
        }
        return false;
    }

    private static int resolveContextualSearchTxCode() {
        try {
            Class<?> stub = Class.forName("android.app.contextualsearch.IContextualSearchManager$Stub");
            java.lang.reflect.Field f = stub.getDeclaredField("TRANSACTION_startContextualSearch");
            f.setAccessible(true);
            int code = f.getInt(null);
            if (code > 0 && code < 64) return code;
        } catch (Throwable ignored) {}
        return 1; // IBinder.FIRST_CALL_TRANSACTION
    }

    private static IBinder getSystemServiceBinder(String serviceName) {
        try {
            Class<?> smClass = Class.forName("android.os.ServiceManager");
            Method getService = smClass.getMethod("getService", String.class);
            return (IBinder) getService.invoke(null, serviceName);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readContextualSearchPackage(Context ctx) {
        if (ctx == null) return "";
        try {
            String v = Settings.Secure.getString(ctx.getContentResolver(), "contextual_search_package");
            return v == null ? "" : v.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * VIS 唤起（带后台冷启动重绑退避重试）：
     * 国产系统杀掉 Google 后台进程后，第 1 次 showSessionFromSession 返回 false 时
     * 系统会触发 VIS 重新绑定，短暂退避后补试 1~2 次即可直接命中原生浮层。
     */
    private static boolean tryVisSessionWithRetry(boolean isCts, boolean viaShizuku,
                                                  int maxAttempts, StringBuilder trace) {
        int attempts = Math.max(1, maxAttempts);
        for (int i = 0; i < attempts; i++) {
            if (i > 0) {
                long delayMs = (i == 1) ? 220L : 300L;
                try { Thread.sleep(delayMs); } catch (InterruptedException ignored) {}
                trace.append("VIS重绑重试#").append(i + 1).append("; ");
            }
            long attemptAt = isCts ? SystemClock.uptimeMillis() : 0;
            int status = tryVisSessionOnce(isCts, viaShizuku, trace);
            if (isCts) {
                trace.append(viaShizuku ? "Shizuku" : "Direct").append("#").append(i + 1)
                        .append(" at=").append(attemptAt).append(" durationMs=")
                        .append(SystemClock.uptimeMillis() - attemptAt).append("; ");
            }
            if (status == VIS_OK) return true;
            if (status == VIS_ERROR_FATAL) return false;
        }
        return false;
    }

    private static int tryVisSessionOnce(boolean isCts, boolean viaShizuku, StringBuilder trace) {
        if (viaShizuku && !ShizukuBridge.isGranted()) {
            trace.append("VIS_Shizuku:未授权; ");
            return VIS_ERROR_FATAL;
        }
        try {
            Bundle bundle = new Bundle();
            bundle.putLong("invocation_time_ms", SystemClock.elapsedRealtime());
            String attrTag;
            if (isCts) {
                bundle.putInt("omni.entry_point", 1);
                bundle.putBoolean("micts_trigger", true);
                attrTag = "hyperOS_home";
            } else {
                bundle.putInt("invocation_type", 6);
                attrTag = "gvoice_air";
            }

            IBinder rawBinder = getSystemServiceBinder("voiceinteraction");
            if (rawBinder == null) {
                trace.append("VIS:service=null; ");
                return VIS_ERROR_FATAL;
            }
            IBinder targetBinder = viaShizuku ? ShizukuBridge.wrapBinder(rawBinder) : rawBinder;
            Class<?> stubClass = Class.forName("com.android.internal.app.IVoiceInteractionManagerService$Stub");
            Class<?> iVimsClass = Class.forName("com.android.internal.app.IVoiceInteractionManagerService");
            Object vims = stubClass.getMethod("asInterface", IBinder.class).invoke(null, targetBinder);
            if (vims == null) {
                trace.append("VIS:asInterface=null; ");
                return VIS_ERROR_FATAL;
            }

            Object ret;
            int args = 3;
            if (Build.VERSION.SDK_INT >= 34) {
                args = 4;
                try {
                    ret = HiddenApiBypass.invoke(iVimsClass, vims, "showSessionFromSession",
                            (IBinder) null, bundle, 7, attrTag);
                } catch (Throwable fallbackRef) {
                    try {
                        Method m4 = iVimsClass.getMethod("showSessionFromSession",
                                IBinder.class, Bundle.class, int.class, String.class);
                        ret = m4.invoke(vims, null, bundle, 7, attrTag);
                    } catch (NoSuchMethodException fallback3) {
                        args = 3;
                        Method m3 = iVimsClass.getMethod("showSessionFromSession",
                                IBinder.class, Bundle.class, int.class);
                        ret = m3.invoke(vims, null, bundle, 7);
                    }
                }
            } else if (Build.VERSION.SDK_INT >= 28) {
                try {
                    ret = HiddenApiBypass.invoke(iVimsClass, vims, "showSessionFromSession",
                            (IBinder) null, bundle, 7);
                } catch (Throwable fallbackRef) {
                    Method m3 = iVimsClass.getMethod("showSessionFromSession",
                            IBinder.class, Bundle.class, int.class);
                    ret = m3.invoke(vims, null, bundle, 7);
                }
            } else {
                // Android 8.0–8.1 (API 26–27) 无 HiddenAPI 限制，直接反射
                Method m3 = iVimsClass.getMethod("showSessionFromSession",
                        IBinder.class, Bundle.class, int.class);
                ret = m3.invoke(vims, null, bundle, 7);
            }
            if (isCts) trace.append("VIS args=").append(args).append(" flags=7 micts=true tag=")
                    .append(args == 4 ? attrTag : "absent").append("; ");
            boolean ok = Boolean.TRUE.equals(ret);
            trace.append(viaShizuku ? "VIS_Shizuku=" : "VIS_Direct=").append(ok).append("; ");
            return ok ? VIS_OK : VIS_FALSE_RETRYABLE;
        } catch (Throwable e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            trace.append(viaShizuku ? "VIS_Shizuku_Err:" : "VIS_Direct_Err:")
                    .append(cause.getClass().getSimpleName()).append("(").append(shortMsg(cause.getMessage())).append("); ");
            return VIS_ERROR_FATAL;
        }
    }

    private static boolean tryPrivilegedKeyAssist(boolean rootReady, boolean shizukuReady, StringBuilder trace) {
        if (rootReady) {
            RootBridge.ExecResult r = RootBridge.execRoot("input keyevent 219", 2500);
            trace.append("RootKey219=").append(r.ok ? "OK" : r.summary()).append("; ");
            if (r.ok) return true;
        }
        if (shizukuReady) {
            ShizukuBridge.ExecResult r = ShizukuBridge.execShell("input keyevent 219", 2500);
            trace.append("Key219=").append(r.ok ? "OK" : r.summary()).append("; ");
            return r.ok;
        }
        return false;
    }

    private static boolean tryGoogleVoiceIntent(Context ctx, boolean fromBackground, boolean rootReady, StringBuilder trace) {
        Intent[] candidates = new Intent[]{
                new Intent().setComponent(new ComponentName(
                        AssistantSetupHelper.PKG_GOOGLE,
                        "com.google.android.apps.gsa.staticplugins.opa.OpaActivity"
                )),
                new Intent(Intent.ACTION_VOICE_COMMAND).setPackage(AssistantSetupHelper.PKG_GOOGLE),
                new Intent(Intent.ACTION_ASSIST).setPackage(AssistantSetupHelper.PKG_GOOGLE),
                new Intent("android.speech.action.WEB_SEARCH").setPackage(AssistantSetupHelper.PKG_GOOGLE)
        };
        for (int i = 0; i < candidates.length; i++) {
            Intent it = candidates[i];
            if (launchActivityRobust(ctx, it, AssistantSetupHelper.PKG_GOOGLE, fromBackground, rootReady, "Google#" + i, trace)) {
                return true;
            }
        }
        return false;
    }

    private static boolean tryGoogleLensIntent(Context ctx, boolean fromBackground, boolean rootReady, StringBuilder trace) {
        Intent[] candidates = new Intent[]{
                new Intent().setComponent(new ComponentName(
                        AssistantSetupHelper.PKG_GOOGLE,
                        "com.google.android.apps.search.lens.LensExportedActivity"
                )),
                new Intent("com.google.android.apps.lens.START_LENS").setPackage(AssistantSetupHelper.PKG_GOOGLE),
                buildLaunchIntent(ctx, "com.google.ar.lens")
        };
        for (int i = 0; i < candidates.length; i++) {
            Intent it = candidates[i];
            if (it == null) continue;
            String p = (i == 2) ? "com.google.ar.lens" : AssistantSetupHelper.PKG_GOOGLE;
            if (i == 2 && !AssistantSetupHelper.hasPkg(ctx, p)) continue;
            if (launchActivityRobust(ctx, it, p, fromBackground, rootReady, "Lens#" + i, trace)) {
                return true;
            }
        }
        return false;
    }

    private static boolean tryGeminiDirectIntent(Context ctx, boolean fromBackground, boolean rootReady, StringBuilder trace) {
        Intent[] candidates = new Intent[]{
                new Intent(Intent.ACTION_VOICE_COMMAND).setPackage(AssistantSetupHelper.PKG_GEMINI),
                new Intent(Intent.ACTION_ASSIST).setPackage(AssistantSetupHelper.PKG_GEMINI),
                buildLaunchIntent(ctx, AssistantSetupHelper.PKG_GEMINI)
        };
        for (int i = 0; i < candidates.length; i++) {
            Intent it = candidates[i];
            if (it == null) continue;
            if (launchActivityRobust(ctx, it, AssistantSetupHelper.PKG_GEMINI, fromBackground, rootReady, "Gemini#" + i, trace)) {
                return true;
            }
        }
        return false;
    }

    private static boolean tryPrivilegedAmStart(String cmd, boolean rootReady, boolean shizukuReady, StringBuilder trace) {
        if (rootReady) {
            RootBridge.ExecResult r = RootBridge.execRoot(cmd, 3000);
            boolean ok = isAmStartReallyOk(r.ok, r.stdout, r.stderr);
            trace.append("RootAm=").append(ok ? "OK" : shortMsg(r.summary())).append("; ");
            if (ok) return true;
        }
        if (shizukuReady) {
            ShizukuBridge.ExecResult r = ShizukuBridge.execShell(cmd, 3000);
            boolean ok = isAmStartReallyOk(r.ok, r.stdout, r.stderr);
            trace.append("ShizukuAm=").append(ok ? "OK" : shortMsg(r.summary())).append("; ");
            return ok;
        }
        return false;
    }

    private static boolean isAmStartReallyOk(boolean exitOk, String stdout, String stderr) {
        String combined = ((stdout == null ? "" : stdout) + " " + (stderr == null ? "" : stderr)).toLowerCase(Locale.ROOT);
        return exitOk
                && !combined.contains("error:")
                && !combined.contains("exception")
                && !combined.contains("permission denial")
                && !combined.contains("does not exist")
                && !combined.contains("unable to resolve")
                && !combined.contains("no activities found")
                && !combined.contains("aborted");
    }

    private static TriggerResult finishOk(String src, String name, String ch, StringBuilder trace, long t0) {
        TriggerResult r = new TriggerResult(true, name, ch, trace.toString(), elapsed(t0));
        logResult(src, r, trace);
        return r;
    }

    private static TriggerResult finishFail(String src, String name, String ch, StringBuilder trace, long t0) {
        TriggerResult r = new TriggerResult(false, name, ch, trace.toString(), elapsed(t0));
        logResult(src, r, trace);
        return r;
    }

    private static void hapticTick(Context ctx) {
        try {
            Vibrator vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (vib == null || !vib.hasVibrator()) return;
            AudioAttributes attr = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .build();
            if (Build.VERSION.SDK_INT >= 29) {
                vib.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK), attr);
            } else {
                vib.vibrate(VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE), attr);
            }
        } catch (Throwable ignored) {}
    }

    private static void logResult(String src, TriggerResult r, StringBuilder trace) {
        String prefix = "[" + src + "] " + r.targetName + " -> " + r.channel + " (" + r.elapsedMs + "ms)";
        if (r.ok) {
            LogStore.ok(prefix + " | " + trace);
        } else {
            LogStore.err(prefix + " | " + trace);
        }
    }

    private static long elapsed(long t0) {
        return Math.max(1L, SystemClock.elapsedRealtime() - t0);
    }

    private static String shortMsg(String m) {
        if (m == null) return "";
        return m.length() > 64 ? m.substring(0, 64) : m;
    }
}
