#!/usr/bin/env python3
"""Apply English / Vietnamese in-app language support to GVoice Air.

Run inside GitHub Actions on a fresh checkout. Idempotent: a second run
detects the already-applied state and exits cleanly.

Design:
- Generates src/com/gvoice/air/core/Lang.java holding zh -> en and zh -> vi
  maps (from tools/i18n_map.json). Lang.t() translates at display time only;
  source strings used for OEM-assistant window matching are never modified.
- Wraps display sinks (setText/setTitle/setMessage/buttons/Toast/
  notification/tile label/Canvas drawText+measureText) with Lang.t(...).
- Adds a "Language / Ngôn ngữ" card with English / Tiếng Việt pill selector
  at the top of the Settings page; switching rebuilds the UI immediately.
- Default language: English. Choice persists in SharedPreferences.
- Repoints the update checker at this fork and bumps version to
  1.9.7-envi (versionCode 198).
- Writes res/values (en), res/values-en and res/values-vi strings.
"""
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAP_PATH = os.path.join(ROOT, "tools", "i18n_map.json")
LANG_JAVA = os.path.join(ROOT, "src/com/gvoice/air/core/Lang.java")
APPLIED_MARKER = "GVoice Air i18n (en/vi) applied"

EXTRA_ENTRIES = {
    # Changelog replacement entry (source keys are Chinese, translated by Lang.t)
    "双语版": {"en": "Bilingual build", "vi": "Bản song ngữ"},
    "新增语言菜单：English / Tiếng Việt": {
        "en": "New language menu: English / Tiếng Việt",
        "vi": "Thêm menu ngôn ngữ: English / Tiếng Việt",
    },
    "设置页顶部新增「Language / Ngôn ngữ」卡片，可在 English 与 Tiếng Việt 之间即时切换，默认 English，选择会被记住。": {
        "en": "A \"Language / Ngôn ngữ\" card at the top of Settings switches the interface between English and Tiếng Việt instantly. English is the default and your choice is remembered.",
        "vi": "Thẻ \"Language / Ngôn ngữ\" ở đầu trang Cài đặt giúp chuyển giao diện giữa English và Tiếng Việt ngay lập tức. Mặc định là English và lựa chọn của bạn sẽ được ghi nhớ.",
    },
    "官方助手识别关键词（如小爱同学）保持中文原文，仅界面文字随语言切换，拦截功能不受影响。": {
        "en": "OEM assistant detection keywords (such as 小爱同学) stay in Chinese; only interface text follows the selected language, so interception keeps working.",
        "vi": "Từ khóa nhận diện trợ lý hãng (như 小爱同学) giữ nguyên tiếng Trung; chỉ chữ trên giao diện đổi theo ngôn ngữ đã chọn nên chức năng chặn vẫn hoạt động bình thường.",
    },
    "基于上游 GVoice Air v1.9.7 的 fork 构建，更新检查已指向本 fork。": {
        "en": "Fork build based on upstream GVoice Air v1.9.7; update checks now point to this fork.",
        "vi": "Bản fork dựa trên GVoice Air v1.9.7 gốc; kiểm tra cập nhật đã trỏ về fork này.",
    },
}

SINKS_FIRST_ARG = [
    "setText", "setHint", "setTitle", "setMessage",
    "setPositiveButton", "setNegativeButton", "setNeutralButton",
    "setContentTitle", "setContentText", "setContentDescription",
    "setDescription", "setLabel", "drawText", "measureText",
]


def fail(msg):
    print("ERROR: " + msg, file=sys.stderr)
    sys.exit(1)


def read(path):
    if not os.path.isfile(path):
        fail("missing file: " + os.path.relpath(path, ROOT))
    with open(path, encoding="utf-8") as f:
        return f.read()


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)


def java_escape(s):
    out = []
    for ch in s:
        o = ord(ch)
        if ch == '"':
            out.append('\\"')
        elif ch == "\\":
            out.append("\\\\")
        elif ch == "\n":
            out.append("\\n")
        elif ch == "\r":
            out.append("\\r")
        elif ch == "\t":
            out.append("\\t")
        elif o < 0x20:
            out.append("\\u%04x" % o)
        else:
            out.append(ch)
    return "".join(out)


def unescape_literal(s):
    """Map keys are raw Java literal contents; convert \\n etc. to real chars
    so Lang.java keys match the runtime string values."""
    out = []
    i = 0
    while i < len(s):
        c = s[i]
        if c == "\\" and i + 1 < len(s):
            n = s[i + 1]
            mapping = {"n": "\n", "r": "\r", "t": "\t", '"': '"', "\\": "\\", "'": "'"}
            if n in mapping:
                out.append(mapping[n])
                i += 2
                continue
            if n == "u" and i + 5 < len(s) + 1 and len(s) >= i + 6:
                try:
                    out.append(chr(int(s[i + 2:i + 6], 16)))
                    i += 6
                    continue
                except ValueError:
                    pass
        out.append(c)
        i += 1
    return "".join(out)


def load_maps():
    if not os.path.isfile(MAP_PATH):
        fail("missing tools/i18n_map.json")
    with open(MAP_PATH, encoding="utf-8") as f:
        data = json.load(f)
    en = {}
    vi = {}
    for src, pair in data.items():
        if not isinstance(pair, dict):
            continue
        key = unescape_literal(src)
        if pair.get("en"):
            en[key] = unescape_literal(pair["en"])
        if pair.get("vi"):
            vi[key] = unescape_literal(pair["vi"])
    for src, pair in EXTRA_ENTRIES.items():
        en[src] = pair["en"]
        vi[src] = pair["vi"]
    if len(en) < 300 or len(vi) < 300:
        fail("translation map suspiciously small: en=%d vi=%d" % (len(en), len(vi)))
    return en, vi


def gen_lang_java(en, vi):
    def puts(name, table):
        lines = []
        for k in sorted(table, key=lambda s: (-len(s), s)):
            lines.append('        %s.put("%s", "%s");' % (name, java_escape(k), java_escape(table[k])))
        return "\n".join(lines)

    return """package com.gvoice.air.core;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * In-app interface language: English (default) / Tiếng Việt.
 * %s.
 * Translation happens only at display time (Lang.t wraps setText/Toast/
 * dialog/notification/Canvas sinks). Source strings used to detect OEM
 * assistant windows (e.g. 小爱同学) are never modified, so interception
 * matching keeps working in both languages.
 */
public final class Lang {
    public static final String EN = "en";
    public static final String VI = "vi";
    private static final String PREFS = "gvoice_air_lang";
    private static final String KEY = "ui_language";

    private static volatile String current = EN;
    private static final Map<String, String> MAP_EN = new HashMap<>();
    private static final Map<String, String> MAP_VI = new HashMap<>();
    private static final List<String> KEYS_BY_LENGTH = new ArrayList<>();

    static {
%s
%s
        KEYS_BY_LENGTH.addAll(MAP_EN.keySet());
        for (String k : MAP_VI.keySet()) {
            if (!MAP_EN.containsKey(k)) KEYS_BY_LENGTH.add(k);
        }
        Collections.sort(KEYS_BY_LENGTH, (a, b) -> Integer.compare(b.length(), a.length()));
    }

    private Lang() {}

    public static void init(Context ctx) {
        if (ctx == null) return;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String v = sp.getString(KEY, EN);
            current = VI.equals(v) ? VI : EN;
        } catch (Throwable ignored) {
            current = EN;
        }
    }

    public static String current() {
        return current;
    }

    public static void set(Context ctx, String code) {
        current = VI.equals(code) ? VI : EN;
        if (ctx != null) {
            try {
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .edit().putString(KEY, current).apply();
            } catch (Throwable ignored) {}
        }
    }

    private static boolean hasCjk(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x3400 && c <= 0x9FFF) return true;
        }
        return false;
    }

    /** Translate a display string into the selected interface language. */
    public static String t(CharSequence cs) {
        if (cs == null) return null;
        String s = cs.toString();
        if (s.isEmpty() || !hasCjk(s)) return s;
        Map<String, String> map = VI.equals(current) ? MAP_VI : MAP_EN;
        String exact = map.get(s);
        if (exact != null) return exact;
        // Dynamically concatenated strings: replace known fixed fragments,
        // longest first, until no Chinese remains or fragments run out.
        String out = s;
        for (String key : KEYS_BY_LENGTH) {
            if (key.length() < 2) continue;
            if (!hasCjk(out)) break;
            if (out.contains(key)) {
                String val = map.get(key);
                if (val != null) out = out.replace(key, val);
            }
        }
        return out;
    }
}
""" % (APPLIED_MARKER, puts("MAP_EN", en), puts("MAP_VI", vi))


def split_args(s):
    out, depth, instr, esc, cur = [], 0, False, False, ""
    for c in s:
        if instr:
            cur += c
            if esc:
                esc = False
            elif c == "\\":
                esc = True
            elif c == '"':
                instr = False
            continue
        if c == '"':
            instr = True
            cur += c
        elif c in "([{":
            depth += 1
            cur += c
        elif c in ")]}":
            depth -= 1
            cur += c
        elif c == "," and depth == 0:
            out.append(cur)
            cur = ""
        else:
            cur += c
    if cur.strip():
        out.append(cur)
    return out


def find_call_args(txt, open_idx):
    """open_idx points at '('. Returns (args_string, close_idx)."""
    depth, instr, esc, in_char = 0, False, False, False
    i = open_idx
    while i < len(txt):
        c = txt[i]
        if instr:
            if esc:
                esc = False
            elif c == "\\":
                esc = True
            elif c == '"':
                instr = False
        elif in_char:
            if esc:
                esc = False
            elif c == "\\":
                esc = True
            elif c == "'":
                in_char = False
        else:
            if c == '"':
                instr = True
            elif c == "'":
                in_char = True
            elif c == "(":
                depth += 1
            elif c == ")":
                depth -= 1
                if depth == 0:
                    return txt[open_idx + 1:i], i
        i += 1
    return None, None


def wrappable(arg):
    a = arg.strip()
    if not a:
        return False
    if a.startswith("Lang.t(") or a.startswith("com.gvoice.air.core.Lang.t("):
        return False
    if re.match(r"^(R\.|android\.R\.|null$|true$|false$|\d|-\d|')", a):
        return False
    return True


def wrap_sinks(txt):
    """Wrap display-sink arguments with Lang.t(...). Returns (text, count)."""
    edits = []  # (start, end, replacement) over original text

    def consider(open_idx, arg_index):
        args_str, close_idx = find_call_args(txt, open_idx)
        if args_str is None:
            return
        args = split_args(args_str)
        if len(args) <= arg_index:
            return
        # locate arg span inside args_str
        pos = 0
        spans = []
        for a in args:
            idx = args_str.index(a, pos) if a else pos
            spans.append((idx, idx + len(a)))
            pos = idx + len(a)
        s0, s1 = spans[arg_index]
        raw = args[arg_index]
        stripped = raw.strip()
        lead = len(raw) - len(raw.lstrip())
        a_start = open_idx + 1 + s0 + lead
        a_end = a_start + len(stripped)
        if wrappable(stripped):
            edits.append((a_start, a_end, "Lang.t(" + stripped + ")"))

    for sink in SINKS_FIRST_ARG:
        for m in re.finditer(r"\." + sink + r"\s*\(", txt):
            consider(m.end() - 1, 0)
    for m in re.finditer(r"Toast\.makeText\s*\(", txt):
        consider(m.end() - 1, 1)
    for m in re.finditer(r"new\s+NotificationChannel\s*\(", txt):
        consider(m.end() - 1, 1)

    if not edits:
        return txt, 0
    edits.sort()
    out, last, count = [], 0, 0
    for s, e, rep in edits:
        if s < last:
            continue  # overlapping (nested sink) - keep outer edit only
        out.append(txt[last:s])
        out.append(rep)
        last = e
        count += 1
    out.append(txt[last:])
    return "".join(out), count


def patch_file(path, fn, required=True):
    txt = read(path)
    new = fn(txt)
    if new is None:
        if required:
            fail("patch anchor not found in " + os.path.relpath(path, ROOT))
        return False
    if new != txt:
        write(path, new)
    return True


def replace_once(anchor, replacement):
    def fn(txt):
        if replacement in txt:
            return txt
        if anchor not in txt:
            return None
        return txt.replace(anchor, replacement, 1)
    return fn


LANGUAGE_CARD_METHOD = '''
    private void buildLanguageCard(LinearLayout parent) {
        LinearLayout card = addGlassCard(parent, "Language / Ngôn ngữ",
                "Interface language · Ngôn ngữ giao diện", null, null);
        final String[] labels = {"English", "Tiếng Việt"};
        GlassUiKit.PillSegmentView seg = new GlassUiKit.PillSegmentView(
                this, theme, labels,
                com.gvoice.air.core.Lang.VI.equals(com.gvoice.air.core.Lang.current()) ? 1 : 0);
        seg.setOnSelectListener(i -> applyLanguage(i == 1 ? "vi" : "en"));
        card.addView(seg, topMarginLp(2));
    }

    private void applyLanguage(String code) {
        if (code.equals(com.gvoice.air.core.Lang.current())) return;
        com.gvoice.air.core.Lang.set(this, code);
        int savedTab = currentTab;
        logSubPageOpen = false;
        changelogSubPageOpen = false;
        unregisterSubPageBackCallback();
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

'''

CHANGELOG_REPLACEMENT = '''    private static final List<Release> RELEASES = Arrays.asList(
            new Release(
                    "v1.9.7-envi",
                    "双语版",
                    "新增语言菜单：English / Tiếng Việt",
                    Arrays.asList(
                            "设置页顶部新增「Language / Ngôn ngữ」卡片，可在 English 与 Tiếng Việt 之间即时切换，默认 English，选择会被记住。",
                            "官方助手识别关键词（如小爱同学）保持中文原文，仅界面文字随语言切换，拦截功能不受影响。",
                            "基于上游 GVoice Air v1.9.7 的 fork 构建，更新检查已指向本 fork。"
                    )
            )
    );'''


def main():
    en, vi = load_maps()

    manifest_path = os.path.join(ROOT, "AndroidManifest.xml")
    manifest = read(manifest_path)
    if APPLIED_MARKER in read(LANG_JAVA) if os.path.isfile(LANG_JAVA) else False:
        print("i18n already applied; nothing to do")
        return
    if 'android:versionName="1.9.7"' not in manifest and 'android:versionName="1.9.7-envi"' not in manifest:
        fail("unexpected versionName in AndroidManifest.xml")

    # 1. Lang.java
    write(LANG_JAVA, gen_lang_java(en, vi))
    print("generated Lang.java: en=%d vi=%d entries" % (len(en), len(vi)))

    # 2. Version + update-checker fork repoint
    manifest = manifest.replace('android:versionCode="197"', 'android:versionCode="198"')
    manifest = manifest.replace('android:versionName="1.9.7"', 'android:versionName="1.9.7-envi"')
    write(manifest_path, manifest)

    appmeta = os.path.join(ROOT, "src/com/gvoice/air/core/AppMeta.java")
    patch_file(appmeta, replace_once('VERSION_NAME = "1.9.7"', 'VERSION_NAME = "1.9.7-envi"'))
    patch_file(appmeta, replace_once("VERSION_CODE = 197", "VERSION_CODE = 198"))
    patch_file(appmeta, replace_once('GITHUB_OWNER = "ken-0819"', 'GITHUB_OWNER = "xcloudx12345"'))

    checker = os.path.join(ROOT, "src/com/gvoice/air/core/UpdateChecker.java")
    patch_file(checker, replace_once(
        "        String s = raw.trim();\n",
        "        String s = raw.trim();\n"
        "        if (s.startsWith(\"en-vi-\")) s = s.substring(6).trim();\n"
        "        else if (s.startsWith(\"en-\")) s = s.substring(3).trim();\n"))

    # 3. Changelog: single bilingual entry (translated at display time)
    changelog = os.path.join(ROOT, "src/com/gvoice/air/core/ChangelogRegistry.java")

    def swap_changelog(txt):
        if "v1.9.7-envi" in txt:
            return txt
        new, n = re.subn(
            r"    private static final List<Release> RELEASES = Arrays\.asList\(.*?\n    \);",
            CHANGELOG_REPLACEMENT.replace("\\", "\\\\"),
            txt, count=1, flags=re.S)
        return new if n == 1 else None
    patch_file(changelog, swap_changelog)

    # 4. Lang.init hooks
    gvoice_app = os.path.join(ROOT, "src/com/gvoice/air/core/GVoiceApp.java")
    patch_file(gvoice_app, replace_once(
        "    public void onCreate() {\n        super.onCreate();\n",
        "    public void onCreate() {\n        super.onCreate();\n        Lang.init(this);\n"))

    main_activity = os.path.join(ROOT, "src/com/gvoice/air/MainActivity.java")
    patch_file(main_activity, replace_once(
        "            ShizukuBridge.ensureHiddenApiBypass();",
        "            com.gvoice.air.core.Lang.init(this);\n            ShizukuBridge.ensureHiddenApiBypass();"))

    # 5. Language card in Settings + applyLanguage()
    def add_language_card(txt):
        if "buildLanguageCard(settingsRoot)" in txt:
            return txt
        anchor = "        buildEnvCard(settingsRoot);"
        if anchor not in txt:
            return None
        txt = txt.replace(anchor, "        buildLanguageCard(settingsRoot);\n" + anchor, 1)
        method_anchor = "    private void buildEnvCard(LinearLayout parent) {"
        if method_anchor not in txt:
            return None
        txt = txt.replace(method_anchor, LANGUAGE_CARD_METHOD + method_anchor, 1)
        return txt
    patch_file(main_activity, add_language_card)

    # 6. Wrap display sinks in every app source file + add Lang import
    total_wrapped = 0
    src_root = os.path.join(ROOT, "src/com/gvoice/air")
    for dp, _dn, fn in os.walk(src_root):
        for name in sorted(fn):
            if not name.endswith(".java"):
                continue
            path = os.path.join(dp, name)
            if os.path.abspath(path) == os.path.abspath(LANG_JAVA):
                continue
            txt = read(path)
            new, count = wrap_sinks(txt)
            if count:
                total_wrapped += count
                if "import com.gvoice.air.core.Lang;" not in new and \
                        "package com.gvoice.air.core;" not in new:
                    new = re.sub(r"(package [^;]+;\n)",
                                 r"\1\nimport com.gvoice.air.core.Lang;\n",
                                 new, count=1)
                write(path, new)
                print("wrapped %d display sinks in %s" % (count, os.path.relpath(path, ROOT)))
    print("total display sinks wrapped:", total_wrapped)
    if total_wrapped < 100:
        fail("too few display sinks wrapped (%d); aborting" % total_wrapped)

    # 7. strings.xml: default = English, plus values-en / values-vi
    strings_path = os.path.join(ROOT, "res/values/strings.xml")
    strings_xml = read(strings_path)
    entries = re.findall(r'<string name="([^"]+)">([^<]*)</string>', strings_xml)
    if not entries:
        fail("no <string> entries parsed from res/values/strings.xml")

    def render_strings(table):
        lines = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
        for name, value in entries:
            v = table.get(value, value)
            v = (v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                   .replace("'", "\\'"))
            lines.append('    <string name="%s">%s</string>' % (name, v))
        lines.append("</resources>")
        return "\n".join(lines) + "\n"

    write(strings_path, render_strings(en))
    write(os.path.join(ROOT, "res/values-en/strings.xml"), render_strings(en))
    write(os.path.join(ROOT, "res/values-vi/strings.xml"), render_strings(vi))
    print("strings.xml written: values(en) + values-en + values-vi, %d entries" % len(entries))

    # 8. Report remaining CJK literals (intentional detection keywords etc.)
    cjk = re.compile(r"[\u3400-\u9fff]")
    lit = re.compile(r'"((?:\\.|[^"\\])*)"')
    remaining = {}
    for dp, _dn, fn in os.walk(src_root):
        for name in sorted(fn):
            if not name.endswith(".java") or name == "Lang.java":
                continue
            path = os.path.join(dp, name)
            txt = read(path)
            n = sum(1 for m in lit.finditer(txt) if cjk.search(m.group(1)))
            if n:
                remaining[os.path.relpath(path, ROOT)] = n
    print("remaining CJK string literals by file (detection keywords / logs / comments in code):")
    for k in sorted(remaining):
        print("  %s: %d" % (k, remaining[k]))
    print("i18n applied OK: version 1.9.7-envi (198), default language English")


if __name__ == "__main__":
    main()
