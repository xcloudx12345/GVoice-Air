package com.gvoice.air.engine;

/** One CTS attempt. All times are uptime milliseconds. Only the service thread consumes events. */
public final class CtsWindowTrace {
    private final long started;
    private final long engineStart;
    private boolean expired;
    private long latestGoogleAt;
    private static volatile Seen recent;

    private static final class Seen {
        final String kind;
        final long at;
        final Seen previous;
        Seen(String kind, long at, Seen previous) {
            this.kind = kind;
            this.at = at;
            this.previous = previous;
        }
    }

    // Keep just two package transitions in memory, with no screen text or titles.
    public static void observe(String pkg, long at) {
        Seen last = recent;
        if (last != null && (at < last.at || last.kind.equals(pkg))) return;
        recent = new Seen(pkg, at, last == null ? null : new Seen(last.kind, last.at, null));
    }

    public static String before(String oemPkg, long now) {
        Seen last = recent;
        if (last != null && last.kind.equals(oemPkg)) last = last.previous;
        if (last == null || last.at > now) return "unknown";
        return category(last.kind) + " ageMs=" + (now - last.at);
    }

    private static String category(String pkg) {
        if ("com.miui.home".equals(pkg)) return "home";
        if ("com.android.systemui".equals(pkg)) return "systemui";
        if ("miui.systemui.plugin".equals(pkg)) return "plugin";
        if ("com.google.android.googlequicksearchbox".equals(pkg)
                || "com.google.android.apps.bard".equals(pkg)) return "google";
        if ("com.gvoice.air".equals(pkg)) return "gvoice";
        return "other";
    }
    private int googleStates;
    private int googleId = -1;
    private String googleClass = "";
    private boolean loggedSystem, loggedPlugin, loggedOther;
    private int removals;

    public CtsWindowTrace(long started) {
        this(started, started);
    }

    public CtsWindowTrace(long started, long engineStart) {
        this.started = started;
        this.engineStart = engineStart;
    }

    public String label() {
        return "CTS#" + started;
    }

    // Bound attribution, not launch latency. Events are observations, never a VIS close verdict.
    private boolean inRange(long at) {
        if (at < engineStart || expired) return false;
        if (at - engineStart > (googleStates == 0 ? 6000L : 20000L)) expired = true;
        return !expired;
    }

    public String state(long at, int id, boolean google, String pkg, String cls) {
        if (!inRange(at)) return null;
        String kind;
        if (google) {
            if (at < latestGoogleAt || (googleStates > 0 && id == googleId && cls.equals(googleClass))) return null;
            latestGoogleAt = at;
            googleId = id;
            googleClass = cls;
            if (googleStates >= 3) return null;
            googleStates++;
            kind = "google";
        } else if (googleStates == 0) {
            return null;
        } else if ("miui.systemui.plugin".equals(pkg)) {
            if (loggedPlugin) return null;
            loggedPlugin = true;
            kind = "system-plugin";
        } else if ("com.miui.home".equals(pkg) || "com.android.systemui".equals(pkg)) {
            if (loggedSystem) return null;
            loggedSystem = true;
            kind = "system";
        } else {
            if (loggedOther) return null;
            loggedOther = true;
            kind = "other";
        }
        return prefix(at, id) + "state=" + kind + " app=" + category(pkg)
                + (google ? " cls=" + safeClass(cls) : "");
    }

    public String removed(long at, int id) {
        if (!inRange(at) || at < latestGoogleAt || removals >= 2 || id < 0 || id != googleId) return null;
        removals++;
        googleId = -1;
        return prefix(at, id) + "removed cls=" + safeClass(googleClass);
    }

    private static String safeClass(String cls) {
        return cls.matches("[a-zA-Z0-9_.$]{1,180}") ? cls : "unknown";
    }

    /** Select the newest start, not a late event from an older attempt. LogStore is newest first. */
    public static String latest(java.util.List<String> lines) {
        java.util.regex.Pattern start = java.util.regex.Pattern.compile("\\[CTS#([0-9]+)\\] start ");
        for (String line : lines) {
            java.util.regex.Matcher m = start.matcher(line);
            if (!m.find()) continue;
            String id = m.group(1);
            StringBuilder result = new StringBuilder();
            for (int i = lines.size() - 1; i >= 0; i--) {
                String row = lines.get(i);
                if (row.contains("[CTS#" + id + "]") || row.contains("[OEM#" + id + "]")) {
                    result.append(row).append('\n');
                }
            }
            return result.toString();
        }
        return "";
    }

    private String prefix(long at, int id) {
        return "[" + label() + "] +" + (at - started) + "ms id=" + id + " ";
    }
}
