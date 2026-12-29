package com.chanuk.auroratrigger.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.chanuk.auroratrigger.camera.PhoneCameraController
import com.chanuk.auroratrigger.canon.CanonPtpController
import com.chanuk.auroratrigger.service.AuroraMonitorService
import com.chanuk.auroratrigger.share.LocalQrShareServer
import com.chanuk.auroratrigger.sony.SonyBleController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalTime
import java.time.format.DateTimeFormatter

data class BatteryInfo(val percent: Int, val tempC: Float)

data class TriggerRecord(
    val timeMs: Long,
    val source: String,
    val score: Float,
    val threshold: Float,
    val summary: String,
)

/**
 * Application-scoped orchestrator: owns the three camera controllers, the detector, the
 * monitoring loop, the trigger fan-out and all UI-facing state flows.
 */
class AuroraController(
    private val context: Context,
    val settingsStore: SettingsStore,
    val phone: PhoneCameraController,
    val canon: CanonPtpController,
    val sony: SonyBleController,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val detector = AuroraDetector()
    private val statsMutex = Mutex()

    /** Tiny on-demand local HTTP server for the QR instant-share dialog (off until toggled). */
    val qrShare = LocalQrShareServer(context)

    private val _monitoring = MutableStateFlow(false)
    val monitoring: StateFlow<Boolean> = _monitoring.asStateFlow()

    private val _detection = MutableStateFlow<DetectionResult?>(null)
    val detection: StateFlow<DetectionResult?> = _detection.asStateFlow()

    private val _lastTrigger = MutableStateFlow<TriggerRecord?>(null)
    val lastTrigger: StateFlow<TriggerRecord?> = _lastTrigger.asStateFlow()

    private val _triggerCount = MutableStateFlow(0)
    val triggerCount: StateFlow<Int> = _triggerCount.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _battery = MutableStateFlow<BatteryInfo?>(null)
    val battery: StateFlow<BatteryInfo?> = _battery.asStateFlow()

    private var monitorJob: Job? = null
    private var lastTriggerAtMs = 0L
    private var lastIntervalAtMs = 0L
    private var lastPhoneReconnectAtMs = 0L
    private var triggerInProgress = false

    private val timeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    init {
        phone.onStats = { stats -> scope.launch { statsMutex.withLock { handleStats(stats) } } }
        phone.onLog = { log("폰: $it") }
        phone.onPhotoSaved = { name -> log("📷 폰 사진 저장: $name") }
        phone.onPhotoFailed = { msg -> log("폰 사진 실패: $msg") }
        canon.onLog = { log("6D: $it") }
        sony.onLog = { log("A7M4: $it") }
        refreshBattery()
    }

    fun log(message: String) {
        val line = "[${LocalTime.now().format(timeFmt)}] $message"
        _logs.update { (it + line).takeLast(80) }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun refreshBattery() {
        val info = try {
            @Suppress("DEPRECATION")
            val intent: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (intent != null) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
                val temp = if (tempTenths != Int.MIN_VALUE) tempTenths / 10f else Float.NaN
                BatteryInfo(pct, temp)
            } else {
                null
            }
        } catch (t: Throwable) {
            null
        }
        if (info != null) _battery.value = info
    }

    // ------------------------------------------------------------------ monitoring lifecycle

    fun startMonitoring(context: Context) {
        if (_monitoring.value) return
        launchMonitoring()
        AuroraMonitorService.start(context)
    }

    /** Starts the detection loop; the foreground service calls this too when it is (re)started. */
    fun launchMonitoring() {
        if (_monitoring.value) return
        _monitoring.value = true
        detector.reset()
        _detection.value = null
        lastTriggerAtMs = 0L
        lastIntervalAtMs = 0L
        lastPhoneReconnectAtMs = 0L
        refreshBattery()
        val s = settingsStore.settings.value
        if (phone.state.value.status != LinkStatus.CONNECTED && phone.state.value.status != LinkStatus.CONNECTING) {
            phone.connect()
        }
        log("모니터링 시작 — 모드 ${s.mode}, 기준 ${s.threshold.toInt()}, 주기 ${s.checkIntervalMs}ms, 쿨다운 ${s.cooldownSec}s")
        monitorJob = scope.launch { monitorLoop() }
    }

    private fun haltMonitoring() {
        _monitoring.value = false
        monitorJob?.cancel()
        monitorJob = null
    }

    fun stopMonitoring(context: Context) {
        if (_monitoring.value) {
            haltMonitoring()
            log("모니터링 중지")
        }
        AuroraMonitorService.stop(context)
    }

    /** Called by the foreground service when it is destroyed (notification stop, task swipe, ...). */
    fun onServiceDestroyed() {
        if (_monitoring.value) {
            haltMonitoring()
            log("모니터링 종료 (포그라운드 서비스 종료)")
        }
    }

    private suspend fun monitorLoop() {
        var tick = 0
        while (currentCoroutineContext().isActive && _monitoring.value) {
            val s = settingsStore.settings.value
            if (tick % 5 == 0) refreshBattery()
            tick++
            when (s.mode) {
                TriggerMode.AUTO -> {
                    when (phone.state.value.status) {
                        LinkStatus.CONNECTED -> phone.requestCheckFrame(s)
                        LinkStatus.CONNECTING -> {}
                        else -> {
                            val now = System.currentTimeMillis()
                            if (now - lastPhoneReconnectAtMs > 15_000L) {
                                lastPhoneReconnectAtMs = now
                                log("폰 카메라 미연결 — 다시 연결 시도")
                                phone.connect()
                            }
                        }
                    }
                }
                TriggerMode.INTERVAL -> {
                    val now = System.currentTimeMillis()
                    val periodMs = s.intervalMinutes.coerceAtLeast(1) * 60_000L
                    if (lastIntervalAtMs == 0L || now - lastIntervalAtMs >= periodMs) {
                        lastIntervalAtMs = now
                        triggerAll("정기 간격 ${s.intervalMinutes}분", 0f)
                    }
                    if (phone.state.value.status == LinkStatus.CONNECTED) {
                        phone.requestCheckFrame(s)
                    }
                }
            }
            delay(if (s.mode == TriggerMode.AUTO) s.checkIntervalMs.coerceIn(500L, 60_000L) else 2000L)
        }
    }

    // ------------------------------------------------------------------ detection → trigger

    private suspend fun handleStats(stats: FrameStats) {
        val s = settingsStore.settings.value
        val result = detector.analyze(stats, s)
        _detection.value = result
        if (result.warmupFramesLeft > 0) return
        if (!_monitoring.value) return
        if (s.mode != TriggerMode.AUTO) return
        if (result.score >= s.threshold) {
            val now = System.currentTimeMillis()
            if (now - lastTriggerAtMs >= s.cooldownSec * 1000L) {
                lastTriggerAtMs = now
                log(
                    "🌌 오로라 감지! score ${"%.1f".format(result.score)} ≥ ${"%.0f".format(s.threshold)} " +
                        "(초록 ${"%.0f".format(result.greenScore)} + 광량 ${"%.0f".format(result.glowScore)} + 보라 ${"%.0f".format(result.violetScore)})",
                )
                triggerAll("자동 감지", result.score)
            }
        }
    }

    /** Fires every enabled target in parallel (phone JPEG, Canon 6D, Sony A7M4). */
    fun triggerAll(source: String, score: Float) {
        if (triggerInProgress) {
            log("이전 트리거가 아직 진행 중 — 건너뜀")
            return
        }
        triggerInProgress = true
        val s = settingsStore.settings.value
        scope.launch {
            try {
                val parts = mutableListOf<String>()
                if (s.targetPhone) {
                    phone.capturePhoto(s, source)
                    parts += "폰=촬영 요청"
                } else {
                    parts += "폰=대상 아님"
                }
                coroutineScope {
                    val canonDeferred = async { if (s.targetCanon) canon.fire(s, source) else null }
                    val sonyDeferred = async { if (s.targetSony) sony.shutter(s.sonyHoldMs, s.sonyHalfPress) else null }
                    val c = canonDeferred.await()
                    val so = sonyDeferred.await()
                    parts += when (c) {
                        true -> "6D=성공"
                        false -> "6D=실패"
                        null -> if (s.targetCanon) "6D=미연결" else "6D=대상 아님"
                    }
                    parts += when (so) {
                        true -> "A7M4=성공"
                        false -> "A7M4=실패"
                        null -> if (s.targetSony) "A7M4=미연결" else "A7M4=대상 아님"
                    }
                }
                val summary = parts.joinToString(", ")
                _lastTrigger.value = TriggerRecord(System.currentTimeMillis(), source, score, s.threshold, summary)
                _triggerCount.update { it + 1 }
                log("트리거 완료 ($source): $summary")
            } catch (t: Throwable) {
                log("트리거 오류: ${t.message}")
            } finally {
                triggerInProgress = false
            }
        }
    }

    // ------------------------------------------------------------------ manual actions

    fun testCanon() {
        scope.launch {
            log("Canon 6D 테스트 셔터…")
            val ok = canon.fire(settingsStore.settings.value, "테스트")
            log(
                when (ok) {
                    true -> "Canon 테스트 셔터 성공"
                    false -> "Canon 테스트 셔터 실패"
                    null -> "Canon 6D가 연결되어 있지 않습니다"
                },
            )
        }
    }

    fun testSony() {
        scope.launch {
            log("Sony A7M4 테스트 셔터…")
            val s = settingsStore.settings.value
            val ok = sony.shutter(s.sonyHoldMs, s.sonyHalfPress)
            log(
                when (ok) {
                    true -> "Sony 테스트 셔터 성공"
                    false -> "Sony 테스트 셔터 실패"
                    null -> "Sony A7M4가 연결되어 있지 않습니다"
                },
            )
        }
    }

    fun manualPhonePhoto() {
        val s = settingsStore.settings.value
        log("폰 수동 촬영…")
        phone.capturePhoto(s, "수동")
    }

    fun checkPhoneNow() {
        if (phone.state.value.status != LinkStatus.CONNECTED) {
            log("폰 카메라가 연결되어 있지 않습니다")
            return
        }
        phone.requestCheckFrame(settingsStore.settings.value)
    }

    fun resetBaseline() {
        detector.reset()
        _detection.value = null
        log("감지 기준선 초기화")
    }

    // ------------------------------------------------------------------ instant QR share

    /** Turns the local QR share server on/off (called only from the QR dialog toggle). */
    fun setQrShareEnabled(enabled: Boolean) {
        scope.launch(Dispatchers.IO) {
            if (!enabled) {
                qrShare.stop()
                log("QR 공유 서버 중지")
                return@launch
            }
            val st = qrShare.start()
            when {
                st.running && st.url != null -> log("📲 QR 공유 서버 켜짐: ${st.url}")
                st.running -> log("📲 QR 공유 서버 켜짐 (포트 ${st.port}) — Wi-Fi/핫스팟 IP를 찾지 못해 주소 없음")
                else -> log("QR 공유 서버 실패: ${st.error}")
            }
        }
    }
}
