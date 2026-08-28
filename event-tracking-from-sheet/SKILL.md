---
name: event-tracking-from-sheet
description: Use this skill when the user asks to implement / wire up / gắn a set of analytics events into a vulcanlabs-style Android app from an event spec — typically a Google Sheet with columns Screen | Event name | Parameter | Parameter Value | Description. Triggers on asks like "gắn event tracking theo sheet này", "implement bộ event từ Google Sheet", "add these Firebase events to the app", "log event theo file MKT gửi", or when the user pastes a TSV/CSV event table and points at an Android repo. Two-phase: reads the spec, prints an event→call-site plan and STOPS for approval, then generates the @Keep EventInfo classes in management/EventTrackingObjects.kt, inserts logEventTracking(...) at the real trigger points, compiles, and reports unwired events / code-only events / unused Parameter Values. Requires the app to already use co.vulcanlabs.library (logEventTracking + EventInfo).
version: 0.1.0
---

# Implement bộ event tracking từ Google Sheet (Android, chuẩn VulcanLabs)

## Skill này làm gì

Nhận một **bảng đặc tả event** (thường là Google Sheet do MKT/PM gửi) và biến nó thành code chạy được:

1. Đọc sheet, chuẩn hoá thành bảng event.
2. **In plan** (event → file/hàm dự kiến gắn) và **DỪNG chờ user duyệt**.
3. Sinh các class `@Keep ... : EventInfo(...)` vào một file tập trung.
4. Chèn `logEventTracking(...)` vào **đúng** call site trigger.
5. Compile kiểm tra.
6. Báo cáo 3 nhóm sai sót: event chưa gắn được, event thừa trong code, giá trị param chưa dùng.

**Quy trình 2 pha là bắt buộc.** Không được nhảy thẳng vào sửa code khi chưa in plan và chưa được duyệt.

## Prerequisites — DÒ, không giả định

Chạy trước khi làm bất cứ gì:

```bash
grep -rn "co.vulcanlabs" app/build.gradle | head
grep -rn "logEventTracking" --include="*.kt" app/src/main | head
grep -rn "allowLoggingEventTracking" --include="*.kt" app/src/main
ls app/src/main/java/**/management/EventTrackingObjects.kt 2>/dev/null
```

Cần có:
- dependency `co.vulcanlabs:library.staging` (hoặc `co.vulcanlabs:library`) + `co.vulcanlabs.library:common.staging`;
- hàm `co.vulcanlabs.library.managers.logEventTracking` gọi được;
- `Application` override `allowLoggingEventTracking()`.

**Nếu thiếu bất kỳ mục nào → DỪNG, báo user, KHÔNG tự chế lib thay thế.** App đích luôn là app
VulcanLabs; thiếu nghĩa là chạy nhầm repo hoặc dependency chưa sync.

## Cơ chế `logEventTracking` (đã verify từ bytecode `common.staging`)

Biết những điều này để không viết thừa/sai:

- `logEventTracking(EventInfo)` là **hàm top-level**, **không cần inject** → gọi được từ Activity,
  Fragment, ViewModel, Hilt module, callback, extension.
- **Null-safe**: nếu `BaseEventTrackingManager.instance` chưa init thì bỏ qua, không crash.
- Bên trong: log Logcat → `Bundle.putString(...)` → bắn **Firebase Analytics + Facebook AppEvents**
  trên coroutine, gate bởi `allowLoggingEventTracking()`.
- **Mọi param value là String**, và **thư viện KHÔNG tự cắt độ dài** → caller phải tự cắt.
- `EventInfo(eventType: String, eventParam: Map<String, String>)` — chỉ cần 2 tham số đầu; các field
  còn lại (`orderId`, `price`, `sku`...) dành cho event thanh toán, không đụng tới.

---

# PHA 1 — Đọc sheet và lập plan

## 1.1 Lấy dữ liệu (theo đúng thứ tự fallback)

1. **Thử WebFetch link public**:
   `https://docs.google.com/spreadsheets/d/<SHEET_ID>/export?format=csv&gid=<GID>`
2. **401/403 → hỏi user paste TSV** thẳng vào chat (copy cả vùng bảng từ Sheet).
3. Nếu user muốn tự động hoá lâu dài → dùng **Google Drive MCP** (`mcp__claude_ai_Google_Drive__*`,
   phải authenticate một lần).

**Tuyệt đối không bịa tên event.** Không có dữ liệu thì hỏi, không đoán.

## 1.2 Schema sheet (5 cột cố định)

| Screen | Event name | Parameter | Parameter Value | Description |
|---|---|---|---|---|
| All screen | `app_screen_view` | `screen` | home/select_game/settings_game/widget/background_cleaner/settings/enhance | When user view each screen |
| Onboarding | `ob_ver1_view` | `screen` | ob1/ob2/ob3 | When user view OB |
| No Internet Popup | `no_internet_popup_view` | `trigger_source` | splash/home/ds/ads/cleaner/widget | When the "No Internet Connection" popup is displayed |
| | `no_internet_popup_click` | `action` | go_to_settings/dismiss_outside | When user clicks "Go to Settings" or dismisses the popup |

Quy tắc parse:

- **Cột `Screen` trống = merged cell** → fill-down từ dòng gần nhất phía trên.
- **`Screen` = "All screen"** → event áp dụng cho **mọi** màn liệt kê trong `Parameter Value`.
- **`Event name`** → copy nguyên văn 100%. Không sửa chính tả, không đổi case, không "chuẩn hoá".
- **Nhiều dòng cùng `Event name`** (hoặc nhiều param trong một ô, cách nhau bởi xuống dòng/dấu phẩy)
  → gom thành **MỘT** class với nhiều tham số constructor.
- **`Parameter Value`** = **tập giá trị hợp lệ**, ngăn cách bằng `/`. Không phải giá trị ví dụ.
  Ô trống hoặc mô tả tự do (thời lượng, số lượng, tên file) → param động, truyền thẳng.
- **`Description`** → dùng để xác định trigger; copy nguyên văn làm KDoc 1 dòng trên class event.
- Cả 3 cột giữa trống → event không param.

## 1.3 Phân loại + map ra file

Loại event quyết định vị trí chèn:

| Loại | Dấu hiệu trong Description | Vị trí chèn |
|---|---|---|
| `view` | "when user view", "is displayed", "shows" | `onViewCreated` (Fragment) / `onCreate` sau `setContentView` (Activity) / `onStart` hoặc lúc `show()` (Dialog) |
| `click` | "when user clicks/taps/selects" | trong listener của chính view đó |
| `action`/`result` | "when ... success/fail/completed" | trong callback thật của logic, **không** đặt ngay sau lời gọi async |

Dò file ứng viên:

```bash
grep -rln "class .*\(Fragment\|Activity\|Dialog\)\b" --include="*.kt" app/src/main/java | sort
grep -rn "setOnClickListener" --include="*.kt" app/src/main/java/<màn nghi ngờ> | head -30
```

Map `Screen` trong sheet → file theo tên (`home` → `HomeFragment`/`HomeActivity`,
`No Internet Popup` → `NoInternetDialog`...). **Nhiều ứng viên ngang nhau, hoặc không tìm thấy
→ đánh dấu `?` trong plan và hỏi user, không tự chọn.**

## 1.4 In plan rồi DỪNG

```
| # | Screen | event_name | Params (key → tập giá trị) | Loại | Trigger (Description) | File:hàm dự kiến | Ghi chú |
```

Ghi chú phải nêu rõ: event đã tồn tại trong code / chưa tìm thấy call site / cần user xác nhận.

Sau bảng, hỏi: **"Duyệt plan này để tôi gắn code chứ?"** và **dừng lại**. Chỉ sang Pha 2 khi user OK.

---

# PHA 2 — Implement

## 2.1 File định nghĩa event

Tất cả event nằm trong **một file duy nhất**:
`app/src/main/java/<package>/management/EventTrackingObjects.kt`

Đã có file đó → **append**, không tạo file thứ hai. Trước khi append, grep chống trùng:

```bash
# LƯU Ý: nhiều event khai nhiều dòng (`EventInfo(` rồi xuống dòng mới tới tên event),
# nên phải nối dòng trước khi grep — grep từng dòng sẽ sót ~70% event.
tr '\n' ' ' < <file> | grep -oE 'EventInfo\( *"[a-zA-Z0-9_]+"' | sed -E 's/.*"(.*)"/\1/' | sort -u
```

Event nào đã tồn tại → **dùng lại class cũ**, không khai trùng, không đổi tên.

## 2.2 Convention khai báo (bám đúng style codebase)

```kotlin
package <package>.management

import androidx.annotation.Keep
import co.vulcanlabs.library.managers.EventInfo

/** When user view each screen */
@Keep
class AppScreenView(screen: String) : EventInfo("app_screen_view", mapOf("screen" to screen))

/** When user view OB */
@Keep
class ObVer1View(screen: String) : EventInfo("ob_ver1_view", mapOf("screen" to screen))

/** When the "No Internet Connection" popup is displayed to user */
@Keep
class NoInternetPopupView(triggerSource: String) :
    EventInfo("no_internet_popup_view", mapOf("trigger_source" to triggerSource))

/** When user clicks "Go to Settings" button or dismisses the popup */
@Keep
class NoInternetPopupClick(action: String) :
    EventInfo("no_internet_popup_click", mapOf("action" to action))

// Nhiều param
@Keep
class ChooseDeviceEvent(deviceName: String, deviceId: String) : EventInfo(
    "choose_device",
    mapOf("device_name" to deviceName, "device_id" to deviceId)
)

// KHÔNG có param: lặp tên event làm key + value (convention của codebase, giữ nguyên)
@Keep
class ShowDSOnBoardEventMotion :
    EventInfo("ds_ob_open", mapOf("ds_ob_open" to "ds_ob_open"))
```

Quy tắc:
- Tên class: `PascalCase`, hậu tố `Event` / `View...` cho nhất quán với file hiện có.
- Param **truyền String thẳng tại call site** — **KHÔNG sinh `object` hằng số, KHÔNG dùng enum.**
  Giá trị phải copy **chính xác** từ cột `Parameter Value` (đúng chính tả, đúng dấu gạch dưới).
- Ràng buộc Firebase (vi phạm → event bị drop **âm thầm**, không có lỗi):
  - event name ≤ 40 ký tự, chỉ `a-z 0-9 _`, bắt đầu bằng chữ cái;
  - **cấm** prefix `firebase_`, `google_`, `ga_`;
  - param name ≤ 40 ký tự; param value ≤ **100** ký tự; tối đa 25 param/event.
- Giá trị dài (URL, tên kênh, message lỗi, path): `value.takeLast(100)`.
- Nullable: `?: ""` / `.orEmpty()` — không để chuỗi `"null"` lên Firebase.
- **Cấm log PII**: email, số điện thoại, token, path cá nhân, nội dung user nhập.
- Luôn `@Keep`.

## 2.3 Chèn call site

```kotlin
import co.vulcanlabs.library.managers.logEventTracking
import <package>.management.<TênEvent>
```

```kotlin
// Fragment — view screen
override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    super.onViewCreated(view, savedInstanceState)
    logEventTracking(AppScreenView("home"))
}

// Onboarding
logEventTracking(ObVer1View("ob1"))

// Dialog — view + click, đủ mọi nhánh đóng
override fun onStart() {
    super.onStart()
    logEventTracking(NoInternetPopupView(triggerSource))
}
binding.btnGoToSettings.setOnClickListener {
    logEventTracking(NoInternetPopupClick("go_to_settings"))
    // ...
}
dialog?.setCanceledOnTouchOutside(true)
dialog?.setOnCancelListener { logEventTracking(NoInternetPopupClick("dismiss_outside")) }

// ViewModel / logic layer — gọi thẳng, không cần inject
fun loadApps(device: ConnectableDevice) {
    logEventTracking(AppDetectEvent())
}

// Callback kết quả thật
onConnectSuccess = { device ->
    logEventTracking(SuccessfulConnectionEventMotion(device.getDisplayName(), screen))
}
```

Nguyên tắc bắt buộc:
- Event `view` chỉ bắn **1 lần mỗi lần màn hiển thị**. Nếu buộc phải đặt ở `onResume`, thêm cờ chặn:
  ```kotlin
  private var screenViewTracked = false
  override fun onResume() {
      super.onResume()
      if (!screenViewTracked) { screenViewTracked = true; logEventTracking(AppScreenView("home")) }
  }
  ```
- Param như `trigger_source` phải được **truyền từ nơi mở** popup/màn (thêm argument/Bundle nếu cần),
  **không** hardcode một giá trị cho mọi nguồn.
- **Cấm** log trong vòng lặp, `onBindViewHolder`, `onScroll`, `onProgressChanged`, `addTextChangedListener`,
  hay bất kỳ callback tần suất cao nào — nổ quota Firebase.
- Không tìm được đúng vị trí trigger → **không đoán**. Bỏ vào danh sách "chưa gắn" ở Pha 4.

## 2.4 Module con (nếu có library module riêng)

Module con **không** được phụ thuộc lib VulcanLabs hay module `app`. Dùng interface trung gian
(mẫu có sẵn trong `android-universal-remote`: `iptv-lib/.../analytics/AnalyticsTracker.kt` +
`app/.../iptv/UniversalRemoteAnalyticsTracker.kt`):

```kotlin
// module con
interface AnalyticsTracker { fun track(event: AnalyticsEvent) }
sealed class AnalyticsEvent(val name: String, val params: Map<String, Any> = emptyMap())

// module app — cầu nối, cắt độ dài tại đây
class AppAnalyticsTracker : AnalyticsTracker {
    private val maxFirebaseLengthOfParams = 100
    override fun track(event: AnalyticsEvent) {
        logEventTracking(EventInfo(event.name, event.params.mapValues {
            it.value.toString().takeLast(maxFirebaseLengthOfParams)
        }))
    }
}
```

---

# PHA 3 — Verify

```bash
./gradlew :app:compileDebugKotlin   # hoặc đúng flavor, vd: ./gradlew :app:compileDevDebugKotlin
```

Dò flavor nếu build lệnh trên fail:
```bash
grep -A3 "productFlavors" app/build.gradle | head -20
./gradlew :app:tasks --all | grep -i compile.*Kotlin | head
```

**Bắt buộc build sạch trước khi báo xong.** Lỗi compile do mình gây ra thì tự sửa.

Check trùng event name (output rỗng = OK):
```bash
F=app/src/main/java/<package>/management/EventTrackingObjects.kt
tr '\n' ' ' < $F | grep -oE 'EventInfo\( *"[a-zA-Z0-9_]+"' | sed -E 's/.*"(.*)"/\1/' | sort | uniq -d
```
Đối chiếu số lượng cho chắc — số event phải bằng số `@Keep`:
```bash
tr '\n' ' ' < $F | grep -coE 'EventInfo\( *"[a-zA-Z0-9_]+"'; grep -c "@Keep" $F
```

Nhắc user cách test tay:
```bash
adb shell setprop debug.firebase.analytics.app <applicationId>
# tắt: adb shell setprop debug.firebase.analytics.app .none.
```

---

# PHA 4 — Báo cáo

Bảng chính: `Screen | event_name | Class Kotlin | Params (giá trị đã dùng) | Call site (file:line) | Trạng thái`
(Trạng thái ∈ ĐÃ GẮN / ĐÃ CÓ SẴN / CHƯA GẮN)

Sau bảng, **bắt buộc** có 3 mục riêng:

**1. Event trong sheet chưa gắn được + lý do**
Vd. "không tìm thấy màn `enhance` trong repo", "chưa có dialog nào cho `no_internet_popup`".

**2. Event có trong code nhưng KHÔNG có trong sheet**
```bash
# so tập event trong code với tập trong sheet
F=app/src/main/java/<package>/management/EventTrackingObjects.kt
tr '\n' ' ' < $F | grep -oE 'EventInfo\( *"[a-zA-Z0-9_]+"' | sed -E 's/.*"(.*)"/\1/' | sort -u
```
Chỉ **báo**, tuyệt đối **không xoá** — dashboard Firebase đang chạy trên tên cũ.

**3. Giá trị trong `Parameter Value` chưa dùng ở bất kỳ call site nào**
Vì param truyền String thẳng, dò bằng grep literal:
```bash
for v in home select_game settings_game widget background_cleaner settings enhance; do
  n=$(grep -rn "AppScreenView(\"$v\")" --include="*.kt" app/src/main | wc -l)
  echo "$v -> $n"
done
```
Giá trị nào `0` = **gắn sót**, phải liệt kê rõ (vd. `app_screen_view` khai 7 màn, code mới gắn 5).

Cuối cùng liệt kê **manual steps** còn lại cho user (bật `allowLoggingEventTracking` ở flavor đang test,
khai custom dimension trên Firebase console nếu MKT cần, kiểm DebugView).

---

## Guardrails

- **Không đổi/không xoá** event name đã tồn tại trong app. Sheet trùng tên event cũ nhưng khác param
  → DỪNG và hỏi user.
- **Không bịa** event, param, hay giá trị không có trong sheet.
- **Không đoán** call site. Không chắc → đưa vào mục "chưa gắn" và hỏi.
- Không nhảy sang Pha 2 khi plan chưa được duyệt.
- Không tự tạo lớp thay thế `logEventTracking` — thiếu lib thì dừng và báo.
