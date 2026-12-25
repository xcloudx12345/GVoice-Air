"""Run after apply_i18n.py. Exercise generated dispatch with Android calls replaced by recorders."""
from pathlib import Path
import subprocess
import tempfile

base = Path('src/com/gvoice/air')
engine = (base / 'engine/GoogleTriggerEngine.java').read_text()
service = (base / 'service/VolumeKeyAccessibilityService.java').read_text()
prefs = (base / 'core/Prefs.java').read_text()


def method(name):
    start = engine.index('    private static TriggerResult ' + name + '(')
    return engine[start:engine.index('\n    }', start) + 6]


# Use the actual generated expressions which decide whether to queue a force-stop.
voice = service.split('releaseDomesticAssistantMic();', 1)[1].split('launchAfterOemWindowGone(', 1)[0]
circle = service.split('launchAfterOemWindowGone(pkg, Prefs.TARGET_CTS,', 1)[0].rsplit('long backMs =', 1)[1].split(';', 1)[1]
constants = '\n'.join(line for line in prefs.splitlines() if 'public static final String ENGINE_' in line or 'public static final String TARGET_CTS ' in line)
source = '''
class Check {
    static class Context {}
    static class Build { static class VERSION { static int SDK_INT = 37; } }
    static class SystemClock { static long elapsedRealtime() { return 0; } }
    static class Prefs {
        CONSTANTS
        static String getEngineMode(Context c) { return mode; }
    }
    static class ShizukuBridge {
        static boolean isGranted() { return granted; }
        static int getServerUid() { return 2000; }
    }
    static class AssistantSetupHelper {
        static String PKG_GOOGLE = "google";
        static boolean isGoogleDefaultAssistant(Context c) { return true; }
        static boolean hasPkg(Context c,String p) { return true; }
        static String readSecure(Context c,String key) { return PKG_GOOGLE; }
        static boolean switchDefaultAssistantPrivileged(Context c,String p) { throw new AssertionError(); }
    }
    static class TriggerResult {
        boolean ok;
        TriggerResult(boolean b, Object... args) { ok = b; }
    }
    static String mode, success, calls;
    static boolean root, granted, stopped;
    static boolean isRootActive(Context c) { return root; }
    static boolean invoke(String route) { calls += route; return success.equals(route); }
    static boolean tryVisSessionWithRetry(boolean cts,boolean proxy,int n,StringBuilder t) {
        assert cts; return invoke((proxy ? "S" : "D") + n);
    }
    static boolean tryContextualSearchService(Object... a) { return invoke("C"); }
    static boolean tryGoogleLensIntent(Object... a) { return invoke("L"); }
    static boolean tryPrivilegedKeyAssist(Object... a) { return invoke("K"); }
    static boolean tryGeminiDirectIntent(Object... a) { return invoke("G"); }
    static boolean tryGoogleVoiceIntent(Object... a) { throw new AssertionError(); }
    static int elapsed(long t) { return 0; }
    static void logResult(Object... a) {}
    static TriggerResult finishOk(Object... a) { return new TriggerResult(true); }
    static TriggerResult finishFail(Object... a) { return new TriggerResult(false); }
    DISPATCH
    static boolean isSafeToForceStopCirclePkg(String p) { return true; }
    static boolean forceStopOemPackage(Object... a) { stopped = true; return true; }
    static String pkg = "com.miui.voiceassist";
    static long now;
    static void voice(String replaceTargetId) { VOICE }
    static void circle() { CIRCLE }
    static void check(String m, String win, String expected) {
        mode = m; success = win; calls = "";
        TriggerResult r = runCircleToSearch(new Context(), "cts", "test", false, 0);
        assert calls.equals(expected) && r.ok == !win.isEmpty() : m + " expected " + expected + " got " + calls;
    }
    public static void main(String[] args) {
        if (args.length > 0) {
            voice("cts"); assert !stopped : "CTS via voice stopped XiaoAI";
            circle(); assert !stopped : "CTS via circle stopped OEM";
            voice("voice"); assert stopped : "voice lost optional cleanup";
            return;
        }
        granted = true;
        check("vis_shizuku", "S2", "S2"); check("vis_shizuku", "", "S2");
        check("vis_direct", "D3", "D3"); check("vis_direct", "", "D3");
        check("google_intent", "L", "L"); check("shizuku_key", "K", "K");
        check("gemini_direct", "G", "G"); check("cs_service", "C", "C");
        check("auto", "D3", "D3"); check("auto", "S2", "D3S2");
        check("auto", "L", "D3S2L"); check("auto", "", "D3S2L");
        root = true; check("auto", "C", "C"); check("auto", "D3", "CD3");
        root = false; granted = false; check("auto", "L", "D3L");
    }
}
'''.replace('DISPATCH', method('runCircleToSearch') + method('runSingleGoogleMode')).replace('CONSTANTS', constants).replace('VOICE }', voice + '\n}').replace('CIRCLE }', circle + '\n}')
with tempfile.TemporaryDirectory() as tmp:
    Path(tmp, 'Check.java').write_text(source)
    subprocess.run(['javac', '--release', '11', 'Check.java'], cwd=tmp, check=True)
    results = [subprocess.run(['java', '-ea', 'Check', *args], cwd=tmp) for args in ([], ['cleanup'])]
    for r in results:
        r.check_returncode()
    print('CTS dispatch and OEM cleanup checks passed')
