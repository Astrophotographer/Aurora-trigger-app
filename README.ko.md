# 🌌 Aurora Trigger — S24+ 오로라 감지 · 3카메라 동시 셔터

<div align="right">

[English](README.md) | **한국어**

</div>

Chanuk(Chris)의 Galaxy S24+ 로 하늘을 주기적으로 찍어 **오로라를 감지하면 세 대의 카메라를 동시에 터뜨리는** Android 앱입니다.

| 대상 | 연결 | 하는 일 |
|---|---|---|
| **Galaxy S24+** (폰 카메라) | Camera2 API | 주기적으로 감지 프레임(YUV)을 찍어 분석, 감지 시 최대 해상도 JPEG을 `Pictures/AuroraTrigger` 에 저장 |
| **Canon EOS 6D** (개조 6D) | USB Host · PTP (`Mini-B ↔ USB-C`) | PTP 세션 열고 `RemoteReleaseOn/Off` 로 셔터 |
| **Sony A7M4 / ILCE-7M4** | Bluetooth LE | Sony 원격 서비스(`8000ff00…`) `ff01` 에 셔터 명령 |

- 패키지: `com.chanuk.auroratrigger` · Kotlin + Jetpack Compose (Material3) · `minSdk 26` / `targetSdk 35`
- 빌드 도구: AGP 8.7.3 · Gradle 8.9 (wrapper 포함) · Kotlin 2.0.21 · Compose BOM 2024.12.01
- 이미 빌드된 디버그 APK: GitHub Release [`v0.1.2-debug`](https://github.com/Astrophotographer/aurora-trigger-app/releases/tag/v0.1.2-debug) 첨부파일 `aurora-trigger-app-debug.apk` (APK는 저장소 이력에 넣지 않습니다 — 아래 "빌드" 참고)
- **v0.1.2 — 앱 안에서 즉시 한/영(KO / EN) 전환**: 헤더의 **QR** 알약 버튼 바로 옆에 생긴 작은 **KO | EN** 알약 버튼을 누르면 `StateFlow<AppSettings>` 의 `language` 값만 바꿔 **Activity 재생성·깜빡임 없이** 전체 Compose UI 가 그 자리에서 한국어 ↔ English 로 즉시 바뀝니다. 화면의 모든 라벨, QR 공유 다이얼로그, 로컬 QR 서버가 내려주는 다운로드 HTML 페이지(HTML `lang` + 문구), OLED 오버레이 문구, 포그라운드 모니터링 알림(제목 · score/배터리 줄 · 중지 버튼 · 채널 이름)까지 선택한 언어를 따르며, 선택은 설정 JSON(`"language": "ko" | "en"`)에 저장됩니다.
- **v0.1.1 — 미니 QR 즉시 공유**: 헤더의 작은 **QR** 알약 버튼을 누르면 컴팩트한 다이얼로그가 열리고, (a) 로컬 전용 HTTP 서버(`http://<폰 IP>:8080/`)를 켜서 QR 코드로 보여줍니다 — 같은 Wi-Fi나 폰 핫스팟에 연결한 다른 기기가 스캔하면 최신 원본 JPEG를 바로 받습니다. 또는 (b) 사용자가 붙여넣은 외부 링크(예: Google Drive 폴더)를 QR 코드로 만듭니다. 스위치가 꺼져 있으면 아무것도 실행되지 않고, **데이터는 로컬 네트워크 밖으로 나가지 않습니다**.

> ⚠️ **정직한 검증 상태** — 이 프로젝트는 (1) 여기서 실제로 **Gradle 빌드(`assembleDebug`)와 Android Lint(`lintDebug`, 0 errors)를 통과**했고, (2) 프로토콜 상수는 libgphoto2 · Canon EDSDK 계열 구현 · Sony BLE 역공학 자료로 **대조 검증**했지만, (3) **실제 Galaxy S24+ · EOS 6D · A7M4 하드웨어에서는 아직 한 번도 실행해보지 않았습니다.** 첫 촬영 전에 각 카메라의 "테스트 셔터"로 꼭 확인하세요. 자세한 내용은 맨 아래 "검증 상태" 참고.

---

## 1. 빌드 · 설치

### 방법 A — Android Studio (권장)
1. Android Studio (Ladybug 2024.2 이상, JDK 17 포함)에서 **File → Open** → `aurora-trigger-app` 폴더 선택.
2. Gradle Sync 완료 후 상단 기기 목록에서 **Galaxy S24+** 선택 → **Run ▶**.
3. 처음 실행 시 뜨는 권한 창(카메라 · 알림 · 근처 기기/Bluetooth, Android 11 이하는 위치)을 모두 **허용**.

### 방법 B — 이미 빌드된 APK 바로 설치
1. GitHub Release [`v0.1.2-debug`](https://github.com/Astrophotographer/aurora-trigger-app/releases/tag/v0.1.2-debug) 에서 `aurora-trigger-app-debug.apk` 를 내려받아 폰으로 옮깁니다(USB 케이블, KakaoTalk/Drive 등).
2. 폰에서 파일을 열어 **출처를 알 수 없는 앱 설치 허용** 후 설치.

### 방법 C — 명령줄로 직접 빌드
```bash
cd aurora-trigger-app
# local.properties 에 sdk.dir=... 가 없으면 Android Studio가 만들어 줍니다(또는 직접 작성).
./gradlew assembleDebug          # → app/build/outputs/apk/debug/app-debug.apk
# 폰이 USB 디버깅으로 연결돼 있다면:
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
> 이 환경(컨테이너 RAM 4GB)에서 `gradle.properties` 의 `-Xmx1536m` · `kotlin.compiler.execution.strategy=in-process` · `org.gradle.parallel=false` 는 메모리 부족 크래시를 막기 위한 설정입니다. PC에서는 그대로 두어도 잘 빌드됩니다.

---

## 2. 카메라별 준비 (정확한 메뉴 경로)

### 2-1. Galaxy S24+ (폰 카메라)
- 별도 설정 없음. 앱에서 **폰 카메라 연결**을 누르면 후면 메인 센서(가장 큰 JPEG 출력)를 엽니다.
- 감지 프레임은 **640×480 전후 YUV** 로 저부하 촬영, 저장 사진은 **최대 ~12MP JPEG**(S24+의 고해상도 모드가 12MP를 넘으면 12MP 근처 크기 선택).
- **수동 노출**: 기기가 `MANUAL_SENSOR` 를 지원하면 설정의 감지 노출/ISO(기본 500ms · ISO 1600), 저장 사진 노출/ISO(기본 2000ms · ISO 1600)를 그대로 적용합니다(기기 허용 범위로 자동 클램프). 미지원이면 자동 노출로 동작하고 연결 상태에 "수동 노출 미지원(자동)"으로 표시됩니다.
- 수동 촬영 · 감지 저장 사진 위치: **갤러리 → Pictures/AuroraTrigger/Aurora_YYYYMMDD_HHMMSS_SSS.jpg**

### 2-2. Canon EOS 6D (유선 USB · PTP)
**카메라 설정**
1. **Wi-Fi 끄기**: MENU → Wi-Fi 기능(Wi-Fi function) → 사용 안 함(Disable). *(Wi-Fi가 켜져 있으면 6D가 USB 원격 제어를 받지 않습니다.)*
2. **자동 전원 끄기 해제**: MENU → 자동 전원 끄기(Auto power off) → 사용 안 함(Disable). *(오로라 대기 중 꺼지면 안 됩니다. 배터리는 정품/호환 LP-E6 + 보조배터리/USB 전원을 권장.)*
3. **촬영 모드**: 다이얼 **M**(또는 벌브 촬영 시 **B**). 렌즈는 **MF** 로 두고 무한대에 맞춰 두세요(앱 기본값도 MF).
4. 카메라 전원 ON → **미니 USB(Mini-B) ↔ USB-C 데이터 케이블**로 폰에 연결(충전 전용 케이블 ✕). USB-C OTG 어댑터를 써도 됩니다.

**앱에서**
5. 케이블을 꽂으면 Android가 **"Aurora Trigger에서 USB 장치 접근을 허용?"** 창을 띄웁니다 → **허용**. (안 뜨면 앱의 **6D USB 연결** 버튼 → 창이 뜸)
6. 상태가 **연결됨** + `Canon EOS 6D · fw … · RemoteRelease 지원 ✓` 로 바뀌면 **테스트 셔터** → 6D가 실제로 찍는지 확인.
7. 실패하면 로그 카드에 PTP 응답 코드가 그대로 찍힙니다(아래 "문제 해결" 참고).

**앱이 보내는 PTP 명령** (libgphoto2 `camlibs/ptp2` · Canon EDSDK 계열 구현과 대조)
| 단계 | Opcode | 파라미터 |
|---|---|---|
| OpenSession | `0x1002` | `1` (세션 ID, 실패 시 재시도·Device Reset `0x66`) |
| GetDeviceInfo | `0x1001` | — (모델·펌웨어·지원 opcode 확인용) |
| EOS SetRemoteMode | `0x9114` | `1` |
| EOS SetEventMode | `0x9115` | `1` |
| EOS GetEvent | `0x9116` | — (이벤트 비우기, data-in) |
| EOS RemoteReleaseOn | `0x9128` | `(1, AF?0:1)` 절반 → `(2, AF?0:1)` 완전 |
| EOS RemoteReleaseOff | `0x9129` | `(2)` 완전 해제 → `(1)` 절반 해제 |
| CloseSession | `0x1003` | — |

- AF 스위치가 켜져 있으면(기본 꺼짐=MF) 절반 누름이 초점을 잡으려고 최대 수 초 블로킹될 수 있어 응답 타임아웃을 12초로 잡았습니다.
- **벌브(B) 홀드**: 설정에서 홀드 시간(ms)을 주면 완전 누름과 완전 해제 사이에 그만큼 대기합니다(0이면 libgphoto2처럼 즉시 해제). B 모드일 때만 사용하세요.
- USB 벌크 컨테이너(12바이트 헤더: length/type/code/transactionId + 파라미터), 패킷 분할·ZLP·스톨 시 `CLEAR_FEATURE(ENDPOINT_HALT)` 재시도, `CLEAR`/Device Reset `0x66`, `Cancel` `0x64` 상수까지 구현돼 있습니다.

### 2-3. Sony A7M4 / ILCE-7M4 (Bluetooth LE)
**카메라 설정 (ILCE-7M4 도움말 기준)**
1. MENU → **Network** → **Airplane Mode** → Off.
2. MENU → **Network** → **Bluetooth** → **Bluetooth Function** → **On**.
3. MENU → **Network** → **Bluetooth** → **Bluetooth Rmt Ctrl** → **On**.
4. MENU → **Network** → **Bluetooth** → **Pairing** (카메라가 페어링 대기 화면을 표시).
5. Creators' App(스마트폰 연결/Wi-Fi 전송)은 **꺼두세요** — Bluetooth Rmt Ctrl과 양립하지 않습니다(전원 절약 모드도 꺼집니다).

**폰에서**
6. 앱 → **카메라 스캔**(12초) → 목록에서 `ILCE-7M4` 선택 → **페어링** → 폰 확인 창 **페이링/허용** → 카메라 화면의 확인 창 **[OK]**.  
   (또는 Android 설정 → Bluetooth 에서 카메라를 먼저 페어링해도 됩니다. 단, "스마트폰"이 아니라 **원격 리모컨(RMT-P1BT)** 으로 페어링되어야 합니다.)
7. 앱의 페어링 목록에 카메라가 보이면 **연결** → 상태 **연결됨** → **테스트 셔터** → 셔터가 눌리는지 확인.
8. 페어링이 거부/실패하면: 폰 Bluetooth 설정에서 카메라 **페어링 삭제** → 카메라 MENU → Network → Bluetooth → **Manage Paired Device** 에서 폰 삭제 → 카메라 **Pairing** 부터 다시.

**앱이 보내는 BLE 명령** (Greg Leeds 역공학 · coral/freemote · Staacks/alpharemote · sarnau/sony_shutter 대조)
| 항목 | 값 |
|---|---|
| Service UUID | `8000ff00-ff00-ffff-ffff-ffffffffffff` |
| Command 특성 | `0000ff01-…` (Write) |
| Status 특성 | `0000ff02-…` (Notify, CCCD `0x2902` 구독) |
| 절반 누름 | `01 07` · 절반 해제 `01 06` |
| 완전 누름 | `01 09` · 완전 해제 `01 08` |
| 순서 | `01 07` → 180ms → `01 09` → **≥350ms 유지**(기본 400ms) → `01 08` → 50ms → `01 06` |
| 상태 알림 | 3바이트 `value[1]` 필드: `0x3F` 포커스 · `0xA0` 셔터 · `0xD5` 녹화, `value[2] & 0x20` = 플래그 |

- "절반 누름 단계 포함"을 끄면 `01 09 → 01 08` 만 보냅니다(수동 초점일 때 유용).
- 전송 실패·중단 시 카메라가 버튼 눌림 상태로 남지 않도록 `01 08`/`01 06` 해제를 best-effort 로 보냅니다.
- 연결이 끊기면 모니터링 중 최대 6회(3초 간격) 자동 재연결합니다.

---

## 3. 오로라 감지 로직 (`core/AuroraDetector.kt`)

1. **프레임 통계** (`FrameStats.fromYuvPlanes`): Y/U/V 플레인에서 **하늘 ROI**(세로 상단% ~ 하단%)만 샘플링(최대 약 4만 픽셀). 평균 밝기(Y)·95% 밝기·밝은 픽셀 비율과 RGB 근사값으로
   - `greenIndex = (G − (R+B)/2) / G` — **557.7nm 산소 허미션의 녹색 우세도**
   - `violetIndex = ((R+B)/2 − G) / ((R+B)/2)` — 보라/마젠타(질소·적색) 우세도
   - `greenRatio = G / (R+G+B)`
2. **롤링 기준선**: 지수 이동 평균(`baselineAlpha`, 기본 0.05/프레임)으로 "조용한 하늘"의 밝기·색균형을 계속 추적합니다. 시작 직후 **4프레임은 기준선 학습(warm-up)** 이라 트리거하지 않습니다.
3. **score (0~100)**
   ```
   greenScore  = clamp( (greenIndex  − 기준선) × 220 , 0..70 )   # 녹색 우세 상승
   glowScore   = clamp( (meanY−기준선)/255 × 400 , 0..40 )      # 하늘 광량 상승
   violetScore = clamp( (violetIndex − 기준선) × 140 , 0..30 )   # 보라/마젠타 (끄면 0)
   score = clamp( (greenScore + glowScore + violetScore) × 민감도 , 0..100 )
   ```
   score 가 **임계값(기본 45)** 이상이고 **쿨다운(기본 30초)** 이 지났으면 트리거. 임계값 이상인 동안에는 기준선이 15배 느리게 적응해 오로라가 "정상 하늘"로 흡수되지 않습니다.
4. **트리거 모드**
   - `오로라 자동 감지`: 위 score 규칙으로 트리거.
   - `정기 간격 촬영`: score 와 무관하게 N분(기본 5분)마다 모든 대상 카메라를 터뜨림(인터벌 촬영).
5. **트리거 대상** 체크박스로 폰/6D/A7M4 를 각각 끄고 켤 수 있고, 켜진 대상은 **병렬**로 발사됩니다(하나가 실패해도 나머지는 그대로).

> 임계값 45는 출발점입니다. 첫날 밤에는 **실시간 감지 카드**에서 "초록 지수·기준선 대비 광량·score"가 오로라 때 얼마나 오르는지 보며 임계값·민감도·ROI 를 조정하세요. 도시 불빛·달·구름이 프레임에 들어오면 ROI 상단/하단으로 하늘만 남기세요.

---

## 4. 화면 구성

1. **헤더**: 모니터링 시작/중지, 모드(자동 감지 ↔ 정기 간격), 지금 트리거, 배터리 %·배터리 온도(°C), 제목 줄 오른쪽 끝의 작은 **KO | EN** 언어 알약 버튼과 **QR** 알약 버튼(로컬 공유 서버가 켜지면 초록색), 권한 요청.
2. **실시간 감지**: score 큰 숫자 + 진행 막대, score 구성(초록/광량/보라), 밝기·95% 밝기·초록 지수·초록 비율·보라 지수·기준선 값, ROI, 마지막 트리거 요약, 트리거 횟수, 기준선 초기화.
3. **카메라 카드 3개** (폰 / Canon 6D / Sony A7M4): 상태 배지(연결됨·연결 중·오류·미연결), 각각 **연결/해제 · 테스트 셔터 · 지금 체크 · 수동 촬영**, Sony 는 페어링/스캔 목록.
4. **설정**: 감지(임계값·민감도·주기·쿨다운·ROI 상하단·보라 가중치·기준선 적응 속도), 트리거 대상, 폰 노출(감지/저장), Canon(AF·벌브 홀드), Sony(절반 누름·홀드), **OLED 순수 검정 절전 모드**, 설정 초기화.
5. **로그**: 타임스탬프가 붙은 최근 16줄(전체 80줄 보관). 연결·PTP 응답 코드·사진 저장 경로·오류가 모두 여기에 남습니다.
6. **OLED 절전 오버레이**: 설정에서 켜면 15초 무입력 시 화면 전체를 순수 `#000000` + 아주 어두운 적색 글자(score·배터리)로 덮습니다. **탭(또는 길게 누르기)** 하면 복귀. "지금 화면 덮기" 버튼도 있습니다.

### 즉시 한/영 전환 (헤더 **KO | EN** 알약 버튼)

- 제목 줄의 **QR** 알약 바로 옆에 작은 **KO | EN** 알약 버튼이 있습니다(최소 높이 36 dp, 폭 약 50 dp). 현재 언어가 강조 표시되고, 한 번 누르면 **한국어 ↔ English** 로 즉시 전환됩니다 — 화면 재로딩·깜빡임 없음.
- 구조: `ui/Strings.kt` 한 곳에 타입이 있는 문자열 계층 하나 — `AppStrings` data class + `KoStrings` / `EnStrings` + `stringsFor(lang)`. `AppSettings.language`(기본 `"ko"`, 또는 `"en"`)는 설정 JSON 에 저장되어 앱을 다시 열어도 그 언어로 시작하며, "설정 초기화"를 누르면 한국어로 돌아갑니다.
- 즉시 바뀌는 것: 헤더, 모드 버튼, 모니터링/트리거/권한 버튼, 실시간 감지 카드(상태·score 기준 수치·구성 분해·모든 지표·ROI·마지막 트리거·기준선 초기화), 카메라 카드 3개(제목·상태 배지·버튼·Sony 페어링 목록과 상태 줄·안내문), 설정의 모든 라벨/설명/단위, 로그 카드, OLED 오버레이 문구, QR 공유 다이얼로그(두 탭·서버 상태·복사 안내·최신 사진·팁), 하단 안내문. 로컬 QR 공유 서버의 다운로드 페이지도 같은 언어로 내려주고, 포그라운드 알림(제목·score/배터리 줄·중지 액션·채널 이름)도 함께 바뀝니다.
- 컨트롤러가 한국어로 기록하는 트리거 출처/요약("수동", "자동 감지", "6D=성공" …)은 표시할 때 영어로 매핑하며, 로그 카드 자체에는 컨트롤러의 원래 로그 줄이 그대로 남습니다.

### 미니 QR 즉시 공유 (헤더 **QR** 알약 버튼)

- 헤더에 작은 **QR** 알약 버튼이 하나 있습니다(메인 화면에 카드가 추가되지 않음). 누르면 컴팩트한 다이얼로그가 열리고 두 탭이 있습니다:
  - **내 폰 즉시 공유** — **로컬 QR 공유 서버** 스위치를 ON 하면 가벼운 로컬 HTTP 서버(`ServerSocket`, 별도 서버 라이브러리 없음)가 `8080`–`8085` 중 첫 빈 포트에 열리고 주소 `http://<폰 IP>:<포트>/` 를 선명한 QR 코드로 보여줍니다(ZXing `core`, 순수 Java, 오프라인). 주소 글자를 탭하면 복사되고, 다이얼로그에 최신 사진 파일명도 표시됩니다.
  - **같은 Wi-Fi** 또는 **폰 자체 핫스팟**에 연결된 노트북·태블릿·폰으로 QR을 스캔하면, 어두운 미니 페이지에 최신 사진(파일명 · 시각 · 용량), 큰 **⬇ 원본 JPG 다운로드** 버튼(`/latest.jpg?dl=1`), 최근 10장 썸네일(`/photo/<index>`, `?thumb=1` 축소 미리보기)이 뜹니다.
  - **외부 링크 QR** — `http(s)://` 주소(예: Google Drive 폴더 링크)를 붙여넣으면 QR 코드를 만들고 설정에 저장합니다.
  - 다이얼로그 안내 문구: `같은 Wi-Fi 또는 내 폰 핫스팟에 연결 후 스캔하면 원본 JPG 바로 저장!`
- 동작 방식: 서버는 **스위치를 ON 한 동안만** 실행됩니다(꺼져 있으면 배터리 사용 없음). 켜져 있는 동안 헤더 QR 알약이 초록색으로 바뀝니다.
- 개인정보: 업로드·인터넷 없음 — 서버는 폰의 로컬 인터페이스에만 열리고, 앱이 `Pictures/AuroraTrigger` 에 저장한 사진(MediaStore)만 읽습니다. 같은 네트워크에서 주소를 아는 사람은 사진을 볼 수 있으니 신뢰하는 Wi-Fi/핫스팟에서만 쓰고 끝나면 스위치를 OFF 하세요.
- 추가된 권한: `INTERNET`, `ACCESS_NETWORK_STATE`(로컬 소켓용). 추가된 의존성: `com.google.zxing:core:3.5.3`.

---

## 5. 옐로나이프 영하 필드 팁

- **배터리**: 영하 20~30°C 에서 리튬이온은 순식간에 떨어집니다. 이 앱의 OLED 검정 오버레이로 화면 전력을 최소화하고, **보조배터리(USB-C PD) + 핫팩**을 폰/6D/LP-E6 배터리 근처에 두세요. 알림에 폰 **배터리 %와 배터리 온도**가 실시간 표시됩니다(기온이 아니라 배터리 온도).
- 폰·보조배터리는 촬영 대기 중 **코트 안주머니**에 넣어 따뜻하게 유지하고, 구도 잡을 때만 꺼내 감지 모니터링(모니터링은 화면이 꺼져도 계속됩니다).
- **6D**: LP-E6 정품 2~3개 + 배터리 그립 권장. Wi-Fi OFF, Auto Power Off 해제. 미니 USB 케이블이 뻣뻣해지면 **접촉 불량 → USB 권한/연결이 끊길 수 있으니** 케이블을 테이프로 고정하고, 로그에 "USB 연결 끊김"이 뜨면 다시 꽂고 **6D USB 연결**.
- **A7M4**: Bluetooth Rmt Ctrl ON 은 전원 절약 모드를 끄므로 배터리 소모가 큽니다. 현장 도착 후 대기 시간이 길면 카메라를 절전에서 깨울 때 **Pairing/Bluetooth Rmt Ctrl 상태**를 확인하세요. Bluetooth 연결은 리모컨을 조작할 때만 활성화되는 특성이 있어, 첫 테스트 셔터 때 카메라 Bluetooth 아이콘(리모컨 표시)을 확인.
- 렌즈 결로: 마운트/필터에 김 서림이 잦으니 핫팩을 렌즈 옆에 감거나, 촬영 전 여분 렌즈를 주머니에.
- 카메라 3대를 한 트리거로 묶으면 노출은 각 카메라의 다이얼/설정을 따릅니다(폰만 앱의 수동 노출 설정 사용).

---

## 6. 문제 해결

| 증상 | 확인할 것 |
|---|---|
| Canon 이 목록에 안 뜸 | 데이터 지원 케이블인가(충전 전용 ✕), 6D 전원 ON, Wi-Fi OFF, OTG 어댑터 연결 방향, 다른 카메라 앱을 닫았는지. 로그에 `USB 장치 연결됨` 이 뜨는지 |
| `Canon 연결 실패: OpenSession 실패 …` | 카메라를 껐다 켜고 다시 꽂기. 로그의 `OpenSession(…) 시도 …` 응답 코드 확인(`0x2004`=InvalidTransactionID 는 세션 ID 를 바꿔 자동 재시도, 응답 없음은 Device Reset 후 재시도) |
| `SetRemoteMode 실패: 0x2005` | 6D 펌웨어/상태 문제 — 카메라 재시작. 로그 코드 확인 |
| `Canon 통신 오류 … USB를 다시 연결하세요` | 케이블 분리/재연결 → **6D USB 연결** |
| 셔터 눌림은 성공인데 안 찍힘 | 6D 모드 다이얼이 M/B 인지, 렌즈 캡 제거, 메모리카드 삽입/잠금 해제, AF 모드에서 초점 실패 아님 확인(설정 → AF 사용을 끄고 MF 로) |
| A7M4 가 스캔에 안 보임 | 권한(근처 기기/Bluetooth) 허용, 카메라 Bluetooth Function ON, Pairing 화면 대기 중인지, Creators' App 종료 |
| `Sony 원격 서비스(8000ff00) 없음` | 카메라 [Bluetooth Rmt Ctrl] ON 확인, 폰과 다시 페어링 |
| 페어링은 되는데 `명령 전송 시작 실패`/상태 안 바뀜 | "원격 리모컨"이 아닌 스마트폰 페어링일 수 있음 → 양쪽 페어링 삭제 후 Pairing 재실행 |
| 폰 촬영이 너무 어둡다/밝다 | 설정 → 폰 카메라 노출(감지/저장 노출·ISO). 감지 프레임이 밝으면 초록 지수가 눌려 score 가 낮게 나옴 |
| score 가 늘 0 부근 | 기준선 학습(4프레임) 뒤인지, 하늘에 별/오로라가 보이는 밝기인지, ROI 가 하늘만 덮는지. 기준선 초기화 후 다시 |

---

## 7. 프로젝트 구조

```
aurora-trigger-app/
├─ settings.gradle.kts · build.gradle.kts · gradle.properties · gradlew(.bat)
├─ gradle/wrapper/… (Gradle 8.9 wrapper)
├─ prebuilt/aurora-trigger-debug.apk        ← 로컬 빌드 산출물 (git 제외, Release 첨부로 배포)
├─ README.md · README.ko.md (영문 메인 / 한국어)
└─ app/
   ├─ build.gradle.kts · proguard-rules.pro
   └─ src/main/
      ├─ AndroidManifest.xml
      ├─ res/xml/usb_device_filter.xml       (Canon vendor 0x04A9 = 1193)
      ├─ res/values/… res/drawable/… res/mipmap-anydpi-v26/…
      └─ java/com/chanuk/auroratrigger/
         ├─ AuroraApp.kt                     Application (설정 저장소·컨트롤러·알림 채널)
         ├─ MainActivity.kt                  런타임 권한 · USB 권한 브로드캐스트 · Compose 호스트
         ├─ core/
         │  ├─ AppSettings.kt                설정 데이터(JSON 직렬화)
         │  ├─ SettingsStore.kt              SharedPreferences + StateFlow
         │  ├─ DeviceState.kt                LinkStatus/DeviceState
         │  ├─ AuroraDetector.kt             FrameStats(YUV 샘플링) · 감지 엔진 · score
         │  └─ AuroraController.kt           모니터링 루프 · 트리거 팬아웃 · 상태 플로우 · 로그
         ├─ camera/PhoneCameraController.kt  Camera2 (YUV 감지 리더 + JPEG 리더 + 수동 노출 + MediaStore)
         ├─ canon/
         │  ├─ PtpUsb.kt                     PTP 컨테이너/상수/DeviceInfo 파싱
         │  ├─ CanonUsbTransport.kt          USB Host 벌크 전송 · 스톨 처리 · PTP 트랜잭션
         │  └─ CanonPtpController.kt         연결 시퀀스 · 셔터 시퀀스 · 상태
         ├─ sony/SonyBleController.kt        BLE 스캔/본딩 · GATT · 쓰기 큐 · 셔터 시퀀스
         ├─ share/
         │  ├─ LocalQrShareServer.kt         온디맨드 로컬 HTTP 서버(8080–8085) · MediaStore 사진 · HTML 페이지 · IPv4 탐색
         │  └─ QrGenerator.kt                ZXing core → QR Bitmap
         ├─ service/AuroraMonitorService.kt  포그라운드 서비스 · wake lock · 알림
         └─ ui/
            ├─ theme/Theme.kt                다크(오로라 그린) 테마
            ├─ Strings.kt                    KO / EN 문자열 계층 (AppStrings · KoStrings · EnStrings · stringsFor)
            └─ MainScreen.kt                 전체 Compose UI · KO|EN + QR 알약 + 공유 다이얼로그 · OLED 오버레이
```

---

## 8. 검증 상태 (솔직한 기록)

**이 환경에서 실제로 확인한 것**
- `./gradlew assembleDebug` → **BUILD SUCCESSFUL**, `app-debug.apk`(v0.1.2-debug, versionCode 3, 약 10.0 MB) 생성.
- `./gradlew lintDebug` → **0 errors**, 7 warnings(v0.1.1 과 같은 경미 항목: 사용 권한 플래그 API 레벨 안내, 의존성 최신 버전 알림, 아이콘 폴더 v26 안내).
- Kotlin 컴파일 경고 0건. 매니페스트·리소스 링크(AAPT2) 통과. `aapt2 dump badging` 으로 `versionCode=3 · versionName=0.1.2-debug`.
- QR 인코더: 같은 ZXing `QRCodeWriter` 힌트(ECC M, UTF-8, margin 2)를 캐시된 `com.google.zxing:core:3.5.3` jar 로 JVM 에서 스모크 테스트 — `http://192.168.43.1:8080/` 과 Google Drive 폴더 URL 모두 640×640 매트릭스 생성 확인.
- 프로토콜 상수 대조:
  - Canon: libgphoto2 `camlibs/ptp2/ptp.h` / `ptp.c` / `library.c` (`camera_init`, `camera_trigger_canon_eos_capture`) 와 ShutterCtrl 의 USB PTP 구현(OpenSession 재시도 규칙, drain pending, bulk-in 스톨 처리)을 직접 읽고 그대로 반영.
  - Sony: Greg Leeds(2021) · coral/freemote · Staacks/alpharemote · sarnau/sony_shutter 의 `8000ff00` 서비스, `ff01`/`ff02`, `0107/0109/0108/0106`, 셔터 최소 유지 350ms, 상태 알림 구조를 대조.

**아직 확인하지 못한 것 (실물 테스트 필요)**
- Galaxy S24+ 실기에서: Camera2 세션(YUV+JPEG 동시), 수동 노출(AE OFF + SENSOR_EXPOSURE_TIME/SENSITIVITY) 적용 여부, MediaStore 저장, 포그라운드 서비스 유지(화면 꺼짐), 모니터링 장시간 동작.
- Canon EOS 6D 실기에서: USB 권한 → PTP 핸드셰이크(OpenSession → GetDeviceInfo → SetRemoteMode → SetEventMode → GetEvent), `RemoteReleaseOn(1/2, AF플래그)` · `RemoteReleaseOff` 셔터 동작. GetEvent 가 이벤트 없을 때도 즉시 응답하는지는 6D 실측이 필요합니다(타임아웃 시 연결을 ERROR 로 두고 재연결 안내).
- Sony A7M4 실기에서: Android BLE 페어링(리모컨으로 인식되는지), GATT 서비스 검색, `ff01` 쓰기(with response / without response 협상), `ff02` 알림 구문, 350ms 유지 셔터 촬영.
- 세 카메라 동시 트리거의 실제 타이밍(폰 촬영은 비동기 저장, 6D·A7M4 는 각각 완료까지 대기 후 요약 로그).
- 6D 의 벌브(B) 모드 홀드, AF 모드 초점 대기 시간은 실기 설정에 따라 달라질 수 있습니다.
- **한/영 전환 (v0.1.2)** 실기: **KO | EN** 알약을 누를 때 즉시 재구성되는지(Activity 재생성 미사용), 헤더 줄에 알약이 하나 늘어난 뒤에도 좁은 화면에서 배터리 %·온도 글자와 함께 잘 들어가는지, 제공되는 QR 페이지·알림/채널 이름이 언어를 따르는지, 앱을 다시 열어도 선택한 언어가 유지되는지. 모두 아직 실물 하드웨어에서 실행해 보지 않았습니다.
- **미니 QR 즉시 공유 (v0.1.1)** 실기: 로컬 서버 바인딩과 Wi-Fi/핫스팟 IPv4 탐색(`wlan*` / `ap*` / `swlan*` 인터페이스 이름은 제조사마다 다름 — S24+ 핫스팟 인터페이스명은 미검증), 제공된 HTML 페이지에서 MediaStore 로 `Pictures/AuroraTrigger` 읽기, 다른 기기 모바일 브라우저에서 JPG 다운로드, 실제 핫스팟을 통한 접근. 공유 중 앱이 백그라운드로 밀리면 Android 가 앱(과 소켓)을 일시정지할 수 있으니 QR 을 쓰는 동안에는 앱을 화면에 띄워 두세요. 이 로컬 Wi-Fi/핫스팟 공유는 아직 실물 하드웨어 테스트가 필요합니다.

실제 첫 테스트 순서는 **폰 카메라 연결 → 수동 촬영 → 6D USB 연결 → 테스트 셔터 → A7M4 페어링/연결 → 테스트 셔터 → 모니터링 시작**을 권장합니다. 각 단계의 결과는 로그 카드에 그대로 남습니다.
