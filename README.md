# 🌌 Aurora Trigger — S24+ Aurora Detection · 3-Camera Simultaneous Shutter

<div align="right">

**English** | [한국어](README.ko.md)

</div>

An Android app that uses Chanuk (Chris)'s Galaxy S24+ to periodically shoot the night sky and **fire three cameras at once when it detects an aurora**.

| Target | Connection | What it does |
|---|---|---|
| **Galaxy S24+** (phone camera) | Camera2 API | Periodically captures detection frames (YUV) for analysis; on detection saves a max-resolution JPEG to `Pictures/AuroraTrigger` |
| **Canon EOS 6D** (astro-modified 6D) | USB Host · PTP (`Mini-B ↔ USB-C`) | Opens a PTP session and trips the shutter with `RemoteReleaseOn/Off` |
| **Sony A7M4 / ILCE-7M4** | Bluetooth LE | Sends the shutter command to characteristic `ff01` of the Sony remote service (`8000ff00…`) |

- Package: `com.chanuk.auroratrigger` · Kotlin + Jetpack Compose (Material3) · `minSdk 26` / `targetSdk 35`
- Build tools: AGP 8.7.3 · Gradle 8.9 (wrapper included) · Kotlin 2.0.21 · Compose BOM 2024.12.01
- Prebuilt debug APK: attached to GitHub Release [`v0.1.2-debug`](https://github.com/Astrophotographer/aurora-trigger-app/releases/tag/v0.1.2-debug) as `aurora-trigger-app-debug.apk` (the APK is not kept in repository history — see "Build" below)
- **v0.1.2 — instant in-app Korean ↔ English (`KO / EN`) switcher**: a tiny **KO | EN** pill right next to the **QR** pill in the header flips the whole UI between Korean and English instantly (only the `StateFlow<AppSettings>` `language` field changes — no Activity recreation, no flicker). Every label on screen, the QR share dialog, the served QR download page (HTML `lang` + text), the OLED overlay and the monitoring notification (title · text · Stop action · channel name) follows the selected language, and the choice is saved in settings JSON (`"language": "ko" | "en"`).
- **v0.1.1 — compact QR instant share**: a tiny **QR** pill in the header opens a compact dialog that (a) can turn on a local-only HTTP server (`http://<phone-ip>:8080/`) and show it as a QR code so another device on the same Wi-Fi / the phone's hotspot can download the latest original JPEG, or (b) turns any custom URL (e.g. a Google Drive folder) into a QR code. Nothing runs while the toggle is off, and **no data leaves the local network**.

> ⚠️ **Honest verification status** — This project (1) has actually **passed the Gradle build (`assembleDebug`) and Android Lint (`lintDebug`, 0 errors)** here, and (2) its protocol constants were **cross-checked** against libgphoto2, Canon EDSDK-class implementations and Sony BLE reverse-engineering material, but (3) **has not yet been run even once on real Galaxy S24+ · EOS 6D · A7M4 hardware.** Before your first shoot, please confirm each camera with its "test shutter" button. See "Verification status" at the bottom for details.

---

## 1. Build · Install

### Option A — Android Studio (recommended)
1. In Android Studio (Ladybug 2024.2 or later, JDK 17 included), **File → Open** → select the `aurora-trigger-app` folder.
2. After Gradle Sync completes, select **Galaxy S24+** from the device list at the top → **Run ▶**.
3. **Allow** all permission dialogs on first launch (Camera · Notifications · Nearby devices/Bluetooth, and Location on Android 11 and below).

### Option B — Install the prebuilt APK directly
1. Download `aurora-trigger-app-debug.apk` from GitHub Release [`v0.1.2-debug`](https://github.com/Astrophotographer/aurora-trigger-app/releases/tag/v0.1.2-debug) and move it to your phone (USB cable, KakaoTalk/Drive, etc.).
2. Open the file on the phone, allow **install from unknown sources**, and install.

### Option C — Build from the command line
```bash
cd aurora-trigger-app
# If local.properties has no sdk.dir=..., Android Studio creates it (or write it yourself).
./gradlew assembleDebug          # → app/build/outputs/apk/debug/app-debug.apk
# If the phone is connected with USB debugging:
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
> In this environment (container with 4 GB RAM), `-Xmx1536m` · `kotlin.compiler.execution.strategy=in-process` · `org.gradle.parallel=false` in `gradle.properties` are settings to prevent out-of-memory crashes. On a PC you can leave them as they are and it still builds fine.

---

## 2. Per-camera setup (exact menu paths)

### 2-1. Galaxy S24+ (phone camera)
- No separate setup. Pressing **폰 카메라 연결** (Connect phone camera) in the app opens the rear main sensor (the largest JPEG output).
- Detection frames are captured at low load as **YUV around 640×480**; saved photos are **up to ~12MP JPEG** (if the S24+'s high-resolution mode goes beyond 12MP, a size near 12MP is chosen).
- **Manual exposure**: if the device supports `MANUAL_SENSOR`, the detection exposure/ISO (default 500 ms · ISO 1600) and saved-photo exposure/ISO (default 2000 ms · ISO 1600) from Settings are applied as-is (auto-clamped to the device's allowed range). If unsupported, it runs in auto exposure and the connection status shows "수동 노출 미지원(자동)" (manual exposure unsupported, auto).
- Manual capture · detection-saved photos are at: **Gallery → Pictures/AuroraTrigger/Aurora_YYYYMMDD_HHMMSS_SSS.jpg**

### 2-2. Canon EOS 6D (wired USB · PTP)
**Camera settings**
1. **Wi-Fi off**: MENU → Wi-Fi function → Disable. *(With Wi-Fi on, the 6D does not accept USB remote control.)*
2. **Auto power off disabled**: MENU → Auto power off → Disable. *(It must not turn off while waiting for the aurora. For power, genuine/compatible LP-E6 batteries + a power bank/USB power are recommended.)*
3. **Shooting mode**: dial **M** (or **B** for bulb). Set the lens to **MF** and focus at infinity (the app default is also MF).
4. Turn the camera ON → connect it to the phone with a **Mini-B ↔ USB-C data cable** (not a charge-only cable). A USB-C OTG adapter also works.

**In the app**
5. When you plug in the cable, Android shows an **"Allow Aurora Trigger to access the USB device?"** dialog → **Allow**. (If it does not appear, press the app's **6D USB 연결** (Connect 6D USB) button → the dialog appears.)
6. When the status becomes **Connected** + `Canon EOS 6D · fw … · RemoteRelease 지원 ✓`, press **테스트 셔터** (Test shutter) → check that the 6D actually takes a photo.
7. If it fails, the PTP response code is printed verbatim in the log card (see "Troubleshooting" below).

**PTP commands the app sends** (cross-checked against libgphoto2 `camlibs/ptp2` · Canon EDSDK-class implementations)
| Step | Opcode | Parameters |
|---|---|---|
| OpenSession | `0x1002` | `1` (session ID; on failure retry · Device Reset `0x66`) |
| GetDeviceInfo | `0x1001` | — (to read model · firmware · supported opcodes) |
| EOS SetRemoteMode | `0x9114` | `1` |
| EOS SetEventMode | `0x9115` | `1` |
| EOS GetEvent | `0x9116` | — (drain events, data-in) |
| EOS RemoteReleaseOn | `0x9128` | `(1, AF?0:1)` half → `(2, AF?0:1)` full |
| EOS RemoteReleaseOff | `0x9129` | `(2)` full release → `(1)` half release |
| CloseSession | `0x1003` | — |

- If the AF switch is on (default off = MF), the half-press can block for several seconds trying to focus, so the response timeout is set to 12 seconds.
- **Bulb (B) hold**: give a hold time (ms) in Settings and the app waits that long between full press and full release (0 releases immediately, like libgphoto2). Use it only in B mode.
- USB bulk container (12-byte header: length/type/code/transactionId + parameters), packet splitting, ZLP, retry with `CLEAR_FEATURE(ENDPOINT_HALT)` on stall, and the `CLEAR` / Device Reset `0x66`, `Cancel` `0x64` constants are all implemented.

### 2-3. Sony A7M4 / ILCE-7M4 (Bluetooth LE)
**Camera settings (per the ILCE-7M4 help guide)**
1. MENU → **Network** → **Airplane Mode** → Off.
2. MENU → **Network** → **Bluetooth** → **Bluetooth Function** → **On**.
3. MENU → **Network** → **Bluetooth** → **Bluetooth Rmt Ctrl** → **On**.
4. MENU → **Network** → **Bluetooth** → **Pairing** (the camera shows the pairing standby screen).
5. **Turn off** Creators' App (smartphone connection/Wi-Fi transfer) — it is not compatible with Bluetooth Rmt Ctrl (and power-saving mode is also turned off).

**On the phone**
6. App → **카메라 스캔** (Scan cameras, 12 s) → select `ILCE-7M4` from the list → **페어링** (Pair) → **Pair/Allow** in the phone's confirmation dialog → **[OK]** on the camera screen.
   (Or you can pair the camera first in Android Settings → Bluetooth. However, it must be paired as a **remote commander (RMT-P1BT)**, not as a "smartphone".)
7. Once the camera appears in the app's paired list, press **연결** (Connect) → status **Connected** → **테스트 셔터** (Test shutter) → check that the shutter fires.
8. If pairing is rejected or fails: delete the camera pairing in the phone's Bluetooth settings → camera MENU → Network → Bluetooth → **Manage Paired Device**, delete the phone → start again from camera **Pairing**.

**BLE commands the app sends** (cross-checked against Greg Leeds reverse engineering · coral/freemote · Staacks/alpharemote · sarnau/sony_shutter)
| Item | Value |
|---|---|
| Service UUID | `8000ff00-ff00-ffff-ffff-ffffffffffff` |
| Command characteristic | `0000ff01-…` (Write) |
| Status characteristic | `0000ff02-…` (Notify, subscribe CCCD `0x2902`) |
| Half press | `01 07` · half release `01 06` |
| Full press | `01 09` · full release `01 08` |
| Sequence | `01 07` → 180 ms → `01 09` → **hold ≥350 ms** (default 400 ms) → `01 08` → 50 ms → `01 06` |
| Status notification | 3 bytes, `value[1]` field: `0x3F` focus · `0xA0` shutter · `0xD5` movie recording, `value[2] & 0x20` = flag |

- Turning off "절반 누름 단계 포함" (include half-press step) sends only `01 09 → 01 08` (useful with manual focus).
- On send failure or interruption, the release commands `01 08`/`01 06` are sent on a best-effort basis so the camera does not stay with the button pressed.
- If the connection drops, it auto-reconnects up to 6 times during monitoring (3-second interval).

---

## 3. Aurora detection logic (`core/AuroraDetector.kt`)

1. **Frame statistics** (`FrameStats.fromYuvPlanes`): sample only the **sky ROI** (top% to bottom% vertically) of the Y/U/V planes (up to about 40,000 pixels). From mean brightness (Y), 95% brightness, bright-pixel ratio and approximate RGB values it computes
   - `greenIndex = (G − (R+B)/2) / G` — **green dominance of the 557.7 nm oxygen emission**
   - `violetIndex = ((R+B)/2 − G) / ((R+B)/2)` — violet/magenta (nitrogen · red) dominance
   - `greenRatio = G / (R+G+B)`
2. **Rolling baseline**: an exponential moving average (`baselineAlpha`, default 0.05/frame) keeps tracking the "quiet sky"'s brightness and colour balance. The first **4 frames after start are baseline warm-up** and do not trigger.
3. **score (0–100)**
   ```
   greenScore  = clamp( (greenIndex  − baseline) × 220 , 0..70 )   # rise in green dominance
   glowScore   = clamp( (meanY−baseline)/255 × 400 , 0..40 )      # rise in sky glow
   violetScore = clamp( (violetIndex − baseline) × 140 , 0..30 )   # violet/magenta (0 if off)
   score = clamp( (greenScore + glowScore + violetScore) × sensitivity , 0..100 )
   ```
   It triggers when score is at or above the **threshold (default 45)** and the **cooldown (default 30 s)** has elapsed. While score is above the threshold, the baseline adapts 15× more slowly so the aurora is not absorbed as "normal sky".
4. **Trigger modes**
   - `오로라 자동 감지` (auto aurora detection): triggers by the score rule above.
   - `정기 간격 촬영` (fixed-interval shooting): fires every target camera every N minutes (default 5 min) regardless of score (interval shooting).
5. The **트리거 대상** (trigger targets) checkboxes let you turn the phone / 6D / A7M4 on and off individually, and enabled targets fire **in parallel** (if one fails, the rest carry on).

> 45 is a starting point. On the first night, watch the **실시간 감지** (live detection) card to see how much the "green index · glow vs. baseline · score" rise during an aurora, and tune threshold, sensitivity and ROI. If city lights, the moon or clouds enter the frame, narrow the ROI top/bottom to leave only sky.

---

## 4. Screens

1. **Header**: start/stop monitoring, mode (auto detect ↔ fixed interval), trigger now, battery % · battery temperature (°C), a tiny **KO | EN** language pill and a compact **QR** pill at the right edge of the title row (QR turns green while the local share server is on), request permissions.
2. **Live detection**: large score number + progress bar, score components (green/glow/violet), brightness · 95% brightness · green index · green ratio · violet index · baseline value, ROI, last trigger summary, trigger count, reset baseline.
3. **Three camera cards** (Phone / Canon 6D / Sony A7M4): status badge (Connected · Connecting · Error · Disconnected), each with **Connect/Disconnect · Test shutter · Check now · Manual capture**; Sony also has the pairing/scan list.
4. **Settings**: detection (threshold · sensitivity · interval · cooldown · ROI top/bottom · violet weight · baseline adaptation speed), trigger targets, phone exposure (detection/saved), Canon (AF · bulb hold), Sony (half press · hold), **OLED pure-black power-save mode**, reset settings.
5. **Log**: the last 16 lines with timestamps (80 lines kept in total). Connections, PTP response codes, photo save paths and errors all land here.
6. **OLED power-save overlay**: when enabled in Settings, after 15 s with no input the whole screen is covered in pure `#000000` with very dim red text (score · battery). **Tap (or long-press)** to come back. There is also a **"지금 화면 덮기"** (Cover screen now) button.

### Instant Korean ↔ English switcher (header **KO | EN** pill)

- The tiny **KO | EN** pill sits right next to the **QR** pill in the title row (minimum 36 dp tall, ~50 dp wide). The active language is highlighted; one tap switches **한국어 ↔ English** instantly — no screen reload, no flicker.
- Implemented as a single typed localization layer (`ui/Strings.kt`): one `AppStrings` data class, plus `KoStrings` / `EnStrings` and `stringsFor(lang)`. `AppSettings.language` (`"ko"` default, or `"en"`) is persisted in the settings JSON, so the app reopens in the language you chose (and "Reset settings" returns to Korean).
- What switches live: header, mode pills, monitoring/trigger/permission buttons, the Live Detection card (status, score context, breakdown, all metrics, ROI, last trigger, baseline reset), all three camera cards (titles, status badges, buttons, Sony pairing list and status line, helper notes), every Settings label/description/unit, the Log card, the OLED overlay text, the QR Share dialog (both tabs, server state, copy toast, latest photo, tip) and the footer note. The local QR share server serves its download page in the same language, and the foreground notification (title, score/battery line, Stop action, channel name) switches too.
- Trigger sources/summary recorded by the controller in Korean ("수동", "자동 감지", "6D=성공" …) are mapped to English on display; the Log card itself keeps the controller's original log lines as-is.

### Compact QR instant share (header **QR** pill)

- The header has a tiny **QR** pill (no extra card in the main screen). Tapping it opens a compact dialog with two tabs:
  - **내 폰 즉시 공유** — switch **로컬 QR 공유 서버** ON and the app starts a lightweight local HTTP server (`ServerSocket`, no server library) on the first free port in `8080`–`8085` and shows the URL `http://<phone-ip>:<port>/` as a crisp QR code (ZXing `core`, pure Java, works offline). Tap the URL text to copy it; the dialog also shows the latest shot's filename.
  - Scan the QR from a laptop/tablet/phone **on the same Wi-Fi**, or on the **phone's own hotspot**, and the browser opens a tiny dark page with the newest photo, its filename · time · size, a big **⬇ 원본 JPG 다운로드** button (`/latest.jpg?dl=1`), and thumbnails of the last 10 shots (`/photo/<index>`, `?thumb=1` downscaled preview).
  - **외부 링크 QR** — paste any `http(s)://` URL (e.g. a Google Drive folder link); the QR code is generated and the URL is saved in settings.
  - Tip shown in the dialog: `같은 Wi-Fi 또는 내 폰 핫스팟에 연결 후 스캔하면 원본 JPG 바로 저장!`
- Lifecycle: the server runs **only while the switch is ON** (zero battery impact when off). The header pill turns green while it is running.
- Privacy: no upload, no internet — the server binds to the phone's local interfaces and only reads photos the app itself saved in `Pictures/AuroraTrigger` (MediaStore). Anyone on the same network who knows the address can view those photos, so use it on a trusted Wi-Fi/hotspot and switch it OFF when done.
- Permissions added for this: `INTERNET` and `ACCESS_NETWORK_STATE` (local socket only). Dependencies added: `com.google.zxing:core:3.5.3`.

---

## 5. Yellowknife sub-zero field tips

- **Battery**: at −20 to −30 °C lithium-ion drains in no time. Use this app's OLED black overlay to minimise screen power, and keep a **power bank (USB-C PD) + hand warmer** near the phone / 6D / LP-E6 battery. The notification shows the phone's **battery % and battery temperature** in real time (battery temperature, not air temperature).
- Keep the phone and power bank in an **inside coat pocket** while waiting so they stay warm, and take them out only to compose; detection monitoring continues even with the screen off.
- **6D**: 2–3 genuine LP-E6 batteries + battery grip recommended. Wi-Fi OFF, Auto Power Off disabled. When the mini-USB cable stiffens in the cold, **poor contact can drop the USB permission/connection**, so tape the cable in place; if the log shows "USB 연결 끊김" (USB disconnected), plug it back in and press **6D USB 연결** (Connect 6D USB).
- **A7M4**: Bluetooth Rmt Ctrl ON disables power-saving mode, so battery drain is high. If the wait on site is long, check **Pairing/Bluetooth Rmt Ctrl status** when waking the camera from power save. Bluetooth connection is only active while operating the remote, so check the camera's Bluetooth icon (remote indication) on the first test shutter.
- Lens condensation: fogging on the mount/filter is common; tape a hand warmer beside the lens, or keep a spare lens in a pocket before shooting.
- With the three cameras tied to one trigger, exposure follows each camera's own dial/settings (only the phone uses the app's manual exposure settings).

---

## 6. Troubleshooting

| Symptom | What to check |
|---|---|
| Canon does not appear in the list | Is it a data-capable cable (not charge-only ✕), 6D powered ON, Wi-Fi OFF, the OTG adapter connected the right way round, other camera apps closed? Does the log show `USB 장치 연결됨` (USB device connected)? |
| `Canon 연결 실패: OpenSession 실패 …` | Turn the camera off and on and plug it in again. Check the `OpenSession(…) 시도 …` response code in the log (`0x2004` = InvalidTransactionID retries automatically with a new session ID; no response → retry after Device Reset) |
| `SetRemoteMode 실패: 0x2005` | 6D firmware/state problem — restart the camera. Check the code in the log |
| `Canon 통신 오류 … USB를 다시 연결하세요` | Unplug/replug the cable → **6D USB 연결** (Connect 6D USB) |
| Shutter press succeeds but no photo is taken | Is the 6D mode dial on M/B, lens cap off, memory card inserted/unlocked, and not a focus failure in AF mode (Settings → turn AF use off and use MF) |
| A7M4 does not appear in the scan | Permissions (Nearby devices/Bluetooth) allowed, camera Bluetooth Function ON, camera waiting on the Pairing screen, Creators' App closed |
| `Sony 원격 서비스(8000ff00) 없음` | Check the camera's [Bluetooth Rmt Ctrl] is ON, and pair with the phone again |
| Pairing works but `명령 전송 시작 실패` / status never changes | It may be a smartphone pairing rather than a "remote commander" → delete the pairing on both sides and run Pairing again |
| Phone photos too dark/bright | Settings → phone camera exposure (detection/saved exposure · ISO). If the detection frame is bright, the green index is suppressed and the score comes out low |
| score stays near 0 | Is it past the baseline warm-up (4 frames), is the sky bright enough to show stars/an aurora, does the ROI cover only sky? Reset the baseline and try again |

---

## 7. Project structure

```
aurora-trigger-app/
├─ settings.gradle.kts · build.gradle.kts · gradle.properties · gradlew(.bat)
├─ gradle/wrapper/… (Gradle 8.9 wrapper)
├─ prebuilt/aurora-trigger-debug.apk        ← local build output (git-ignored, distributed as Release attachment)
├─ README.md · README.ko.md (English main / Korean)
└─ app/
   ├─ build.gradle.kts · proguard-rules.pro
   └─ src/main/
      ├─ AndroidManifest.xml
      ├─ res/xml/usb_device_filter.xml       (Canon vendor 0x04A9 = 1193)
      ├─ res/values/… res/drawable/… res/mipmap-anydpi-v26/…
      └─ java/com/chanuk/auroratrigger/
         ├─ AuroraApp.kt                     Application (settings store · controller · notification channels)
         ├─ MainActivity.kt                  Runtime permissions · USB permission broadcast · Compose host
         ├─ core/
         │  ├─ AppSettings.kt                Settings data (JSON serialization)
         │  ├─ SettingsStore.kt              SharedPreferences + StateFlow
         │  ├─ DeviceState.kt                LinkStatus/DeviceState
         │  ├─ AuroraDetector.kt             FrameStats (YUV sampling) · detection engine · score
         │  └─ AuroraController.kt           Monitoring loop · trigger fan-out · state flows · log
         ├─ camera/PhoneCameraController.kt  Camera2 (YUV detection reader + JPEG reader + manual exposure + MediaStore)
         ├─ canon/
         │  ├─ PtpUsb.kt                     PTP container/constants/DeviceInfo parsing
         │  ├─ CanonUsbTransport.kt          USB Host bulk transfer · stall handling · PTP transactions
         │  └─ CanonPtpController.kt         Connection sequence · shutter sequence · state
         ├─ sony/SonyBleController.kt        BLE scan/bonding · GATT · write queue · shutter sequence
         ├─ share/
         │  ├─ LocalQrShareServer.kt         On-demand local HTTP server (8080–8085) · MediaStore photos · HTML page · IPv4 discovery
         │  └─ QrGenerator.kt                ZXing core → QR Bitmap
         ├─ service/AuroraMonitorService.kt  Foreground service · wake lock · notification
         └─ ui/
            ├─ theme/Theme.kt                Dark (aurora green) theme
            ├─ Strings.kt                    KO / EN localization layer (AppStrings · KoStrings · EnStrings · stringsFor)
            └─ MainScreen.kt                 Full Compose UI · KO|EN + QR pills + share dialog · OLED overlay
```

---

## 8. Verification status (honest record)

**What was actually verified in this environment**
- `./gradlew assembleDebug` → **BUILD SUCCESSFUL**, produced `app-debug.apk` (v0.1.2-debug, versionCode 3, about 10.0 MB).
- `./gradlew lintDebug` → **0 errors**, 7 warnings (the same minor set as v0.1.1: permission-flag API level notes, newer-dependency version notices, icon folder v26 note).
- 0 Kotlin compile warnings. Manifest and resource linking (AAPT2) passed. `aapt2 dump badging` confirms `versionCode=3 · versionName=0.1.2-debug`.
- QR encoder: the same ZXing `QRCodeWriter` hints (ECC M, UTF-8, margin 2) were smoke-tested on the JVM against the cached `com.google.zxing:core:3.5.3` jar — 640×640 matrices for `http://192.168.43.1:8080/` and a Google Drive folder URL.
- Protocol constant cross-checks:
  - Canon: read libgphoto2 `camlibs/ptp2/ptp.h` / `ptp.c` / `library.c` (`camera_init`, `camera_trigger_canon_eos_capture`) and ShutterCtrl's USB PTP implementation (OpenSession retry rules, drain pending, bulk-in stall handling) directly and reflected them as-is.
  - Sony: cross-checked Greg Leeds (2021) · coral/freemote · Staacks/alpharemote · sarnau/sony_shutter for the `8000ff00` service, `ff01`/`ff02`, `0107/0109/0108/0106`, the 350 ms minimum shutter hold, and the status notification structure.

**Not yet verified (real-device testing needed)**
- On a real Galaxy S24+: Camera2 session (YUV + JPEG simultaneously), whether manual exposure (AE OFF + SENSOR_EXPOSURE_TIME/SENSITIVITY) is applied, MediaStore saving, foreground service survival (screen off), long-duration monitoring.
- On a real Canon EOS 6D: USB permission → PTP handshake (OpenSession → GetDeviceInfo → SetRemoteMode → SetEventMode → GetEvent), `RemoteReleaseOn(1/2, AF flag)` · `RemoteReleaseOff` shutter action. Whether GetEvent responds immediately even when there are no events needs measurement on a real 6D (on timeout the connection is left in ERROR with reconnection guidance).
- On a real Sony A7M4: Android BLE pairing (whether it is recognised as a remote), GATT service discovery, `ff01` write (with response / without response negotiation), `ff02` notification parsing, 350 ms hold shutter capture.
- Actual timing of the three-camera simultaneous trigger (phone capture saves asynchronously; 6D and A7M4 each wait for completion before the summary log).
- The 6D's bulb (B) mode hold and AF-mode focus wait time can vary with the real settings.
- **KO ↔ EN switcher (v0.1.2)** on a real phone: instant recomposition when tapping the **KO | EN** pill (no Activity recreation is used), layout fit of the extra pill in the header row (battery % + temperature text beside it on a narrow screen), the served QR page and notification/channel name following the language, and the language choice surviving an app restart. None of this has been run on hardware yet.
- **Instant QR share (v0.1.1)** on a real phone: binding the local server and discovering the Wi-Fi/hotspot IPv4 (interface names `wlan*` / `ap*` / `swlan*` vary by OEM — hotspot interface names on the S24+ are untested), reading `Pictures/AuroraTrigger` through MediaStore from the served HTML page, the JPG download in a mobile browser on another device, and reaching the phone through a real hotspot. Android may pause the app (and its socket) if it is pushed to the background while sharing — keep the app in the foreground while using the QR. This local Wi-Fi/hotspot sharing still needs live hardware testing.

For the actual first test, the recommended order is **Connect phone camera → Manual capture → Connect 6D USB → Test shutter → A7M4 pair/connect → Test shutter → Start monitoring**. The result of each step is recorded verbatim in the log card.
