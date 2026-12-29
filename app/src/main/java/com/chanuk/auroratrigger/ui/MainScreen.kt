package com.chanuk.auroratrigger.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chanuk.auroratrigger.core.AppSettings
import com.chanuk.auroratrigger.core.AuroraController
import com.chanuk.auroratrigger.core.BatteryInfo
import com.chanuk.auroratrigger.core.DeviceState
import com.chanuk.auroratrigger.core.LinkStatus
import com.chanuk.auroratrigger.core.TriggerMode
import com.chanuk.auroratrigger.share.QrGenerator
import com.chanuk.auroratrigger.share.ShareServerState
import com.chanuk.auroratrigger.sony.BleDeviceItem
import com.chanuk.auroratrigger.sony.SonyRemoteStatus
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun formatTime(ms: Long): String =
    DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))

private fun hasBluetoothPermissions(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

private fun hasAnyMissingPermission(context: Context): Boolean {
    val list = mutableListOf(Manifest.permission.CAMERA)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) list += Manifest.permission.POST_NOTIFICATIONS
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        list += Manifest.permission.BLUETOOTH_SCAN
        list += Manifest.permission.BLUETOOTH_CONNECT
    } else {
        list += Manifest.permission.ACCESS_FINE_LOCATION
        list += Manifest.permission.ACCESS_COARSE_LOCATION
    }
    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) list += Manifest.permission.WRITE_EXTERNAL_STORAGE
    return list.any { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
}

@Composable
fun MainScreen(
    controller: AuroraController,
    permissionsVersion: Int,
    onRequestPermissions: () -> Unit,
    onConnectCanon: () -> Unit,
    onDisconnectCanon: () -> Unit,
) {
    val context = LocalContext.current
    val settings by controller.settingsStore.settings.collectAsStateWithLifecycle()
    val monitoring by controller.monitoring.collectAsStateWithLifecycle()
    val detection by controller.detection.collectAsStateWithLifecycle()
    val phoneState by controller.phone.state.collectAsStateWithLifecycle()
    val canonState by controller.canon.state.collectAsStateWithLifecycle()
    val sonyState by controller.sony.state.collectAsStateWithLifecycle()
    val lastTrigger by controller.lastTrigger.collectAsStateWithLifecycle()
    val triggerCount by controller.triggerCount.collectAsStateWithLifecycle()
    val logs by controller.logs.collectAsStateWithLifecycle()
    val battery by controller.battery.collectAsStateWithLifecycle()
    val sonyDevices by controller.sony.devices.collectAsStateWithLifecycle()
    val sonyBonded by controller.sony.bonded.collectAsStateWithLifecycle()
    val sonyScanning by controller.sony.scanning.collectAsStateWithLifecycle()
    val sonyStatus by controller.sony.remoteStatus.collectAsStateWithLifecycle()
    val shareState by controller.qrShare.state.collectAsStateWithLifecycle()

    var overlay by remember { mutableStateOf(false) }
    var showQrShare by remember { mutableStateOf(false) }
    var lastInteraction by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val cameraGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val btGranted = hasBluetoothPermissions(context)
    val anyMissing = hasAnyMissingPermission(context)

    LaunchedEffect(permissionsVersion) {
        controller.sony.refreshBonded()
    }

    // OLED pure-black power-save: after 15 s without touch while enabled.
    LaunchedEffect(settings.oledPowerSave, overlay) {
        if (!settings.oledPowerSave || overlay) return@LaunchedEffect
        while (true) {
            delay(1000L)
            if (System.currentTimeMillis() - lastInteraction > 15_000L) {
                overlay = true
                break
            }
        }
    }
    LaunchedEffect(settings.oledPowerSave) {
        if (!settings.oledPowerSave) overlay = false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        lastInteraction = System.currentTimeMillis()
                    }
                }
            },
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                HeaderCard(
                    monitoring = monitoring,
                    battery = battery,
                    settings = settings,
                    anyMissingPermission = anyMissing,
                    shareRunning = shareState.running,
                    onOpenShare = { showQrShare = true },
                    onToggleMonitoring = {
                        if (monitoring) {
                            controller.stopMonitoring(context)
                        } else if (!cameraGranted) {
                            controller.log("폰 카메라 권한이 필요합니다 — 권한을 허용해 주세요")
                            onRequestPermissions()
                        } else {
                            controller.startMonitoring(context)
                        }
                    },
                    onTriggerNow = { controller.triggerAll("수동", detection?.score ?: 0f) },
                    onRequestPermissions = onRequestPermissions,
                    onSetMode = { mode -> controller.settingsStore.update { it.copy(mode = mode) } },
                )
            }
            item {
                DetectionCard(
                    detection = detection,
                    settings = settings,
                    monitoring = monitoring,
                    triggerCount = triggerCount,
                    lastTriggerText = lastTrigger?.let {
                        "마지막 트리거 ${formatTime(it.timeMs)} · ${it.source} · score ${"%.1f".format(it.score)} → ${it.summary}"
                    },
                    onResetBaseline = { controller.resetBaseline() },
                )
            }
            item {
                PhoneCard(
                    state = phoneState,
                    cameraGranted = cameraGranted,
                    onRequestPermissions = onRequestPermissions,
                    onConnect = { controller.phone.connect() },
                    onDisconnect = { controller.phone.disconnect() },
                    onCheckNow = { controller.checkPhoneNow() },
                    onManualPhoto = { controller.manualPhonePhoto() },
                )
            }
            item {
                CanonCard(
                    state = canonState,
                    onConnect = onConnectCanon,
                    onDisconnect = onDisconnectCanon,
                    onTestShutter = { controller.testCanon() },
                )
            }
            item {
                SonyCard(
                    state = sonyState,
                    remoteStatus = sonyStatus,
                    bonded = sonyBonded,
                    scanResults = sonyDevices,
                    scanning = sonyScanning,
                    btGranted = btGranted,
                    onRequestPermissions = onRequestPermissions,
                    onRefresh = { controller.sony.refreshBonded() },
                    onScan = { controller.sony.startScan() },
                    onConnectDevice = { item -> controller.sony.connect(item.address, item.name) },
                    onBond = { item -> controller.sony.bond(item.address) },
                    onDisconnect = { controller.sony.disconnect() },
                    onTestShutter = { controller.testSony() },
                )
            }
            item {
                SettingsCard(
                    settings = settings,
                    controller = controller,
                    onEnterOverlay = {
                        overlay = true
                        lastInteraction = System.currentTimeMillis()
                    },
                )
            }
            item {
                LogCard(
                    logs = logs,
                    onClear = { controller.clearLogs() },
                )
            }
            item {
                Text(
                    text = "하드웨어 검증 상태: 이 APK는 컴파일·정적 검증만 마쳤고 실제 Galaxy S24+ · EOS 6D · A7M4에서는 아직 테스트하지 않았습니다. 연결 후 '테스트 셔터'로 각각 확인하세요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }

        if (overlay) {
            OledOverlay(
                score = detection?.score,
                threshold = settings.threshold,
                battery = battery,
                monitoring = monitoring,
                onWake = {
                    overlay = false
                    lastInteraction = System.currentTimeMillis()
                },
            )
        }

        if (showQrShare) {
            QrShareDialog(
                controller = controller,
                shareState = shareState,
                onDismiss = { showQrShare = false },
            )
        }
    }
}

// ---------------------------------------------------------------------- header

@Composable
private fun HeaderCard(
    monitoring: Boolean,
    battery: BatteryInfo?,
    settings: AppSettings,
    anyMissingPermission: Boolean,
    shareRunning: Boolean,
    onToggleMonitoring: () -> Unit,
    onTriggerNow: () -> Unit,
    onRequestPermissions: () -> Unit,
    onSetMode: (TriggerMode) -> Unit,
    onOpenShare: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "🌌 Aurora Trigger",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (battery != null) {
                    val batText = buildString {
                        if (battery.percent >= 0) append("🔋${battery.percent}%")
                        if (!battery.tempC.isNaN()) append("  ${"%.1f".format(battery.tempC)}°C")
                    }
                    Text(batText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(6.dp))
                QrPillButton(active = shareRunning, onClick = onOpenShare)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (settings.mode == TriggerMode.AUTO) {
                    Button(onClick = { onSetMode(TriggerMode.AUTO) }, modifier = Modifier.weight(1f)) { Text("오로라 자동 감지") }
                    OutlinedButton(onClick = { onSetMode(TriggerMode.INTERVAL) }, modifier = Modifier.weight(1f)) { Text("정기 간격 촬영") }
                } else {
                    OutlinedButton(onClick = { onSetMode(TriggerMode.AUTO) }, modifier = Modifier.weight(1f)) { Text("오로라 자동 감지") }
                    Button(onClick = { onSetMode(TriggerMode.INTERVAL) }, modifier = Modifier.weight(1f)) { Text("정기 간격 촬영") }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onToggleMonitoring, modifier = Modifier.weight(1f)) {
                    Text(if (monitoring) "■ 모니터링 중지" else "▶ 모니터링 시작")
                }
                OutlinedButton(onClick = onTriggerNow) { Text("지금 트리거") }
            }
            if (anyMissingPermission) {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = onRequestPermissions, modifier = Modifier.fillMaxWidth()) {
                    Text("앱 권한 요청 (카메라 · 알림 · Bluetooth)")
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- detection

@Composable
private fun DetectionCard(
    detection: com.chanuk.auroratrigger.core.DetectionResult?,
    settings: AppSettings,
    monitoring: Boolean,
    triggerCount: Int,
    lastTriggerText: String?,
    onResetBaseline: () -> Unit,
) {
    val d = detection
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("실시간 감지", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text("트리거 ${triggerCount}회", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(4.dp))
            val statusText = when {
                d == null -> if (monitoring) "첫 프레임 대기 중…" else "측정 대기 — 모니터링을 시작하세요"
                d.warmupFramesLeft > 0 -> "기준선 학습 중 (${d.warmupFramesLeft}프레임 남음)"
                d.isAurora -> "🌌 오로라 임계 초과!"
                else -> "대기 중 — 임계값 아래"
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodyMedium,
                color = if (d?.isAurora == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))

            val score = d?.score ?: 0f
            val progress = (score / 100f).coerceIn(0f, 1f)
            val thresholdProgress = (settings.threshold / 100f).coerceIn(0f, 1f)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = if (d != null) "%.1f".format(score) else "--",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = if (d?.isAurora == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "/ 100   기준 ${settings.threshold.toInt()}   민감도 ×${"%.1f".format(settings.sensitivity)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(8.dp),
                color = if (d?.isAurora == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
            Text(
                text = "기준선 = 막대 ${(thresholdProgress * 100).toInt()}% 지점 · 초록 ${"%.0f".format(d?.greenScore ?: 0f)} + 광량 ${"%.0f".format(d?.glowScore ?: 0f)} + 보라 ${"%.0f".format(d?.violetScore ?: 0f)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )

            Spacer(Modifier.height(8.dp))
            if (d != null) {
                val st = d.stats
                Row(Modifier.fillMaxWidth()) {
                    MetricCell("밝기 (평균 Y)", "%.1f".format(st.meanY), Modifier.weight(1f))
                    MetricCell("95% 밝기", "%.0f".format(st.p95Y), Modifier.weight(1f))
                    MetricCell("밝은 픽셀", "%.1f%%".format(st.brightFraction * 100f), Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth()) {
                    MetricCell("초록 지수", "%+.3f".format(st.greenIndex), Modifier.weight(1f))
                    MetricCell("초록 비율", "%.1f%%".format(st.greenRatio * 100f), Modifier.weight(1f))
                    MetricCell("보라 지수", "%+.3f".format(st.violetIndex), Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth()) {
                    MetricCell("기준선 밝기", "%.1f".format(d.baselineY), Modifier.weight(1f))
                    MetricCell("기준선 대비 광량", "%+.3f".format(d.glowExcess), Modifier.weight(1f))
                    MetricCell("기준선 초록지수", "%+.3f".format(d.baselineGreenIndex), Modifier.weight(1f))
                }
                Text(
                    text = "ROI: 상단 ${settings.roiTopPct}% ~ 하단 ${settings.roiBottomPct}% · ${st.width}×${st.height}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = lastTriggerText ?: "아직 트리거 없음",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onResetBaseline) { Text("기준선 초기화") }
            }
        }
    }
}

@Composable
private fun MetricCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

// ---------------------------------------------------------------------- device cards

@Composable
private fun DeviceCard(
    title: String,
    state: DeviceState,
    children: @Composable ColumnScope.() -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                StatusPill(state.status)
            }
            if (state.detail.isNotBlank()) {
                Text(
                    text = state.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            children()
        }
    }
}

@Composable
private fun StatusPill(status: LinkStatus) {
    val (label, color) = when (status) {
        LinkStatus.CONNECTED -> "연결됨" to Color(0xFF39FF9A)
        LinkStatus.CONNECTING -> "연결 중" to Color(0xFFFFD54F)
        LinkStatus.ERROR -> "오류" to Color(0xFFFF6E6E)
        LinkStatus.DISCONNECTED -> "미연결" to Color(0xFF8A96A3)
    }
    Surface(color = color.copy(alpha = 0.15f), shape = RoundedCornerShape(50)) {
        Text(
            text = label,
            color = color,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun PhoneCard(
    state: DeviceState,
    cameraGranted: Boolean,
    onRequestPermissions: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onCheckNow: () -> Unit,
    onManualPhoto: () -> Unit,
) {
    DeviceCard(title = "Galaxy S24+ (폰 카메라 · Camera2)", state = state) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            if (state.status == LinkStatus.CONNECTED) {
                OutlinedButton(onClick = onDisconnect) { Text("해제") }
                OutlinedButton(onClick = onCheckNow) { Text("지금 체크") }
                Button(onClick = onManualPhoto) { Text("수동 촬영") }
            } else {
                Button(
                    onClick = { if (!cameraGranted) onRequestPermissions() else onConnect() },
                    enabled = state.status != LinkStatus.CONNECTING,
                ) {
                    Text(if (state.status == LinkStatus.CONNECTING) "여는 중…" else "폰 카메라 연결")
                }
            }
        }
        Text(
            text = "감지 프레임(YUV)은 설정 주기마다 1장씩 촬영해 분석하고, 트리거 시 최대 해상도 JPEG를 Pictures/AuroraTrigger 에 저장합니다.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun CanonCard(
    state: DeviceState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onTestShutter: () -> Unit,
) {
    DeviceCard(title = "Canon EOS 6D (USB Host · PTP)", state = state) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            if (state.status == LinkStatus.CONNECTED) {
                OutlinedButton(onClick = onDisconnect) { Text("해제") }
                Button(onClick = onTestShutter) { Text("테스트 셔터") }
            } else {
                Button(onClick = onConnect, enabled = state.status != LinkStatus.CONNECTING) {
                    Text(if (state.status == LinkStatus.CONNECTING) "연결 중…" else "6D USB 연결")
                }
            }
        }
        Text(
            text = "카메라 설정: Wi-Fi OFF · Auto Power Off 사용 안 함 · 모드 M(또는 B) · 데이터 지원 Mini-B↔USB-C 케이블.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun SonyCard(
    state: DeviceState,
    remoteStatus: SonyRemoteStatus,
    bonded: List<BleDeviceItem>,
    scanResults: List<BleDeviceItem>,
    scanning: Boolean,
    btGranted: Boolean,
    onRequestPermissions: () -> Unit,
    onRefresh: () -> Unit,
    onScan: () -> Unit,
    onConnectDevice: (BleDeviceItem) -> Unit,
    onBond: (BleDeviceItem) -> Unit,
    onDisconnect: () -> Unit,
    onTestShutter: () -> Unit,
) {
    DeviceCard(title = "Sony A7M4 / ILCE-7M4 (Bluetooth LE)", state = state) {
        if (state.status == LinkStatus.CONNECTED) {
            Text(
                text = "Sony 상태: ${remoteStatus.label()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            if (state.status == LinkStatus.CONNECTED) {
                OutlinedButton(onClick = onDisconnect) { Text("해제") }
                Button(onClick = onTestShutter) { Text("테스트 셔터") }
            } else {
                OutlinedButton(onClick = { if (!btGranted) onRequestPermissions() else onRefresh() }) { Text("페어링 목록 새로고침") }
                OutlinedButton(
                    onClick = { if (!btGranted) onRequestPermissions() else onScan() },
                    enabled = !scanning,
                ) {
                    Text(if (scanning) "스캔 중…" else "카메라 스캔")
                }
            }
        }

        val devices = remember(bonded, scanResults) { (bonded + scanResults).distinctBy { it.address } }
        if (state.status != LinkStatus.CONNECTED && devices.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            devices.forEach { item ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, style = MaterialTheme.typography.bodyMedium)
                        val sub = buildString {
                            append(item.address)
                            if (item.bonded) append(" · 페어링됨") else item.rssi?.let { append(" · RSSI $it") }
                        }
                        Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (item.bonded) {
                        Button(
                            onClick = { if (!btGranted) onRequestPermissions() else onConnectDevice(item) },
                            enabled = state.status != LinkStatus.CONNECTING,
                        ) { Text("연결") }
                    } else {
                        OutlinedButton(onClick = { if (!btGranted) onRequestPermissions() else onBond(item) }) { Text("페어링") }
                    }
                }
            }
        }
        Text(
            text = "카메라 설정: MENU → Network → Bluetooth → Bluetooth Function ON → Bluetooth Rmt Ctrl ON → Pairing. 폰이 원격 리모컨으로 페어링되어 있어야 하며, Creators' App 스마트폰 연결은 꺼두세요.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

// ---------------------------------------------------------------------- settings

@Composable
private fun SettingsCard(
    settings: AppSettings,
    controller: AuroraController,
    onEnterOverlay: () -> Unit,
) {
    val store = controller.settingsStore
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp)) {
            Text("설정", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))

            // ---- Detection ----
            SectionTitle("감지 로직")
            LabeledSlider(
                label = "오로라 임계값 (score ≥)",
                valueText = settings.threshold.toInt().toString(),
                value = settings.threshold,
                range = 10f..90f,
                onValueChange = { v -> store.update { it.copy(threshold = v.coerceIn(10f, 90f)) } },
            )
            LabeledSlider(
                label = "민감도 (score 배율)",
                valueText = "×${"%.1f".format(settings.sensitivity)}",
                value = settings.sensitivity,
                range = 0.5f..3.0f,
                onValueChange = { v -> store.update { it.copy(sensitivity = v.coerceIn(0.5f, 3.0f)) } },
            )
            LabeledSlider(
                label = "감지 주기",
                valueText = "${"%.1f".format(settings.checkIntervalMs / 1000f)}초",
                value = settings.checkIntervalMs / 1000f,
                range = 1f..30f,
                onValueChange = { v -> store.update { it.copy(checkIntervalMs = (v * 1000f).toLong().coerceIn(1000L, 30_000L)) } },
            )
            LabeledSlider(
                label = "트리거 쿨다운",
                valueText = "${settings.cooldownSec}초",
                value = settings.cooldownSec.toFloat(),
                range = 5f..300f,
                onValueChange = { v -> store.update { it.copy(cooldownSec = v.toInt().coerceIn(5, 300)) } },
            )
            LabeledSlider(
                label = "하늘 ROI 상단 (%)",
                valueText = "${settings.roiTopPct}%",
                value = settings.roiTopPct.toFloat(),
                range = 0f..90f,
                onValueChange = { v ->
                    val top = v.toInt().coerceIn(0, 90)
                    store.update { it.copy(roiTopPct = top, roiBottomPct = maxOf(it.roiBottomPct, top + 5).coerceAtMost(100)) }
                },
            )
            LabeledSlider(
                label = "하늘 ROI 하단 (%)",
                valueText = "${settings.roiBottomPct}%",
                value = settings.roiBottomPct.toFloat(),
                range = 10f..100f,
                onValueChange = { v ->
                    val bottom = v.toInt().coerceIn(10, 100)
                    store.update { it.copy(roiBottomPct = bottom, roiTopPct = minOf(it.roiTopPct, bottom - 5).coerceAtLeast(0)) }
                },
            )
            SwitchRow(
                label = "보라/마젠타 가중치 사용",
                description = "보라·적색 계열 오로라(N2+ / 630nm) 기여분을 score에 더합니다",
                checked = settings.useViolet,
                onChange = { v -> store.update { it.copy(useViolet = v) } },
            )
            LabeledSlider(
                label = "하늘 기준선 적응 속도 (프레임당)",
                valueText = "%.2f".format(settings.baselineAlpha),
                value = settings.baselineAlpha,
                range = 0.01f..0.20f,
                onValueChange = { v -> store.update { it.copy(baselineAlpha = v.coerceIn(0.01f, 0.20f)) } },
            )

            SectionDivider()

            // ---- Trigger targets ----
            SectionTitle("트리거 대상")
            CheckRow("폰 (Galaxy S24+) — JPEG 저장", settings.targetPhone) { v -> store.update { it.copy(targetPhone = v) } }
            CheckRow("Canon EOS 6D — USB PTP 셔터", settings.targetCanon) { v -> store.update { it.copy(targetCanon = v) } }
            CheckRow("Sony A7M4 — BLE 셔터", settings.targetSony) { v -> store.update { it.copy(targetSony = v) } }
            if (settings.mode == TriggerMode.INTERVAL) {
                LabeledSlider(
                    label = "정기 촬영 간격",
                    valueText = "${settings.intervalMinutes}분",
                    value = settings.intervalMinutes.toFloat(),
                    range = 1f..60f,
                    onValueChange = { v -> store.update { it.copy(intervalMinutes = v.toInt().coerceIn(1, 60)) } },
                )
            }

            SectionDivider()

            // ---- Phone exposure ----
            SectionTitle("폰 카메라 노출")
            SwitchRow(
                label = "수동 노출 사용 (ISO / 셔터)",
                description = "기기가 MANUAL_SENSOR를 지원할 때만 적용, 미지원이면 자동 노출",
                checked = settings.phoneManualExposure,
                onChange = { v -> store.update { it.copy(phoneManualExposure = v) } },
            )
            LabeledSlider(
                label = "감지 프레임 노출",
                valueText = "${settings.phoneDetectExposureMs} ms",
                value = settings.phoneDetectExposureMs.toFloat(),
                range = 50f..3000f,
                onValueChange = { v -> store.update { it.copy(phoneDetectExposureMs = (v.toInt() / 50 * 50).coerceIn(50, 3000)) } },
            )
            LabeledSlider(
                label = "감지 프레임 ISO",
                valueText = settings.phoneDetectIso.toString(),
                value = settings.phoneDetectIso.toFloat(),
                range = 100f..6400f,
                onValueChange = { v -> store.update { it.copy(phoneDetectIso = (v.toInt() / 100 * 100).coerceIn(100, 6400)) } },
            )
            LabeledSlider(
                label = "저장 사진 노출",
                valueText = "${settings.phonePhotoExposureMs} ms",
                value = settings.phonePhotoExposureMs.toFloat(),
                range = 100f..8000f,
                onValueChange = { v -> store.update { it.copy(phonePhotoExposureMs = (v.toInt() / 100 * 100).coerceIn(100, 8000)) } },
            )
            LabeledSlider(
                label = "저장 사진 ISO",
                valueText = settings.phonePhotoIso.toString(),
                value = settings.phonePhotoIso.toFloat(),
                range = 100f..6400f,
                onValueChange = { v -> store.update { it.copy(phonePhotoIso = (v.toInt() / 100 * 100).coerceIn(100, 6400)) } },
            )

            SectionDivider()

            // ---- Canon ----
            SectionTitle("Canon EOS 6D")
            SwitchRow(
                label = "AF 사용 (절반 누름에서 초점)",
                description = "오로라 촬영에서는 끄기(MF, 두 번째 인자 1)를 권장합니다",
                checked = settings.canonAf,
                onChange = { v -> store.update { it.copy(canonAf = v) } },
            )
            LabeledSlider(
                label = "벌브(B) 홀드 시간",
                valueText = if (settings.canonBulbHoldMs == 0) "0 ms (일반 릴리즈)" else "${settings.canonBulbHoldMs} ms",
                value = settings.canonBulbHoldMs.toFloat(),
                range = 0f..30_000f,
                onValueChange = { v -> store.update { it.copy(canonBulbHoldMs = (v.toInt() / 500 * 500).coerceIn(0, 30_000)) } },
            )
            Text(
                text = "0이면 libgphoto2와 같이 완전 누름 직후 완전 해제합니다. B 모드에서만 홀드 시간을 쓰세요.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SectionDivider()

            // ---- Sony ----
            SectionTitle("Sony A7M4")
            SwitchRow(
                label = "절반 누름(포커스) 단계 포함",
                description = "01 07 → 01 09 → 01 08 → 01 06 순서. 끄면 완전 누름/해제만 보냅니다",
                checked = settings.sonyHalfPress,
                onChange = { v -> store.update { it.copy(sonyHalfPress = v) } },
            )
            LabeledSlider(
                label = "셔터 완전 누름 유지 시간",
                valueText = "${settings.sonyHoldMs.coerceAtLeast(350)} ms",
                value = settings.sonyHoldMs.toFloat(),
                range = 350f..2000f,
                onValueChange = { v -> store.update { it.copy(sonyHoldMs = v.toInt().coerceIn(350, 2000)) } },
            )

            SectionDivider()

            // ---- Power ----
            SectionTitle("전원 절약 (영하의 옐로나이프)")
            SwitchRow(
                label = "OLED 순수 검정 절전 모드",
                description = "15초 무입력 시 화면을 순수 검정(#000000)으로 덮습니다. 탭하면 복귀. OLED 픽셀이 꺼져 배터리·발열을 줄입니다",
                checked = settings.oledPowerSave,
                onChange = { v -> store.update { it.copy(oledPowerSave = v) } },
            )
            if (settings.oledPowerSave) {
                OutlinedButton(onClick = onEnterOverlay, modifier = Modifier.fillMaxWidth()) { Text("지금 화면 덮기") }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { store.reset() }) { Text("설정 초기화") }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
    )
}

@Composable
private fun SectionDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
        modifier = Modifier.padding(vertical = 10.dp),
    )
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    steps: Int = 0,
) {
    Column(Modifier.padding(vertical = 1.dp)) {
        Row {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(valueText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
        )
    }
}

@Composable
private fun SwitchRow(
    label: String,
    description: String? = null,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (description != null) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) },
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

// ---------------------------------------------------------------------- log

@Composable
private fun LogCard(logs: List<String>, onClear: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("로그", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onClear) { Text("지우기") }
            }
            val shown = logs.takeLast(16).reversed()
            if (shown.isEmpty()) {
                Text("로그 없음", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            shown.forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 15.sp),
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 1.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------- OLED overlay

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OledOverlay(
    score: Float?,
    threshold: Float,
    battery: BatteryInfo?,
    monitoring: Boolean,
    onWake: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .combinedClickable(onClick = onWake, onLongClick = onWake),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = buildString {
                    append(if (monitoring) "모니터링 중" else "대기")
                    if (score != null) append(" · score ${"%.0f".format(score)}/${"%.0f".format(threshold)}")
                    battery?.let { b ->
                        if (b.percent >= 0) append(" · 배터리 ${b.percent}%")
                        if (!b.tempC.isNaN()) append(" ${"%.1f".format(b.tempC)}°C")
                    }
                },
                color = Color(0xFF330000), // extremely dim red — almost all OLED pixels are off
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = "탭하면 화면 복귀",
                color = Color(0xFF220000),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

// ---------------------------------------------------------------------- QR instant share

@Composable
private fun QrPillButton(active: Boolean, onClick: () -> Unit) {
    val accent = Color(0xFF39FF9A)
    val bg = if (active) accent.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    val fg = if (active) accent else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        color = bg,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, if (active) accent.copy(alpha = 0.75f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        ) {
            if (active) {
                Box(Modifier.size(6.dp).background(accent, RoundedCornerShape(50)))
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = "QR",
                color = fg,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun ShareTabButton(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.20f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    val fg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(color = bg, shape = RoundedCornerShape(50), modifier = modifier.clickable(onClick = onClick)) {
        Text(
            text = label,
            color = fg,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun QrImageBox(url: String, contentDescription: String) {
    val qr = remember(url) { QrGenerator.generate(url, 640) }
    if (qr != null) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Surface(color = Color.White, shape = RoundedCornerShape(12.dp)) {
                Image(
                    bitmap = qr.asImageBitmap(),
                    contentDescription = contentDescription,
                    modifier = Modifier.padding(8.dp).size(200.dp),
                )
            }
        }
    }
}

@Composable
private fun QrShareDialog(
    controller: AuroraController,
    shareState: ShareServerState,
    onDismiss: () -> Unit,
) {
    val settings by controller.settingsStore.settings.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf<String?>(null) }
    val useExternal = settings.shareUseExternal
    val externalUrl = settings.shareExternalUrl.trim()
    val localUrl = shareState.url

    // While the dialog is open and the server is on, keep the IP / latest-shot info fresh.
    LaunchedEffect(shareState.running) {
        if (!shareState.running) return@LaunchedEffect
        while (true) {
            controller.qrShare.refreshStatus()
            delay(2000L)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("📲 QR 즉시 공유", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    ShareTabButton("내 폰 즉시 공유", selected = !useExternal, modifier = Modifier.weight(1f)) {
                        controller.settingsStore.update { it.copy(shareUseExternal = false) }
                    }
                    ShareTabButton("외부 링크 QR", selected = useExternal, modifier = Modifier.weight(1f)) {
                        controller.settingsStore.update { it.copy(shareUseExternal = true) }
                    }
                }

                if (!useExternal) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { controller.setQrShareEnabled(!shareState.running) },
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("로컬 QR 공유 서버", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                text = if (shareState.running) "켜짐 · 포트 ${shareState.port}" else "꺼짐 (배터리 사용 없음)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = shareState.running, onCheckedChange = { controller.setQrShareEnabled(it) })
                    }

                    if (shareState.error != null) {
                        Text(
                            text = "⚠ ${shareState.error}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFF6E6E),
                        )
                    }

                    if (shareState.running) {
                        if (localUrl == null) {
                            Text(
                                text = "⚠ Wi-Fi 또는 폰 핫스팟에 연결되면 주소가 나타납니다 (현재 IP를 찾지 못했어요).",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFFD54F),
                            )
                        } else {
                            QrImageBox(url = localUrl, contentDescription = "로컬 QR 공유 주소 QR 코드")
                            Text(
                                text = localUrl,
                                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    clipboard.setText(AnnotatedString(localUrl))
                                    copied = localUrl
                                },
                            )
                            Text(
                                text = if (copied == localUrl) "✓ 주소를 복사했습니다" else "주소를 탭하면 복사됩니다",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = shareState.latestName?.let { "최신 사진: $it" } ?: "아직 저장된 사진이 없습니다",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        text = "같은 Wi-Fi 또는 내 폰 핫스팟에 연결 후 스캔하면 원본 JPG 바로 저장!",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    OutlinedTextField(
                        value = settings.shareExternalUrl,
                        onValueChange = { v -> controller.settingsStore.update { it.copy(shareExternalUrl = v.take(500)) } },
                        label = { Text("외부 링크 (Google Drive 폴더 등)") },
                        placeholder = { Text("https://drive.google.com/…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val valid = externalUrl.startsWith("http://", ignoreCase = true) ||
                        externalUrl.startsWith("https://", ignoreCase = true)
                    if (valid) {
                        QrImageBox(url = externalUrl, contentDescription = "외부 링크 QR 코드")
                        Text(
                            text = "스캔하면 이 링크로 바로 이동합니다.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (externalUrl.isNotEmpty()) {
                        Text(
                            text = "http:// 또는 https:// 로 시작하는 주소를 붙여넣어 주세요.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFFD54F),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}
