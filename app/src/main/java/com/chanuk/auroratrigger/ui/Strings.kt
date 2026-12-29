package com.chanuk.auroratrigger.ui

import com.chanuk.auroratrigger.sony.SonyRemoteStatus

/**
 * Single typed localization layer for Aurora Trigger.
 *
 * Every user-facing string the Compose UI, the QR share page and the monitoring notification
 * show lives in one [AppStrings] instance. Switching KO ↔ EN only flips `AppSettings.language`
 * in the StateFlow — no Activity recreation, the whole screen recomposes instantly.
 *
 * Parameterized strings are `%`-format templates: call them as `strings.foo.format(args)`.
 */
data class AppStrings(

    // ------------------------------------------------------------------ header
    val modeAuto: String,
    val modeInterval: String,
    val stopMonitoring: String,
    val startMonitoring: String,
    val triggerNow: String,
    val requestPermissions: String,

    // ------------------------------------------------------------------ detection card
    val liveDetectionTitle: String,
    val triggerCountFmt: String,          // %d triggers
    val statusWaitingFirstFrame: String,
    val statusWaitingIdle: String,
    val statusWarmupFmt: String,          // %d frames left
    val statusAuroraAbove: String,
    val statusBelow: String,
    val scoreContextFmt: String,          // / 100 · threshold %d · sensitivity ×%.1f
    val baselineBreakdownFmt: String,     // baseline = bar %d%% · green %.0f + glow %.0f + violet %.0f
    val metricMeanY: String,
    val metricP95Y: String,
    val metricBrightPixels: String,
    val metricGreenIndex: String,
    val metricGreenRatio: String,
    val metricVioletIndex: String,
    val metricBaselineY: String,
    val metricGlowExcess: String,
    val metricBaselineGreenIndex: String,
    val roiFmt: String,                   // ROI: top %d%% – bottom %d%% · %d×%d
    val noTriggerYet: String,
    val resetBaseline: String,
    val lastTriggerFmt: String,           // last trigger %s · %s · score %.1f → %s

    // ------------------------------------------------------------------ link status pills
    val statusConnected: String,
    val statusConnecting: String,
    val statusError: String,
    val statusDisconnected: String,

    // ------------------------------------------------------------------ shared device card buttons
    val disconnect: String,
    val checkNow: String,
    val manualShot: String,
    val opening: String,
    val connectPhoneCamera: String,
    val connecting: String,
    val connect6dUsb: String,
    val testShutter: String,
    val refreshPairedList: String,
    val scanning: String,
    val scanCamera: String,
    val pairedSuffix: String,             // " · paired"
    val connect: String,
    val pair: String,

    // ------------------------------------------------------------------ phone card
    val phoneCardTitle: String,
    val phoneCardDesc: String,

    // ------------------------------------------------------------------ Canon card
    val canonCardDesc: String,

    // ------------------------------------------------------------------ Sony card
    val sonyStatusFmt: String,            // Sony status: %s
    val sonyCardDesc: String,
    val sonyFocusAcquired: String,
    val sonyFocusIdle: String,
    val sonyShutterActive: String,
    val sonyShutterIdle: String,
    val sonyRecording: String,
    val sonyRecordingIdle: String,
    val sonyStatusWaiting: String,

    // ------------------------------------------------------------------ settings
    val settingsTitle: String,
    val sectionDetection: String,
    val labelThreshold: String,
    val labelSensitivity: String,
    val labelCheckInterval: String,
    val labelCooldown: String,
    val labelRoiTop: String,
    val labelRoiBottom: String,
    val labelViolet: String,
    val descViolet: String,
    val labelBaselineAlpha: String,
    val unitSecondsFmt: String,           // %.1f s
    val unitSecondsIntFmt: String,        // %d s
    val unitMinutesFmt: String,           // %d min
    val sectionTriggerTargets: String,
    val targetPhone: String,
    val targetCanon: String,
    val targetSony: String,
    val labelIntervalMinutes: String,
    val sectionPhoneExposure: String,
    val labelPhoneManualExposure: String,
    val descPhoneManualExposure: String,
    val labelDetectExposure: String,
    val labelDetectIso: String,
    val labelPhotoExposure: String,
    val labelPhotoIso: String,
    val sectionCanon: String,
    val labelCanonAf: String,
    val descCanonAf: String,
    val labelCanonBulb: String,
    val bulbHoldZeroFmt: String,          // 0 ms (normal release)
    val canonBulbNote: String,
    val sectionSony: String,
    val labelSonyHalfPress: String,
    val descSonyHalfPress: String,
    val labelSonyHold: String,
    val sectionPower: String,
    val labelOledSave: String,
    val descOledSave: String,
    val blankScreenNow: String,
    val resetSettings: String,

    // ------------------------------------------------------------------ log + footer
    val logTitle: String,
    val clear: String,
    val noLogs: String,
    val hardwareNote: String,

    // ------------------------------------------------------------------ OLED overlay
    val overlayMonitoring: String,
    val overlayIdle: String,
    val overlayBatteryFmt: String,        // " · battery %d%%"
    val overlayTapHint: String,

    // ------------------------------------------------------------------ QR share dialog
    val qrTitle: String,
    val qrTabLocal: String,
    val qrTabExternal: String,
    val qrServerLabel: String,
    val qrServerOnFmt: String,            // On · port %d
    val qrServerOff: String,
    val qrNoIpWarning: String,
    val qrLocalQrDesc: String,
    val qrCopied: String,
    val qrTapToCopy: String,
    val qrLatestPhotoFmt: String,         // Latest photo: %s
    val qrNoPhotoYet: String,
    val qrTip: String,
    val qrExternalLabel: String,
    val qrExternalQrDesc: String,
    val qrExternalHint: String,
    val qrExternalInvalid: String,
    val close: String,

    // ------------------------------------------------------------------ controller-internal trigger text → display (EN only)
    val triggerSourceManual: String,
    val triggerSourceAuto: String,
    val triggerSourceTest: String,

    // ------------------------------------------------------------------ local QR share web page
    val webPageTitle: String,
    val webSubtitle: String,
    val webEmptyHtml: String,
    val webAltLatest: String,
    val webDownloadBtn: String,
    val webRecentFmt: String,             // Recent photos (%d)
    val webNoteHtml: String,
    val webRefresh: String,
    val webErrNoPhoto: String,
    val webErrReadFail: String,
    val sharePortErrorFmt: String,        // could not open local port (%d–%d): %s
    val sharePortUnknown: String,

    // ------------------------------------------------------------------ foreground notification
    val notifTitle: String,
    val notifStop: String,
    val notifWaiting: String,
    val notifPhone: String,
    val notifBatteryFmt: String,          // " · battery %d%%"
    val notifChannelName: String,
    val notifChannelDesc: String,
)

val KoStrings: AppStrings = AppStrings(
    modeAuto = "오로라 자동 감지",
    modeInterval = "정기 간격 촬영",
    stopMonitoring = "■ 모니터링 중지",
    startMonitoring = "▶ 모니터링 시작",
    triggerNow = "지금 트리거",
    requestPermissions = "앱 권한 요청 (카메라 · 알림 · Bluetooth)",

    liveDetectionTitle = "실시간 감지",
    triggerCountFmt = "트리거 %d회",
    statusWaitingFirstFrame = "첫 프레임 대기 중…",
    statusWaitingIdle = "측정 대기 — 모니터링을 시작하세요",
    statusWarmupFmt = "기준선 학습 중 (%d프레임 남음)",
    statusAuroraAbove = "🌌 오로라 임계 초과!",
    statusBelow = "대기 중 — 임계값 아래",
    scoreContextFmt = "/ 100   기준 %d   민감도 ×%.1f",
    baselineBreakdownFmt = "기준선 = 막대 %d%% 지점 · 초록 %.0f + 광량 %.0f + 보라 %.0f",
    metricMeanY = "밝기 (평균 Y)",
    metricP95Y = "95% 밝기",
    metricBrightPixels = "밝은 픽셀",
    metricGreenIndex = "초록 지수",
    metricGreenRatio = "초록 비율",
    metricVioletIndex = "보라 지수",
    metricBaselineY = "기준선 밝기",
    metricGlowExcess = "기준선 대비 광량",
    metricBaselineGreenIndex = "기준선 초록지수",
    roiFmt = "ROI: 상단 %d%% ~ 하단 %d%% · %d×%d",
    noTriggerYet = "아직 트리거 없음",
    resetBaseline = "기준선 초기화",
    lastTriggerFmt = "마지막 트리거 %s · %s · score %.1f → %s",

    statusConnected = "연결됨",
    statusConnecting = "연결 중",
    statusError = "오류",
    statusDisconnected = "미연결",

    disconnect = "해제",
    checkNow = "지금 체크",
    manualShot = "수동 촬영",
    opening = "여는 중…",
    connectPhoneCamera = "폰 카메라 연결",
    connecting = "연결 중…",
    connect6dUsb = "6D USB 연결",
    testShutter = "테스트 셔터",
    refreshPairedList = "페어링 목록 새로고침",
    scanning = "스캔 중…",
    scanCamera = "카메라 스캔",
    pairedSuffix = " · 페어링됨",
    connect = "연결",
    pair = "페어링",

    phoneCardTitle = "Galaxy S24+ (폰 카메라 · Camera2)",
    phoneCardDesc = "감지 프레임(YUV)은 설정 주기마다 1장씩 촬영해 분석하고, 트리거 시 최대 해상도 JPEG를 Pictures/AuroraTrigger 에 저장합니다.",

    canonCardDesc = "카메라 설정: Wi-Fi OFF · Auto Power Off 사용 안 함 · 모드 M(또는 B) · 데이터 지원 Mini-B↔USB-C 케이블.",

    sonyStatusFmt = "Sony 상태: %s",
    sonyCardDesc = "카메라 설정: MENU → Network → Bluetooth → Bluetooth Function ON → Bluetooth Rmt Ctrl ON → Pairing. 폰이 원격 리모컨으로 페어링되어 있어야 하며, Creators' App 스마트폰 연결은 꺼두세요.",
    sonyFocusAcquired = "포커스 획득",
    sonyFocusIdle = "포커스 대기",
    sonyShutterActive = "셔터 작동 중",
    sonyShutterIdle = "셔터 대기",
    sonyRecording = "녹화 중",
    sonyRecordingIdle = "녹화 정지",
    sonyStatusWaiting = "상태 알림 대기",

    settingsTitle = "설정",
    sectionDetection = "감지 로직",
    labelThreshold = "오로라 임계값 (score ≥)",
    labelSensitivity = "민감도 (score 배율)",
    labelCheckInterval = "감지 주기",
    labelCooldown = "트리거 쿨다운",
    labelRoiTop = "하늘 ROI 상단 (%)",
    labelRoiBottom = "하늘 ROI 하단 (%)",
    labelViolet = "보라/마젠타 가중치 사용",
    descViolet = "보라·적색 계열 오로라(N2+ / 630nm) 기여분을 score에 더합니다",
    labelBaselineAlpha = "하늘 기준선 적응 속도 (프레임당)",
    unitSecondsFmt = "%.1f초",
    unitSecondsIntFmt = "%d초",
    unitMinutesFmt = "%d분",
    sectionTriggerTargets = "트리거 대상",
    targetPhone = "폰 (Galaxy S24+) — JPEG 저장",
    targetCanon = "Canon EOS 6D — USB PTP 셔터",
    targetSony = "Sony A7M4 — BLE 셔터",
    labelIntervalMinutes = "정기 촬영 간격",
    sectionPhoneExposure = "폰 카메라 노출",
    labelPhoneManualExposure = "수동 노출 사용 (ISO / 셔터)",
    descPhoneManualExposure = "기기가 MANUAL_SENSOR를 지원할 때만 적용, 미지원이면 자동 노출",
    labelDetectExposure = "감지 프레임 노출",
    labelDetectIso = "감지 프레임 ISO",
    labelPhotoExposure = "저장 사진 노출",
    labelPhotoIso = "저장 사진 ISO",
    sectionCanon = "Canon EOS 6D",
    labelCanonAf = "AF 사용 (절반 누름에서 초점)",
    descCanonAf = "오로라 촬영에서는 끄기(MF, 두 번째 인자 1)를 권장합니다",
    labelCanonBulb = "벌브(B) 홀드 시간",
    bulbHoldZeroFmt = "0 ms (일반 릴리즈)",
    canonBulbNote = "0이면 libgphoto2와 같이 완전 누름 직후 완전 해제합니다. B 모드에서만 홀드 시간을 쓰세요.",
    sectionSony = "Sony A7M4",
    labelSonyHalfPress = "절반 누름(포커스) 단계 포함",
    descSonyHalfPress = "01 07 → 01 09 → 01 08 → 01 06 순서. 끄면 완전 누름/해제만 보냅니다",
    labelSonyHold = "셔터 완전 누름 유지 시간",
    sectionPower = "전원 절약 (영하의 옐로나이프)",
    labelOledSave = "OLED 순수 검정 절전 모드",
    descOledSave = "15초 무입력 시 화면을 순수 검정(#000000)으로 덮습니다. 탭하면 복귀. OLED 픽셀이 꺼져 배터리·발열을 줄입니다",
    blankScreenNow = "지금 화면 덮기",
    resetSettings = "설정 초기화",

    logTitle = "로그",
    clear = "지우기",
    noLogs = "로그 없음",
    hardwareNote = "하드웨어 검증 상태: 이 APK는 컴파일·정적 검증만 마쳤고 실제 Galaxy S24+ · EOS 6D · A7M4에서는 아직 테스트하지 않았습니다. 연결 후 '테스트 셔터'로 각각 확인하세요.",

    overlayMonitoring = "모니터링 중",
    overlayIdle = "대기",
    overlayBatteryFmt = " · 배터리 %d%%",
    overlayTapHint = "탭하면 화면 복귀",

    qrTitle = "📲 QR 즉시 공유",
    qrTabLocal = "내 폰 즉시 공유",
    qrTabExternal = "외부 링크 QR",
    qrServerLabel = "로컬 QR 공유 서버",
    qrServerOnFmt = "켜짐 · 포트 %d",
    qrServerOff = "꺼짐 (배터리 사용 없음)",
    qrNoIpWarning = "⚠ Wi-Fi 또는 폰 핫스팟에 연결되면 주소가 나타납니다 (현재 IP를 찾지 못했어요).",
    qrLocalQrDesc = "로컬 QR 공유 주소 QR 코드",
    qrCopied = "✓ 주소를 복사했습니다",
    qrTapToCopy = "주소를 탭하면 복사됩니다",
    qrLatestPhotoFmt = "최신 사진: %s",
    qrNoPhotoYet = "아직 저장된 사진이 없습니다",
    qrTip = "같은 Wi-Fi 또는 내 폰 핫스팟에 연결 후 스캔하면 원본 JPG 바로 저장!",
    qrExternalLabel = "외부 링크 (Google Drive 폴더 등)",
    qrExternalQrDesc = "외부 링크 QR 코드",
    qrExternalHint = "스캔하면 이 링크로 바로 이동합니다.",
    qrExternalInvalid = "http:// 또는 https:// 로 시작하는 주소를 붙여넣어 주세요.",
    close = "닫기",

    triggerSourceManual = "수동",
    triggerSourceAuto = "자동 감지",
    triggerSourceTest = "테스트",

    webPageTitle = "Aurora Trigger · 즉시 공유",
    webSubtitle = "이 폰 · 로컬 네트워크 전용",
    webEmptyHtml = "아직 저장된 사진이 없습니다.<br>앱에서 <b>수동 촬영</b>을 누르거나 오로라 트리거를 기다리세요.",
    webAltLatest = "최신 오로라 사진",
    webDownloadBtn = "⬇ 원본 JPG 다운로드",
    webRecentFmt = "최근 사진 %d장",
    webNoteHtml = "이 페이지와 사진은 이 폰의 로컬 Wi-Fi / 핫스팟에서만 열립니다. 같은 네트워크에 있는 사람은 이 주소로 사진을 볼 수 있으니 신뢰하는 기기에서만 스캔하세요.<br>",
    webRefresh = "↻ 새로고침",
    webErrNoPhoto = "아직 저장된 사진이 없습니다. 앱에서 '수동 촬영'을 누르거나 트리거를 기다리세요.",
    webErrReadFail = "사진을 읽지 못했습니다",
    sharePortErrorFmt = "로컬 포트를 열 수 없습니다 (%d–%d): %s",
    sharePortUnknown = "알 수 없음",

    notifTitle = "Aurora Trigger 모니터링 중",
    notifStop = "중지",
    notifWaiting = "측정 대기",
    notifPhone = "폰",
    notifBatteryFmt = " · 배터리 %d%%",
    notifChannelName = "오로라 감지 모니터링",
    notifChannelDesc = "화면이 꺼져 있어도 오로라 감지와 카메라 연결을 유지합니다.",
)

val EnStrings: AppStrings = AppStrings(
    modeAuto = "Aurora Auto Detect",
    modeInterval = "Interval Capture",
    stopMonitoring = "■ Stop Monitoring",
    startMonitoring = "▶ Start Monitoring",
    triggerNow = "Trigger Now",
    requestPermissions = "Grant App Permissions (Camera · Notifications · Bluetooth)",

    liveDetectionTitle = "Live Detection",
    triggerCountFmt = "%d triggers",
    statusWaitingFirstFrame = "Waiting for the first frame…",
    statusWaitingIdle = "Idle — start monitoring to measure",
    statusWarmupFmt = "Learning baseline (%d frames left)",
    statusAuroraAbove = "🌌 Aurora above threshold!",
    statusBelow = "Watching — below threshold",
    scoreContextFmt = "/ 100   Threshold %d   Sensitivity ×%.1f",
    baselineBreakdownFmt = "Baseline = bar %d%% · Green %.0f + Glow %.0f + Violet %.0f",
    metricMeanY = "Brightness (mean Y)",
    metricP95Y = "95% brightness",
    metricBrightPixels = "Bright pixels",
    metricGreenIndex = "Green index",
    metricGreenRatio = "Green ratio",
    metricVioletIndex = "Violet index",
    metricBaselineY = "Baseline brightness",
    metricGlowExcess = "Glow vs baseline",
    metricBaselineGreenIndex = "Baseline green index",
    roiFmt = "ROI: top %d%% – bottom %d%% · %d×%d",
    noTriggerYet = "No trigger yet",
    resetBaseline = "Reset baseline",
    lastTriggerFmt = "Last trigger %s · %s · score %.1f → %s",

    statusConnected = "Connected",
    statusConnecting = "Connecting",
    statusError = "Error",
    statusDisconnected = "Disconnected",

    disconnect = "Disconnect",
    checkNow = "Check Now",
    manualShot = "Manual Shot",
    opening = "Opening…",
    connectPhoneCamera = "Connect Phone Camera",
    connecting = "Connecting…",
    connect6dUsb = "Connect 6D USB",
    testShutter = "Test Shutter",
    refreshPairedList = "Refresh Paired List",
    scanning = "Scanning…",
    scanCamera = "Scan Camera",
    pairedSuffix = " · paired",
    connect = "Connect",
    pair = "Pair",

    phoneCardTitle = "Galaxy S24+ (Phone camera · Camera2)",
    phoneCardDesc = "One detection frame (YUV) is captured and analyzed each interval; on trigger a full-resolution JPEG is saved to Pictures/AuroraTrigger.",

    canonCardDesc = "Camera settings: Wi-Fi OFF · Auto Power Off disabled · mode M (or B) · data-capable Mini-B↔USB-C cable.",

    sonyStatusFmt = "Sony status: %s",
    sonyCardDesc = "Camera settings: MENU → Network → Bluetooth → Bluetooth Function ON → Bluetooth Rmt Ctrl ON → Pairing. The phone must be paired as a remote commander, and Creators' App smartphone connection must be off.",
    sonyFocusAcquired = "focus acquired",
    sonyFocusIdle = "focus idle",
    sonyShutterActive = "shutter active",
    sonyShutterIdle = "shutter idle",
    sonyRecording = "recording",
    sonyRecordingIdle = "recording stopped",
    sonyStatusWaiting = "waiting for status",

    settingsTitle = "Settings",
    sectionDetection = "Detection",
    labelThreshold = "Aurora threshold (score ≥)",
    labelSensitivity = "Sensitivity (score multiplier)",
    labelCheckInterval = "Check interval",
    labelCooldown = "Trigger cooldown",
    labelRoiTop = "Sky ROI top (%)",
    labelRoiBottom = "Sky ROI bottom (%)",
    labelViolet = "Use violet/magenta weight",
    descViolet = "Adds violet/red aurora (N2+ / 630 nm) contribution to the score",
    labelBaselineAlpha = "Sky baseline adaptation speed (per frame)",
    unitSecondsFmt = "%.1f s",
    unitSecondsIntFmt = "%d s",
    unitMinutesFmt = "%d min",
    sectionTriggerTargets = "Trigger targets",
    targetPhone = "Phone (Galaxy S24+) — save JPEG",
    targetCanon = "Canon EOS 6D — USB PTP shutter",
    targetSony = "Sony A7M4 — BLE shutter",
    labelIntervalMinutes = "Interval capture period",
    sectionPhoneExposure = "Phone camera exposure",
    labelPhoneManualExposure = "Use manual exposure (ISO / shutter)",
    descPhoneManualExposure = "Applied only when the device supports MANUAL_SENSOR; otherwise auto exposure",
    labelDetectExposure = "Detection frame exposure",
    labelDetectIso = "Detection frame ISO",
    labelPhotoExposure = "Saved photo exposure",
    labelPhotoIso = "Saved photo ISO",
    sectionCanon = "Canon EOS 6D",
    labelCanonAf = "Use AF (focus on half-press)",
    descCanonAf = "For aurora, keeping it off (MF, second argument = 1) is recommended",
    labelCanonBulb = "Bulb (B) hold time",
    bulbHoldZeroFmt = "0 ms (normal release)",
    canonBulbNote = "At 0, it releases right after full press like libgphoto2. Use a hold time only in B mode.",
    sectionSony = "Sony A7M4",
    labelSonyHalfPress = "Include half-press (focus) step",
    descSonyHalfPress = "Order 01 07 → 01 09 → 01 08 → 01 06. When off, only full press/release is sent",
    labelSonyHold = "Full-press hold time",
    sectionPower = "Power saving (sub-zero Yellowknife)",
    labelOledSave = "OLED pure-black power save",
    descOledSave = "After 15 s without touch, covers the screen with pure black (#000000). Tap to wake. OLED pixels turn off to save battery and heat",
    blankScreenNow = "Blank screen now",
    resetSettings = "Reset settings",

    logTitle = "Log",
    clear = "Clear",
    noLogs = "No logs yet",
    hardwareNote = "Hardware verification status: this APK has only passed compile and static checks and has not yet been tested on a real Galaxy S24+ · EOS 6D · A7M4. After connecting, use 'Test Shutter' to verify each one.",

    overlayMonitoring = "Monitoring",
    overlayIdle = "Idle",
    overlayBatteryFmt = " · battery %d%%",
    overlayTapHint = "Tap to wake",

    qrTitle = "📲 Instant QR Share",
    qrTabLocal = "Phone Local Share",
    qrTabExternal = "External Link QR",
    qrServerLabel = "Local QR share server",
    qrServerOnFmt = "On · port %d",
    qrServerOff = "Off (no battery use)",
    qrNoIpWarning = "⚠ The address appears once the phone is on Wi-Fi or hotspot (no IP found right now).",
    qrLocalQrDesc = "Local QR share URL QR code",
    qrCopied = "✓ Address copied",
    qrTapToCopy = "Tap the address to copy it",
    qrLatestPhotoFmt = "Latest photo: %s",
    qrNoPhotoYet = "No saved photo yet",
    qrTip = "Join the same Wi-Fi or the phone's hotspot, then scan to save the original JPG!",
    qrExternalLabel = "External link (Google Drive folder, etc.)",
    qrExternalQrDesc = "External link QR code",
    qrExternalHint = "Scan to open this link directly.",
    qrExternalInvalid = "Paste an address that starts with http:// or https://.",
    close = "Close",

    triggerSourceManual = "Manual",
    triggerSourceAuto = "Auto detect",
    triggerSourceTest = "Test",

    webPageTitle = "Aurora Trigger · Instant Share",
    webSubtitle = "This phone · local network only",
    webEmptyHtml = "No saved photo yet.<br>Press <b>Manual Shot</b> in the app or wait for an aurora trigger.",
    webAltLatest = "Latest aurora photo",
    webDownloadBtn = "⬇ Download original JPG",
    webRecentFmt = "Recent photos (%d)",
    webNoteHtml = "This page and its photos are reachable only on this phone's local Wi-Fi / hotspot. Anyone on the same network can view photos at this address, so scan only with trusted devices.<br>",
    webRefresh = "↻ Refresh",
    webErrNoPhoto = "No saved photo yet. Press 'Manual Shot' in the app or wait for a trigger.",
    webErrReadFail = "Could not read the photo",
    sharePortErrorFmt = "Could not open a local port (%d–%d): %s",
    sharePortUnknown = "unknown",

    notifTitle = "Aurora Trigger monitoring",
    notifStop = "Stop",
    notifWaiting = "waiting",
    notifPhone = "Phone",
    notifBatteryFmt = " · battery %d%%",
    notifChannelName = "Aurora detection monitoring",
    notifChannelDesc = "Keeps aurora detection and camera connections alive with the screen off.",
)

/** Returns the string table for `lang`: `"en"` → English, anything else → Korean (default). */
fun stringsFor(lang: String): AppStrings = if (lang.equals("en", ignoreCase = true)) EnStrings else KoStrings

/** True when the given language code is English. */
fun isEnglish(lang: String): Boolean = lang.equals("en", ignoreCase = true)

// ---------------------------------------------------------------------- display helpers

/** Formats the Sony remote status flags in the current language. */
fun AppStrings.sonyStatusLabel(status: SonyRemoteStatus): String = listOfNotNull(
    status.focus?.let { if (it) sonyFocusAcquired else sonyFocusIdle },
    status.shutterActive?.let { if (it) sonyShutterActive else sonyShutterIdle },
    status.recording?.let { if (it) sonyRecording else sonyRecordingIdle },
).joinToString(" · ").ifEmpty { sonyStatusWaiting }

/** Maps the trigger source recorded by the controller ("수동" / "자동 감지" / "테스트") to the UI language. */
fun AppStrings.localizeTriggerSource(source: String): String = when (source) {
    "수동" -> triggerSourceManual
    "자동 감지" -> triggerSourceAuto
    "테스트" -> triggerSourceTest
    else -> source
}

private val EN_SUMMARY_TOKENS: Map<String, String> = mapOf(
    "폰=촬영 요청" to "Phone=capture requested",
    "폰=대상 아님" to "Phone=off",
    "6D=성공" to "6D=OK",
    "6D=실패" to "6D=failed",
    "6D=미연결" to "6D=not connected",
    "6D=대상 아님" to "6D=off",
    "A7M4=성공" to "A7M4=OK",
    "A7M4=실패" to "A7M4=failed",
    "A7M4=미연결" to "A7M4=not connected",
    "A7M4=대상 아님" to "A7M4=off",
)

/** Translates the per-target trigger summary tokens ("폰=촬영 요청, 6D=성공") when the UI is English. */
fun AppStrings.localizeTriggerSummary(summary: String): String {
    if (this !== EnStrings) return summary
    return summary.split(", ").joinToString(", ") { EN_SUMMARY_TOKENS[it] ?: it }
}
