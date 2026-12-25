<div align="center">

<img src="docs/icon.svg" width="96" alt="GVoice Air icon">

# GVoice Air — English / Tiếng Việt fork

**[English](#english) | [Tiếng Việt](#tiếng-việt)**

<a href="https://github.com/xcloudx12345/GVoice-Air-EN-VI/releases/tag/en-vi-v1.9.10"><img alt="Release" src="https://img.shields.io/badge/Release-en--vi--v1.9.10-0071E3?style=flat-square"></a>
<img alt="Android 8.0 - 17" src="https://img.shields.io/badge/Android-8.0%20--%2017-1E8E3E?style=flat-square">
<a href="LICENSE"><img alt="Apache 2.0" src="https://img.shields.io/badge/License-Apache--2.0-5D6472?style=flat-square"></a>

**[⬇ Download APK / Tải APK](https://github.com/xcloudx12345/GVoice-Air-EN-VI/releases/download/en-vi-v1.9.10/GVoice-Air-1.9.10-envi.apk)** ·
[Releases](https://github.com/xcloudx12345/GVoice-Air-EN-VI/releases) ·
[Upstream / Bản gốc](https://github.com/ken-0819/GVoice-Air)

</div>

---

## English

GVoice Air is a lightweight tool for all Android brands (Android 8.0–17), with or without Root, that quickly summons AI voice assistants, intercepts the stock OEM assistant, and keeps its accessibility service alive.

On Chinese-market ROMs (HyperOS, OriginOS, ColorOS, MagicOS, HarmonyOS…), long-pressing the power key or saying the wake phrase is locked to the vendor assistant (XiaoAI, Xiao V, Xiao Bu, YOYO, Xiao Yi…). GVoice Air intercepts that moment and redirects it to the AI you actually want: **Google Voice / Gemini overlay, Circle to Search, ChatGPT voice, Meta Muse voice/text**, plus Claude, DeepSeek, Grok, Doubao, Kimi, Perplexity, Qwen, Copilot and more. It is pure Java with a self-drawn glass UI, no third-party UI framework, and the APK is only ~300 KB.

### What this fork changes

This is a fork of [ken-0819/GVoice-Air](https://github.com/ken-0819/GVoice-Air) v1.9.7 with an English/Vietnamese interface:

- **In-app language menu:** a **Language / Ngôn ngữ** card at the top of the **Settings** tab switches the whole interface between **English** (default) and **Tiếng Việt** instantly; your choice is remembered.
- **762 interface strings translated** into both English and Vietnamese, applied at display time only.
- **OEM detection keywords stay in Chinese on purpose** (e.g. 小爱同学): they are the data the app uses to recognize the stock assistant's window, so interception keeps working in both languages. The wake phrase is still spoken in Chinese.
- **Manage intercept packages:** a **Manage intercept packages** button in the intercept card deletes built-in or captured packages, with a **Reset defaults** option to bring the built-ins back (see below).
- **XiaoAI blur fix (1.9.10):** after intercepting the stock assistant, the replacement AI now waits until the assistant window has actually disappeared (up to ~0.5s + 30ms settle, only for a window actually covering the screen) before launching, so Circle to Search no longer photographs the XiaoAI blur backdrop into its background. No added delay when the window is already gone.
- **Circle to Search gesture fix (1.9.9):** Circle to Search always tries the VIS Direct channel first (AUTO and manual Shizuku selection alike), because the VIS (Shizuku) channel sticks the swipe-up Home gesture on HyperOS after Circle to Search closes; Shizuku is only a logged fallback if Direct fails. Launcher/Home, SystemUI, Settings and Google/Gemini packages are hard-denylisted from interception and force-stop, even if captured by mistake.
- **Donate QR replaced** with the fork owner's MoMo / VietQR code.
- **Update checks point to this fork**, not upstream.
- **Fixed CI test signing key:** builds from this fork install over each other and keep settings/permissions. If you installed the original upstream APK, uninstall it first (different signature). This is a public test key, not a trusted release key.

### Main features

- **Multi-AI quick summon:** Google Voice / Gemini overlay with layered fallback triggers, Google Circle to Search, ChatGPT floating voice ball with hot-swapping of the default assistant, Muse voice/text, and a catalog of other AI apps. Control-center tile and launcher shortcuts included.
- **OEM assistant interception:** detects the stock assistant's wake phrase window or power-key popup, dismisses it, releases the microphone (optionally force-stops it via Shizuku/Root to reduce screen flash), and launches your chosen AI. Chinese circle-to-search overlays can be swapped to Google Circle to Search. A 15-second capture mode records unknown package names on new ROMs.
- **Volume-key gestures:** long-press / double-press volume keys summon AI while normal taps keep 100% native volume behavior, with exact volume restore afterwards (including 150-step fine volume on HyperOS/OriginOS/ColorOS). Camera, screenshot, lock-screen and call scenarios are avoided automatically.
- **Keep-alive:** hide from recents, foreground keep-alive service, and automatic accessibility re-enable if the system turns it off.
- **Optional Root mode** (Magisk / KernelSU / APatch): writes the default assistant and power-key policy at system level, can reversibly freeze the stock assistant, and backs up original values for one-tap restore.
- **No Root needed** for the main flow: Shizuku over wireless debugging is enough to set the default assistant and enable accessibility.

### Install and set up

1. Download `GVoice-Air-1.9.10-envi.apk` from the [release](https://github.com/xcloudx12345/GVoice-Air-EN-VI/releases/tag/en-vi-v1.9.10) and install it (Android 8.0 / API 26+). Uninstall the upstream original first if present.
2. Open the app (English by default). To switch language: **Settings** tab → **Language / Ngôn ngữ** card at the top → **Tiếng Việt**.
3. Install [Shizuku](https://github.com/RikkaApps/Shizuku), start it via **wireless debugging** (Developer options → Wireless debugging → pair), then grant Shizuku permission inside GVoice Air.
4. In GVoice Air: set your **default assistant** (Gemini, Muse, ChatGPT…), enable the **accessibility service** (if HyperOS blocks it as a restricted setting: App info → ⋮ → Allow restricted settings, then enable again), and turn on **OEM assistant interception**.
5. Allow unrestricted battery / autostart for GVoice Air in system settings so the system does not kill it.
6. Test: long-press the power key or say the stock wake phrase (e.g. “小爱同学” on Xiaomi) — your chosen AI should open instead of the stock assistant.

### Managing intercept packages (built-in + captured)

Package lists in the intercept card come from two sources:

- **Built-in packages** from the detected ROM profile (e.g. on HyperOS: `com.miui.voiceassist`, `com.miui.voicetrigger`, `com.xiaomi.voice.service`…), tagged **(default)**.
- **Captured packages** you added yourself with the 15-second capture (“Add to voice intercept” / “Add circle-search swap”), tagged **(captured)**.

Both kinds can be deleted without wiping app data or permissions: open the intercept card in **Settings** → tap **Manage intercept packages** → tick entries (voice intercept and circle-search swap are listed together) → **Delete selected**, or **Clear all** to empty the whole list. Changes take effect immediately; no need to toggle accessibility. Careful: deleting built-in packages can stop OEM-assistant interception.

Deleted a built-in by mistake? Open **Manage intercept packages** again and tap **Reset default packages (keep captured)**: the profile's built-in packages come back in full, and your captured packages are kept. The dialog opens even when the list is empty, so Reset is always reachable.

### Build from source

Everything is built on GitHub Actions (`.github/workflows/build-en-vi.yml`): a push touching `tools/**` runs `tools/apply_i18n.py` (generates the EN/VI language layer, layout guards, donate QR, fixed CI keystore), then `build.sh`, and publishes the APK to the `en-vi-v1.9.10` release.

Local build (Linux): needs Android Build-Tools (`aapt2`, `d8`, `apksigner`), the `android-35` `android.jar`, JDK 11+ and Python 3. No Gradle.

```bash
git clone https://github.com/xcloudx12345/GVoice-Air-EN-VI.git
cd GVoice-Air-EN-VI
python3 tools/apply_i18n.py
bash build.sh
# output: dist/GVoice-Air-1.9.10-envi.apk
```

### Donate

The app is free and open source; donating unlocks nothing. If it helps you, open **Settings → Donate & support** in the app, tick the disclaimer, and scan the **MoMo / VietQR** code. Thank you!

### Credits and license

- Upstream project: [ken-0819/GVoice-Air](https://github.com/ken-0819/GVoice-Air) by ken-0819 (KeYanken) — all core features are theirs; this fork only adds the English/Vietnamese interface, intercept-package management, donate QR and CI packaging.
- Bundled components (see [NOTICE](NOTICE)): [RikkaApps/Shizuku-API](https://github.com/RikkaApps/Shizuku-API) (MIT), [LSPosed/AndroidHiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass) (Apache-2.0).
- Licensed under the [Apache License 2.0](LICENSE). Provided “as is”, for lawful shortcut/accessibility use; follow each AI service's terms.

---

## Tiếng Việt

GVoice Air là công cụ nhẹ cho mọi hãng Android (Android 8.0–17), dùng được cả khi không Root lẫn có Root, giúp gọi nhanh các trợ lý AI, chặn trợ lý mặc định của hãng và giữ dịch vụ trợ năng luôn sống.

Trên ROM nội địa Trung Quốc (HyperOS, OriginOS, ColorOS, MagicOS, HarmonyOS…), giữ phím nguồn hoặc hô câu đánh thức thường bị khóa vào trợ lý của hãng (Tiểu Ái, Tiểu V, Tiểu Bố, YOYO, Tiểu Nghệ…). GVoice Air chặn đúng khoảnh khắc đó và chuyển sang AI bạn thật sự muốn dùng: **Google Voice / lớp phủ Gemini, Khoanh vùng tìm kiếm (Circle to Search), giọng nói ChatGPT, Muse thoại/chữ**, cùng Claude, DeepSeek, Grok, Doubao, Kimi, Perplexity, Qwen, Copilot và nhiều AI khác. App viết Java thuần, giao diện kính tự vẽ, không dùng framework UI bên thứ ba, APK chỉ khoảng 300 KB.

### Bản fork này khác bản gốc chỗ nào

Đây là bản fork từ [ken-0819/GVoice-Air](https://github.com/ken-0819/GVoice-Air) v1.9.7 với giao diện Anh/Việt:

- **Menu ngôn ngữ trong app:** thẻ **Language / Ngôn ngữ** ở đầu tab **Cài đặt** chuyển toàn bộ giao diện giữa **English** (mặc định) và **Tiếng Việt** ngay lập tức; lựa chọn được ghi nhớ.
- **762 chuỗi giao diện đã dịch** đủ cả tiếng Anh lẫn tiếng Việt, chỉ dịch lúc hiển thị.
- **Từ khóa nhận diện trợ lý hãng giữ nguyên tiếng Trung có chủ đích** (ví dụ 小爱同学): đó là dữ liệu app dùng để nhận ra cửa sổ trợ lý hãng, nên chức năng chặn vẫn hoạt động ở cả hai ngôn ngữ. Câu đánh thức vẫn hô bằng tiếng Trung.
- **Quản lý gói chặn:** nút **Quản lý gói chặn** trong thẻ chặn trợ lý xóa được cả gói mặc định lẫn gói đã bắt, kèm **Khôi phục mặc định** để đưa gói mặc định quay lại (xem mục dưới).
- **Sửa lớp mờ Tiểu Ái (1.9.10):** sau khi chặn trợ lý hãng, AI thay thế chờ cửa sổ trợ lý biến mất thật (tối đa ~0,5 giây + 30ms chờ hiệu ứng tắt, chỉ chờ cửa sổ thật sự che màn hình) rồi mới khởi động, để Khoanh vùng tìm kiếm không chụp dính lớp mờ Tiểu Ái vào nền nữa. Cửa sổ đã mất sẵn thì không thêm độ trễ.
- **Sửa kẹt cử chỉ sau Khoanh vùng (1.9.9):** Khoanh vùng tìm kiếm luôn thử kênh VIS Direct trước (cả AUTO lẫn chọn tay Shizuku), vì kênh VIS (Shizuku) làm kẹt cử chỉ vuốt lên về Home trên HyperOS sau khi tắt Khoanh vùng; Shizuku chỉ là dự phòng kèm ghi log khi Direct thất bại. Gói launcher/Home, SystemUI, Settings và Google/Gemini bị denylist cứng, không bao giờ bị chặn hay force-stop kể cả tự bắt nhầm.
- **Ảnh QR donate** đã đổi thành mã MoMo / VietQR của chủ fork.
- **Kiểm tra cập nhật trỏ về fork này**, không trỏ về bản gốc tiếng Trung.
- **Chữ ký test CI cố định:** các bản build của fork cài đè lên nhau, giữ nguyên cài đặt/quyền. Nếu đã cài bản gốc của tác giả thì gỡ trước (khác chữ ký). Đây là khóa test công khai, không phải khóa phát hành tin cậy.

### Tính năng chính

- **Gọi nhanh nhiều AI:** lớp phủ Google Voice / Gemini với nhiều tầng kích hoạt dự phòng, Khoanh vùng tìm kiếm của Google, bóng giọng nói ChatGPT kèm đổi nóng trợ lý mặc định, Muse thoại/chữ và danh mục nhiều app AI khác. Có ô gạch trung tâm điều khiển và phím tắt ngoài màn hình chính.
- **Chặn trợ lý hãng:** nhận diện cửa sổ đánh thức bằng giọng nói hoặc popup giữ phím nguồn của trợ lý hãng, tự đóng cửa sổ, nhả micrô (có thể force-stop bằng Shizuku/Root để giảm chớp màn hình) rồi mở AI đã chọn. Khoanh vùng kiểu Trung Quốc có thể tự đổi sang Khoanh vùng tìm kiếm của Google. Chế độ bắt 15 giây ghi lại tên gói lạ trên ROM mới.
- **Cử chỉ phím âm lượng:** nhấn giữ / nhấn đúp phím âm lượng để gọi AI, chạm thường vẫn chỉnh âm lượng gốc 100%, gọi AI xong tự khôi phục chính xác mức âm lượng ban đầu (kể cả 150 mức âm lượng mịn trên HyperOS/OriginOS/ColorOS). Tự tránh các tình huống chụp ảnh, chụp màn hình, khóa màn hình, cuộc gọi.
- **Giữ sống:** ẩn khỏi đa nhiệm, dịch vụ tiền cảnh giữ tiến trình, tự bật lại trợ năng nếu hệ thống tắt mất.
- **Chế độ Root tùy chọn** (Magisk / KernelSU / APatch): ghi trợ lý mặc định và chính sách phím nguồn ở tầng hệ thống, đóng băng trợ lý hãng có thể khôi phục, sao lưu giá trị gốc để hoàn nguyên một chạm.
- **Không cần Root** cho luồng chính: Shizuku qua gỡ lỗi không dây là đủ để đặt trợ lý mặc định và bật trợ năng.

### Cài đặt và thiết lập

1. Tải `GVoice-Air-1.9.10-envi.apk` ở [release](https://github.com/xcloudx12345/GVoice-Air-EN-VI/releases/tag/en-vi-v1.9.10) và cài (Android 8.0 / API 26 trở lên). Nếu đã cài bản gốc của tác giả thì gỡ trước.
2. Mở app (mặc định English). Đổi ngôn ngữ: tab **Settings/Cài đặt** → thẻ **Language / Ngôn ngữ** ở trên cùng → **Tiếng Việt**.
3. Cài [Shizuku](https://github.com/RikkaApps/Shizuku), khởi động bằng **gỡ lỗi không dây** (Tùy chọn nhà phát triển → Gỡ lỗi không dây → ghép nối), rồi cấp quyền Shizuku trong GVoice Air.
4. Trong GVoice Air: đặt **trợ lý mặc định** (Gemini, Muse, ChatGPT…), bật **quyền trợ năng** (nếu HyperOS chặn vì "cài đặt bị hạn chế": Thông tin ứng dụng → ⋮ → Cho phép cài đặt bị hạn chế, rồi bật lại), và bật **chặn trợ lý hãng**.
5. Cho phép GVoice Air chạy nền không giới hạn pin + tự khởi động trong cài đặt hệ thống để không bị hệ thống giết mất.
6. Kiểm tra: giữ phím nguồn hoặc hô câu đánh thức của hãng (ví dụ "小爱同学" trên Xiaomi) — AI đã chọn phải mở thay vì trợ lý hãng.

### Quản lý gói chặn (mặc định + đã bắt)

Danh sách gói trong thẻ chặn trợ lý đến từ hai nguồn:

- **Gói mặc định** theo profile ROM đã nhận diện (ví dụ trên HyperOS: `com.miui.voiceassist`, `com.miui.voicetrigger`, `com.xiaomi.voice.service`…), gắn tag **(mặc định)**.
- **Gói đã bắt** do chính bạn thêm bằng chế độ bắt 15 giây ("Thêm vào chặn giọng nói" / "Thêm thay khoanh vùng"), gắn tag **(đã bắt)**.

Cả hai loại đều xóa được mà không mất dữ liệu app hay quyền đã cấp: mở thẻ chặn trợ lý trong **Cài đặt** → bấm **Quản lý gói chặn** → tick các mục cần xóa (chặn giọng nói và thay khoanh vùng liệt kê chung) → **Xóa mục đã chọn**, hoặc **Xóa tất cả** để làm trống toàn bộ danh sách. Thay đổi có hiệu lực ngay, không cần tắt/bật lại trợ năng. Lưu ý: xóa gói mặc định có thể làm chặn trợ lý hãng ngừng hoạt động.

Xóa nhầm gói mặc định? Mở lại **Quản lý gói chặn** và bấm **Khôi phục gói mặc định (giữ gói đã bắt)**: gói mặc định của profile quay lại đầy đủ, gói đã bắt được giữ nguyên. Danh sách trống dialog vẫn mở được nên luôn bấm được nút khôi phục.

### Build từ mã nguồn

Mọi thứ build trên GitHub Actions (`.github/workflows/build-en-vi.yml`): push chạm vào `tools/**` sẽ chạy `tools/apply_i18n.py` (sinh lớp ngôn ngữ Anh/Việt, chốt layout, ảnh QR donate, keystore test cố định), rồi `build.sh`, và đăng APK lên release `en-vi-v1.9.10`.

Build local (Linux): cần Android Build-Tools (`aapt2`, `d8`, `apksigner`), `android.jar` của `android-35`, JDK 11+ và Python 3. Không cần Gradle.

```bash
git clone https://github.com/xcloudx12345/GVoice-Air-EN-VI.git
cd GVoice-Air-EN-VI
python3 tools/apply_i18n.py
bash build.sh
# kết quả: dist/GVoice-Air-1.9.10-envi.apk
```

### Ủng hộ (Donate)

App miễn phí và mã nguồn mở; quyên góp không mở khóa thêm tính năng nào. Nếu app giúp ích cho bạn, mở **Cài đặt → Ủng hộ** trong app, tick tuyên bố miễn trừ và quét mã **MoMo / VietQR**. Cảm ơn bạn!

### Ghi công và giấy phép

- Dự án gốc: [ken-0819/GVoice-Air](https://github.com/ken-0819/GVoice-Air) của ken-0819 (KeYanken) — toàn bộ tính năng lõi là của tác giả gốc; fork này chỉ thêm giao diện Anh/Việt, quản lý gói chặn, ảnh QR donate và đóng gói CI.
- Thành phần đi kèm (xem [NOTICE](NOTICE)): [RikkaApps/Shizuku-API](https://github.com/RikkaApps/Shizuku-API) (MIT), [LSPosed/AndroidHiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass) (Apache-2.0).
- Giấy phép [Apache License 2.0](LICENSE). Phần mềm cung cấp "nguyên trạng", dùng cho mục đích phím tắt/trợ năng hợp pháp; tuân thủ điều khoản của từng dịch vụ AI.
