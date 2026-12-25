# GVoice Air EN/VI — Tổng hợp lỗi để phân tích

> Tài liệu này tổng hợp toàn bộ lỗi/vấn đề đã gặp của fork **GVoice Air EN/VI** tính đến **2026-12-25**, để một AI/GPT khác phân tích tiếp, đặc biệt là lỗi đang mở: **vuốt Home từ đáy kẹt sau khi đóng Circle to Search trên HyperOS**.
>
> Quy ước bằng chứng trong tài liệu:
>
> - **ĐÃ CHỨNG MINH TRÊN MÁY**: có log/screenshot/verdict trực tiếp từ thiết bị.
> - **ĐÃ SỬA, CHỜ TEST**: đã có bản sửa/build nhưng chưa có verdict thiết bị đầy đủ.
> - **GIẢ THUYẾT CHƯA CHỨNG MINH**: suy luận từ code/log, chưa có thí nghiệm phân biệt.
> - **GIỚI HẠN THIẾT KẾ**: không hẳn là bug, là giới hạn của cách tiếp cận/hệ điều hành/quy trình phát hành.
>
> Không có API key/token/secret nào trong tài liệu này.

---

## 1. Bối cảnh

- Repo fork: `xcloudx12345/GVoice-Air-EN-VI`, fork từ upstream `ken-0819/GVoice-Air` (Apache-2.0).
- Mục đích: chặn trợ lý OEM XiaoAI/Super XiaoAI trên HyperOS và chuyển hướng sang Gemini, Google Voice, Circle to Search (CTS) và các AI app khác. Fork thêm giao diện **English / Tiếng Việt**.
- Thiết bị test chính: **Redmi Turbo 5 Max**, SoC **Dimensity 9500s**, **HyperOS 4.0.5.0**.
- Chế độ chạy: **no-root + Shizuku + Accessibility Service**; upstream cũng có tùy chọn root nhưng máy test không root, Shizuku là UID shell 2000 thông thường.
- Build: **GitHub Actions** (`build.sh`, `aapt2`, `d8`, `apksigner`, Android 35 `android.jar`, JDK 11+, Python 3; không Gradle). Không build/chạy code repo trên máy local của người bảo trì fork.
- Bản hiện tại: **1.9.10-envi, versionCode 208**. Asset APK hiện tạm nằm dưới tag cũ `en-vi-v1.9.9` vì release `en-vi-v1.9.10` chưa được tạo.
- Lý do release chưa tạo: workflow có TAG/title/artifact hard-code theo version; GitHub App dùng để push file thường **không ghi được `.github/workflows/*` và không tạo release/upload release asset được**. Mỗi lần bump version, chủ repo phải tự dán workflow đã cập nhật trên GitHub web UI một lần.

### Thuật ngữ/kênh gọi Circle to Search

- **VIS Direct**: app tự gọi `VoiceInteractionManagerService.showSessionFromSession(...)` bằng UID của app.
- **VIS Shizuku**: cùng lời gọi nhưng binder được Shizuku server forward/wrap, hệ thống thấy caller là **shell UID 2000**.
- **CSService**: `startContextualSearch(1)` qua `IContextualSearchManager`, thực tế cần root/UID 0.
- **Lens fallback**: mở Google Lens bằng intent khi các kênh VIS thất bại.
- **AUTO**: chế độ tự chọn kênh; nội dung chính xác của AUTO đã thay đổi qua các bản 1.9.8 → 1.9.9 → code 208 (xem mục 2 và 10).

---

## 2. Lỗi đang mở chính: vuốt Home từ đáy kẹt sau khi đóng Circle to Search

### 2.1 Triệu chứng

- **ĐÃ CHỨNG MINH TRÊN MÁY**: sau khi vào Circle to Search rồi đóng, **cử chỉ vuốt từ đáy lên để về Home không còn phản ứng**.
- Chạm màn hình vẫn bình thường.
- Vuốt Back từ cạnh vẫn bình thường.
- App vẫn chạy, không phải treo toàn hệ thống, không phải overlay chặn chạm toàn màn hình.
- Lỗi gắn với vòng đời mở/đóng CTS, không xuất hiện trong sử dụng thường không qua CTS.

### 2.2 Lịch sử A/B theo phiên bản

#### 1.9.8-envi (versionCode 202)

- **ĐÃ CHỨNG MINH TRÊN MÁY**: chọn tay **VIS Shizuku** → đóng CTS xong kẹt vuốt Home.
- **ĐÃ CHỨNG MINH TRÊN MÁY**: chọn tay **VIS Direct** → không kẹt.
- **ĐÃ CHỨNG MINH TRÊN MÁY**: để **AUTO** → kẹt.
- AUTO cũ có thứ tự đại khái: CSService nếu root → hot-switch trợ lý mặc định sang Google → VIS Direct retry → VIS Shizuku fallback → Lens. Vì vậy AUTO kẹt trong khi Direct sạch gợi ý rằng trong ngữ cảnh AUTO, Direct có thể đã fail (ví dụ VIS chưa rebind xong sau hot-switch) rồi rơi xuống Shizuku. Đây là **suy luận từ code + A/B**, chưa có log fallback trực tiếp của vòng AUTO đầu tiên đó.

#### 1.9.9-envi (versionCode 203)

Thay đổi:

- CTS luôn thử **VIS Direct trước, 5 retries**, kể cả khi user chọn tay Shizuku hoặc AUTO.
- Shizuku chỉ còn là fallback có log cảnh báo nếu Direct thất bại thật.
- Chọn tay Direct vẫn là Direct-only.
- Chọn tay CSService/Lens/Gemini Direct giữ nguyên.
- Kênh voice Google/Gemini không đổi.
- Thêm hard denylist gói không bao giờ chặn/force-stop (xem mục 7).
- Thêm diagnostic log vòng đời CTS: kênh/kết quả, cửa sổ Google xuất hiện/biến mất, cửa sổ Launcher/SystemUI đầu tiên sau khi đóng, thời gian ms.

Mục đích là tránh đường Shizuku cho CTS vì A/B 1.9.8 cho thấy Shizuku kẹt còn Direct sạch. Tuy nhiên cơ chế gốc chưa được chứng minh tuyệt đối.

#### Code 204–206: chờ cửa sổ XiaoAI tắt để sửa nền mờ + chậm 5 giây

Các bản này thêm cơ chế chờ cửa sổ OEM biến mất trước khi launch CTS (chi tiết mục 4–6). Trong quá trình đó xuất hiện thêm hai hành động phụ:

- **BACK lần hai** (`GLOBAL_ACTION_BACK`) nếu cửa sổ XiaoAI còn tồn tại sau một ngưỡng thời gian.
- **Force-stop lại** XiaoAI nếu cửa sổ vẫn còn.

Ở code 206:

- **ĐÃ CHỨNG MINH TRÊN MÁY**: tốc độ launch đã nhanh lại (282–429ms), nhưng vuốt Home **vẫn kẹt**, kể cả chọn tay **VIS Direct** và một vòng AUTO, tất cả log `VIS_Direct=true`.
- Mọi vòng đều có BACK lần hai ở khoảng **+200–215ms**, vì cửa sổ XiaoAI chỉ biến mất ở +251–397ms.
- Một số vòng có force-stop lại ở **+439/+471ms**, tức sau khi CTS đã launch.
- Cửa sổ Google xuất hiện khoảng +275–314ms sau launch, biến mất quay về Telegram hoặc `com.miui.personalassistant`, rồi cửa sổ Launcher/SystemUI xuất hiện.

Điều này làm BACK lần hai và force-stop retry thành nghi phạm mới, vì Direct từng sạch trước khi cơ chế chờ này được thêm.

#### Code 207: bỏ BACK lần hai và force-stop retry

Thay đổi:

- Bỏ hẳn BACK lần hai.
- Bỏ hẳn force-stop retry.
- Chỉ còn BACK ban đầu của upstream + một lần force-stop XiaoAI, chờ cửa sổ biến mất theo `windowId` không dùng `getRoot()`, settle 30ms, deadline 500ms thì launch bất kể.
- Giữ Direct-first, denylist, kênh voice, quản lý gói, diagnostic log.

Verdict:

- **ĐÃ CHỨNG MINH TRÊN MÁY**: chọn tay Shizuku (thực chất bị override Direct-first) → không kẹt.
- **ĐÃ CHỨNG MINH TRÊN MÁY**: chọn tay Direct → không kẹt.
- **ĐÃ CHỨNG MINH TRÊN MÁY**: để AUTO → vẫn kẹt.

#### Audit AUTO sau code 207 và code 208

Audit code cho thấy hai bước chỉ AUTO mới có **không thực sự chạy** trong vòng AUTO đã kẹt trên máy test:

- **CSService attempt** chỉ chạy khi SDK đủ và có root hoặc Shizuku UID 0. Máy test Shizuku thường UID 2000, không root → không chạy. Lệnh shell kiểu `cmd contextual_search set temporary-package ...` cũng chỉ nằm trong nhánh đó.
- **Lens fallback** chỉ chạy sau khi Direct và Shizuku đều fail. Log vòng AUTO kẹt cho thấy Direct thành công ngay → Lens không chạy.

Phần còn lại của AUTO và manual về cơ bản giống nhau: kiểm tra root/Shizuku granted, hot-switch trợ lý mặc định chỉ khi Google chưa phải mặc định, VIS Direct retry, Shizuku fallback kèm cảnh báo (manual Direct thì Direct-only). Ngoài engine còn có hot-switch chuẩn bị song song trong lúc chờ cửa sổ XiaoAI, áp dụng cho mọi chế độ.

Nghi phạm còn lại sau audit:

1. **Hot-switch trợ lý mặc định** ở vòng AUTO đầu tiên: khi Google chưa phải mặc định, app ghi setting hệ thống bằng shell (`cmd role add-role-holder`, `settings put secure assistant/voice_interaction_service`, sleep khoảng 180ms). Các vòng manual sau đó Google đã là mặc định nên bỏ qua bước ghi này. Thứ tự test có thể làm AUTO trông như thủ phạm trong khi biến thật là “lần đầu ghi setting”.
2. **Trạng thái cử chỉ tồn dư** từ các vòng Shizuku/code 206 trước, chưa được xóa bằng reboot giữa các lần test.
3. Force-stop XiaoAI ban đầu.
4. Phiên CTS unavailable/GatewayActivity (bằng chứng mới ở mục 3).

Code **208** đã sửa để thu hẹp biến:

- Bỏ CSService attempt khỏi AUTO.
- Bỏ Lens fallback khỏi AUTO/manual-Shizuku.
- AUTO cho CTS giờ cùng chuỗi hành động hệ thống với manual Shizuku-override: hot-switch chỉ khi Google chưa phải mặc định → VIS Direct ×5 → Shizuku fallback kèm cảnh báo.
- Manual Direct giữ Direct-only; ở đường thành công cả ba chế độ giống hệt nhau theo mô phỏng/audit.
- Log từng bước mỗi vòng CTS, ví dụ `CTS路径=<mode>(同手动直调,无CSService/Lens)`, `默认助理Google=true/false`, `热切默认助理=...`, `热切预备跳过(默认助理已是Google)`, `热切预备=Google/失败 +Xms`.
- Đồng bộ `AppMeta.VERSION_CODE` lên 208.
- **ĐÃ SỬA, CHỜ TEST**: chưa có verdict đầy đủ rằng code 208 AUTO hết kẹt sau reboot và nhiều vòng lặp lại.

### 2.3 Cơ chế phiên CTS giả cử chỉ

Đường VIS hiện tại gọi đại khái:

```text
showSessionFromSession(
  token = null,
  bundle = {
    invocation_time_ms = ...,
    omni.entry_point = 1,
    micts_trigger = true
  },
  flags = 7,
  attrTag = "hyperOS_home"
)
```

`flags = 7` giải mã thành:

```text
SHOW_WITH_ASSIST | SHOW_WITH_SCREENSHOT | SHOW_SOURCE_ASSIST_GESTURE
```

Tức phiên CTS tự khai rằng nó được mở bởi **cử chỉ trợ lý/Home của hệ thống**, mặc dù thực tế không có vuốt hệ thống thật; nó được kích hoạt sau khi chặn XiaoAI bằng accessibility/Shizuku.

Khác biệt caller:

- VIS Direct: hệ thống thấy app UID.
- VIS Shizuku: hệ thống thấy shell UID 2000 và shell attribution.

**GIẢ THUYẾT CHƯA CHỨNG MINH**: HyperOS SystemUI/MiuiHome và/hoặc Google VoiceInteractionService đối xử với phiên này như một phiên cử chỉ Home của launcher vì tổ hợp `attrTag="hyperOS_home"` + `micts_trigger=true` + `SHOW_SOURCE_ASSIST_GESTURE`. Khi CTS đóng, trạng thái/reset của cử chỉ đáy không hoàn tất, đặc biệt nếu caller là shell hoặc nếu có hành động phụ chen vào teardown. Kết quả là vuốt đáy chết nhưng chạm và Back cạnh vẫn sống.

Các giả thuyết con:

- Bottom-edge exclusion rect/gesture region được đăng ký dưới danh tính shell/app rồi không được gỡ sạch.
- Google VIS session/window không finish/hide sạch một cách vô hình.
- SystemUI chờ một sự kiện kết thúc cử chỉ Home không bao giờ tới vì cử chỉ ban đầu là giả.
- `miui.systemui.plugin`/MiuiHome giữ trạng thái chuyển cảnh sau khi CTS đóng.

Chưa có logcat của SystemUI/MiuiHome/Google VIS quanh thời điểm đóng CTS để chứng minh cơ chế ở tầng hệ thống.

### 2.4 Nghi phạm còn lại, xếp theo trạng thái bằng chứng

| Nghi phạm | Bằng chứng hiện có | Trạng thái |
|---|---|---|
| Caller shell UID 2000 qua Shizuku | 1.9.8 Shizuku kẹt, Direct sạch; cùng tham số phiên, khác caller | Mạnh nhưng chưa chứng minh cơ chế hệ thống |
| BACK lần hai trong lúc XiaoAI teardown | Code 206 Direct kẹt, mọi vòng có BACK2 +200–215ms; code 207 bỏ BACK2 thì manual sạch | Mạnh, chưa tách riêng khỏi force-stop retry/residual state |
| Force-stop lại sau launch | Một số vòng code 206 có re-force-stop +439/+471ms | Trung bình; không phải mọi vòng |
| Hot-switch ghi setting trợ lý mặc định | Có thể trùng vòng AUTO đầu; code 208 đã log chạy/skip | Chưa chứng minh; cần log vòng kẹt có hot-switch thật hay skip |
| Force-stop XiaoAI ban đầu | Luôn có trong các vòng; manual sạch ở code 207 vẫn có force-stop ban đầu | Yếu hơn, nhưng chưa loại trừ tương tác với foreground/unavailable |
| Trạng thái tồn dư chưa reboot | Nhiều A/B liên tiếp trên cùng máy | Confounder thật; cần reboot trước mỗi nhóm test |
| Phiên CTS unavailable/GatewayActivity | Bằng chứng mới mục 3 | Chưa xác nhận vòng unavailable có để lại kẹt vuốt hay không |
| Chính phiên Direct `hyperOS_home` | Direct sạch trong nhiều vòng bình thường, nhưng code 206 Direct kẹt khi có BACK2 | Không đủ một mình giải thích mọi trường hợp |

---

## 3. Bằng chứng mới 2026-12-25 22:38–22:39: Circle to Search unavailable

### 3.1 Vòng bình thường

**ĐÃ CHỨNG MINH TRÊN MÁY** qua log Direct:

- 22:38:00, 22:38:21, 22:38:58: CTS mở cửa sổ Google class  
  `com.google.android.apps.search.lens.LensientActivity`.
- Đây là cửa sổ Circle to Search/Lens thật.
- Đóng xong quay về `org.telegram.messenger` / `org.telegram.ui.LaunchActivity`.
- Trợ lý mặc định đã là Google, hot-switch skip, `VIS_Direct=true`.
- Tổng chờ launch các vòng khoảng 208–535ms tùy vòng.

### 3.2 Vòng unavailable

Screenshot 22:39 cho thấy màn hình Google với thông báo:

```text
Circle to Search isn't available
```

Log tương ứng, chế độ **Direct**:

```text
22:39:04 [OK] ... 谷歌圈搜 -> VIS 圈选直调 (9ms) |
  CTS模式=vis_direct;
  CTS路径=vis_direct(同手动直调,无CSService/Lens);
  默认助理Google=true;
  VIS_Direct=true;

22:39:04 [拦截时序] 热切预备跳过(默认助理已是Google) target=cts
22:39:04 [拦截时序] force-stop(首次/Shizuku) pkg=com.miui.voiceassist ok=true code=0 +222ms
22:39:04 [拦截时序] 启动 target=cts reason=window-gone 总等待+208ms
22:39:04 [拦截时序] OEM窗口已消失 pkg=com.miui.voiceassist winId=13111 +178ms check=1ms, settle 30ms后启动 cts

22:39:05 [CTS诊断] Google窗口出现
  pkg=com.google.android.googlequicksearchbox
  cls=com.google.android.libraries.search.integrations.deeplink.GoogleAppGatewayActivity
  channel=VIS 圈选直调 +670ms

22:39:06 [CTS诊断] Google窗口消失,回到
  pkg=miui.systemui.plugin
  cls=android.widget.FrameLayout
  channel=VIS 圈选直调 +1952ms

22:39:06 [CTS诊断] 关闭后Launcher/SystemUI窗口
  pkg=com.android.systemui
  channel=VIS 圈选直调 +2461ms
```

Điểm khác vòng bình thường:

- Google mở **`GoogleAppGatewayActivity`** thay vì `LensientActivity`.
- Đóng xong quay về **`miui.systemui.plugin`** thay vì app trước đó (Telegram).
- Sau đó cửa sổ `com.android.systemui` xuất hiện.
- Vòng này được gọi khoảng **2 giây sau** khi vòng CTS trước đóng và hệ thống chuyển qua Launcher/SystemUI:
  - 22:38:58 mở CTS từ Telegram.
  - 22:39:00 Google biến mất, về Telegram.
  - 22:39:02 cửa sổ Launcher/SystemUI.
  - 22:39:04 gọi CTS tiếp và unavailable.

### 3.3 Đã loại trừ trong vòng unavailable này

**ĐÃ CHỨNG MINH TRÊN MÁY** từ log:

- Không phải AUTO: đang Direct.
- Không phải hot-switch: `热切预备跳过(默认助理已是Google)`.
- Không phải Google chưa phải trợ lý mặc định: `默认助理Google=true`.
- Không phải Direct fail/Shizuku fallback: `VIS_Direct=true`.
- Không phải launch chậm: tổng chờ 208ms, cửa sổ OEM mất +178ms, check 1ms.
- Không phải CSService/Lens: log ghi rõ đường Direct không CSService/Lens.

### 3.4 Chưa xác nhận

- Foreground chính xác tại thời điểm gọi vòng 22:39:04 là màn hình chính, `miui.systemui.plugin`, một lớp phủ hệ thống, hay app thường nhưng accessibility window list trả về SystemUI plugin.
- User có vừa vuốt Home từ Telegram rồi gọi XiaoAI ngay hay không.
- Đóng màn hình unavailable xong vuốt Home có kẹt hay không.
- Đóng bằng nút X, Back cạnh, hay vuốt đáy.
- Unavailable có tái hiện khi gọi từ màn hình chính sau khi chờ ổn định lâu hơn, hay chỉ khi gọi ngay sau chuyển cảnh CTS → Home.

### 3.5 Câu hỏi phân tích riêng cho hiện tượng unavailable

1. `GoogleAppGatewayActivity` + “Circle to Search isn't available” trong ngữ cảnh này nghĩa là gì ở tầng Google VIS/contextual search? Thiếu ngữ cảnh chụp màn hình, foreground là SystemUI/launcher, phiên trước chưa đóng sạch, role/contextual-search package chưa sẵn sàng, hay tham số invocation không hợp lệ?
2. Unavailable là **nguyên nhân** để lại trạng thái cử chỉ, hay chỉ là **triệu chứng** của việc foreground/SystemUI chuyển cảnh chưa ổn định, và chính chuyển cảnh đó mới làm kẹt vuốt?
3. Nếu GVoice phát hiện Google mở `GoogleAppGatewayActivity` hoặc text unavailable, cách kết thúc phiên sạch nào an toàn nhất?
   - Gọi `hideSessionFromSession(null)` hoặc API tương đương.
   - Gửi `GLOBAL_ACTION_BACK`.
   - Force-stop Google Searchbox.
   - Chờ foreground ổn định rồi mới launch CTS.
   - Route trực tiếp Lens activity/intent thay vì VIS session.
   - Không làm gì, chỉ log và để user đóng.
4. Rủi ro của từng cách: BACK có thể lặp lại lỗi code 206; force-stop Google có thể phá trợ lý mặc định/voice; hide session có thể không có tác dụng với token null; chờ ổn định làm chậm; route Lens trực tiếp mất ngữ cảnh CTS thật.
5. Có nên chặn/trì hoãn CTS khi foreground là launcher/`miui.systemui.plugin`/SystemUI, hay CTS trên màn hình chính là use case hợp lệ phải hỗ trợ bằng tham số khác?

---

## 4. Lỗi nền mờ XiaoAI đóng băng trong Circle to Search

### Triệu chứng

- **ĐÃ CHỨNG MINH TRÊN MÁY**: screenshot 2026-12-25 20:04 cho thấy CTS mở trên Discord nhưng nền vẫn còn hiệu ứng mờ/blur của XiaoAI đóng băng phía sau.
- User mô tả: XiaoAI chưa kịp tắt thì CTS đã nhảy lên nên màn hình vẫn còn hiệu ứng mờ của XiaoAI.

### Nguyên nhân cũ

**ĐÃ CHỨNG MINH TỪ CODE + SCREENSHOT**:

- Sequence cũ: `GLOBAL_ACTION_BACK` → queue `am force-stop` bất đồng bộ, không chờ hoàn tất → launch thay thế sau delay cố định.
- Delay cũ: voice path khoảng 130ms khi có force-stop / 210ms khi không; circle path khoảng 180ms / 260ms.
- CTS dùng `SHOW_WITH_SCREENSHOT`, nên nó chụp lại màn hình trong lúc backdrop blur của XiaoAI đang animate tắt và đóng băng ảnh đó làm nền CTS.
- Viền/scrim riêng của CTS là bình thường; lỗi là toàn bộ nền bị blur của XiaoAI.

### Cách sửa hiện tại

- Chờ cửa sổ OEM/XiaoAI biến mất thật trước khi launch.
- Theo dõi cửa sổ theo `windowId`, poll `getWindows()`, không gọi `getRoot()` trong đường chờ.
- Settle thêm 30ms sau khi cửa sổ biến mất.
- Deadline 500ms: quá hạn vẫn launch để không treo trải nghiệm.
- Hot-switch chuẩn bị song song trong lúc chờ nếu cần.

### Trạng thái

- **ĐÃ SỬA, CHỜ TEST/CHƯA XÁC NHẬN RÕ**: log cho thấy launch sau khi cửa sổ XiaoAI biến mất + settle, nhưng user chưa đưa verdict rõ ràng “hết mờ” cho bản cuối. Không nên claim blur đã device-proven chỉ từ log.

---

## 5. Lỗi chậm khoảng 5 giây khi mở Circle to Search

### Triệu chứng và số đo

Sau bản chờ cửa sổ đầu tiên, user báo “chậm quá”. Timing log cho thấy:

- Cửa sổ XiaoAI biến mất ở **+91, +145, +162, +191, +207ms**.
- Force-stop OK ở **+115 đến +325ms**.
- Nhưng tổng chờ launch là **+5.202, +5.235, +5.250, +5.280, +5.378ms**.

Tức khoảng **5,0–5,1 giây** nằm trong một lần kiểm tra cửa sổ OEM còn hiển thị hay không, không phải thời gian XiaoAI tắt thật.

### Nguyên nhân

**ĐÃ CHỨNG MINH TỪ CODE + SỐ ĐO**:

- Hàm kiểm tra cửa sổ cũ gọi `AccessibilityWindowInfo.getRoot()` để lấy root node và so package/text.
- Khi `com.miui.voiceassist` đang bị force-stop/teardown, truy vấn accessibility node vào process đang chết có thể block main thread tới accessibility interaction timeout khoảng 5 giây.
- Log ghi elapsed trước khi gọi check nên trông như cửa sổ đã mất sớm nhưng launch bị giữ lại sau đó.

### Cách sửa code 206

- Bỏ hoàn toàn `getRoot()` khỏi đường chờ cửa sổ OEM.
- Ghi lại `windowId` của cửa sổ XiaoAI lúc bắt đầu chặn.
- Poll chỉ bằng `getWindows()` để xem `windowId` đó còn tồn tại không.
- Poll trên `HandlerThread` riêng (`gvoice-oem-wait`), không block main thread.
- Deadline độc lập 500ms trên main handler, launch đúng một lần.
- Poll 16ms, settle 30ms.

### Kết quả sau sửa

**ĐÃ CHỨNG MINH TRÊN MÁY** qua log code 206:

- Cửa sổ biến mất +251–397ms.
- `check=0–2ms`.
- Tổng chờ launch **282–429ms**.
- `reason=window-gone` mọi vòng.

Kết luận: lỗi chậm 5 giây đã được chứng minh nguyên nhân và sửa hiệu quả. Phần còn mở là tác dụng phụ cử chỉ của các hành động phụ đi kèm trong code 204–206, không phải cơ chế chờ `windowId` tự thân đã được chứng minh gây kẹt.

---

## 6. BACK lần hai và force-stop retry trong code 204–206

### Bối cảnh thêm vào

Để ép cửa sổ XiaoAI tắt nhanh trong các bản chờ cửa sổ đầu tiên:

- Code 204: poll 40ms, settle 80ms, BACK lần hai nếu còn cửa sổ sau khoảng 350ms, force-stop lại sau khoảng 550ms, timeout 900ms.
- Code 205: tối ưu tốc độ poll/settle/timeout nhưng chưa root-fix `getRoot()`, không được khuyến nghị cài.
- Code 206: root-fix `getRoot()`, nhưng vẫn giữ BACK lần hai ở ngưỡng khoảng 200ms và force-stop lại ở khoảng 320ms.

### Vì sao bị nghi

- BACK lần hai bắn đúng lúc XiaoAI teardown và ngay trước phiên CTS giả cử chỉ Home.
- Force-stop lại đôi khi bắn sau khi CTS đã launch.
- Code 206 Direct kẹt dù Direct từng sạch; mọi vòng đều có BACK2, một số vòng có re-force-stop.
- Code 207 bỏ cả hai thì manual Direct/Shizuku-override sạch, nhưng AUTO vẫn kẹt và residual state/hot-switch chưa tách riêng.

### Trạng thái

- **ĐÃ SỬA, CHƯA CHỨNG MINH TUYỆT ĐỐI TỪNG YẾU TỐ**: code 207/208 không còn BACK2 và force-stop retry.
- Không nên thêm lại BACK/force-stop mù để “dọn phiên” nếu chưa có bằng chứng, vì chính chúng là nghi phạm gây kẹt vuốt.

---

## 7. Lỗ hổng gói chặn: `com.miui.home` bị bắt thành gói chặn

### Nguyên nhân

- **ĐÃ CHỨNG MINH TỪ CODE + SCREENSHOT DANH SÁCH GÓI**: bộ lọc capture cũ loại package chứa chuỗi `"launcher"`, input method và SystemUI, nhưng **`com.miui.home` không chứa chuỗi `"launcher"`**.
- Vì vậy launcher HyperOS có thể bị cơ chế “bắt gói” ghi nhận thành gói chặn như một trợ lý OEM.
- Nguy cơ: GVoice có thể cố chặn/force-stop launcher, gây lỗi Home/cử chỉ hoặc vòng lặp chuyển hướng.

### Làm rõ mặc định HyperOS

`com.miui.home` **không phải** gói mặc định HyperOS trong code. Mặc định voice HyperOS gồm các gói kiểu:

- `com.miui.voiceassist`
- `com.miui.voicetrigger`
- `com.xiaomi.aiasst.service`
- `com.xiaomi.voiceassistant`

Mặc định circle gồm:

- `com.xiaomi.aiasst.vision`
- `com.miui.contentextension`

`com.miui.home` và `com.xiaomi.voice.service` trong screenshot của user là **gói đã bắt** (captured), không phải mặc định. Reset gói mặc định không khôi phục/xóa gói đã bắt; muốn bỏ gói đã bắt phải xóa riêng hoặc denylist bypass.

### Cách sửa 1.9.9

Thêm hard denylist kiểu `OemProfileRegistry.isNeverInterceptPackage`, áp dụng ở nhiều lớp:

- Khi hợp thành effective intercept list.
- Khi capture gói mới.
- Ở cả hai intercept entry point voice/circle.
- Ở kiểm tra an toàn trước force-stop.

Denylist gồm:

- `com.miui.home`.
- Package chứa `launcher`.
- Package kết thúc `.home`.
- SystemUI.
- Settings/securitycenter.
- Package gesture/navigation.
- Google Searchbox `com.google.android.googlequicksearchbox`.
- Bard/Gemini package liên quan.

Gói denylist đã bị bắt từ trước bị bỏ qua/ẩn khỏi effective manage list; bản ghi trong Prefs có thể còn nhưng bị bypass.

### Trạng thái

- **ĐÃ SỬA**: lỗ hổng capture launcher đã đóng bằng denylist nhiều lớp.
- Chưa có bằng chứng `com.miui.home` từng thực sự bị force-stop trong các vòng kẹt vuốt đã log; không nên đổ lỗi kẹt vuốt hiện tại cho nó nếu log không cho thấy intercept launcher.

---

## 8. Quản lý gói chặn: thiếu xóa/reset, đã bổ sung

Đây là **thiếu tính năng đã sửa**, không phải bug còn mở.

### Ban đầu

- ROM profile có gói mặc định.
- Gói user bắt thêm lưu trong Prefs, ví dụ `intercept_custom_pkgs` và `intercept_custom_circle_pkgs`.
- Ban đầu không có UI xóa gói bắt nhầm, nên gói sai như `com.miui.home` kẹt trong danh sách.

### Đã sửa theo từng bước

1. Cho xóa gói đã bắt: đánh dấu `(đã bắt)/(captured)`, xóa mục đã chọn hoặc xóa tất cả, hiệu lực ngay.
2. Cho xóa cả gói mặc định: removed defaults lưu ở `intercept_removed_default_pkgs` và `intercept_removed_default_circle_pkgs`.
3. Thêm reset: **“Khôi phục gói mặc định (giữ gói đã bắt)” / “Reset default packages (keep captured)”**.
4. Effective list mọi nơi:

```text
(profile defaults - removed defaults) + captured
```

5. Dialog “Quản lý gói chặn / Manage intercept packages” liệt kê nhóm voice/circle, tag `(mặc định)/(default)` hoặc `(đã bắt)/(captured)`, cảnh báo, xóa đã chọn, xóa tất cả, reset mặc định.
6. Danh sách rỗng vẫn mở được dialog để Reset còn là đường cứu hộ.

Lưu ý: Reset chỉ xóa bản ghi removed-default, **giữ captured**. Reset không khôi phục gói đã bắt đã bị xóa và không biến `com.miui.home` thành mặc định.

---

## 9. Hot-switch trợ lý mặc định sang Google, không restore

### Hành vi hiện tại

- Khi chạy CTS, nếu Google chưa phải trợ lý mặc định, GVoice dùng Shizuku/root để hot-switch trợ lý mặc định sang Google.
- Kiểm tra hiện tại bằng API nội bộ/`Settings.Secure` để biết Google đã là mặc định chưa.
- Nếu chưa, ghi setting bằng shell, ví dụ role holder và `assistant`/`voice_interaction_service`, rồi chờ ngắn khoảng 180ms.
- **Không có restore** trợ lý mặc định cũ sau CTS.
- Sau lần CTS đầu tiên, mặc định thường thành Google và các vòng sau skip hot-switch.

### Vấn đề

- Thay đổi trạng thái máy ngoài ý muốn nếu user chỉ muốn thử CTS một lần.
- Là confounder trong A/B AUTO/manual vì vòng đầu có ghi setting, vòng sau không.
- Có thể làm VIS rebind chậm, khiến Direct fail trong AUTO cũ rồi rơi xuống Shizuku.
- Nếu HyperOS/SystemUI đang trong chuyển cảnh trợ lý, ghi setting đúng lúc chặn có thể tương tác với trạng thái cử chỉ. Đây là **giả thuyết**, chưa chứng minh.
- Code 208 đã log rõ hot-switch chạy thật hay skip để vòng test sau phân biệt được.

### Câu hỏi thiết kế

- Có nên chuyển hot-switch thành thao tác chuẩn bị một lần trong Settings, kèm nút restore, thay vì ghi setting giữa lúc chặn?
- Nếu Google chưa phải mặc định, nên báo lỗi rõ và dừng CTS, hay vẫn hot-switch nhưng chờ rebind ổn định lâu hơn?
- Có cách nào gọi CTS mà không cần đổi trợ lý mặc định toàn cục trên HyperOS no-root/Shizuku không?

---

## 10. AUTO cũ và CSService/Lens

### AUTO cũ

Thứ tự khái quát trước code 208:

1. Thử CSService nếu đủ điều kiện root/UID 0.
2. Hot-switch trợ lý mặc định sang Google nếu cần.
3. VIS Direct retry.
4. VIS Shizuku fallback.
5. Lens fallback.

Vấn đề:

- CSService chọn tay vẫn cần root thật; trên máy no-root/Shizuku thường, chọn CSService không chạy được như kỳ vọng và có thể fallback sang VIS cho voice.
- Trong AUTO, CSService attempt không chạy trên máy test vì không root/UID 0, nên không giải thích vòng AUTO kẹt đã log.
- Lens fallback chỉ chạy khi Direct + Shizuku fail, nên cũng không giải thích vòng AUTO kẹt có Direct success.
- Hot-switch trong AUTO có thể làm VIS rebind chậm; Direct fail rồi rơi Shizuku là giả thuyết cho AUTO 1.9.8, nhưng code 207/208 Direct-first và log chi tiết hơn.

### Code 208

- Bỏ CSService attempt và Lens fallback khỏi AUTO.
- AUTO CTS đi đường manual sạch.
- CSService chỉ còn khi user chọn tay và có root thật.
- **ĐÃ SỬA, CHỜ TEST** verdict AUTO sau reboot/nhiều vòng.

---

## 11. Nguy cơ vòng lặp Google ở voice path cũ

### Vấn đề cũ

- Circle path đã hard-exclude Google Searchbox và Bard.
- Voice path ban đầu thiếu hard-exclude tương đương.
- Nếu Google bị capture thành gói chặn và target đổi, về lý thuyết GVoice có thể chặn/force-stop chính Google rồi chuyển hướng vòng lặp.

### Trạng thái

- **ĐÃ SỬA** bằng hard denylist 1.9.9 áp dụng cả effective list, capture, intercept entry và force-stop safety.
- Chưa có bằng chứng vòng lặp này từng xảy ra trên máy test; đây là lỗ hổng thiết kế đã đóng phòng ngừa.

---

## 12. UI/i18n và lỗi hiển thị đã sửa

### 12.1 Status pill tiếng Việt bóp nhãn thành cột một ký tự

- **ĐÃ CHỨNG MINH TRÊN MÁY** bằng screenshot: bản EN/VI đầu tiên, status pill tiếng Việt dài chiếm hết chiều ngang, nhãn kiểu “Chống bị tắt nền…” bị bóp thành cột một ký tự dọc; một grid button cũng bị cắt chữ.
- Đã sửa:
  - Status pill tối đa 56% chiều rộng, wrap tối đa 2 dòng.
  - Grid button wrap 2 dòng.
  - Rút ngắn 47 chuỗi EN/VI dài.
- Trạng thái: **đã sửa**, cần verdict layout cuối nếu muốn đóng hoàn toàn.

### 12.2 Thiếu About card

- Audit cho thấy app ban đầu **không có About card** dù user kỳ vọng có mục giới thiệu/credit.
- Đã thêm About/Giới thiệu song ngữ ở cuối Settings:
  - Mô tả app.
  - Version.
  - Credit hai lớp: upstream `ken-0819/GVoice-Air` (Apache-2.0) và fork EN/VI.
  - Nút link repo fork, latest release, Issues, upstream.
  - Footer tên repo, changelog notes.
- Đã bỏ định danh upstream không còn phù hợp trong fork và sửa update-check fallback asset name.

### 12.3 Version code lệch

- `AppMeta.VERSION_CODE` từng kẹt ở 205 trong khi manifest đã cao hơn, làm thẻ About hiển thị sai code.
- Code 208 đồng bộ `AppMeta.VERSION_CODE = 208` với manifest `1.9.10-envi`.

### 12.4 Update checker

- Update check đã trỏ về fork thay vì upstream.
- Fallback asset name từng sai và đã sửa.
- Giới hạn còn lại: release 1.9.10 chưa đăng nên update checker chưa thể xác nhận bản 208 từ release thật.

### 12.5 i18n implementation

- `tools/i18n_map.json` + `tools/apply_i18n.py` chạy trong GitHub Actions và sinh `Lang.java`.
- Ban đầu 762 chuỗi duy nhất được dịch EN/VI; các bản sau thêm chuỗi khi UI mở rộng.
- Dịch chỉ ở display sink qua `Lang.t(...)`: `setText`, hint, title, dialog, Toast, notification, tile label, Canvas `drawText`, `measureText`.
- Chuỗi gốc dùng để nhận diện cửa sổ/text trợ lý OEM không bị sửa, để interception XiaoAI vẫn hoạt động ở cả hai ngôn ngữ.

---

## 13. Giới hạn còn tồn tại

### 13.1 Wake word và chuỗi Trung giữ nguyên

- **GIỚI HẠN THIẾT KẾ**: user vẫn phải nói wake word tiếng Trung **“小爱同学”** để XiaoAI thức dậy; fork không biến XiaoAI thành trợ lý tiếng Việt gốc.
- Khoảng **60 chuỗi Trung giữ nguyên có chủ đích**, gồm wake word như `小爱同学`, `超级小爱`, từ khóa nhận diện cửa sổ/circle search OEM, và một số từ khóa chấm điểm nút Muse khi dùng để khớp text node.
- Dịch các chuỗi này ở tầng matching sẽ phá interception.

### 13.2 Label hệ thống không theo toggle trong app

- QS tile, accessibility service label, shortcut label do Android đọc theo locale máy, mặc định tiếng Anh, không đổi theo toggle English/Tiếng Việt trong app.
- Notification channel name chỉ cập nhật khi service tạo lại channel.
- Đây là giới hạn Android/manifest/resource, không phải lỗi toggle chính trong Settings. Toggle trong app đổi UI ngay và giữ tab hiện tại; mặc định English, lựa chọn được lưu.

### 13.3 Ký APK bằng public test keystore

- CI ký bằng **public test keystore nhúng sẵn** để các build từ run 3 trở đi cài đè lên nhau, giữ dữ liệu/quyền.
- Build đầu tiên run 2 dùng khóa CI ngẫu nhiên nên phải gỡ một lần.
- Public test key không phải khóa phát hành tin cậy; ai cũng có thể ký APK cùng khóa. Release notes cần nói rõ điều này.
- Đây là đánh đổi tiện lợi cài đè so với tin cậy phát hành.

### 13.4 Workflow/release thủ công

- Workflow TAG/title/artifact hard-code theo version.
- GitHub App không ghi `.github/workflows/*`, không rename repo, không sửa metadata, không tạo release/upload asset.
- Mỗi lần bump version, chủ repo phải dán workflow một lần.
- Release `en-vi-v1.9.10` chưa đăng; asset code 208 tạm dưới tag `en-vi-v1.9.9`, dễ gây nhầm version/tag.

### 13.5 Hot-switch không restore

- Như mục 9: sau CTS, trợ lý mặc định có thể đã thành Google và không tự trả về XiaoAI/trợ lý cũ.
- Đây vừa là giới hạn thiết kế vừa là confounder khi test cử chỉ.

### 13.6 Phụ thuộc hành vi HyperOS/Google không tài liệu hóa

- CTS qua `showSessionFromSession` với `hyperOS_home`/`micts_trigger` là đường vòng no-root/Shizuku, không phải API công khai ổn định cho app bên thứ ba.
- HyperOS SystemUI/MiuiHome và Google VIS có thể thay đổi hành vi theo bản ROM/Google app.
- Không có logcat hệ thống đầy đủ thì khó chứng minh cơ chế reset cử chỉ ở tầng ROM.

---

## 14. Những thứ đã loại trừ hoặc không đủ giải thích

1. **Overlay chặn chạm**: app không tạo overlay chặn chạm, không có `SYSTEM_ALERT_WINDOW`.
2. **Accessibility gesture**: không có touch-exploration/gesture flags liên quan vuốt hệ thống, không có đường `onGesture`/`dispatchGesture` gây nuốt vuốt đáy.
3. **QuickTriggerActivity**: activity trong suốt dùng `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE` và finish nhanh; không giải thích kẹt vuốt sau CTS.
4. **Window scan gây treo**: accessibility config có window-state/windows-changed, filter-key-events, retrieve-interactive-windows. Scan có thể gây jank về lý thuyết, nhưng triệu chứng “chỉ vuốt đáy chết, chạm và Back cạnh bình thường” không khớp treo scan toàn cục.
5. **AOSP session owner**: AOSP `VoiceInteractionManagerService.showSessionFromSession` clear calling identity và không dùng token theo cách giải thích đơn giản; vì vậy không thể kết luận chỉ bằng “token null nên session không có owner”. Phần đặc thù nằm ở HyperOS/Google VIS.
6. **CSService/Lens trong vòng AUTO kẹt đã log**: CSService cần root/UID 0 không có trên máy; Lens chỉ sau Direct+Shizuku fail trong khi Direct thành công.
7. **Unavailable vòng 22:39 do hot-switch/default assistant/launch delay**: log loại trừ cả ba; mặc định đã Google, hot-switch skip, Direct success, launch 208ms.
8. **`com.miui.home` là mặc định HyperOS**: sai; nó là gói đã bắt do lỗ hổng lọc capture. Denylist đã bypass, và chưa có log nó bị intercept trong vòng kẹt.
9. **Chậm 5 giây do XiaoAI tắt chậm**: sai; XiaoAI mất dưới khoảng 207ms trong log đầu, phần 5 giây là `getRoot()` block.
10. **Nền mờ do CTS tự blur toàn nền**: không đúng; screenshot cho thấy backdrop blur XiaoAI bị chụp đóng băng. CTS scrim riêng là bình thường.

---

## 15. Câu hỏi gửi GPT phân tích

Hãy phân tích như một bài toán Android/HyperOS/Google VIS, dựa trên bằng chứng trên, không giả định thêm log chưa có.

### 15.1 Xếp hạng nguyên nhân kẹt vuốt Home

Xếp hạng các nguyên nhân sau theo bằng chứng, nêu rõ cái nào đã chứng minh, cái nào chỉ là giả thuyết:

- Caller shell UID 2000 qua Shizuku.
- Fake assist gesture session: `flags=7`, `SHOW_SOURCE_ASSIST_GESTURE`, `attrTag="hyperOS_home"`, `micts_trigger=true`, `token=null`.
- BACK lần hai trong teardown.
- Force-stop retry sau launch.
- Force-stop XiaoAI ban đầu.
- Hot-switch ghi setting trợ lý mặc định.
- Trạng thái tồn dư chưa reboot.
- Phiên unavailable/`GoogleAppGatewayActivity`.
- Foreground launcher/`miui.systemui.plugin`/SystemUI hoặc gọi CTS ngay sau chuyển cảnh Home.
- Google VIS session không hide/finish sạch.
- HyperOS bottom gesture exclusion/reset không hoàn tất.

### 15.2 Cơ chế hệ thống cần giải thích

- HyperOS SystemUI/MiuiHome xử lý `SHOW_SOURCE_ASSIST_GESTURE` + `hyperOS_home` như thế nào khi không có cử chỉ thật?
- Vì sao chạm và Back cạnh còn sống nhưng vuốt đáy chết?
- Caller shell UID 2000 khác app UID ở điểm nào trong VoiceInteractionManagerService, SystemUI gesture handler, Google VIS attribution?
- `GoogleAppGatewayActivity` unavailable khác `LensientActivity` ở vòng đời session/window ra sao?
- Việc quay về `miui.systemui.plugin` thay vì app trước đó nói lên điều gì về foreground/task/session stack?
- Có khả năng bottom-edge exclusion rect hoặc gesture monitor bị giữ bởi một window/session đã biến mất không? Kiểm chứng bằng dumpsys nào?

### 15.3 Log cần lấy

Đề xuất chính xác logcat/tag/dumpsys cần lấy quanh đóng CTS, tối thiểu hóa nhiễu:

- Tag của SystemUI, MiuiHome/launcher, `miui.systemui.plugin`, VoiceInteractionManagerService, Google VIS/Searchbox, InputDispatcher/InputManager, WindowManager, ActivityTaskManager.
- Sự kiện cần mốc thời gian: trigger XiaoAI, BACK, force-stop, launch CTS, Google window appear/disappear, user đóng CTS bằng gì, lần vuốt Home đầu tiên sau đóng, thời điểm cử chỉ hồi phục nếu có.
- Dumpsys nào cho thấy gesture exclusion, focused window, assistant session, contextual search state, default assistant/role holder?
- Cách lấy log trên HyperOS no-root + Shizuku mà không cần root, và cách lọc để không lộ nội dung cá nhân.

### 15.4 Thí nghiệm một biến

Thiết kế thí nghiệm phân biệt từng biến, mỗi lần reboot hoặc ít nhất xác nhận vuốt Home sạch trước vòng test:

1. Direct từ app thường, CTS mở `LensientActivity`, đóng bằng X/Back/vuốt, đo vuốt Home.
2. Direct từ màn hình chính sau khi chờ ổn định 10 giây.
3. Direct từ màn hình chính ngay sau khi vuốt Home từ app, lặp lại timeline 22:38:58–22:39:04.
4. AUTO sau reboot khi Google đã là mặc định sẵn, không hot-switch.
5. AUTO/manual khi cố ý đặt trợ lý mặc định không phải Google để ép hot-switch chạy, so với vòng skip.
6. Tắt force-stop XiaoAI qua Shizuku, chỉ BACK + chờ cửa sổ, so với bật force-stop.
7. Shizuku thật không override Direct, nếu còn build/flag cho phép, so với Direct cùng foreground/thời điểm.
8. Gọi CTS thủ công không qua GVoice nếu HyperOS/Google có đường tương đương, để tách lỗi GVoice khỏi lỗi Google/HyperOS.
9. Khi unavailable xuất hiện, đóng bằng X so với Back cạnh so với chờ tự biến mất; ghi vuốt Home sau từng cách.
10. Sau khi kẹt, thử các cách hồi phục không reboot: mở/đóng trợ lý mặc định, force-stop Google, chuyển app bằng Recents, khóa/mở màn hình, đổi trợ lý mặc định qua lại. Cách nào hồi phục cho manh mối cơ chế nào?

Mỗi thí nghiệm cần ghi: chế độ kênh, foreground trước trigger, thời gian từ chuyển cảnh trước, class cửa sổ Google, cách đóng, vuốt Home sau đóng, log GVoice và logcat tương ứng.

### 15.5 Phương án sửa tối thiểu trong GVoice

Đề xuất patch theo thứ tự ưu tiên, với ràng buộc:

- Không phá kênh voice Gemini/Google.
- Không thêm BACK/force-stop mù.
- Không chặn/force-stop launcher/SystemUI/Google.
- Không yêu cầu root.
- Giữ Direct-first nếu bằng chứng còn ủng hộ.
- Không làm chậm launch CTS quá mức; mục tiêu hiện tại khoảng 200–450ms khi cửa sổ XiaoAI tắt bình thường.
- Có log đủ để verdict vòng sau, nhưng không spam.

Cụ thể đánh giá:

- Bỏ hoặc đổi `attrTag="hyperOS_home"`.
- Bỏ `micts_trigger=true`.
- Đổi `flags` từ 7 xuống 3, tức bỏ `SHOW_SOURCE_ASSIST_GESTURE`, giữ `SHOW_WITH_ASSIST | SHOW_WITH_SCREENSHOT`.
- Truyền token/session thật nếu lấy được hợp lệ.
- Gọi `hideSessionFromSession` khi Google window biến mất hoặc khi phát hiện unavailable.
- Phát hiện `GoogleAppGatewayActivity`/text unavailable rồi cleanup.
- Trì hoãn CTS nếu foreground là launcher/SystemUI plugin hoặc vừa có chuyển cảnh Home/CTS close trong X ms.
- Chuyển hot-switch thành chuẩn bị một lần trong Settings + restore.
- Bỏ force-stop XiaoAI ban đầu hoặc chỉ force-stop khi cửa sổ không tắt sau deadline.
- Route Lens trực tiếp khi VIS session unavailable.

Mỗi phương án nêu: cơ chế kỳ vọng, bằng chứng ủng hộ, rủi ro CTS không mở/mất screenshot context/mất voice, cách rollback, và tiêu chí test trên máy.

### 15.6 Phát hiện unavailable và cleanup an toàn

- Dấu hiệu nào đáng tin nhất: class `GoogleAppGatewayActivity`, text “Circle to Search isn't available”, thời gian Google window biến mất bất thường, quay về `miui.systemui.plugin`, hay tổ hợp?
- Cleanup nào an toàn hơn: hide session, BACK một lần có điều kiện, force-stop Google, chờ rồi retry Direct, mở Lens intent, hay không can thiệp?
- Làm sao tránh cleanup tự gây kẹt vuốt như BACK2/force-stop retry từng bị nghi?
- Có nên retry CTS sau unavailable không, hay retry sẽ chồng phiên giả cử chỉ thứ hai lên trạng thái chưa reset?

---

## 16. Yêu cầu output cho GPT phân tích

Hãy trả lời theo cấu trúc sau:

1. **Verdict trước**: nguyên nhân khả nghi nhất và mức tin cậy.
2. **Bằng chứng**: trích các mốc log/A/B quyết định, tách chứng minh khỏi suy luận.
3. **Giả thuyết cạnh tranh**: mỗi giả thuyết giải thích được gì, không giải thích được gì.
4. **Thí nghiệm phân biệt**: tối thiểu, một biến mỗi lần, có điều kiện reboot/foreground/cách đóng.
5. **Patch đề xuất theo thứ tự ưu tiên**: thay đổi code cụ thể, vị trí logic, log cần thêm, rollback.
6. **Rủi ro/hồi quy**: CTS không mở, nền mờ quay lại, chậm launch, voice channel hỏng, trợ lý mặc định bị đổi, launcher/SystemUI bị ảnh hưởng.
7. **Tiêu chí device test**: số vòng, chế độ Direct/AUTO/Shizuku, foreground app/màn hình chính, gọi ngay sau chuyển cảnh và sau chờ ổn định, cách đóng CTS, kiểm tra vuốt Home/chạm/Back cạnh, log phải gửi lại.

Không kết luận “đã sửa” nếu chưa có verdict trên máy. Nếu đề xuất thay đổi tham số phiên CTS, hãy nói rõ đó là thí nghiệm có nhãn, không phải bản sửa chắc chắn.
