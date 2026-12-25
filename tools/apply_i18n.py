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
  1.9.10-envi (versionCode 208).
- Replaces the donate QR resource with the fork owner's MoMo / VietQR
  image (tools/donate_qr.b64, sha256-verified) as
  res/drawable-nodpi/donate_qr_combined.jpg, removing the upstream
  WeChat/Alipay .webp.nomedia so aapt2 sees one resource.
- Adds a "Manage intercept packages" button + multi-choice dialog in
  the official-assistant intercept card listing the whole effective
  voice/circle package list tagged (default)/(captured). Built-in OEM
  profile packages can be deleted too: deleted defaults are remembered
  in Prefs (intercept_removed_default_pkgs / _circle_pkgs) and the
  effective list everywhere is (profile defaults - removed defaults)
  + captured, computed in OemProfile.allInterceptPackages /
  allCircleInterceptPackages. "Reset default packages (keep captured)"
  clears only the removed-default records. The accessibility service
  re-reads Prefs on every event, so changes take effect immediately.
  Captured packages are marked "(captured)" in the package list text.
- 1.9.9 Circle to Search gesture fix: CTS always tries VIS Direct
  first (AUTO and manual Shizuku selection alike, 5 rebind retries
  after the assistant hot-switch); the VIS (Shizuku) channel sticks
  the swipe-up Home gesture on HyperOS after CTS closes
  (device A/B verified), so it is only a logged fallback. Voice
  channels unchanged. Hard denylist: launcher/Home, SystemUI,
  Settings, gesture/navigation and Google/Gemini packages are
  never intercepted or force-stopped, even if captured by mistake
  (com.miui.home used to slip through the capture filter because
  it does not contain "launcher"); denylisted captured entries are
  filtered out of the effective lists automatically.
- Repository renamed to xcloudx12345/GVoice-Air-EN-VI: AppMeta
  GITHUB_REPO, About credit/footer and README links point at the new
  name; update checks parse tag en-vi-v1.9.10 (cleanVer 1.9.10) and
  the fallback APK URL is GVoice-Air-1.9.10-envi.apk. The API asset
  picker prefers the asset matching the release version.
- 1.9.10 XiaoAI blur fix: after intercepting the OEM assistant the
  replacement AI used to launch on a fixed 130ms (voice) / 180ms
  (circle) delay while the force-stop ran async on bgExec, so Circle
  to Search (SHOW_WITH_SCREENSHOT) photographed the still-visible
  XiaoAI blur backdrop into its frozen background. Launch now waits
  until the OEM window is actually gone, with [拦截时序] timing logs.
  Code 205 speed pass (device verdict on 204: "chậm quá"): only a
  window actually covering the screen counts as visible (active, or
  large + not behind the active window; the stale-prone foregroundPkg
  fallback is trusted for 300ms max), poll 16ms starting immediately,
  30ms settle, guarded second BACK at 200ms, force-stop retry at
  320ms, 500ms timeout launch-anyway, and the Google default-assistant
  hot-switch is prepared in parallel during the wait. Typical launch
  <=350ms from intercept, worst ~500ms, fast path ~30-70ms.
  Code 206 root fix for the device-logged ~5.2s launch stall on 204
  (window gone +91..207ms, launch +5202..5378ms): elapsed was
  captured before isOemWindowVisible(), so ~5.05s sat inside that
  call -- win.getRoot() node query into the voiceassist process
  being force-stopped, blocking the main thread until the
  accessibility interaction timeout. The wait now tracks the
  intercepted window by id (event/scan windowId) and polls
  getWindows() only (system-server side, no getRoot anywhere in
  the poll) on a dedicated thread, with an independent 500ms
  main-handler deadline; launch is claimed exactly once.
  Code 207: device log on 206 showed speed fixed (window gone
  +251..397ms, launch +282..429ms) but the swipe-up Home gesture
  now sticks even on VIS Direct, which was clean before 1.9.10.
  Every 206 cycle fired the guarded second BACK at +200..215ms
  (it never ran on 204 -- main thread was stuck in getRoot --
  and did not exist before 1.9.10), and the force-stop retry
  sometimes landed after CTS had already launched (+439/+471ms
  vs launch +425ms). Both are removed: the first BACK + first
  force-stop already kill the XiaoAI window in 251..397ms on
  device, so the wait just polls to window-gone / 500ms timeout
  and launches, firing no further BACK or force-stop. That
  restores the upstream action set (one BACK, one force-stop)
  on the intercept -> CTS path; nothing in the app acts after
  launch except the passive CTS diagnostic window log.
  Code 208: device verdict on 207 -- manual VIS Direct and manual
  VIS (Shizuku) (Direct-first override) no longer stick, but AUTO
  still sticks the swipe-up Home gesture. Code audit: on a non-root
  device with Direct succeeding, AUTO's only extra branches vs the
  manual modes were the CSService attempt (AUTO + Root/UID 0 only,
  never reached with ordinary Shizuku) and the Lens intent fallback
  (only after Direct+Shizuku fail, not in the device log), so
  neither explains the AUTO cycle that stuck; the remaining
  AUTO/manual deltas are state/order (hot-switch shell writes when
  Google was not yet default, residual gesture state). AUTO CTS is
  nevertheless collapsed onto the exact clean manual path: no
  CSService attempt in AUTO (manual CSService mode untouched), no
  Lens fallback in AUTO/manual-Shizuku, hot-switch only when Google
  is not already the default assistant (internal Settings.Secure
  check, no shell rewrite when already correct), Direct x5, then
  logged Shizuku fallback; manual Direct stays Direct-only. Every
  CTS cycle now logs its path + default-assistant state + hot-switch
  step, and the parallel hot-switch preparation during the OEM
  wait logs skip/switch/fail with ms, so a still-sticking AUTO
  cycle names the exact step that differed from manual.
- Layout guards for longer EN/VI text: status pills are capped at 56% of
  screen width and wrap to 2 lines so row labels keep ~40%+; grid/icon/
  segment buttons wrap to 2 lines instead of ellipsizing on one line.
- Writes a fixed CI test keystore (scripts/gvoice-air.jks, alias
  gvoiceair / pass gvoiceairpass, matching build.sh) so every CI build
  shares one signature and installs over the previous CI build. This is a
  public test key for this personal fork, not a release signing key.
- Adds an About card at the bottom of Settings (what the app does,
  two-layer credit: upstream ken-0819/GVoice-Air Apache-2.0 + this
  English/Tiếng Việt fork, fork repo / release / issues / upstream
  buttons, MoMo/VietQR donate note), appends the fork repo to the
  Settings footer, drops the unused upstream DOUYIN_ID from AppMeta,
  and fixes the UpdateChecker fallback APK URL to the fork asset name
  (GVoice-Air-<version>-envi.apk).
- Writes res/values (en), res/values-en and res/values-vi strings.
"""
import base64
import hashlib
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
    # About card (Settings bottom) + changelog notes for this fork build
    "关于": {"en": "About", "vi": "Giới thiệu"},
    "拦截官方助手，改唤你选的 AI · English / Tiếng Việt 双语版": {
        "en": "Intercept the stock assistant, invoke the AI you choose · English / Tiếng Việt build",
        "vi": "Chặn trợ lý hãng, gọi AI bạn chọn · Bản English / Tiếng Việt",
    },
    "GVoice Air 可拦截小爱同学等官方助手（喊唤醒词或长按电源键），改唤 Gemini、ChatGPT、Claude 等你选的 AI；支持 Root / 免 Root（Shizuku + 无障碍）。": {
        "en": "GVoice Air intercepts the stock OEM assistant (such as XiaoAI — wake word or long-press power) and invokes the AI you choose instead: Gemini, ChatGPT, Claude and more. Works with Root or without Root (Shizuku + Accessibility).",
        "vi": "GVoice Air chặn trợ lý chính hãng như Tiểu Ái (hô từ khóa đánh thức hoặc nhấn giữ phím nguồn) và gọi AI bạn chọn thay thế: Gemini, ChatGPT, Claude... Hỗ trợ Root hoặc không Root (Shizuku + Trợ năng).",
    },
    "当前版本：": {"en": "Version: ", "vi": "Phiên bản: "},
    "上游原作：ken-0819/GVoice-Air（Apache-2.0）": {
        "en": "Upstream: ken-0819/GVoice-Air (Apache-2.0)",
        "vi": "Bản gốc (upstream): ken-0819/GVoice-Air (Apache-2.0)",
    },
    "双语版：xcloudx12345/GVoice-Air-EN-VI（English / Tiếng Việt）": {
        "en": "English/Tiếng Việt build: xcloudx12345/GVoice-Air-EN-VI",
        "vi": "Bản English/Tiếng Việt: xcloudx12345/GVoice-Air-EN-VI",
    },
    "默认包名也可删除，带一键恢复": {
        "en": "Built-in packages can now be deleted too, with one-tap reset",
        "vi": "Giờ xóa được cả gói mặc định, kèm khôi phục một chạm",
    },
    "「管理拦截包名」可删除默认与已捕捉的语音拦截/圈选替换包名，删除立即生效；删错点「恢复默认包名」即可找回默认包名，已捕捉包名不会被清掉。": {
        "en": "\"Manage intercept packages\" can delete built-in and captured voice/circle packages, effective immediately. Deleted one by mistake? \"Reset default packages\" brings the built-ins back without clearing your captured packages.",
        "vi": "\"Quản lý gói chặn\" xóa được cả gói mặc định lẫn gói đã bắt (chặn giọng nói/thay khoanh vùng), hiệu lực ngay. Xóa nhầm thì bấm \"Khôi phục gói mặc định\" để đưa gói mặc định quay lại, gói đã bắt không bị xóa.",
    },
    "仓库已更名为 GVoice-Air-EN-VI，更新检查与下载链接已同步。": {
        "en": "Repository renamed to GVoice-Air-EN-VI; update checks and download links updated to match.",
        "vi": "Repo đã đổi tên thành GVoice-Air-EN-VI; kiểm tra cập nhật và link tải đã đồng bộ theo tên mới.",
    },
    "修复圈选背景残留小爱模糊层": {
        "en": "Fixed XiaoAI blur lingering in the Circle to Search background",
        "vi": "Sửa lớp mờ Tiểu Ái còn sót trong nền Khoanh vùng tìm kiếm",
    },
    "拦截官方助手后改为等待其窗口真正消失（最长约0.5秒，消失后留30毫秒退场缓冲，只等真正遮住屏幕的窗口）再启动替代 AI，避免圈选截屏把小爱模糊背景一起拍进去；窗口已消失时几乎不增加延迟。日志新增[拦截时序]记录等待时长。": {
        "en": "After intercepting the stock assistant, the replacement AI now waits until the assistant window has actually disappeared (up to ~0.5s, plus a 30ms settle, and only for a window actually covering the screen) before launching, so Circle to Search no longer photographs the XiaoAI blur backdrop into its background. When the window is already gone there is almost no added delay. New [拦截时序] timing logs record the wait.",
        "vi": "Sau khi chặn trợ lý hãng, AI thay thế giờ chờ cửa sổ trợ lý biến mất thật (tối đa ~0,5 giây, cộng 30ms chờ hiệu ứng tắt, chỉ chờ cửa sổ thật sự che màn hình) rồi mới khởi động, để Khoanh vùng tìm kiếm không chụp dính lớp mờ Tiểu Ái vào nền nữa. Khi cửa sổ đã mất sẵn thì gần như không thêm độ trễ. Log mới [拦截时序] ghi lại thời gian chờ.",
    },
    "修复圈选后上滑 Home 手势卡住": {
        "en": "Fixed swipe-up Home gesture sticking after Circle to Search",
        "vi": "Sửa kẹt cử chỉ vuốt lên về Home sau Khoanh vùng tìm kiếm",
    },
    "圈选搜索固定优先 VIS 直调（自动与手动选 Shizuku 均如此）：VIS (Shizuku) 通道在 HyperOS 上会导致关闭圈选后上滑 Home 手势无反应，仅在直调失败时兜底并记录日志。Google 语音通道不受影响。": {
        "en": "Circle to Search always tries VIS Direct first (in AUTO and even when Shizuku is picked manually): the VIS (Shizuku) channel makes the swipe-up Home gesture stop responding after Circle to Search closes on HyperOS, so it is now only a logged fallback if Direct fails. Google Voice channels are unaffected.",
        "vi": "Khoanh vùng tìm kiếm luôn thử VIS Direct trước (cả AUTO lẫn khi chọn tay Shizuku): kênh VIS (Shizuku) làm cử chỉ vuốt lên về Home mất phản ứng sau khi tắt Khoanh vùng trên HyperOS, nên giờ chỉ dùng dự phòng kèm ghi log khi Direct thất bại. Kênh Google Voice không bị ảnh hưởng.",
    },
    "安全名单：启动器/Home、SystemUI、设置与 Google/Gemini 包名永不被拦截或 force-stop，即使误捕捉也会自动忽略，避免误杀手势与启动器。": {
        "en": "Safety denylist: launcher/Home, SystemUI, Settings and Google/Gemini packages are never intercepted or force-stopped; even if captured by mistake they are ignored automatically, so the gesture and launcher can no longer be killed by accident.",
        "vi": "Denylist an toàn: gói launcher/Home, SystemUI, Settings và Google/Gemini không bao giờ bị chặn hay force-stop; kể cả tự bắt nhầm cũng tự động bị bỏ qua, không còn giết nhầm cử chỉ và launcher.",
    },
    "注：圈选搜索固定优先 VIS 直调；VIS (Shizuku) 通道在 HyperOS 上可能导致上滑 Home 手势卡住，仅在直调失败时兜底。语音通道不受影响。": {
        "en": "Note: Circle to Search always tries VIS Direct first; the VIS (Shizuku) channel can stick the swipe-up Home gesture on HyperOS, so it is only a fallback if Direct fails. Voice channels are unaffected.",
        "vi": "Lưu ý: Khoanh vùng tìm kiếm luôn thử VIS Direct trước; kênh VIS (Shizuku) có thể làm kẹt cử chỉ vuốt lên về Home trên HyperOS nên chỉ dùng dự phòng khi Direct thất bại. Kênh giọng nói không bị ảnh hưởng.",
    },
    "捐赠为 MoMo / VietQR，在上方「捐赠支持」中查看。": {
        "en": "Donations are via MoMo / VietQR — see Donate & support above.",
        "vi": "Ủng hộ qua MoMo / VietQR — xem mục Ủng hộ ở trên.",
    },
    "打开双语版仓库": {"en": "Fork repository", "vi": "Kho bản song ngữ"},
    "下载最新版": {"en": "Download latest", "vi": "Tải bản mới nhất"},
    "反馈问题（Issues）": {"en": "Report an issue", "vi": "Báo lỗi (Issues)"},
    "查看上游原作": {"en": "Upstream original", "vi": "Xem bản gốc"},
    "设置页底部新增「关于」卡片：功能说明、双层署名（上游原作 + 双语版）与仓库 / 下载 / 反馈 / 上游链接。": {
        "en": "New About card at the bottom of Settings: what the app does, two-layer credit (upstream + this bilingual build), and repository / download / issue / upstream links.",
        "vi": "Thêm thẻ Giới thiệu ở cuối trang Cài đặt: mô tả chức năng, ghi công hai lớp (bản gốc + bản song ngữ này) và link kho / tải bản mới / báo lỗi / bản gốc.",
    },
    "捐赠二维码已换为 MoMo / VietQR；已捕捉包名可在拦截卡片中逐个或全部删除，默认包名不受影响。": {
        "en": "Donate QR is now MoMo / VietQR. Captured packages can be deleted individually or all at once in the intercept card; built-in packages are untouched.",
        "vi": "Mã QR ủng hộ đã đổi sang MoMo / VietQR. Gói đã bắt có thể xóa từng mục hoặc xóa tất cả trong thẻ chặn trợ lý; gói mặc định không bị ảnh hưởng.",
    },
}

# Fixed CI test keystore (PKCS12, alias "gvoiceair", password
# "gvoiceairpass" as expected by build.sh). Public test key for this
# personal fork only; it exists so consecutive CI builds share one
# signature and can install over each other.
KEYSTORE_B64 = (
    "MIIKugIBAzCCCmQGCSqGSIb3DQEHAaCCClUEggpRMIIKTTCCBbQGCSqGSIb3DQEHAaCCBaUEggWh"
    "MIIFnTCCBZkGCyqGSIb3DQEMCgECoIIFQDCCBTwwZgYJKoZIhvcNAQUNMFkwOAYJKoZIhvcNAQUM"
    "MCsEFEFPEQh4Ilz0ayIrUnUJZzC05o5eAgInEAIBIDAMBggqhkiG9w0CCQUAMB0GCWCGSAFlAwQB"
    "KgQQZBpgRp+O9gyvjfVmAF34vwSCBNAV5iJDTYiQWJKFSY7/L2Uu7aXf6RsGZS2xhKDgbGoOou8E"
    "zWxfQmXPi/9sbl5iM/AO6E8+pw5GVNDUSsRY2TB5nJZnaJ2cm+zllkcd1fFeoTqdsqhzatZa43ut"
    "KYkXb4b6I305iySmGdllgMLcO3GXm/x5lksovadcWqGy4PzFfrpx9JqwpunRuEbixnfzBghOWxsD"
    "95bBQZjdd06kBSrRRcYIkak4+KM0NmZVuq4c5DDtSKt75XHw77pQNbwpDXkUaYI4ruT7F/dpY9iP"
    "cY6t3k74N4oSCzy+0m5tmvs0mwYJgDFLhdSMVZZakh9a/QDSuQcM+uTxbsftvhTxrJRLrMKWlmBi"
    "sZkwLdT2sGiN3m2/5ZCoHD6ZZhmHbZCPUR4kwc/IagK0oZaB0XQeGgjGFr5jyP19nkLgAkIKu8km"
    "M+osdZZtUs0IsIAnmtimqOjXNuaWD1rVzxSqBDhE1akzBRcp6nuUbaGdRTnV+MU5C9aJnlesvS+S"
    "KD9wv5kVoSkjOGOuU0pOjnoD5cFrSUkeoQQfpuxZfxitibZszZ+2/S8otmWhEFzg6Bs3xHETXw4g"
    "wvjl5jY2jc31eAeG8iErtvXZJFAcfOGEvzLX1HKTAmSp+hTU9p6MNdDxH8zBNf7TxRWy1/wPPRmb"
    "UYyis4Yw7qR26GmTxVVh4nELNncuTdR4pFH0utHBC+RorcfTOpNKKkFcKjCmWHGqeEjULaWJ3ZVC"
    "nAl9Qv7DJpBHpKoiK2csWjHsXnjZauEG1msrR3wx4lhSzHBePWSzw81GUdHdJERwuKXzLosRuRRs"
    "dvJ3wAM9X4boMcZ3/XLUz/StfBb9WnYUqZp0IA770rnhqC2Ajl268+YR7GxUEn17kTT0JaUu+RP8"
    "rQUiUDt8iCCDKLup9Jn9o9nul3XJiigJR7iECRT84yIi8+cs5BiutVWtzieH2xRxhULKXj/R3N5c"
    "WvbhQrL3HOUcTReheF3EX5DU1PKkIoKQL0sGu89bqb65kdRN50rZndRFs8K1/84kwwUPQcFpUA1A"
    "3R0AW7nJXXoZRIygFeFo0fI+2oScIiDUFiOdRqvYgCGMnFRpSoaNWWs57reRGeivsZwd5DtmFN6j"
    "QPFeCQnqrNCJF2DwMcLDTkRsyJ1bLb+kxN/oNh+nQoPloYShwvaT4HImrOAqBrSEEdcDdb5tgOBc"
    "UTmHYMwCGI3dqeUeiKOim259+d1J8hmjGskDo+2CKqTG2UerAyKLj+3ECf2wskXZiirz/S6qckEj"
    "YuEaxyHAoIHapZbDXWwFmS8DyXyvt5Bbk8i8vTL5q9o2M3pFBpwJOFl8Z4T2N6VLtNHlbLtzpSBv"
    "iMBqvrg8pL/Lw5AcV89NnN7wfDKkmI1ICueCMMYk+s8FRLDT1zhuUzUYkCj7dXGSFOOgbpYsxDWz"
    "L6nx8F9++FYMvY3AAMORoKqXbz2iDp6XNEKmMu4QX6BeDet2kFX1t70NkOVGIGEdPrCQ2GnLbRGE"
    "xRF7mtMOWd62YxCRtB5SlrI6a05z2cEhXMS5TqhEuZ54tg5Zlm2OHrsg6Yf0/subBSW+9KVUKV8C"
    "7rLwHlvLrz24diIdirSFSyZnGxyGC7tnsUprvdUFC5BxAH3Oo9OcWJ95rdZ0GR2H4Zphw73OWfuq"
    "5jFGMCEGCSqGSIb3DQEJFDEUHhIAZwB2AG8AaQBjAGUAYQBpAHIwIQYJKoZIhvcNAQkVMRQEElRp"
    "bWUgMTc5ODE3MjA4Mjg4OTCCBJEGCSqGSIb3DQEHBqCCBIIwggR+AgEAMIIEdwYJKoZIhvcNAQcB"
    "MGYGCSqGSIb3DQEFDTBZMDgGCSqGSIb3DQEFDDArBBS3GH292AHVoyxUw5cpQOES47z4FgICJxAC"
    "ASAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoEEJTu48tOS7EGwqMyCfbr9lGAggQA1b4/2PyJ"
    "OErNJcFEN7BDtxqRVzqzSkghXqhUqBwqeotYamJFijO8EuXF45fPlwFhEq15zd134jvd/WM8DbmO"
    "N9qqcIVUzUJHIMjDjXmOcABnF+9YUt1COAYYmDdHp/iINSEbqZBbytbwS/ZO8CZ1moy5SZQh3+Ec"
    "v5fZHl6ZOkL0lC9jMzHW/fDgXgT3mUc0G98c5N77vHY33huIUDU5awd45R+l9y1Pt6ALsLcHUQdc"
    "qQy7G0F30WqIc4wJ/rt5E0oqqf0X1IA1Rfj1xs1Hf6ax91lf8p6QA6iNWAZL9QItF9/2b49O9aTB"
    "N6i0FjOZuUhnK+zIohdfWOwEc4oYMlpih+5iTRz5oGi8FCMOOs31pOAuSCOFmqxVvvwexUVOchMj"
    "thktR86NxXfrCb9Xl1kdMFNILyLA92M6nhSCJAZy0KHgPQq0kL3ia2Ad8jbN0KdLqJmtAviQtZPf"
    "YiKPB6Dex+ujqqlW2Ic53S79llP3t90Y9FlalN/QcbeJyg6WBBP0HOePylr6xXoAbOgu8LlVb3cz"
    "cmdU7PRagcNqPbdpEgTDj7jUTJRxGSFx1FbDNbPAXZdmWulfEFms70Wr+DsCHtcCLSNlrPCz9ls1"
    "jLU8S1bVT+NkdtnYUNMOuDsaSwc8fvb/8T7KVUQocU8e6Zw4mb0kXtnlATzYqajXCMWiJ6bdXCY3"
    "ErDhz4dZgg/nibh7Qf6wB5FwQVsoAkq91bB/2Zt6syptzwKinUd3qvK7Cq57wgy/Nd9f3RtxPI8T"
    "WthmkcEg590fLRLEeUxACVMQU8TF1nf7DG5jjGlevX+pOk18CZuDlFoo6Q6biHNwJYtHbwDZvdo8"
    "7B5TiEUceYkQBbI38HcyTKgr96LX8FkFdJQgTIRddAqoo/VY4Rxp+acBxdOjpyzRCve7tKuk5yy2"
    "LJ14AuvRFx30Lntz4WUgPVIzCMLhVPQtRZJTXLJkfmkNNqlWIaXnIPIkp6oKV2W66lVqUkQTIIS4"
    "61UWWtSpHL3jFtYdySEexUcD2NUMXA7ZS2ENVMnAPmibejVi4H1TXGiqakA51wj3b3Ek8cozjs92"
    "Gw7rvGPlA3oAhd0KdooX4wmwOqymYpqaB5CkWbcwQQo8jzPe8QL4YHT0vmrpTbjJcXSckhTy4i4D"
    "faKSRLsSFe/pQYVWPzYV+EmvmtH1lt7S67hInihMyN81fFChkVB1PqTxIxhIwt0BYTkfBuu9igR/"
    "ijDdaXOb6vdVNQ8zzV5CvfORtDI1OvSRGDYNfRXwfJE9qTesSuLyjDuGbhz2ebuaTAHqrJbPRty+"
    "oE36wsjHzmUAy8k4taEKKN3SQeO5AvUkJxV2FKuz9huUVE4vWqQ0nlY2L70/U6QAjDBNMDEwDQYJ"
    "YIZIAWUDBAIBBQAEIB4LQrg2ipoiDQH7IAcRMYJvXK5wK88kunxOjKNtCukHBBS7pApxx0+VRTAj"
    "bA1llT+DQ9oBaAICJxA="
)


def write_ci_keystore():
    path = os.path.join(ROOT, "scripts", "gvoice-air.jks")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(base64.b64decode(KEYSTORE_B64))
    print("wrote fixed CI test keystore:", os.path.relpath(path, ROOT))


# Fork owner's MoMo / VietQR donate image, kept as base64 text because the
# GitHub connector cannot push binary files. Decoded and sha256-verified
# in CI, then written over the upstream donate QR resource.
DONATE_QR_B64_PATH = os.path.join(ROOT, "tools", "donate_qr.b64")
DONATE_QR_SHA256 = "aa0eefca425bbcb610f69dd4f48d7df7a13da6d1ae1ef78f6762232403abe8de"


def write_donate_qr():
    if not os.path.isfile(DONATE_QR_B64_PATH):
        fail("missing tools/donate_qr.b64")
    with open(DONATE_QR_B64_PATH, encoding="utf-8") as f:
        data = base64.b64decode(f.read())
    digest = hashlib.sha256(data).hexdigest()
    if digest != DONATE_QR_SHA256:
        fail("donate QR sha256 mismatch: %s" % digest)
    res_dir = os.path.join(ROOT, "res", "drawable-nodpi")
    os.makedirs(res_dir, exist_ok=True)
    for old in ("donate_qr_combined.webp.nomedia", "donate_qr_combined.webp",
                "donate_qr_combined.png"):
        old_path = os.path.join(res_dir, old)
        if os.path.isfile(old_path):
            os.remove(old_path)
            print("removed upstream donate resource:", old)
    dest = os.path.join(res_dir, "donate_qr_combined.jpg")
    with open(dest, "wb") as f:
        f.write(data)
    print("wrote donate QR (MoMo/VietQR): %s, %d bytes, sha256 %s"
          % (os.path.relpath(dest, ROOT), len(data), digest))


MANAGE_PACKAGES_BUTTON = """
        TextView btnManagePkgs = makeGridActionButton("管理拦截包名", false);
        LinearLayout.LayoutParams bmpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        bmpLp.topMargin = dp(8);
        btnManagePkgs.setOnClickListener(v -> showManageInterceptPackagesDialog());
        card.addView(btnManagePkgs, bmpLp);
"""

MANAGE_PACKAGES_METHOD = """
    private void showManageInterceptPackagesDialog() {
        final boolean hasRemovedDefaults =
                !Prefs.getRemovedDefaultInterceptPackages(this).isEmpty()
                        || !Prefs.getRemovedDefaultCirclePackages(this).isEmpty();
        final List<String> labels = new ArrayList<>();
        final List<Boolean> isCircle = new ArrayList<>();
        final List<String> pkgs = new ArrayList<>();
        for (String p : oemProfile.allInterceptPackages(this)) {
            boolean isDefault = oemProfile.officialAssistantPkgs.contains(p);
            labels.add(com.gvoice.air.core.Lang.t("语音拦截：" + p)
                    + com.gvoice.air.core.Lang.t(isDefault ? "（默认）" : "（已捕捉）"));
            isCircle.add(false);
            pkgs.add(p);
        }
        for (String p : oemProfile.allCircleInterceptPackages(this)) {
            boolean isDefault = oemProfile.officialCirclePkgs.contains(p);
            labels.add(com.gvoice.air.core.Lang.t("圈选替换：" + p)
                    + com.gvoice.air.core.Lang.t(isDefault ? "（默认）" : "（已捕捉）"));
            isCircle.add(true);
            pkgs.add(p);
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), 0);
        TextView warn = new TextView(this);
        warn.setText("删除默认包名可能导致官方助手拦截失效；「恢复默认」可找回默认包名，且不会删除已捕捉的包名。");
        warn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        warn.setTextColor(theme.textSecondary);
        box.addView(warn);

        final android.widget.ListView list = new android.widget.ListView(this);
        list.setChoiceMode(android.widget.ListView.CHOICE_MODE_MULTIPLE);
        list.setAdapter(new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_list_item_multiple_choice, labels));
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                labels.isEmpty() ? ViewGroup.LayoutParams.WRAP_CONTENT : dp(300));
        listLp.topMargin = dp(8);
        box.addView(list, listLp);
        if (labels.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("当前拦截包名列表为空，可点下方「恢复默认」找回默认包名。");
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            empty.setTextColor(theme.textPrimary);
            box.addView(empty, topMarginLp(8));
        }

        android.widget.Button btnReset = new android.widget.Button(this);
        btnReset.setText("恢复默认包名（保留已捕捉）");
        btnReset.setAllCaps(false);
        btnReset.setSingleLine(false);
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        resetLp.topMargin = dp(10);
        box.addView(btnReset, resetLp);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("管理拦截包名")
                .setView(box)
                .setPositiveButton("删除所选", (d, which) -> {
                    boolean any = false;
                    for (int i = 0; i < pkgs.size(); i++) {
                        if (!list.isItemChecked(i)) continue;
                        any = true;
                        String p = pkgs.get(i);
                        if (isCircle.get(i)) {
                            if (oemProfile.officialCirclePkgs.contains(p)) {
                                Prefs.addRemovedDefaultCirclePackage(this, p);
                            }
                            Prefs.removeCustomCirclePackage(this, p);
                        } else {
                            if (oemProfile.officialAssistantPkgs.contains(p)) {
                                Prefs.addRemovedDefaultInterceptPackage(this, p);
                            }
                            Prefs.removeCustomInterceptPackage(this, p);
                        }
                    }
                    toast(com.gvoice.air.core.Lang.t(any ? "已删除所选包名" : "未选择任何包名"));
                    refreshInterceptInfo();
                })
                .setNeutralButton("全部清除", (d, which) -> {
                    for (String p : oemProfile.officialAssistantPkgs) {
                        Prefs.addRemovedDefaultInterceptPackage(this, p);
                    }
                    for (String p : oemProfile.officialCirclePkgs) {
                        Prefs.addRemovedDefaultCirclePackage(this, p);
                    }
                    Prefs.clearCustomInterceptPackages(this);
                    Prefs.clearCustomCirclePackages(this);
                    toast(com.gvoice.air.core.Lang.t(
                            "已清除全部拦截包名，可通过「恢复默认」找回默认包名"));
                    refreshInterceptInfo();
                })
                .setNegativeButton("取消", null)
                .create();
        btnReset.setOnClickListener(v -> {
            if (!hasRemovedDefaults) {
                toast(com.gvoice.air.core.Lang.t("已是默认包名，无需恢复"));
                return;
            }
            Prefs.resetRemovedDefaultPackages(this);
            toast(com.gvoice.air.core.Lang.t("已恢复默认包名（已捕捉包名保留）"));
            refreshInterceptInfo();
            dialog.dismiss();
        });
        dialog.show();
    }

"""

PREFS_REMOVED_DEFAULTS = """
    // --- 已删除的默认拦截包名（「恢复默认」= 清除这两组记录，已捕捉包名不受影响） ---
    private static Set<String> getPackageSet(Context ctx, String key) {
        Set<String> raw = sp(ctx).getStringSet(key, null);
        Set<String> out = new LinkedHashSet<>();
        if (raw != null) {
            for (String s : raw) {
                if (s != null && !s.trim().isEmpty()) out.add(s.trim());
            }
        }
        return out;
    }

    private static void putPackageSet(Context ctx, String key, Set<String> pkgs) {
        sp(ctx).edit().putStringSet(key, new LinkedHashSet<>(pkgs)).apply();
    }

    public static Set<String> getRemovedDefaultInterceptPackages(Context ctx) {
        return getPackageSet(ctx, "intercept_removed_default_pkgs");
    }

    public static void addRemovedDefaultInterceptPackage(Context ctx, String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return;
        Set<String> cur = getRemovedDefaultInterceptPackages(ctx);
        cur.add(pkg.trim());
        putPackageSet(ctx, "intercept_removed_default_pkgs", cur);
    }

    public static Set<String> getRemovedDefaultCirclePackages(Context ctx) {
        return getPackageSet(ctx, "intercept_removed_default_circle_pkgs");
    }

    public static void addRemovedDefaultCirclePackage(Context ctx, String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return;
        Set<String> cur = getRemovedDefaultCirclePackages(ctx);
        cur.add(pkg.trim());
        putPackageSet(ctx, "intercept_removed_default_circle_pkgs", cur);
    }

    /** 恢复默认：只清除「已删除的默认包名」记录，已捕捉的自定义包名原样保留。 */
    public static void resetRemovedDefaultPackages(Context ctx) {
        sp(ctx).edit()
                .remove("intercept_removed_default_pkgs")
                .remove("intercept_removed_default_circle_pkgs")
                .apply();
    }

    public static void removeCustomInterceptPackage(Context ctx, String pkg) {
        if (pkg == null) return;
        Set<String> cur = getCustomInterceptPackages(ctx);
        if (cur.remove(pkg.trim())) {
            putPackageSet(ctx, "intercept_custom_pkgs", cur);
        }
    }

    public static void removeCustomCirclePackage(Context ctx, String pkg) {
        if (pkg == null) return;
        Set<String> cur = getCustomCirclePackages(ctx);
        if (cur.remove(pkg.trim())) {
            putPackageSet(ctx, "intercept_custom_circle_pkgs", cur);
        }
    }
"""


def apply_manage_packages_patches():
    """Manage intercept packages: built-in (profile default) packages can
    now be deleted too. Deleted defaults are remembered in Prefs
    (intercept_removed_default_pkgs / _circle_pkgs); the effective list
    everywhere is (profile defaults - removed defaults) + captured,
    computed centrally in OemProfile.allInterceptPackages /
    allCircleInterceptPackages, which is what the accessibility service
    (voice + circle), the Settings package list and capture-add
    visibility all read, re-reading Prefs on every event so changes take
    effect immediately. "Reset defaults" clears only the removed-default
    records and keeps captured packages. Captured packages are marked
    "(captured)" in the package list text."""
    # 1. Prefs: removed-defaults storage + single custom removal.
    prefs_path = os.path.join(ROOT, "src/com/gvoice/air/core/Prefs.java")
    txt = read(prefs_path)
    if "getRemovedDefaultInterceptPackages" not in txt:
        anchor = """    public static void clearCustomInterceptPackages(Context ctx) {
        sp(ctx).edit().remove("intercept_custom_pkgs").apply();
    }
"""
        if txt.count(anchor) != 1:
            fail("prefs removed-defaults anchor matched %d times" % txt.count(anchor))
        txt = txt.replace(anchor, anchor + PREFS_REMOVED_DEFAULTS, 1)
        write(prefs_path, txt)
        print("removed-defaults Prefs methods added")

    # 2. OemProfile: effective list = (defaults - removed) + captured.
    oem_path = os.path.join(ROOT, "src/com/gvoice/air/core/OemProfileRegistry.java")
    txt = read(oem_path)
    voice_old = """        public Set<String> allInterceptPackages(Context ctx) {
            Set<String> all = new LinkedHashSet<>(officialAssistantPkgs);
            all.addAll(Prefs.getCustomInterceptPackages(ctx));
            return all;
        }"""
    voice_new = """        public Set<String> allInterceptPackages(Context ctx) {
            Set<String> all = new LinkedHashSet<>(officialAssistantPkgs);
            all.removeAll(Prefs.getRemovedDefaultInterceptPackages(ctx));
            all.addAll(Prefs.getCustomInterceptPackages(ctx));
            return all;
        }"""
    circle_old = """        public Set<String> allCircleInterceptPackages(Context ctx) {
            Set<String> all = new LinkedHashSet<>(officialCirclePkgs);
            all.addAll(Prefs.getCustomCirclePackages(ctx));
            return all;
        }"""
    circle_new = """        public Set<String> allCircleInterceptPackages(Context ctx) {
            Set<String> all = new LinkedHashSet<>(officialCirclePkgs);
            all.removeAll(Prefs.getRemovedDefaultCirclePackages(ctx));
            all.addAll(Prefs.getCustomCirclePackages(ctx));
            return all;
        }"""
    for old, new, name in ((voice_old, voice_new, "voice"),
                           (circle_old, circle_new, "circle")):
        if new in txt:
            continue
        if txt.count(old) != 1:
            fail("oem %s effective-list anchor matched %d times" % (name, txt.count(old)))
        txt = txt.replace(old, new, 1)
    write(oem_path, txt)
    print("effective package lists now subtract removed defaults (voice + circle)")

    # 3. MainActivity: manage button + dialog, captured marking in list.
    path = os.path.join(ROOT, "src/com/gvoice/air/MainActivity.java")
    txt = read(path)
    if "showManageInterceptPackagesDialog" in txt:
        print("manage-packages patches already present")
        return
    anchor = """        capActionRow.addView(btnCaptureAddCircle, b3);
    }

    private void buildKeyBindingsCard(LinearLayout parent) {"""
    if txt.count(anchor) != 1:
        fail("manage-packages button anchor matched %d times" % txt.count(anchor))
    txt = txt.replace(anchor,
                      "        capActionRow.addView(btnCaptureAddCircle, b3);\n"
                      + MANAGE_PACKAGES_BUTTON
                      + "    }\n"
                      + MANAGE_PACKAGES_METHOD
                      + "    private void buildKeyBindingsCard(LinearLayout parent) {", 1)

    voice_anchor = """        StringBuilder sb = new StringBuilder("语音拦截包（" + oemProfile.romName + "）：");
        int i = 0;
        for (String p : allVoice) {
            if (i++ > 0) sb.append(", ");
            sb.append(p);
        }"""
    voice_new = """        StringBuilder sb = new StringBuilder("语音拦截包（" + oemProfile.romName + "）：");
        Set<String> customVoicePkgs = Prefs.getCustomInterceptPackages(this);
        int i = 0;
        for (String p : allVoice) {
            if (i++ > 0) sb.append(", ");
            sb.append(p);
            if (customVoicePkgs.contains(p)
                    && !oemProfile.officialAssistantPkgs.contains(p)) sb.append("（已捕捉）");
        }"""
    if txt.count(voice_anchor) != 1:
        fail("voice package list anchor matched %d times" % txt.count(voice_anchor))
    txt = txt.replace(voice_anchor, voice_new, 1)

    circle_anchor = """            sb.append("\\n圈选替换包（").append(oemProfile.officialCircleName).append("）：");
            int j = 0;
            for (String p : allCircle) {
                if (j++ > 0) sb.append(", ");
                sb.append(p);
            }"""
    circle_new = """            sb.append("\\n圈选替换包（").append(oemProfile.officialCircleName).append("）：");
            Set<String> customCirclePkgs = Prefs.getCustomCirclePackages(this);
            int j = 0;
            for (String p : allCircle) {
                if (j++ > 0) sb.append(", ");
                sb.append(p);
                if (customCirclePkgs.contains(p)
                        && !oemProfile.officialCirclePkgs.contains(p)) sb.append("（已捕捉）");
            }"""
    if txt.count(circle_anchor) != 1:
        fail("circle package list anchor matched %d times" % txt.count(circle_anchor))
    txt = txt.replace(circle_anchor, circle_new, 1)

    write(path, txt)
    print("manage-packages patches applied in MainActivity.java")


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
                    "v1.9.10-envi",
                    "双语版",
                    "修复圈选背景残留小爱模糊层",
                    Arrays.asList(
                            "拦截官方助手后改为等待其窗口真正消失（最长约0.5秒，消失后留30毫秒退场缓冲，只等真正遮住屏幕的窗口）再启动替代 AI，避免圈选截屏把小爱模糊背景一起拍进去；窗口已消失时几乎不增加延迟。日志新增[拦截时序]记录等待时长。"
                    )
            ),
            new Release(
                    "v1.9.9-envi",
                    "双语版",
                    "修复圈选后上滑 Home 手势卡住",
                    Arrays.asList(
                            "圈选搜索固定优先 VIS 直调（自动与手动选 Shizuku 均如此）：VIS (Shizuku) 通道在 HyperOS 上会导致关闭圈选后上滑 Home 手势无反应，仅在直调失败时兜底并记录日志。Google 语音通道不受影响。",
                            "安全名单：启动器/Home、SystemUI、设置与 Google/Gemini 包名永不被拦截或 force-stop，即使误捕捉也会自动忽略，避免误杀手势与启动器。"
                    )
            ),
            new Release(
                    "v1.9.8-envi",
                    "双语版",
                    "默认包名也可删除，带一键恢复",
                    Arrays.asList(
                            "「管理拦截包名」可删除默认与已捕捉的语音拦截/圈选替换包名，删除立即生效；删错点「恢复默认包名」即可找回默认包名，已捕捉包名不会被清掉。",
                            "仓库已更名为 GVoice-Air-EN-VI，更新检查与下载链接已同步。"
                    )
            ),
            new Release(
                    "v1.9.7-envi",
                    "双语版",
                    "新增语言菜单：English / Tiếng Việt",
                    Arrays.asList(
                            "设置页顶部新增「Language / Ngôn ngữ」卡片，可在 English 与 Tiếng Việt 之间即时切换，默认 English，选择会被记住。",
                            "官方助手识别关键词（如小爱同学）保持中文原文，仅界面文字随语言切换，拦截功能不受影响。",
                            "基于上游 GVoice Air v1.9.7 的 fork 构建，更新检查已指向本 fork。",
                            "设置页底部新增「关于」卡片：功能说明、双层署名（上游原作 + 双语版）与仓库 / 下载 / 反馈 / 上游链接。",
                            "捐赠二维码已换为 MoMo / VietQR；已捕捉包名可在拦截卡片中逐个或全部删除，默认包名不受影响。"
                    )
            )
    );'''



ABOUT_CARD_METHOD = """
    private void buildAboutCard(LinearLayout parent) {
        LinearLayout card = addGlassCard(parent, "关于",
                "拦截官方助手，改唤你选的 AI · English / Tiếng Việt 双语版", null, null);

        TextView intro = new TextView(this);
        intro.setText("GVoice Air 可拦截小爱同学等官方助手（喊唤醒词或长按电源键），改唤 Gemini、ChatGPT、Claude 等你选的 AI；支持 Root / 免 Root（Shizuku + 无障碍）。");
        intro.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        intro.setTextColor(theme.textSecondary);
        intro.setLineSpacing(dp(3f), 1f);
        card.addView(intro, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView meta = new TextView(this);
        meta.setText("当前版本：" + ChangelogRegistry.CURRENT_VERSION
                + " · code " + AppMeta.VERSION_CODE
                + "\\n上游原作：ken-0819/GVoice-Air（Apache-2.0）"
                + "\\n双语版：xcloudx12345/GVoice-Air-EN-VI（English / Tiếng Việt）"
                + "\\n捐赠为 MoMo / VietQR，在上方「捐赠支持」中查看。");
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        meta.setTextColor(theme.textPrimary);
        meta.setLineSpacing(dp(4f), 1f);
        card.addView(meta, topMarginLp(10));

        TextView btnRepo = makeGridActionButton("打开双语版仓库", true);
        btnRepo.setOnClickListener(v -> openExternalUrl(AppMeta.GITHUB_REPO_URL));
        TextView btnDownload = makeGridActionButton("下载最新版", false);
        btnDownload.setOnClickListener(v -> openExternalUrl(
                AppMeta.GITHUB_RELEASES_URL + "/tag/en-vi-v1.9.10"));
        addUniformButtonPair(card, btnRepo, btnDownload, 12);

        TextView btnIssues = makeGridActionButton("反馈问题（Issues）", false);
        btnIssues.setOnClickListener(v -> openExternalUrl(AppMeta.GITHUB_REPO_URL + "/issues"));
        TextView btnUpstream = makeGridActionButton("查看上游原作", false);
        btnUpstream.setOnClickListener(v -> openExternalUrl("https://github.com/ken-0819/GVoice-Air"));
        addUniformButtonPair(card, btnIssues, btnUpstream, 8);
    }

"""


def apply_about_patches():
    """About card in Settings + footer fork credit + drop unused upstream
    DOUYIN_ID + UpdateChecker fallback APK asset name for this fork.
    All user-visible links point at the fork; the only upstream link is
    the explicit credit button in the About card."""
    path = os.path.join(ROOT, "src/com/gvoice/air/MainActivity.java")
    txt = read(path)
    if "buildAboutCard(settingsRoot)" not in txt:
        anchor = "        buildDonateCard(settingsRoot);\n"
        if txt.count(anchor) != 1:
            fail("about card call anchor matched %d times" % txt.count(anchor))
        txt = txt.replace(anchor, anchor + "        buildAboutCard(settingsRoot);\n", 1)
        method_anchor = "    private void buildDonateCard(LinearLayout parent) {"
        if txt.count(method_anchor) != 1:
            fail("about card method anchor matched %d times" % txt.count(method_anchor))
        txt = txt.replace(method_anchor, ABOUT_CARD_METHOD + method_anchor, 1)
    footer_anchor = ('        footer.setText("GVoice Air " + ChangelogRegistry.CURRENT_VERSION'
                     ' + " · Android 8–17 全品牌适配 · Root / 免 Root 双模");')
    footer_new = ('        footer.setText("GVoice Air " + ChangelogRegistry.CURRENT_VERSION'
                  ' + " · Android 8–17 全品牌适配 · Root / 免 Root 双模"'
                  ' + " · xcloudx12345/GVoice-Air-EN-VI");')
    if footer_new not in txt:
        if txt.count(footer_anchor) != 1:
            fail("footer anchor matched %d times" % txt.count(footer_anchor))
        txt = txt.replace(footer_anchor, footer_new, 1)
    write(path, txt)

    appmeta = os.path.join(ROOT, "src/com/gvoice/air/core/AppMeta.java")
    txt = read(appmeta)
    douyin = '    public static final String DOUYIN_ID = "KeYanken";\n'
    if douyin in txt:
        txt = txt.replace(douyin, "", 1)
        write(appmeta, txt)
        print("removed unused upstream DOUYIN_ID from AppMeta.java")

    checker = os.path.join(ROOT, "src/com/gvoice/air/core/UpdateChecker.java")
    txt = read(checker)
    old_asset = '\"/GVoice-Air-\" + cleanVer + \".apk\"'
    new_asset = '\"/GVoice-Air-\" + cleanVer + \"-envi.apk\"'
    if new_asset not in txt:
        n = txt.count(old_asset)
        if n != 2:
            fail("update-checker fallback asset anchor matched %d times (want 2)" % n)
        txt = txt.replace(old_asset, new_asset)
        write(checker, txt)
        print("update-checker fallback APK URL now uses -envi asset name (2 sites)")
    # Prefer the APK asset matching the release version, so a release
    # that temporarily holds two APKs never downloads the older one.
    txt = read(checker)
    pick_old = """                    if (aName.toLowerCase(Locale.ROOT).endsWith(".apk") && !dl.isEmpty()) {
                        apkUrl = dl;
                        apkSize = asset.optLong("size", 0L);
                        break;
                    }"""
    pick_new = """                    if (aName.toLowerCase(Locale.ROOT).endsWith(".apk") && !dl.isEmpty()) {
                        if (apkUrl.isEmpty() || aName.contains(cleanVer)) {
                            apkUrl = dl;
                            apkSize = asset.optLong("size", 0L);
                            if (aName.contains(cleanVer)) break;
                        }
                    }"""
    if pick_new not in txt:
        if txt.count(pick_old) != 1:
            fail("update-checker asset picker anchor matched %d times" % txt.count(pick_old))
        txt = txt.replace(pick_old, pick_new, 1)
        write(checker, txt)
        print("update-checker asset picker now prefers version-matching APK")
    print("about patches applied in MainActivity.java")



def apply_cts_gesture_fix_patches():
    """1.9.9: Circle to Search must not stick the swipe-up Home gesture.

    Device A/B on HyperOS: CTS via VIS (Shizuku) sticks the bottom
    swipe-up Home gesture after CTS closes; VIS Direct does not. AUTO
    also stuck even though AUTO already tried Direct first -- Direct
    returned false right after the default-assistant hot-switch (VIS
    rebind) and AUTO fell back to Shizuku. Fix: CTS always tries VIS
    Direct first (AUTO and manual Shizuku selection alike) with 5
    rebind retries; Shizuku is only a logged fallback if Direct truly
    fails. Explicit VIS Direct stays Direct-only. Other explicit CTS
    modes (CSService / key 219 / Lens intent / Gemini Direct) and all
    voice channels keep their existing behavior. Code 208: AUTO still
    stuck on device while both manual modes were clean, so AUTO CTS
    is collapsed onto the manual path -- no CSService attempt and no
    Lens fallback in AUTO/manual-Shizuku, per-step trace logging
    (path, default-assistant state, hot-switch step/ms).

    Plus a hard denylist (launcher/Home, SystemUI, Settings,
    gesture/navigation, Google/Gemini) enforced at four layers:
    effective-list composition, capture filter, both tryIntercept*
    entry points, and both force-stop paths. Denylisted packages that
    were captured earlier are filtered out of the effective lists, so
    they also disappear from Manage intercept packages automatically.
    """
    # 1. GoogleTriggerEngine.runCircleToSearch: Direct-first CTS.
    engine = os.path.join(ROOT, "src/com/gvoice/air/engine/GoogleTriggerEngine.java")
    txt = read(engine)
    if "圈选通道覆盖" not in txt:
        old = """    private static TriggerResult runCircleToSearch(Context ctx, String name, String sourceTag,
                                                   boolean fromBackground, long t0) {
        String mode = Prefs.getEngineMode(ctx);
        boolean rootReady = isRootActive(ctx);
        boolean shizukuReady = ShizukuBridge.isGranted();
        StringBuilder trace = new StringBuilder();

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

        if (!AssistantSetupHelper.isGoogleDefaultAssistant(ctx)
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
    }"""
        new = """    private static TriggerResult runCircleToSearch(Context ctx, String name, String sourceTag,
                                                   boolean fromBackground, long t0) {
        String mode = Prefs.getEngineMode(ctx);
        boolean rootReady = isRootActive(ctx);
        boolean shizukuReady = ShizukuBridge.isGranted();
        StringBuilder trace = new StringBuilder();

        // 1.9.9: a CTS session opened via VIS (Shizuku) sticks the
        // swipe-up Home gesture on HyperOS after Circle to Search closes
        // (device A/B: Shizuku channel sticks, Direct does not; AUTO
        // stuck too because Direct returned false right after the
        // assistant hot-switch and AUTO fell back to Shizuku). Circle to
        // Search therefore always tries VIS Direct first -- in AUTO and
        // even when Shizuku was picked manually -- with extra rebind
        // retries, and only falls back to Shizuku (warning in the log)
        // if Direct truly fails. Explicit VIS Direct stays Direct-only.
        // Other explicit modes and all voice channels are untouched.
        boolean directFirst = Prefs.ENGINE_AUTO.equals(mode)
                || Prefs.ENGINE_VIS_SHIZUKU.equals(mode)
                || Prefs.ENGINE_VIS_DIRECT.equals(mode);
        if (!directFirst) {
            TriggerResult manual = runSingleGoogleMode(ctx, mode, true, name, fromBackground, rootReady, trace, t0);
            logResult(sourceTag, manual, trace);
            return manual;
        }
        if (Prefs.ENGINE_VIS_SHIZUKU.equals(mode)) {
            trace.append("圈选通道覆盖:已选Shizuku但优先VIS直调(防上滑Home手势卡住); ");
        }

        // Code 208: AUTO takes the exact clean manual path. Device
        // verdict on 207: manual Direct and manual Shizuku (override)
        // no longer stick, AUTO still does. AUTO's only extra
        // branches were the CSService attempt (AUTO + Root/UID 0
        // only -- never reached with ordinary Shizuku) and the Lens
        // intent fallback (only after Direct+Shizuku fail); neither
        // ran in the sticking AUTO cycle, but both are removed from
        // AUTO/manual-Shizuku so every CTS cycle is the same system
        // action sequence: hot-switch only if Google is not already
        // the default assistant, VIS Direct x5, logged Shizuku
        // fallback. Manual CSService / Lens modes are untouched.
        trace.append("CTS路径=").append(mode).append("(同手动直调,无CSService/Lens); ");
        boolean googleDefault = AssistantSetupHelper.isGoogleDefaultAssistant(ctx);
        trace.append("默认助理Google=").append(googleDefault).append("; ");
        if (!googleDefault
                && (rootReady || shizukuReady)
                && AssistantSetupHelper.hasPkg(ctx, AssistantSetupHelper.PKG_GOOGLE)) {
            long hs0 = SystemClock.elapsedRealtime();
            boolean switched = AssistantSetupHelper.switchDefaultAssistantPrivileged(
                    ctx, AssistantSetupHelper.PKG_GOOGLE);
            trace.append("热切默认助理=").append(switched ? "Google" : "失败")
                    .append("(").append(SystemClock.elapsedRealtime() - hs0).append("ms); ");
            if (switched) {
                try { Thread.sleep(180); } catch (InterruptedException ignored) {}
            }
        } else if (!googleDefault) {
            trace.append("热切跳过(无Root/Shizuku或未装Google); ");
        }

        // 5 attempts (was 3): right after the hot-switch the VIS service
        // may still be rebinding and Direct returns false; giving it
        // ~1.1s of retries is what keeps AUTO off the Shizuku channel.
        if (tryVisSessionWithRetry(true, false, 5, trace)) {
            return finishOk(sourceTag, name, "VIS 圈选直调", trace, t0);
        }
        if (!Prefs.ENGINE_VIS_DIRECT.equals(mode) && shizukuReady) {
            trace.append("VIS直调失败,兜底Shizuku(警告:该通道在HyperOS可能导致关闭圈选后上滑Home手势卡住); ");
            if (tryVisSessionWithRetry(true, true, 2, trace)) {
                return finishOk(sourceTag, name, "VIS 圈选(Shizuku兜底)", trace, t0);
            }
        }
        return finishFail(sourceTag, name, "圈选未触发(需设为默认助理)", trace, t0);
    }"""
        if txt.count(old) != 1:
            fail("runCircleToSearch anchor matched %d times" % txt.count(old))
        txt = txt.replace(old, new, 1)
        write(engine, txt)
        print("CTS Direct-first override applied in GoogleTriggerEngine.java")

    # 2. OemProfileRegistry: denylist + effective-list filtering.
    oem_path = os.path.join(ROOT, "src/com/gvoice/air/core/OemProfileRegistry.java")
    txt = read(oem_path)
    if "isNeverInterceptPackage" not in txt:
        anchor = "    private static volatile OemProfile cachedProfile = null;"
        if txt.count(anchor) != 1:
            fail("denylist insert anchor matched %d times" % txt.count(anchor))
        denylist = """    /**
     * Hard denylist (1.9.9): launcher/Home, SystemUI, Settings,
     * gesture/navigation and Google/Gemini packages must never be
     * intercepted or force-stopped, even if captured by mistake --
     * force-stopping the launcher kills the swipe-up Home gesture.
     * com.miui.home does not contain "launcher", which is exactly how
     * it used to slip through the capture filter.
     */
    public static boolean isNeverInterceptPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        String low = pkg.toLowerCase(java.util.Locale.ROOT);
        return low.equals("com.miui.home")
                || low.equals("com.android.systemui")
                || low.equals("com.miui.securitycenter")
                || low.equals("com.google.android.googlequicksearchbox")
                || low.equals("com.google.android.apps.bard")
                || low.contains("launcher")
                || low.endsWith(".home")
                || low.contains("systemui")
                || low.contains("settings")
                || low.contains("gesture")
                || low.contains("navigation");
    }

"""
        txt = txt.replace(anchor, denylist + anchor, 1)
        for old, new, name in (
            ("""            all.addAll(Prefs.getCustomInterceptPackages(ctx));
            return all;""",
             """            all.addAll(Prefs.getCustomInterceptPackages(ctx));
            all.removeIf(OemProfileRegistry::isNeverInterceptPackage);
            return all;""", "voice"),
            ("""            all.addAll(Prefs.getCustomCirclePackages(ctx));
            return all;""",
             """            all.addAll(Prefs.getCustomCirclePackages(ctx));
            all.removeIf(OemProfileRegistry::isNeverInterceptPackage);
            return all;""", "circle"),
        ):
            if txt.count(old) != 1:
                fail("denylist %s effective-list anchor matched %d times" % (name, txt.count(old)))
            txt = txt.replace(old, new, 1)
        write(oem_path, txt)
        print("hard denylist added + effective lists filtered in OemProfileRegistry.java")

    # 3. Accessibility service: capture filter, both intercept entries,
    #    both force-stop paths (defense in depth behind the denylist).
    svc = os.path.join(ROOT, "src/com/gvoice/air/service/VolumeKeyAccessibilityService.java")
    txt = read(svc)
    if "isNeverInterceptPackage" not in txt:
        patches = [
            ("""    private boolean isCandidateCirclePackage(OemProfileRegistry.OemProfile oem, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;""",
             """    private boolean isCandidateCirclePackage(OemProfileRegistry.OemProfile oem, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (OemProfileRegistry.isNeverInterceptPackage(pkg)) return false;""",
             "candidate"),
            ("""                                                       AccessibilityNodeInfo rootNode, String triggerSource) {
        if (!Prefs.isInterceptCircleToGoogleEnabled(this)) return false;""",
             """                                                       AccessibilityNodeInfo rootNode, String triggerSource) {
        if (OemProfileRegistry.isNeverInterceptPackage(pkg)) return false;
        if (!Prefs.isInterceptCircleToGoogleEnabled(this)) return false;""",
             "circle-intercept"),
            ("""    private static boolean isSafeToForceStopCirclePkg(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return !pkg.equals("com.vivo.aiengine")
                && !pkg.equals("com.vivo.smartshot")
                && !pkg.equals("com.android.systemui");
    }""",
             """    private static boolean isSafeToForceStopCirclePkg(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return !pkg.equals("com.vivo.aiengine")
                && !pkg.equals("com.vivo.smartshot")
                && !pkg.equals("com.android.systemui")
                && !OemProfileRegistry.isNeverInterceptPackage(pkg);
    }""",
             "circle-force-stop"),
            ("""    private void tryInterceptDomesticAssistant(String pkg, String clsLow, String triggerSource) {
        // 官方助手拦截替换（绝不拦截自身与系统设置页）
        if (!Prefs.isInterceptOfficialEnabled(this)) return;""",
             """    private void tryInterceptDomesticAssistant(String pkg, String clsLow, String triggerSource) {
        // 官方助手拦截替换（绝不拦截自身与系统设置页）
        if (OemProfileRegistry.isNeverInterceptPackage(pkg)) return;
        if (!Prefs.isInterceptOfficialEnabled(this)) return;""",
             "voice-intercept"),
            ("""        // 3. 若已授权 Root / Shizuku，强力 force-stop 秒清占麦与闪屏
        boolean forceStopped = false;
        if (Prefs.isInterceptForceStopWithShizuku(this)) {""",
             """        // 3. 若已授权 Root / Shizuku，强力 force-stop 秒清占麦与闪屏
        boolean forceStopped = false;
        if (Prefs.isInterceptForceStopWithShizuku(this)
                && !OemProfileRegistry.isNeverInterceptPackage(pkg)) {""",
             "voice-force-stop"),
            ("""    private boolean isIgnoredCapturePackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        if (getPackageName().equals(pkg) || isSystemSettingsPackage(pkg)) return true;""",
             """    private boolean isIgnoredCapturePackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        if (OemProfileRegistry.isNeverInterceptPackage(pkg)) return true;
        if (getPackageName().equals(pkg) || isSystemSettingsPackage(pkg)) return true;""",
             "capture-filter"),
        ]
        for old, new, name in patches:
            if txt.count(old) != 1:
                fail("denylist service %s anchor matched %d times" % (name, txt.count(old)))
            txt = txt.replace(old, new, 1)
        write(svc, txt)
        print("denylist enforced in VolumeKeyAccessibilityService.java (6 sites)")

    # 4. Engine card note: CTS channel override, EN/VI via Lang.
    main_path = os.path.join(ROOT, "src/com/gvoice/air/MainActivity.java")
    txt = read(main_path)
    if "圈选搜索固定优先 VIS 直调" not in txt:
        anchor = "        card.addView(seg3, topMarginLp(8));\n"
        if txt.count(anchor) != 1:
            fail("engine note anchor matched %d times" % txt.count(anchor))
        note = anchor + """        TextView ctsNote = new TextView(this);
        ctsNote.setText("注：圈选搜索固定优先 VIS 直调；VIS (Shizuku) 通道在 HyperOS 上可能导致上滑 Home 手势卡住，仅在直调失败时兜底。语音通道不受影响。");
        ctsNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        ctsNote.setTextColor(theme.textSecondary);
        ctsNote.setLineSpacing(dp(2), 1f);
        card.addView(ctsNote, topMarginLp(8));
"""
        txt = txt.replace(anchor, note, 1)
        write(main_path, txt)
        print("CTS channel note added to engine card in MainActivity.java")

    # 5. CTS lifecycle diagnostic log (max 3 lines per CTS trigger):
    # channel/caller that opened Circle to Search, Google window
    # appearing, Google window disappearing (closed -> back to which
    # package), and the first launcher/SystemUI window after close.
    # If the Home gesture ever sticks again on any channel, this log
    # shows whether the Google session window actually closed and what
    # the launcher did afterwards. AOSP VoiceInteractionManagerService
    # itself discards caller identity in showSessionFromSession
    # (clearCallingIdentity, token unused), so a shell-attributed
    # session sticking the gesture is HyperOS/Google-side state; these
    # lines are the evidence trail for that.
    engine = os.path.join(ROOT, "src/com/gvoice/air/engine/GoogleTriggerEngine.java")
    txt = read(engine)
    if "lastCtsAtMs" not in txt:
        anchor = """    private static final int VIS_OK = 1;"""
        if txt.count(anchor) != 1:
            fail("cts diag fields anchor matched %d times" % txt.count(anchor))
        txt = txt.replace(anchor, """    // CTS diagnostic state, read by the accessibility service to log
    // the Google overlay lifecycle after each Circle to Search trigger.
    public static volatile long lastCtsAtMs = 0L;
    public static volatile String lastCtsChannel = "";

""" + anchor, 1)
        anchor = """        if (Prefs.TARGET_CTS.equals(targetId)) {
            return runCircleToSearch(ctx, item.shortName, sourceTag, fromBackground, t0);
        }"""
        if txt.count(anchor) != 1:
            fail("cts diag mark anchor matched %d times" % txt.count(anchor))
        txt = txt.replace(anchor, """        if (Prefs.TARGET_CTS.equals(targetId)) {
            TriggerResult cts = runCircleToSearch(ctx, item.shortName, sourceTag, fromBackground, t0);
            if (cts.ok) {
                lastCtsAtMs = SystemClock.elapsedRealtime();
                lastCtsChannel = cts.channel;
            }
            return cts;
        }""", 1)
        anchor = """        StringBuilder trace = new StringBuilder();

        // 1.9.9: a CTS session opened via VIS (Shizuku) sticks the"""
        if txt.count(anchor) != 1:
            fail("cts diag trace anchor matched %d times" % txt.count(anchor))
        txt = txt.replace(anchor, """        StringBuilder trace = new StringBuilder();
        trace.append("CTS模式=").append(mode).append("; ");

        // 1.9.9: a CTS session opened via VIS (Shizuku) sticks the""", 1)
        write(engine, txt)
        print("CTS diagnostic markers added in GoogleTriggerEngine.java")

    svc = os.path.join(ROOT, "src/com/gvoice/air/service/VolumeKeyAccessibilityService.java")
    txt = read(svc)
    if "diagCtsWindow" not in txt:
        anchor = "    private static volatile long lastGlobalInterceptAtMs = 0L;"
        if txt.count(anchor) != 1:
            fail("cts diag service fields anchor matched %d times" % txt.count(anchor))
        txt = txt.replace(anchor, anchor + """
    private long ctsDiagTriggerAtMs = 0L;
    private int ctsDiagStage = 0; // 0 idle, 1 wait Google, 2 Google shown, 3 closed""", 1)
        anchor = "        foregroundPkg = pkg;\n"
        if txt.count(anchor) != 1:
            fail("cts diag call anchor matched %d times" % txt.count(anchor))
        txt = txt.replace(anchor, anchor + "        diagCtsWindow(pkg, cls);\n", 1)
        anchor = "    private boolean isCandidateCirclePackage(OemProfileRegistry.OemProfile oem, String pkg) {"
        if txt.count(anchor) != 1:
            fail("cts diag method anchor matched %d times" % txt.count(anchor))
        method = """    // CTS lifecycle diagnostic: at most 3 log lines per Circle to
    // Search trigger (Google window appears / disappears / first
    // launcher-or-SystemUI window after close), tagged with the
    // channel that opened it. Proves whether the Google session
    // window closed cleanly if the Home gesture ever sticks again.
    private void diagCtsWindow(String pkg, String cls) {
        long trig = GoogleTriggerEngine.lastCtsAtMs;
        if (trig == 0L) return;
        if (trig != ctsDiagTriggerAtMs) {
            ctsDiagTriggerAtMs = trig;
            ctsDiagStage = 1;
        }
        if (ctsDiagStage == 0) return;
        long ageMs = SystemClock.elapsedRealtime() - trig;
        if (ageMs > 120000L) {
            ctsDiagStage = 0;
            return;
        }
        boolean google = AssistantSetupHelper.PKG_GOOGLE.equals(pkg)
                || AssistantSetupHelper.PKG_GEMINI.equals(pkg);
        if (ctsDiagStage == 1 && google) {
            ctsDiagStage = 2;
            LogStore.info("[CTS诊断] Google窗口出现 pkg=" + pkg + " cls=" + cls
                    + " channel=" + GoogleTriggerEngine.lastCtsChannel + " +" + ageMs + "ms");
        } else if (ctsDiagStage == 2 && !google) {
            ctsDiagStage = 3;
            LogStore.info("[CTS诊断] Google窗口消失,回到 pkg=" + pkg + " cls=" + cls
                    + " channel=" + GoogleTriggerEngine.lastCtsChannel + " +" + ageMs + "ms");
        } else if (ctsDiagStage == 3
                && (pkg.equals("com.miui.home") || pkg.equals("com.android.systemui"))) {
            ctsDiagStage = 0;
            LogStore.info("[CTS诊断] 关闭后Launcher/SystemUI窗口 pkg=" + pkg
                    + " channel=" + GoogleTriggerEngine.lastCtsChannel + " +" + ageMs + "ms");
        }
    }

"""
        txt = txt.replace(anchor, method + anchor, 1)
        write(svc, txt)
        print("CTS lifecycle diagnostic log added in VolumeKeyAccessibilityService.java")



def apply_oem_blur_wait_patches():
    """1.9.10: wait for the OEM assistant window to actually disappear
    before launching the replacement AI.

    Root cause of the XiaoAI blur frozen into the Circle to Search
    background (device screenshot 2026-12-25): both intercept paths
    fired GLOBAL_ACTION_BACK, queued "am force-stop <pkg>" async on
    bgExec (result never awaited), then launched the replacement on a
    fixed delay -- 130ms voice / 180ms circle with force-stop queued,
    210/260ms without. CTS opens with SHOW_WITH_SCREENSHOT, so if the
    XiaoAI blur backdrop window was still animating out at launch,
    the screenshot froze the blur into the CTS background for the
    whole session.

    Fix is event-driven, not a bigger blind delay. Code 205 speed
    pass (device verdict on 204: too slow): the 204 visibility test
    counted ANY >=48px window of the package -- including inactive,
    behind-the-app or invisible roots voiceassist keeps in
    getWindows(), and the foregroundPkg fallback could stay stale --
    so the wait could run to the 900ms timeout for a window that was
    no longer covering anything. Now only a window actually covering
    the screen counts (active, or large and not behind the active
    window; fallback trusted 300ms max), poll is 16ms starting
    immediately, settle 30ms, timeout 500ms launch-anyway, and
    the Google default-assistant hot-switch is prepared on bgExec in
    parallel so its 180ms rebind sleep overlaps the wait instead of
    stacking after it. Typical launch <=350ms, worst ~500ms, fast
    path (already gone) ~30-70ms. [拦截时序] logs record the end
    reason (window-gone/timeout) and, on timeout, exactly which
    window was still counted as blocking (bounds/layer/active/
    focused/type) so a false positive is identifiable from one log.
    Runs after apply_cts_gesture_fix_patches (denylist text present).
    """
    svc = os.path.join(ROOT, "src/com/gvoice/air/service/VolumeKeyAccessibilityService.java")
    txt = read(svc)
    if "launchAfterOemWindowGone" in txt:
        print("oem blur-wait patches already present")
        return

    # generation field (a newer intercept cancels a pending launch;
    # the 1800ms cooldown already exceeds the 500ms max wait)
    anchor = "    private volatile long lastWindowScanAtMs = 0L;"
    if txt.count(anchor) != 1:
        fail("oem-wait field anchor matched %d times" % txt.count(anchor))
    txt = txt.replace(anchor, anchor + "\n    private volatile int oemWaitGen = 0;"
            + "\n    private volatile String oemBlockDesc = \"\";"
            + "\n    private volatile int pendingOemWindowId = -1;"
            + "\n    private volatile Handler oemWaitHandler = null;", 1)

    # capture the intercepted window id at both trigger sites so the
    # wait poll can track it by id and never call win.getRoot()
    # (node query into the force-stopping OEM process blocks ~5s).
    wid_old = "        foregroundPkg = pkg;"
    if txt.count(wid_old) != 1:
        fail("oem-wait event windowId anchor matched %d times" % txt.count(wid_old))
    txt = txt.replace(wid_old, wid_old
            + "\n        pendingOemWindowId = event.getWindowId();", 1)
    wid_old = 'if (tryInterceptDomesticCircleToGoogle(winPkg, winTitle, root, "圈选浮层")) {'
    if txt.count(wid_old) != 1:
        fail("oem-wait scan circle windowId anchor matched %d times" % txt.count(wid_old))
    txt = txt.replace(wid_old,
            "pendingOemWindowId = win.getId();\n                    " + wid_old, 1)
    wid_old = 'tryInterceptDomesticAssistant(winPkg, winTitle, "语音浮层");'
    if txt.count(wid_old) != 1:
        fail("oem-wait scan voice windowId anchor matched %d times" % txt.count(wid_old))
    txt = txt.replace(wid_old,
            "pendingOemWindowId = win.getId();\n                    " + wid_old, 1)

    # circle path: async force-stop + fixed 180/260ms -> event wait
    old = """        // 2. 安全范围内可 force-stop 独立识屏进程以瞬间消除残影（严禁强杀 smartshot/aiengine）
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
        return true;"""
    new = """        // 2. 安全范围内可 force-stop 独立识屏进程以瞬间消除残影（严禁强杀 smartshot/aiengine）
        boolean forceStopped = forceStopOemPackage(pkg, now, "首次", isSafeToForceStopCirclePkg(pkg));

        // 3. 等国产圈选窗口真正消失再唤起谷歌圈选：CTS 打开时会截屏，
        //    固定延时下模糊遮罩未退场会被拍进 CTS 背景并冻结整个会话。
        launchAfterOemWindowGone(pkg, Prefs.TARGET_CTS,
                "圈选替换" + oem.officialCircleName, forceStopped, now);
        return true;"""
    if txt.count(old) != 1:
        fail("oem-wait circle anchor matched %d times" % txt.count(old))
    txt = txt.replace(old, new, 1)

    # voice path (post-denylist text): async force-stop + fixed
    # 130/210ms -> event wait, for every replacement target
    old = """        // 3. 若已授权 Root / Shizuku，强力 force-stop 秒清占麦与闪屏
        boolean forceStopped = false;
        if (Prefs.isInterceptForceStopWithShizuku(this)
                && !OemProfileRegistry.isNeverInterceptPackage(pkg)) {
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
                null), launchDelayMs);"""
    new = """        // 3. 若已授权 Root / Shizuku，强力 force-stop 秒清占麦与闪屏
        boolean forceStopped = forceStopOemPackage(pkg, now, "首次", true);

        // 4. 等官方助手窗口真正消失再启动替代 AI（圈选会截屏，
        //    小爱模糊层未退场会被冻结进 CTS 背景）；只等真正遮住
        //    屏幕的窗口，窗口已消失时约 30-70ms 启动，比旧固定延时更快。
        launchAfterOemWindowGone(pkg, replaceTargetId,
                "语音拦截" + oem.officialAssistantName, forceStopped, now);"""
    if txt.count(old) != 1:
        fail("oem-wait voice anchor matched %d times" % txt.count(old))
    txt = txt.replace(old, new, 1)

    # helper methods, inserted before isSafeToForceStopCirclePkg
    anchor = "    private static boolean isSafeToForceStopCirclePkg(String pkg) {"
    if txt.count(anchor) != 1:
        fail("oem-wait methods anchor matched %d times" % txt.count(anchor))
    methods = """    // 1.9.10: queue "am force-stop <pkg>" (Root/Shizuku) and log the
    // async result with elapsed time. Returns true when a force-stop
    // was actually queued (toggle on, package safe, channel granted).
    private boolean forceStopOemPackage(String pkg, long t0, String phase, boolean safe) {
        if (!safe || !Prefs.isInterceptForceStopWithShizuku(this)
                || OemProfileRegistry.isNeverInterceptPackage(pkg)) {
            return false;
        }
        if (Prefs.isRootModeEnabled(this) && RootBridge.isGrantedCached()) {
            try {
                bgExec.execute(() -> {
                    RootBridge.ExecResult r = RootBridge.execRoot("am force-stop " + pkg, 1500);
                    LogStore.info("[拦截时序] force-stop(" + phase + "/Root) pkg=" + pkg
                            + " ok=" + r.ok + " code=" + r.exitCode
                            + " +" + (SystemClock.uptimeMillis() - t0) + "ms");
                });
                return true;
            } catch (Throwable ignored) {}
        } else if (ShizukuBridge.isGranted()) {
            try {
                bgExec.execute(() -> {
                    ShizukuBridge.ExecResult r = ShizukuBridge.execShell("am force-stop " + pkg, 1500);
                    LogStore.info("[拦截时序] force-stop(" + phase + "/Shizuku) pkg=" + pkg
                            + " ok=" + r.ok + " code=" + r.exitCode
                            + " +" + (SystemClock.uptimeMillis() - t0) + "ms");
                });
                return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }

    // 1.9.10 code 206: launch the replacement AI only after the
    // intercepted OEM window is actually gone -- tracked BY WINDOW
    // ID, polling getWindows() (system-server side) on a dedicated
    // thread, NEVER win.getRoot(). Device log on 204 proved why:
    // window-gone logged at +91..207ms (elapsed captured before the
    // visibility check) yet launch total was +5202..5378ms, i.e.
    // ~5.05s inside isOemWindowVisible() -- the getRoot() node
    // query into the voiceassist process being force-stopped blocks
    // until the accessibility interaction timeout, on the main
    // thread, so even a deadline runnable could not fire. Poll
    // 16ms, 30ms blur settle, and an independent 500ms deadline
    // on the main handler launches anyway; claimOemLaunch makes
    // gone-path vs deadline fire exactly once. Code 207 removed
    // the guarded second BACK (>=200ms) and the force-stop retry
    // (>=320ms): on device (206) the second BACK fired in every
    // cycle at +200..215ms and the retry sometimes landed after
    // CTS launch, while the swipe-up Home gesture started
    // sticking even on VIS Direct, which was clean before the
    // wait existed. First BACK + first force-stop already kill
    // the window in 251..397ms; the wait now only polls and
    // launches, firing no further BACK or force-stop. The Google
    // default-assistant hot-switch is prepared in parallel on
    // bgExec so it overlaps the wait.
    private Handler oemWaitHandler() {
        Handler h = oemWaitHandler;
        if (h == null) {
            synchronized (this) {
                h = oemWaitHandler;
                if (h == null) {
                    android.os.HandlerThread t =
                            new android.os.HandlerThread("gvoice-oem-wait");
                    t.setDaemon(true);
                    t.start();
                    h = new Handler(t.getLooper());
                    oemWaitHandler = h;
                }
            }
        }
        return h;
    }

    private synchronized boolean claimOemLaunch(int gen) {
        if (gen != oemWaitGen) return false;
        oemWaitGen++;
        return true;
    }

    private void launchAfterOemWindowGone(String oemPkg, String targetId,
                                          String sourceLabel, boolean forceStopQueued, long t0) {
        final int gen = ++oemWaitGen;
        final int oemWindowId = pendingOemWindowId;
        LogStore.info("[拦截时序] BACK已发,等待OEM窗口消失 pkg=" + oemPkg
                + " winId=" + oemWindowId
                + " target=" + targetId + " forceStop=" + (forceStopQueued ? "queued" : "none"));
        if (Prefs.TARGET_CTS.equals(targetId) || Prefs.TARGET_GOOGLE_VOICE.equals(targetId)) {
            try {
                bgExec.execute(() -> {
                    long hs0 = SystemClock.uptimeMillis();
                    try {
                        if (AssistantSetupHelper.isGoogleDefaultAssistant(this)) {
                            LogStore.info("[拦截时序] 热切预备跳过(默认助理已是Google) target="
                                    + targetId);
                        } else if (AssistantSetupHelper.hasPkg(this,
                                AssistantSetupHelper.PKG_GOOGLE)) {
                            boolean switched = AssistantSetupHelper
                                    .switchDefaultAssistantPrivileged(
                                            this, AssistantSetupHelper.PKG_GOOGLE);
                            LogStore.info("[拦截时序] 热切预备=" + (switched ? "Google" : "失败")
                                    + " target=" + targetId
                                    + " +" + (SystemClock.uptimeMillis() - hs0) + "ms");
                        } else {
                            LogStore.info("[拦截时序] 热切预备跳过(未装Google) target="
                                    + targetId);
                        }
                    } catch (Throwable ignored) {}
                });
            } catch (Throwable ignored) {}
        }
        // independent deadline: fires even if the poll thread were
        // ever stuck in a binder call
        handler.postDelayed(() -> {
            if (!claimOemLaunch(gen)) return;
            LogStore.warn("[拦截时序] 等待OEM窗口消失超时 pkg=" + oemPkg
                    + " winId=" + oemWindowId
                    + " +" + (SystemClock.uptimeMillis() - t0)
                    + "ms,仍启动 " + targetId + " reason=timeout blocking=" + oemBlockDesc);
            GoogleTriggerEngine.triggerTargetAsync(this, targetId, sourceLabel, true, null);
        }, 500L);
        oemWaitHandler().post(() -> pollOemWindowGone(gen, oemPkg, oemWindowId, targetId,
                sourceLabel, t0));
    }

    private void pollOemWindowGone(int gen, String oemPkg, int oemWindowId, String targetId,
                                   String sourceLabel, long t0) {
        if (gen != oemWaitGen) return;
        long checkStart = SystemClock.uptimeMillis();
        boolean visible = isOemWindowVisible(oemPkg, oemWindowId, checkStart - t0);
        long nowMs = SystemClock.uptimeMillis();
        long elapsed = nowMs - t0;
        if (!visible) {
            LogStore.info("[拦截时序] OEM窗口已消失 pkg=" + oemPkg + " winId=" + oemWindowId
                    + " +" + elapsed + "ms check=" + (nowMs - checkStart)
                    + "ms, settle 30ms后启动 " + targetId);
            handler.postDelayed(() -> {
                if (!claimOemLaunch(gen)) return;
                LogStore.info("[拦截时序] 启动 target=" + targetId + " reason=window-gone"
                        + " 总等待+" + (SystemClock.uptimeMillis() - t0) + "ms");
                GoogleTriggerEngine.triggerTargetAsync(this, targetId, sourceLabel, true, null);
            }, 30L);
            return;
        }
        if (elapsed >= 500L) return; // main-handler deadline launches
        // Code 207: no second BACK, no force-stop retry. The first
        // BACK + first force-stop already kill the OEM window in
        // 251..397ms on device; extra actions mid-teardown (and a
        // retry landing after CTS launch) are the prime suspects
        // for the swipe-up Home gesture sticking even on VIS
        // Direct since 1.9.10. Poll only, then launch.
        oemWaitHandler().postDelayed(() -> pollOemWindowGone(gen, oemPkg, oemWindowId, targetId,
                sourceLabel, t0), 16L);
    }

    // True only while the intercepted window (by id) is still in
    // getWindows() AND actually covering the screen: active, or
    // large (>=50% width, >=33% height) and not behind the active
    // window. NO getRoot() anywhere here: a node query into the
    // OEM process being force-stopped blocks ~5s (device log,
    // code 204/205). getWindows() itself is system-server side.
    // Unknown id (event without windowId): foregroundPkg fallback,
    // trusted 300ms max, then treated as gone; the 500ms deadline
    // bounds every path regardless.
    private boolean isOemWindowVisible(String pkg, int windowId, long elapsedMs) {
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null && !windows.isEmpty() && windowId > 0) {
                int screenW = getResources().getDisplayMetrics().widthPixels;
                int screenH = getResources().getDisplayMetrics().heightPixels;
                int activeLayer = Integer.MIN_VALUE;
                for (AccessibilityWindowInfo win : windows) {
                    if (win != null && win.isActive()) {
                        activeLayer = Math.max(activeLayer, win.getLayer());
                    }
                }
                Rect bounds = new Rect();
                for (AccessibilityWindowInfo win : windows) {
                    if (win == null || win.getId() != windowId) continue;
                    int wType = win.getType();
                    if (wType != AccessibilityWindowInfo.TYPE_APPLICATION
                            && wType != AccessibilityWindowInfo.TYPE_SYSTEM) {
                        oemBlockDesc = "";
                        return false;
                    }
                    boolean active = win.isActive();
                    try {
                        win.getBoundsInScreen(bounds);
                    } catch (Throwable ignored) {
                        oemBlockDesc = "";
                        return false;
                    }
                    boolean large = bounds.width() * 2 >= screenW
                            && bounds.height() * 3 >= screenH;
                    if (!active && (!large || win.getLayer() < activeLayer)) {
                        oemBlockDesc = "";
                        return false;
                    }
                    oemBlockDesc = pkg + " winId=" + windowId + " bounds=" + bounds
                            + " layer=" + win.getLayer()
                            + " active=" + active
                            + " focused=" + win.isFocused()
                            + " type=" + wType;
                    return true;
                }
                oemBlockDesc = "";
                return false; // window id no longer present: gone
            }
        } catch (Throwable ignored) {}
        if (pkg.equals(foregroundPkg) && elapsedMs < 300L) {
            oemBlockDesc = pkg + " fallback=foregroundPkg";
            return true;
        }
        oemBlockDesc = "";
        return false;
    }

"""
    txt = txt.replace(anchor, methods + anchor, 1)
    write(svc, txt)
    print("oem blur-wait (event-driven launch) applied in VolumeKeyAccessibilityService.java")


# --- Layout guards -------------------------------------------------------
# EN/VI strings are far longer than the Chinese originals. The stock rows
# give the label weight=1 and let the status pill wrap_content without any
# cap, so a long pill squeezed the label into a one-character column
# (device screenshot 2026-12-25). These patches cap pills, let badges and
# buttons wrap to two lines, and keep labels at ~40%+ of the row. Every
# anchor must match exactly once or the build fails loudly.
LAYOUT_PATCHES_MAIN = [
    # addStatusRow: label keeps >=~40%, pill capped at 56% screen, wraps.
    (
        """        TextView left = new TextView(this);
        left.setText(label);
        left.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        left.setTextColor(theme.textPrimary);
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView right = new TextView(this);
        right.setText(initialVal);
        right.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        right.setTypeface(Typeface.DEFAULT_BOLD);
        right.setPadding(dp(9), dp(3), dp(9), dp(3));
        row.addView(right);""",
        """        TextView left = new TextView(this);
        left.setText(label);
        left.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        left.setTextColor(theme.textPrimary);
        left.setMaxLines(2);
        left.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        leftLp.rightMargin = dp(8);
        row.addView(left, leftLp);

        TextView right = new TextView(this);
        right.setText(initialVal);
        right.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        right.setTypeface(Typeface.DEFAULT_BOLD);
        right.setGravity(Gravity.CENTER);
        right.setMaxLines(2);
        right.setEllipsize(TextUtils.TruncateAt.END);
        right.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.56f));
        right.setPadding(dp(9), dp(3), dp(9), dp(3));
        row.addView(right);""",
    ),
    # Grid/action buttons: two lines instead of one-line ellipsis.
    (
        """        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setPadding(dp(10), 0, dp(10), 0);""",
        """        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(false);
        btn.setMaxLines(2);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setPadding(dp(8), 0, dp(8), 0);""",
    ),
    (
        """    private TextView makeGridActionButton(String text, boolean primary) {
        TextView btn = makeActionButton(text, primary);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        return btn;
    }""",
        """    private TextView makeGridActionButton(String text, boolean primary) {
        TextView btn = makeActionButton(text, primary);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        return btn;
    }""",
    ),
    # Icon action button label: wrap to two lines.
    (
        """        tv.setTextColor(fg);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(tv);""",
        """        tv.setTextColor(fg);
        tv.setSingleLine(false);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(tv);""",
    ),
    # Trailing icon button label: wrap to two lines.
    (
        """        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(theme.textPrimary);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(tv);""",
        """        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(theme.textPrimary);
        tv.setSingleLine(false);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(tv);""",
    ),
    # Glass card title: cap at two lines next to the header action pill.
    (
        """            tvTitle.setTextColor(theme.textPrimary);
            headRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));""",
        """            tvTitle.setTextColor(theme.textPrimary);
            tvTitle.setMaxLines(2);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);
            headRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));""",
    ),
    # Glass card header action pill: cap width so it cannot squeeze title.
    (
        """                actTv.setTextColor(theme.textSecondary);
                act.addView(actTv);""",
        """                actTv.setTextColor(theme.textSecondary);
                actTv.setSingleLine(true);
                actTv.setEllipsize(TextUtils.TruncateAt.END);
                actTv.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.42f));
                act.addView(actTv);""",
    ),
    # Root card badge: cap + wrap.
    (
        """        rootBadgeTv.setPadding(dp(9), dp(3.5f), dp(9), dp(3.5f));
        headRow.addView(rootBadgeTv);""",
        """        rootBadgeTv.setPadding(dp(9), dp(3.5f), dp(9), dp(3.5f));
        rootBadgeTv.setGravity(Gravity.CENTER);
        rootBadgeTv.setMaxLines(2);
        rootBadgeTv.setEllipsize(TextUtils.TruncateAt.END);
        rootBadgeTv.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.45f));
        headRow.addView(rootBadgeTv);""",
    ),
    # Hero model badge: cap + ellipsize so the label keeps its space.
    (
        """        heroModelValueBadge.setPadding(dp(10), dp(3.5f), dp(10), dp(3.5f));""",
        """        heroModelValueBadge.setPadding(dp(10), dp(3.5f), dp(10), dp(3.5f));
        heroModelValueBadge.setSingleLine(true);
        heroModelValueBadge.setEllipsize(TextUtils.TruncateAt.END);
        heroModelValueBadge.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.5f));""",
    ),
]

LAYOUT_PATCHES_GLASS = [
    # Pill segment labels: wrap to two lines inside the equal-width cell.
    (
        """                tv.setGravity(Gravity.CENTER);
                tv.setSingleLine(true);
                tv.setTypeface(Typeface.DEFAULT_BOLD);""",
        """                tv.setGravity(Gravity.CENTER);
                tv.setSingleLine(false);
                tv.setMaxLines(2);
                tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tv.setPadding(dp(ctx, 6), 0, dp(ctx, 6), 0);
                tv.setTypeface(Typeface.DEFAULT_BOLD);""",
    ),
]


def apply_layout_patches():
    jobs = [
        (os.path.join(ROOT, "src/com/gvoice/air/MainActivity.java"), LAYOUT_PATCHES_MAIN),
        (os.path.join(ROOT, "src/com/gvoice/air/ui/GlassUiKit.java"), LAYOUT_PATCHES_GLASS),
    ]
    total = 0
    for path, patches in jobs:
        txt = read(path)
        for anchor, replacement in patches:
            if replacement in txt:
                total += 1
                continue
            n = txt.count(anchor)
            if n != 1:
                fail("layout patch anchor matched %d times (want 1) in %s: %r"
                     % (n, os.path.relpath(path, ROOT), anchor.splitlines()[0]))
            txt = txt.replace(anchor, replacement, 1)
            total += 1
        write(path, txt)
        print("layout patches applied in %s: %d" % (os.path.relpath(path, ROOT), len(patches)))
    print("total layout patches:", total)
    return total


def main():
    en, vi = load_maps()

    manifest_path = os.path.join(ROOT, "AndroidManifest.xml")
    manifest = read(manifest_path)
    if APPLIED_MARKER in read(LANG_JAVA) if os.path.isfile(LANG_JAVA) else False:
        print("i18n already applied; nothing to do")
        return
    if 'android:versionName="1.9.7"' not in manifest and 'android:versionName="1.9.10-envi"' not in manifest:
        fail("unexpected versionName in AndroidManifest.xml")

    # 1. Lang.java
    write(LANG_JAVA, gen_lang_java(en, vi))
    print("generated Lang.java: en=%d vi=%d entries" % (len(en), len(vi)))

    # 2. Version + update-checker fork repoint
    manifest = manifest.replace('android:versionCode="197"', 'android:versionCode="208"')
    manifest = manifest.replace('android:versionName="1.9.7"', 'android:versionName="1.9.10-envi"')
    write(manifest_path, manifest)

    appmeta = os.path.join(ROOT, "src/com/gvoice/air/core/AppMeta.java")
    patch_file(appmeta, replace_once('VERSION_NAME = "1.9.7"', 'VERSION_NAME = "1.9.10-envi"'))
    patch_file(appmeta, replace_once("VERSION_CODE = 197", "VERSION_CODE = 208"))
    patch_file(appmeta, replace_once('GITHUB_OWNER = "ken-0819"', 'GITHUB_OWNER = "xcloudx12345"'))
    patch_file(appmeta, replace_once('GITHUB_REPO = "GVoice-Air"', 'GITHUB_REPO = "GVoice-Air-EN-VI"'))

    checker = os.path.join(ROOT, "src/com/gvoice/air/core/UpdateChecker.java")
    patch_file(checker, replace_once(
        "        String s = raw.trim();\n",
        "        String s = raw.trim();\n"
        "        if (s.startsWith(\"en-vi-\")) s = s.substring(6).trim();\n"
        "        else if (s.startsWith(\"en-\")) s = s.substring(3).trim();\n"))

    # 3. Changelog: single bilingual entry (translated at display time)
    changelog = os.path.join(ROOT, "src/com/gvoice/air/core/ChangelogRegistry.java")

    def swap_changelog(txt):
        if "v1.9.10-envi" in txt:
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

    # 5b. Layout guards for longer EN/VI text + fixed CI keystore
    apply_layout_patches()
    apply_manage_packages_patches()
    apply_about_patches()
    apply_cts_gesture_fix_patches()
    apply_oem_blur_wait_patches()
    write_ci_keystore()
    write_donate_qr()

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
    print("i18n applied OK: version 1.9.10-envi (208), default language English")


if __name__ == "__main__":
    main()
