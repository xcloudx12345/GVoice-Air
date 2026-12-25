package com.gvoice.air.engine;

import android.app.KeyguardManager;
import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import com.gvoice.air.core.LogStore;
import com.gvoice.air.core.OemProfileRegistry;
import com.gvoice.air.core.Prefs;
import com.gvoice.air.core.RootBridge;
import com.gvoice.air.service.VolumeKeyAccessibilityService;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Root 底层物理电源键长按直通守护引擎（UID 0 / 零空转功耗）：
 *
 * 彻底解决 ColorOS 15 / OriginOS / HyperOS 国行 / MagicOS / HarmonyOS 等深度定制 ROM
 * 硬编码长按电源键拉起官方助手（com.heytap.speechassist / com.vivo.agent / com.miui.voiceassist 等）的痛点：
 * 1. 当用户冻结自带官方助手，或选择非系统原生助理 AI（如 Muse 语音 / DeepSeek / Claude / 豆包 / 谷歌圈搜）时，
 *    系统框架在 0.5s 处吞掉电源键长按事件（释放不锁屏、不弹关机菜单）但因官方包被冻结而静默无响应；
 * 2. 本引擎在启动时仅扫描一次 `getevent -p`，精准锁定纯实体按键节点（如 pmic_pwrkey / qpnp_pon / mtk-kpd / gpio-keys），
 *    严格剔除触摸屏与传感器节点，通过 `exec getevent <dev>` 阻塞在内核 poll()，待机与触屏 0% CPU 占用；
 * 3. 长按电源键达到阈值（~520ms）时直接以 UID 0 穿透唤起当前所选 AI，同时完整避让短按锁屏、息屏亮屏、
 *    通话中、锁屏界面、电源+音量下截屏与电源+音量上关机菜单，绝不与原生 AOSP/国际版重复双触发。
 */
public final class RootPowerKeyWatcher {

    public interface StateListener {
        void onPowerWatcherStateChanged();
    }

    private static final long POWER_LONG_PRESS_MS = 520L;
    private static final long VOL_COMBO_GUARD_MS = 380L;
    private static final long TRIGGER_COOLDOWN_MS = 1200L;
    private static final int MAX_CONSECUTIVE_FAILS = 5;

    private static final Pattern DEV_HEADER = Pattern.compile("add device\\s+\\d+:\\s*(/dev/input/event\\d+)");

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService CTRL_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "gvoice-pwr-ctrl");
        t.setDaemon(true);
        return t;
    });
    private static final CopyOnWriteArrayList<StateListener> LISTENERS = new CopyOnWriteArrayList<>();

    private static final Object LOCK = new Object();
    private static volatile boolean desiredRunning = false;
    private static volatile boolean active = false;
    private static volatile String activeDeviceSummary = "";
    private static volatile String lastStatusMessage = "";
    private static volatile int sessionSeq = 0;
    private static volatile Context appContext = null;

    private static final List<Process> runningProcs = new ArrayList<>();
    private static int consecutiveFails = 0;

    // 实体按键状态（仅在 MAIN 线程或同步访问）
    private static volatile boolean powerHeld = false;
    private static volatile boolean powerDownScreenWasOn = false;
    private static volatile long powerDownAtMs = 0L;
    private static volatile boolean powerLongFired = false;
    private static volatile boolean hwVolUpHeld = false;
    private static volatile boolean hwVolDownHeld = false;
    private static volatile long lastHwVolEventAtMs = 0L;
    private static volatile long lastPowerTriggerAtMs = 0L;

    private static final Runnable powerLongPressTask = () -> {
        Context ctx = appContext;
        if (ctx == null || !active || !powerHeld || !powerDownScreenWasOn) return;
        if (powerLongFired) return;

        long now = SystemClock.uptimeMillis();
        if (now - lastPowerTriggerAtMs < TRIGGER_COOLDOWN_MS) return;

        // 严格避让：音量键组合（电源+音量下截屏 / 电源+音量上关机菜单）
        if (hwVolUpHeld || hwVolDownHeld
                || (now - lastHwVolEventAtMs) < VOL_COMBO_GUARD_MS
                || VolumeKeyAccessibilityService.isAnyVolumeKeyActiveOrRecent(VOL_COMBO_GUARD_MS)) {
            return;
        }
        // 避让刚出现的系统关机菜单或截屏窗口
        if (VolumeKeyAccessibilityService.wasGlobalActionsOrScreenshotRecent(900L)) {
            return;
        }
        // 避让息屏 / 通话 / 锁屏
        if (!isScreenInteractive(ctx) || isInCall(ctx)) {
            return;
        }
        if (Prefs.isGuardLockscreen(ctx) && isKeyguardLocked(ctx)) {
            return;
        }

        // 若无障碍刚刚已经完成官方助手拦截，避免重复双触发
        if (VolumeKeyAccessibilityService.wasRecentlyIntercepted(1200L)) {
            return;
        }

        String targetId = Prefs.getInterceptReplaceTarget(ctx);
        if (targetId == null || targetId.isEmpty() || Prefs.TARGET_NONE.equals(targetId)) {
            return;
        }

        OemProfileRegistry.OemProfile oem = OemProfileRegistry.detect(ctx);
        boolean anyOfficialFrozen = !Prefs.getRootFrozenPackages(ctx).isEmpty()
                || !RootSystemPatcher.findDisabledOfficialAssistants(ctx, oem).isEmpty();
        boolean hasCnOemAssistant = !oem.detectedInstalledOfficialPkgs.isEmpty() || anyOfficialFrozen;
        boolean targetIsSystemDefault = RootSystemPatcher.isTargetCurrentlySystemDefaultAssistant(ctx, targetId);

        // 纯原生 AOSP / 国际版（无国产硬编码助手、无冻结包）且当前所选 AI 本身就是系统默认助理：
        // 系统原生 power_button_long_press=5 已直接拉起，跳过以免双触发。
        if (!hasCnOemAssistant && !anyOfficialFrozen && targetIsSystemDefault) {
            return;
        }

        powerLongFired = true;
        lastPowerTriggerAtMs = now;
        VolumeKeyAccessibilityService.markExternalAssistantInterceptNow();

        // 若国行官方助手未冻结但用户开启了强力清闪屏，则在后台顺手 force-stop 官方包避免压盖
        if (!Prefs.TARGET_CTS.equals(targetId) && !anyOfficialFrozen && hasCnOemAssistant
                && Prefs.isInterceptForceStopWithShizuku(ctx)) {
            final List<String> toStop = new ArrayList<>(oem.detectedInstalledOfficialPkgs);
            if (!toStop.isEmpty()) {
                CTRL_EXEC.execute(() -> {
                    StringBuilder sb = new StringBuilder();
                    for (String p : toStop) {
                        sb.append("am force-stop ").append(p).append(" 2>/dev/null; ");
                    }
                    RootBridge.execRoot(sb.toString(), 1500);
                });
            }
        }

        String targetName = AiTargetCatalog.shortName(targetId);
        LogStore.ok("[Root 电源键直通] 检测到长按电源键 -> 直唤 " + targetName);
        GoogleTriggerEngine.triggerTargetAsync(ctx, targetId, "Root长按电源键", true, null);
    };

    private static final class InputNode {
        final String path;
        final String name;
        final boolean hasPower;
        final boolean hasVol;
        final boolean isTouchOrSensor;
        final int keyCount;
        final int powerScore;

        InputNode(String path, String name, boolean hasPower, boolean hasVol,
                  boolean isTouchOrSensor, int keyCount, int powerScore) {
            this.path = path;
            this.name = name;
            this.hasPower = hasPower;
            this.hasVol = hasVol;
            this.isTouchOrSensor = isTouchOrSensor;
            this.keyCount = keyCount;
            this.powerScore = powerScore;
        }
    }

    private RootPowerKeyWatcher() {}

    public static void addStateListener(StateListener l) {
        if (l != null && !LISTENERS.contains(l)) {
            LISTENERS.add(l);
        }
    }

    public static void removeStateListener(StateListener l) {
        if (l != null) {
            LISTENERS.remove(l);
        }
    }

    public static boolean isActive() {
        return active;
    }

    public static String getActiveDeviceSummary() {
        return activeDeviceSummary;
    }

    public static String getLastStatusMessage() {
        return lastStatusMessage;
    }

    public static boolean shouldRun(Context ctx) {
        if (ctx == null) return false;
        return Prefs.isRootModeEnabled(ctx) && Prefs.isRootPatchPowerKey(ctx);
    }

    /**
     * 按当前配置同步启动或停止 Root 电源键直通守护（线程安全，可从任意线程调用）。
     */
    public static void syncState(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        appContext = app;
        if (!shouldRun(app)) {
            stop();
            return;
        }
        desiredRunning = true;
        CTRL_EXEC.execute(() -> startInternalIfNeeded(app));
    }

    /**
     * 强制停止全部底层 getevent 进程并释放状态（零残留子进程）。
     */
    public static void stop() {
        desiredRunning = false;
        final int newSeq;
        List<Process> toKill;
        synchronized (LOCK) {
            sessionSeq++;
            newSeq = sessionSeq;
            active = false;
            activeDeviceSummary = "";
            consecutiveFails = 0;
            toKill = new ArrayList<>(runningProcs);
            runningProcs.clear();
        }
        MAIN.removeCallbacks(powerLongPressTask);
        powerHeld = false;
        powerDownScreenWasOn = false;
        powerLongFired = false;
        hwVolUpHeld = false;
        hwVolDownHeld = false;

        for (Process p : toKill) {
            destroyQuietly(p);
        }
        if (newSeq > 0) {
            notifyListeners();
        }
    }

    private static void startInternalIfNeeded(Context ctx) {
        if (!desiredRunning || !shouldRun(ctx)) {
            stop();
            return;
        }
        synchronized (LOCK) {
            if (active && !runningProcs.isEmpty()) {
                return;
            }
        }
        if (!RootBridge.isGrantedCached() && !RootBridge.checkAndRequestRoot()) {
            lastStatusMessage = "未获得 Root 权限，电源键直通待命";
            notifyListeners();
            return;
        }

        List<InputNode> discovered = discoverButtonNodes();
        List<InputNode> watchNodes = selectNodesToWatch(discovered);
        if (watchNodes.isEmpty()) {
            lastStatusMessage = "未找到实体电源键输入节点（请检查内核权限）";
            LogStore.warn("[Root 电源键直通] getevent -p 未发现可用 KEY_POWER 实体按键节点");
            notifyListeners();
            return;
        }

        final int mySeq;
        List<Process> stale;
        synchronized (LOCK) {
            if (!desiredRunning) return;
            sessionSeq++;
            mySeq = sessionSeq;
            stale = new ArrayList<>(runningProcs);
            runningProcs.clear();
        }
        for (Process p : stale) {
            destroyQuietly(p);
        }

        String suBin = RootBridge.getResolvedSuBin();
        List<String> labels = new ArrayList<>();
        int startedCount = 0;

        for (InputNode node : watchNodes) {
            Process proc = spawnGeteventProcess(suBin, node.path);
            if (proc == null) continue;
            synchronized (LOCK) {
                if (mySeq != sessionSeq || !desiredRunning) {
                    destroyQuietly(proc);
                    return;
                }
                runningProcs.add(proc);
            }
            startedCount++;
            String shortDev = node.path.replace("/dev/input/", "");
            labels.add(node.name.isEmpty() ? shortDev : (shortDev + "(" + node.name + ")"));
            startReaderThread(ctx, proc, node, mySeq);
        }

        if (startedCount > 0) {
            synchronized (LOCK) {
                if (mySeq == sessionSeq && desiredRunning) {
                    active = true;
                    consecutiveFails = 0;
                    activeDeviceSummary = joinStrings(labels, " + ");
                    lastStatusMessage = "运行中 · " + activeDeviceSummary;
                }
            }
            LogStore.ok("[Root 电源键直通] 已挂载实体按键节点: " + activeDeviceSummary);
            notifyListeners();
        } else {
            lastStatusMessage = "底层监听启动失败";
            notifyListeners();
        }
    }

    private static Process spawnGeteventProcess(String suBin, String devPath) {
        try {
            ProcessBuilder pb = new ProcessBuilder(suBin);
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            OutputStream os = proc.getOutputStream();
            // 使用 exec 直接以 getevent 替换 su shell，销毁 Process 时立即干净退出无孤儿进程
            String cmd = "exec getevent " + devPath + "\n";
            os.write(cmd.getBytes(StandardCharsets.UTF_8));
            os.flush();
            try { os.close(); } catch (Throwable ignored) {}
            return proc;
        } catch (Throwable e) {
            LogStore.warn("[Root 电源键直通] 启动 getevent(" + devPath + ") 异常: " + e.getMessage());
            return null;
        }
    }

    private static void startReaderThread(Context ctx, Process proc, InputNode node, int mySeq) {
        final long startedAt = SystemClock.uptimeMillis();
        Thread t = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (mySeq != sessionSeq || !desiredRunning) break;
                    parseEventLine(ctx, line);
                }
            } catch (Throwable ignored) {
            } finally {
                destroyQuietly(proc);
                boolean shouldRestart = false;
                long retryDelayMs = 2500L;
                synchronized (LOCK) {
                    runningProcs.remove(proc);
                    if (mySeq == sessionSeq && desiredRunning && node.hasPower) {
                        active = false;
                        long aliveMs = SystemClock.uptimeMillis() - startedAt;
                        if (aliveMs < 4000L) {
                            consecutiveFails++;
                        } else {
                            consecutiveFails = 0;
                        }
                        if (consecutiveFails <= MAX_CONSECUTIVE_FAILS) {
                            shouldRestart = true;
                            retryDelayMs = Math.min(15000L, 2000L * Math.max(1, consecutiveFails));
                            lastStatusMessage = "通道中断，正在自动重连…";
                        } else {
                            lastStatusMessage = "连续重连失败，请点击自检授权后重试";
                            LogStore.warn("[Root 电源键直通] 底层 getevent 连续异常退出，已暂停自动重连");
                        }
                    }
                }
                notifyListeners();
                if (shouldRestart) {
                    MAIN.postDelayed(() -> {
                        if (desiredRunning && shouldRun(ctx)) {
                            CTRL_EXEC.execute(() -> startInternalIfNeeded(ctx));
                        }
                    }, retryDelayMs);
                }
            }
        }, "gvoice-ev-" + node.path.replace("/dev/input/", ""));
        t.setDaemon(true);
        t.start();
    }

    private static void parseEventLine(Context ctx, String raw) {
        if (raw == null || raw.isEmpty()) return;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return;
        String[] parts = trimmed.split("\\s+");
        if (parts.length < 3) return;

        String type = parts[parts.length - 3];
        String code = parts[parts.length - 2];
        String val = parts[parts.length - 1];

        // 仅处理 EV_KEY (0001)
        if (!"0001".equals(type) && !"EV_KEY".equalsIgnoreCase(type)) return;

        boolean isDown = "00000001".equals(val) || "DOWN".equalsIgnoreCase(val) || "1".equals(val);
        boolean isUp = "00000000".equals(val) || "UP".equalsIgnoreCase(val) || "0".equals(val);
        if (!isDown && !isUp) return;

        if ("0074".equalsIgnoreCase(code) || "KEY_POWER".equalsIgnoreCase(code)) {
            handlePowerKeyEvent(ctx, isDown);
        } else if ("0073".equalsIgnoreCase(code) || "KEY_VOLUMEUP".equalsIgnoreCase(code)) {
            hwVolUpHeld = isDown;
            lastHwVolEventAtMs = SystemClock.uptimeMillis();
            if (isDown) {
                MAIN.removeCallbacks(powerLongPressTask);
            }
        } else if ("0072".equalsIgnoreCase(code) || "KEY_VOLUMEDOWN".equalsIgnoreCase(code)) {
            hwVolDownHeld = isDown;
            lastHwVolEventAtMs = SystemClock.uptimeMillis();
            if (isDown) {
                MAIN.removeCallbacks(powerLongPressTask);
            }
        }
    }

    private static void handlePowerKeyEvent(Context ctx, boolean isDown) {
        long now = SystemClock.uptimeMillis();
        if (isDown) {
            powerHeld = true;
            powerDownAtMs = now;
            powerLongFired = false;
            powerDownScreenWasOn = isScreenInteractive(ctx);
            MAIN.removeCallbacks(powerLongPressTask);

            if (!powerDownScreenWasOn) return;
            if (isInCall(ctx)) return;
            if (Prefs.isGuardLockscreen(ctx) && isKeyguardLocked(ctx)) return;
            if (hwVolUpHeld || hwVolDownHeld
                    || (now - lastHwVolEventAtMs) < VOL_COMBO_GUARD_MS
                    || VolumeKeyAccessibilityService.isAnyVolumeKeyActiveOrRecent(VOL_COMBO_GUARD_MS)) {
                return;
            }
            MAIN.postDelayed(powerLongPressTask, POWER_LONG_PRESS_MS);
        } else {
            powerHeld = false;
            powerDownScreenWasOn = false;
            powerLongFired = false;
            MAIN.removeCallbacks(powerLongPressTask);
        }
    }

    private static List<InputNode> discoverButtonNodes() {
        RootBridge.ExecResult r = RootBridge.execRoot("getevent -p 2>/dev/null", 4500);
        if (!r.ok || r.stdout.isEmpty()) {
            return Collections.emptyList();
        }
        List<InputNode> out = new ArrayList<>();
        String curPath = null;
        String curName = "";
        String curSection = "";
        boolean hasPower = false;
        boolean hasVol = false;
        boolean hasMtAbs = false;
        int keyCount = 0;

        for (String rawLine : r.stdout.split("\n")) {
            Matcher m = DEV_HEADER.matcher(rawLine);
            if (m.find()) {
                if (curPath != null) {
                    out.add(buildNode(curPath, curName, hasPower, hasVol, hasMtAbs, keyCount));
                }
                curPath = m.group(1);
                curName = "";
                curSection = "";
                hasPower = false;
                hasVol = false;
                hasMtAbs = false;
                keyCount = 0;
                continue;
            }
            if (curPath == null) continue;

            String trimmed = rawLine.trim();
            if (trimmed.startsWith("name:")) {
                int q1 = trimmed.indexOf('"');
                int q2 = trimmed.lastIndexOf('"');
                if (q1 >= 0 && q2 > q1) {
                    curName = trimmed.substring(q1 + 1, q2).trim();
                } else {
                    curName = trimmed.substring(5).trim();
                }
                continue;
            }
            if (trimmed.startsWith("KEY (0001):")) {
                curSection = "KEY";
                String rest = trimmed.substring("KEY (0001):".length()).trim();
                String[] toks = rest.isEmpty() ? new String[0] : rest.split("\\s+");
                for (String tok : toks) {
                    String clean = tok.replace("*", "").toLowerCase(Locale.ROOT);
                    if (clean.length() == 4 && isHex4(clean)) {
                        keyCount++;
                        if ("0074".equals(clean)) hasPower = true;
                        if ("0072".equals(clean) || "0073".equals(clean)) hasVol = true;
                    }
                }
                continue;
            }
            if (trimmed.startsWith("ABS (0003):")) {
                curSection = "ABS";
                if (containsMtAbsCode(trimmed)) hasMtAbs = true;
                continue;
            }
            if (trimmed.contains(" (00") || trimmed.startsWith("input props:") || trimmed.startsWith("events:")) {
                curSection = "";
                continue;
            }
            if ("KEY".equals(curSection)) {
                for (String tok : trimmed.split("\\s+")) {
                    String clean = tok.replace("*", "").toLowerCase(Locale.ROOT);
                    if (clean.length() == 4 && isHex4(clean)) {
                        keyCount++;
                        if ("0074".equals(clean)) hasPower = true;
                        if ("0072".equals(clean) || "0073".equals(clean)) hasVol = true;
                    }
                }
            } else if ("ABS".equals(curSection)) {
                if (containsMtAbsCode(trimmed)) hasMtAbs = true;
            }
        }
        if (curPath != null) {
            out.add(buildNode(curPath, curName, hasPower, hasVol, hasMtAbs, keyCount));
        }
        return out;
    }

    private static InputNode buildNode(String path, String name, boolean hasPower,
                                       boolean hasVol, boolean hasMtAbs, int keyCount) {
        String low = name == null ? "" : name.toLowerCase(Locale.ROOT);
        boolean badName = low.contains("touch") || low.contains("tp_") || low.contains("_tp")
                || low.contains("ts_") || low.contains("_ts") || low.contains("goodix")
                || low.contains("synaptics") || low.contains("focaltech") || low.contains("novatek")
                || low.contains("ilitek") || low.contains("sec_touch") || low.contains("oplus,touch")
                || low.contains("uinput") || low.contains("virtual") || low.contains("fingerprint")
                || low.contains("fpc") || low.contains("silead") || low.contains("egistec")
                || low.contains("headset") || low.contains("jack") || low.contains("earphone")
                || low.contains("accdet") || low.contains("bluetooth") || low.contains("avrcp")
                || low.contains("hall") || low.contains("lid") || low.contains("stylus")
                || low.contains("mouse") || low.contains("sensor");
        boolean isTouchOrSensor = hasMtAbs || badName;

        int score = 0;
        if (hasPower) {
            score += 50;
            if (low.contains("pwr") || low.contains("power") || low.contains("pon")) score += 80;
            if (low.contains("pmic")) score += 60;
            if (low.contains("kpd") || low.contains("keypad")) score += 55;
            if (low.contains("gpio")) score += 45;
            if (low.contains("key")) score += 20;
            if (keyCount > 0 && keyCount <= 12) score += 30;
            else if (keyCount > 32) score -= 40;
            if (isTouchOrSensor) score -= 200;
        }
        return new InputNode(path, name == null ? "" : name, hasPower, hasVol, isTouchOrSensor, keyCount, score);
    }

    private static List<InputNode> selectNodesToWatch(List<InputNode> all) {
        List<InputNode> powerCandidates = new ArrayList<>();
        for (InputNode n : all) {
            if (n.hasPower && !n.isTouchOrSensor) {
                powerCandidates.add(n);
            }
        }
        // 极端机型降级：若未命中纯按键名，仅在无多点触控 ABS 时兜底
        if (powerCandidates.isEmpty()) {
            for (InputNode n : all) {
                if (n.hasPower && n.powerScore > -100) {
                    powerCandidates.add(n);
                }
            }
        }
        Collections.sort(powerCandidates, new Comparator<InputNode>() {
            @Override
            public int compare(InputNode a, InputNode b) {
                return Integer.compare(b.powerScore, a.powerScore);
            }
        });

        List<InputNode> chosen = new ArrayList<>();
        Set<String> chosenPaths = new LinkedHashSet<>();
        if (!powerCandidates.isEmpty()) {
            InputNode primary = powerCandidates.get(0);
            chosen.add(primary);
            chosenPaths.add(primary.path);
            // 若存在第二个同样高分的独立硬件电源节点（罕见双键控），最多补挂 1 个
            if (powerCandidates.size() > 1 && powerCandidates.get(1).powerScore >= 120) {
                InputNode second = powerCandidates.get(1);
                if (chosenPaths.add(second.path)) {
                    chosen.add(second);
                }
            }
        }

        // 若主电源节点不含音量键，再补挂 1 个纯硬件音量键节点（仅用于电源+音量组合防误触，同样 0% 待机 CPU）
        boolean hasVolAlready = false;
        for (InputNode c : chosen) {
            if (c.hasVol) {
                hasVolAlready = true;
                break;
            }
        }
        if (!hasVolAlready && !chosen.isEmpty()) {
            InputNode bestVol = null;
            for (InputNode n : all) {
                if (n.hasVol && !n.isTouchOrSensor && !chosenPaths.contains(n.path) && n.keyCount <= 20) {
                    if (bestVol == null || n.keyCount < bestVol.keyCount) {
                        bestVol = n;
                    }
                }
            }
            if (bestVol != null) {
                chosen.add(bestVol);
            }
        }
        return chosen;
    }

    private static boolean containsMtAbsCode(String line) {
        String low = line.toLowerCase(Locale.ROOT);
        return low.contains("0035") || low.contains("0036") || low.contains("002f") || low.contains("0039");
    }

    private static boolean isHex4(String s) {
        if (s.length() != 4) return false;
        for (int i = 0; i < 4; i++) {
            char c = s.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!ok) return false;
        }
        return true;
    }

    private static boolean isScreenInteractive(Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static boolean isKeyguardLocked(Context ctx) {
        try {
            KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
            return km != null && km.isKeyguardLocked();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isInCall(Context ctx) {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            int mode = am.getMode();
            return mode == AudioManager.MODE_RINGTONE
                    || mode == AudioManager.MODE_IN_CALL
                    || mode == AudioManager.MODE_IN_COMMUNICATION;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void destroyQuietly(Process p) {
        if (p == null) return;
        try {
            p.destroyForcibly();
        } catch (Throwable ignored) {
            try { p.destroy(); } catch (Throwable ignored2) {}
        }
    }

    private static void notifyListeners() {
        MAIN.post(() -> {
            for (StateListener l : LISTENERS) {
                try {
                    l.onPowerWatcherStateChanged();
                } catch (Throwable ignored) {}
            }
        });
    }

    private static String joinStrings(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }
}
