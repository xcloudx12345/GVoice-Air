import com.gvoice.air.engine.CtsWindowTrace;

// Run with javac --release 11 -d <out> src/com/gvoice/air/engine/CtsWindowTrace.java tests/CtsWindowTraceTest.java
// and java -ea -cp <out> CtsWindowTraceTest.
public final class CtsWindowTraceTest {
    public static void main(String[] args) {
        CtsWindowTrace t = new CtsWindowTrace(1000);
        assert t.state(999, 4, true, "google", "Gateway") == null;
        assert t.state(1010, 8, false, "app", "Activity") == null;
        String first = t.state(1020, 4, true, "google", "GoogleAppGatewayActivity");
        assert first.contains("CTS#1000") && first.contains("+20ms") && first.contains("id=4");
        assert t.state(1030, 4, true, "google", "GoogleAppGatewayActivity") == null;
        assert t.state(1040, 6, false, "miui.systemui.plugin", "Panel").contains("system");
        assert t.state(1050, 5, true, "google", "LensientActivity").contains("LensientActivity");
        assert t.removed(1055, 4) == null;
        assert t.removed(1056, -1) == null;
        assert t.removed(1060, 5).contains("removed");
        assert t.removed(1070, 5) == null;
        assert t.state(1080, 7, false, "app", "Activity").contains("other");
        assert t.state(1090, 7, false, "another", "Activity") == null;
        assert t.state(22000, 8, true, "google", "Late") == null;
        CtsWindowTrace next = new CtsWindowTrace(30000);
        assert next.state(37000, 3, true, "google", "Late") == null;
        CtsWindowTrace noisy = new CtsWindowTrace(40000);
        int count = 0;
        for (int i = 0; i < 100; i++) {
            if (noisy.state(40001+i, i, true, "google", "Class" + i) != null) count++;
        }
        assert count == 3;
        assert noisy.state(40500, 8, false, "com.miui.home", "Launcher").contains("system");
        assert noisy.removed(40501, 99).contains("id=99");
        CtsWindowTrace queued = new CtsWindowTrace(100, 500);
        assert queued.state(400, 3, true, "google", "stale") == null;
        assert queued.state(540, 3, true, "google", "Gateway").contains("+440ms");
        assert queued.removed(539, 3) == null;
        assert queued.removed(550, 3) != null;
        assert queued.state(580, 5, true, "google", "LensientActivity") != null;
        assert queued.removed(590, 5) != null;
        assert !queued.state(600, 2, false, "private.pkg", "Secret").contains("private");
        CtsWindowTrace.observe("com.miui.home", 1000);
        CtsWindowTrace.observe("com.miui.home", 1050);
        CtsWindowTrace.observe("oem", 1100);
        assert CtsWindowTrace.before("oem", 1200).equals("home ageMs=200");
        String report = CtsWindowTrace.latest(java.util.Arrays.asList("[OEM#9] late", "[CTS#10] result",
                "[CTS#10] start source=volume", "[OEM#10] back", "[CTS#9] start source=other", "unrelated"));
        assert report.equals("[OEM#10] back\n[CTS#10] start source=volume\n[CTS#10] result\n");
        assert CtsWindowTrace.latest(java.util.List.of("[CTS#1] orphan")).isEmpty();
        System.out.println("CTS window trace tests passed");
    }
}
