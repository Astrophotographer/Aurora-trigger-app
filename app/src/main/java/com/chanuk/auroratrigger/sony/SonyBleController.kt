package com.chanuk.auroratrigger.sony

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.chanuk.auroratrigger.core.DeviceState
import com.chanuk.auroratrigger.core.LinkStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.UUID
import kotlin.coroutines.resume

data class BleDeviceItem(
    val name: String,
    val address: String,
    val bonded: Boolean,
    val rssi: Int? = null,
)

data class SonyRemoteStatus(
    val focus: Boolean? = null,
    val shutterActive: Boolean? = null,
    val recording: Boolean? = null,
) {
    fun label(): String = listOfNotNull(
        focus?.let { "포커스 ${if (it) "획득" else "대기"}" },
        shutterActive?.let { if (it) "셔터 작동 중" else "셔터 대기" },
        recording?.let { "녹화 ${if (it) "중" else "정지"}" },
    ).joinToString(" · ").ifEmpty { "상태 알림 대기" }
}

/**
 * Sony Alpha (A7M4 / ILCE-7M4) remote shutter over Bluetooth LE.
 *
 * Protocol (Sony "remote commander" GATT service used by the RMT-P1BT, verified against
 * Greg Leeds' reverse engineering, coral/freemote, Staacks/alpharemote and sarnau/sony_shutter):
 *   Service  8000ff00-ff00-ffff-ffff-ffffffffffff
 *   Char     ff01 (write)  — 2-byte button commands:
 *              01 07 = shutter half down (S1 press)
 *              01 06 = shutter half up   (S1 release)
 *              01 09 = shutter full down (S2 press)
 *              01 08 = shutter full up   (S2 release)
 *            Order: half down → (180 ms) → full down → hold ≥ 350 ms → full up → (50 ms) → half up
 *   Char     ff02 (notify) — 3-byte status: value[1] field (0x3F focus, 0xA0 shutter, 0xD5 rec),
 *              value[2] & 0x20 = flag set.
 *
 * Requirements on the camera: MENU → Network → Bluetooth → Bluetooth Function ON,
 * Bluetooth Rmt Ctrl ON, then Pairing — and the phone must be bonded as a remote.
 * The camera must not be connected to a phone-app Wi-Fi session (Creators' App).
 */
class SonyBleController(private val context: Context) {

    private val _state = MutableStateFlow(DeviceState())
    val state: StateFlow<DeviceState> = _state.asStateFlow()

    private val _devices = MutableStateFlow<List<BleDeviceItem>>(emptyList()) // scan results
    val devices: StateFlow<List<BleDeviceItem>> = _devices.asStateFlow()

    private val _bonded = MutableStateFlow<List<BleDeviceItem>>(emptyList())
    val bonded: StateFlow<List<BleDeviceItem>> = _bonded.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _remoteStatus = MutableStateFlow(SonyRemoteStatus())
    val remoteStatus: StateFlow<SonyRemoteStatus> = _remoteStatus.asStateFlow()

    var onLog: ((String) -> Unit)? = null

    private fun log(msg: String) {
        onLog?.invoke(msg)
    }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val adapter: BluetoothAdapter?
        get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private var gatt: BluetoothGatt? = null
    private var commandChar: BluetoothGattCharacteristic? = null
    private var statusChar: BluetoothGattCharacteristic? = null
    private var connectedAddress: String? = null
    private var connectedName: String = "Sony"
    private var ready = false
    private var autoReconnect = false
    private var reconnectAttempts = 0

    private var connectTimeout: Runnable? = null
    private var readyTimeout: Runnable? = null
    private var reconnectRunnable: Runnable? = null
    private var scanStopRunnable: Runnable? = null
    private var scanCallback: ScanCallback? = null

    private class WriteOp(val value: ByteArray, val onDone: ((Boolean) -> Unit)?)

    private val writeQueue = ArrayDeque<WriteOp>()
    private var writeInFlight: WriteOp? = null
    private var waitingCallback = false
    private var writeTimeout: Runnable? = null

    // ------------------------------------------------------------------ permissions

    private fun hasConnectPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun hasScanPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }

    // ------------------------------------------------------------------ scanning & bonding

    @SuppressLint("MissingPermission")
    fun refreshBonded() {
        val ad = adapter ?: return
        if (!hasConnectPermission()) {
            _bonded.value = emptyList()
            return
        }
        val list = try {
            ad.bondedDevices.map { dev ->
                val n = runCatching { dev.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "(이름 없음)"
                BleDeviceItem(n, dev.address, true)
            }
        } catch (t: Throwable) {
            emptyList()
        }
        _bonded.value = list.sortedBy { it.name }
    }

    @SuppressLint("MissingPermission")
    fun startScan(durationMs: Long = 12000L) {
        val ad = adapter ?: run { log("이 기기에 Bluetooth 어댑터가 없습니다"); return }
        if (!hasScanPermission()) {
            log("Bluetooth 스캔 권한이 없습니다 — 권한을 허용해 주세요")
            return
        }
        if (!ad.isEnabled) {
            log("Bluetooth가 꺼져 있습니다 — 설정에서 켜주세요")
            return
        }
        if (_scanning.value) return
        val scanner = ad.bluetoothLeScanner ?: run { log("BLE 스캐너를 사용할 수 없습니다"); return }
        refreshBonded()
        val found = LinkedHashMap<String, BleDeviceItem>()
        _devices.value = emptyList()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val recordName = result.scanRecord?.deviceName
                val name = recordName ?: runCatching { dev.name }.getOrNull()
                if (name.isNullOrBlank()) return
                val item = BleDeviceItem(
                    name = name,
                    address = dev.address,
                    bonded = _bonded.value.any { it.address == dev.address },
                    rssi = result.rssi,
                )
                main.post {
                    if (scanCallback !== this) return@post
                    val prev = found[dev.address]
                    if (prev == null || prev.rssi != item.rssi) {
                        found[dev.address] = item
                        _devices.value = found.values.sortedByDescending { it.rssi ?: -999 }
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                main.post {
                    _scanning.value = false
                    scanCallback = null
                    log("BLE 스캔 실패: 오류 코드 $errorCode")
                }
            }
        }
        scanCallback = cb
        _scanning.value = true
        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        } catch (t: Throwable) {
            _scanning.value = false
            scanCallback = null
            log("스캔 시작 실패: ${t.message}")
            return
        }
        log("Sony 카메라 스캔 중… (${durationMs / 1000}초)")
        scanStopRunnable?.let { main.removeCallbacks(it) }
        val stopper = Runnable { stopScan() }
        scanStopRunnable = stopper
        main.postDelayed(stopper, durationMs)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        val cb = scanCallback ?: return
        scanCallback = null
        scanStopRunnable?.let { main.removeCallbacks(it) }
        scanStopRunnable = null
        _scanning.value = false
        runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
        refreshBonded()
    }

    @SuppressLint("MissingPermission")
    fun bond(address: String): Boolean {
        val ad = adapter ?: return false
        if (!hasConnectPermission()) {
            log("Bluetooth 연결 권한이 없습니다")
            return false
        }
        val dev = runCatching { ad.getRemoteDevice(address) }.getOrNull() ?: return false
        val ok = runCatching {
            if (dev.bondState == BluetoothDevice.BOND_BONDED) true else dev.createBond()
        }.getOrDefault(false)
        log(if (ok) "페어링(본딩) 요청 — 카메라와 폰의 확인 창을 승인하세요" else "페어링 요청 실패")
        main.postDelayed({ refreshBonded() }, 1500L)
        return ok
    }

    // ------------------------------------------------------------------ connection

    @SuppressLint("MissingPermission")
    fun connect(address: String, name: String? = null) {
        val ad = adapter ?: run { log("이 기기에 Bluetooth 어댑터가 없습니다"); return }
        if (!hasConnectPermission()) {
            log("Bluetooth 연결 권한이 없습니다")
            return
        }
        if (!ad.isEnabled) {
            log("Bluetooth가 꺼져 있습니다 — 설정에서 켜주세요")
            return
        }
        val device = runCatching { ad.getRemoteDevice(address) }.getOrNull()
            ?: run { log("Bluetooth 기기를 찾을 수 없습니다: $address"); return }
        cancelTimers()
        failPendingWrites()
        closeGattInternal()
        connectedAddress = address
        connectedName = name?.takeIf { it.isNotBlank() }
            ?: runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: address
        autoReconnect = true
        reconnectAttempts = 0
        connectGattInternal(device)
    }

    @SuppressLint("MissingPermission")
    private fun connectGattInternal(device: BluetoothDevice) {
        ready = false
        commandChar = null
        statusChar = null
        _remoteStatus.value = SonyRemoteStatus()
        _state.value = DeviceState(LinkStatus.CONNECTING, "$connectedName 연결 중…")
        val g = try {
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (t: Throwable) {
            log("GATT 연결 호출 실패: ${t.message}")
            null
        }
        if (g == null) {
            _state.value = DeviceState(LinkStatus.ERROR, "GATT 연결 시작 실패")
            return
        }
        gatt = g
        connectTimeout?.let { main.removeCallbacks(it) }
        val r = Runnable {
            if (gatt === g && !ready && _state.value.status == LinkStatus.CONNECTING) {
                log("Sony BLE 연결 시간 초과")
                runCatching { g.disconnect() }
                closeGattInternal()
                if (autoReconnect) scheduleReconnect() else _state.value = DeviceState(LinkStatus.ERROR, "연결 시간 초과")
            }
        }
        connectTimeout = r
        main.postDelayed(r, 12000L)
    }

    fun disconnect() {
        autoReconnect = false
        cancelTimers()
        failPendingWrites()
        closeGattInternal()
        _state.value = DeviceState(LinkStatus.DISCONNECTED, "")
        log("Sony BLE 연결 해제")
    }

    private fun cancelTimers() {
        connectTimeout?.let { main.removeCallbacks(it) }
        connectTimeout = null
        readyTimeout?.let { main.removeCallbacks(it) }
        readyTimeout = null
        reconnectRunnable?.let { main.removeCallbacks(it) }
        reconnectRunnable = null
    }

    @SuppressLint("MissingPermission")
    private fun closeGattInternal() {
        ready = false
        commandChar = null
        statusChar = null
        val g = gatt
        gatt = null
        if (g != null) {
            runCatching { g.disconnect() }
            runCatching { g.close() }
        }
        writeTimeout?.let { main.removeCallbacks(it) }
        writeTimeout = null
        waitingCallback = false
        writeInFlight = null
    }

    private fun scheduleReconnect() {
        val address = connectedAddress ?: return
        if (reconnectAttempts >= 6) {
            _state.value = DeviceState(LinkStatus.ERROR, "재연결 실패 — 카메라 Bluetooth Rmt Ctrl/Pairing 확인")
            log("Sony BLE 재연결 실패 (6회)")
            return
        }
        reconnectAttempts++
        log("Sony BLE 재연결 시도 ${reconnectAttempts}/6 (3초 후)")
        val r = Runnable {
            reconnectRunnable = null
            if (autoReconnect && gatt == null && connectedAddress == address) {
                val ad = adapter ?: return@Runnable
                if (!hasConnectPermission() || !ad.isEnabled) return@Runnable
                val dev = runCatching { ad.getRemoteDevice(address) }.getOrNull() ?: return@Runnable
                connectGattInternal(dev)
            }
        }
        reconnectRunnable = r
        main.postDelayed(r, 3000L)
    }

    // ------------------------------------------------------------------ GATT callback

    @SuppressLint("MissingPermission")
    private val gattCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                if (g !== gatt) {
                    runCatching { g.close() }
                    return@post
                }
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        reconnectAttempts = 0
                        log("Sony BLE 링크 연결됨 (status=$status) — GATT 서비스 탐색")
                        _state.value = DeviceState(LinkStatus.CONNECTING, "GATT 서비스 탐색 중…")
                        val started = runCatching { g.discoverServices() }.getOrDefault(false)
                        if (!started) failAndClose("GATT 서비스 탐색 시작 실패 (status=$status)")
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        val wasReady = ready
                        val shouldReconnect = autoReconnect
                        log("Sony BLE 연결 해제 (status=$status)")
                        failPendingWrites()
                        closeGattInternal()
                        if (shouldReconnect) {
                            _state.value = DeviceState(LinkStatus.CONNECTING, "연결 끊김 — 재연결 시도 중…")
                            scheduleReconnect()
                        } else {
                            _state.value = DeviceState(
                                LinkStatus.DISCONNECTED,
                                if (wasReady) "연결 해제됨" else _state.value.detail,
                            )
                        }
                    }
                    else -> log("Sony BLE 상태 변경: state=$newState status=$status")
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post {
                if (g !== gatt) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    failAndClose("GATT 서비스 탐색 실패 (status=$status)")
                    return@post
                }
                setupRemoteService(g)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            main.post {
                if (g !== gatt) return@post
                if (descriptor.uuid == CCCD_UUID) {
                    if (status == BluetoothGatt.GATT_SUCCESS) log("Sony 상태 알림(ff02) 구독됨")
                    else log("Sony 상태 알림 구독 실패 (status=$status) — 명령은 계속 시도")
                    finishReady(g)
                }
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            main.post {
                if (g !== gatt) return@post
                if (characteristic.uuid == CHAR_COMMAND_UUID && waitingCallback) {
                    completeWrite(status == BluetoothGatt.GATT_SUCCESS)
                }
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            main.post {
                if (g === gatt && characteristic.uuid == CHAR_STATUS_UUID) handleStatusNotification(value)
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            main.post {
                if (g === gatt && characteristic.uuid == CHAR_STATUS_UUID) handleStatusNotification(value)
            }
        }
    }

    private fun failAndClose(reason: String) {
        log("Sony BLE 실패: $reason")
        val shouldReconnect = autoReconnect
        failPendingWrites()
        closeGattInternal()
        _state.value = DeviceState(LinkStatus.ERROR, reason)
        if (shouldReconnect && reconnectAttempts < 6) scheduleReconnect()
    }

    @SuppressLint("MissingPermission")
    private fun setupRemoteService(g: BluetoothGatt) {
        val service = g.getService(SERVICE_UUID)
        if (service == null) {
            failAndClose("Sony 원격 서비스(8000ff00) 없음 — 카메라 [Bluetooth Rmt Ctrl] ON 확인")
            return
        }
        val cmd = service.getCharacteristic(CHAR_COMMAND_UUID)
        val st = service.getCharacteristic(CHAR_STATUS_UUID)
        if (cmd == null) {
            failAndClose("명령 특성(ff01) 없음")
            return
        }
        commandChar = cmd
        statusChar = st
        val cccd = st?.getDescriptor(CCCD_UUID)
        if (st != null && cccd != null) {
            try {
                g.setCharacteristicNotification(st, true)
                val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(cccd)
                }
                if (started) {
                    readyTimeout?.let { main.removeCallbacks(it) }
                    val r = Runnable { if (gatt === g && !ready) finishReady(g) }
                    readyTimeout = r
                    main.postDelayed(r, 1500L)
                    return
                }
            } catch (t: Throwable) {
                log("Sony 알림 구독 예외: ${t.message}")
            }
        }
        finishReady(g)
    }

    private fun finishReady(g: BluetoothGatt) {
        if (g !== gatt || ready) return
        ready = true
        readyTimeout?.let { main.removeCallbacks(it) }
        readyTimeout = null
        connectTimeout?.let { main.removeCallbacks(it) }
        connectTimeout = null
        _state.value = DeviceState(LinkStatus.CONNECTED, "$connectedName 연결됨")
        log("Sony BLE 준비 완료: $connectedName")
    }

    // ------------------------------------------------------------------ write queue

    private suspend fun writeAwait(value: ByteArray): Boolean =
        suspendCancellableCoroutine { cont ->
            main.post {
                if (gatt == null || commandChar == null) {
                    if (cont.isActive) cont.resume(false)
                    return@post
                }
                writeQueue.addLast(WriteOp(value) { ok -> if (cont.isActive) cont.resume(ok) })
                pumpWrites()
            }
        }

    @SuppressLint("MissingPermission")
    private fun pumpWrites() {
        if (writeInFlight != null) return
        val g = gatt ?: return
        val ch = commandChar ?: return
        val op = writeQueue.removeFirstOrNull() ?: return
        writeInFlight = op
        val useDefault = (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
        waitingCallback = useDefault
        val writeType = if (useDefault) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        val started: Boolean = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(ch, op.value, writeType) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                ch.writeType = writeType
                @Suppress("DEPRECATION")
                ch.value = op.value
                @Suppress("DEPRECATION")
                g.writeCharacteristic(ch)
            }
        } catch (t: Throwable) {
            log("Sony BLE 쓰기 예외: ${t.message}")
            false
        }
        if (!started) {
            writeInFlight = null
            waitingCallback = false
            op.onDone?.invoke(false)
            log("Sony BLE 명령 전송 시작 실패")
            return
        }
        writeTimeout?.let { main.removeCallbacks(it) }
        val expected = useDefault
        val r = Runnable {
            if (writeInFlight === op) {
                // A write-without-response has no callback; a default write should get one within 1.2 s.
                if (expected) log("Sony BLE 쓰기 콜백 시간 초과")
                completeWrite(!expected)
            }
        }
        writeTimeout = r
        main.postDelayed(r, if (expected) 1200L else 60L)
    }

    private fun completeWrite(ok: Boolean) {
        val op = writeInFlight ?: return
        writeInFlight = null
        waitingCallback = false
        writeTimeout?.let { main.removeCallbacks(it) }
        writeTimeout = null
        op.onDone?.invoke(ok)
        pumpWrites()
    }

    private fun failPendingWrites() {
        val inflight = writeInFlight
        writeInFlight = null
        waitingCallback = false
        writeTimeout?.let { main.removeCallbacks(it) }
        writeTimeout = null
        inflight?.onDone?.invoke(false)
        while (writeQueue.isNotEmpty()) {
            writeQueue.removeFirst().onDone?.invoke(false)
        }
    }

    private fun handleStatusNotification(value: ByteArray) {
        if (value.size < 3) return
        val field = value[1].toInt() and 0xFF
        val flag = (value[2].toInt() and 0x20) != 0
        val cur = _remoteStatus.value
        _remoteStatus.value = when (field) {
            0x3F -> cur.copy(focus = flag)
            0xA0 -> cur.copy(shutterActive = flag)
            0xD5 -> cur.copy(recording = flag)
            else -> cur
        }
        when (field) {
            0x3F -> log("Sony 상태: 포커스 ${if (flag) "획득" else "해제"}")
            0xA0 -> if (flag) log("Sony 상태: 셔터 작동(촬영 중)")
            0xD5 -> log("Sony 상태: 녹화 ${if (flag) "시작" else "정지"}")
        }
    }

    // ------------------------------------------------------------------ shutter

    /**
     * One photo over BLE.
     * @return true = commands sent, false = failed, null = not connected (skipped)
     */
    suspend fun shutter(holdMs: Int, halfPress: Boolean): Boolean? {
        if (_state.value.status != LinkStatus.CONNECTED) {
            log("Sony A7M4 미연결 — 건너뜀")
            return null
        }
        val hold = holdMs.coerceAtLeast(350).toLong()
        var halfDown = false
        var fullDown = false
        var ok = false
        try {
            if (halfPress) {
                if (!writeAwait(CMD_HALF_DOWN)) {
                    log("Sony: 절반 누름 명령 실패")
                    return false
                }
                halfDown = true
                delay(180L)
            }
            if (!writeAwait(CMD_FULL_DOWN)) {
                log("Sony: 완전 누름 명령 실패")
                return false
            }
            fullDown = true
            delay(hold)
            if (!writeAwait(CMD_FULL_UP)) {
                log("Sony: 완전 해제 명령 실패")
                return false
            }
            fullDown = false
            if (halfDown) {
                delay(50L)
                writeAwait(CMD_HALF_UP)
                halfDown = false
            }
            ok = true
            log("Sony A7M4 셔터 완료 (half=$halfPress, hold=${hold}ms)")
            return true
        } catch (t: Throwable) {
            log("Sony 셔터 오류: ${t.message}")
            return false
        } finally {
            // Never leave the shutter button stuck down: release in best-effort order.
            if (!ok) {
                if (fullDown) writeAwait(CMD_FULL_UP)
                if (halfDown) writeAwait(CMD_HALF_UP)
            }
        }
    }

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("8000ff00-ff00-ffff-ffff-ffffffffffff")
        val CHAR_COMMAND_UUID: UUID = UUID.fromString("0000ff01-0000-1000-8000-00805f9b34fb")
        val CHAR_STATUS_UUID: UUID = UUID.fromString("0000ff02-0000-1000-8000-00805f9b34fb")
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        val CMD_HALF_DOWN: ByteArray = byteArrayOf(0x01, 0x07)
        val CMD_HALF_UP: ByteArray = byteArrayOf(0x01, 0x06)
        val CMD_FULL_DOWN: ByteArray = byteArrayOf(0x01, 0x09)
        val CMD_FULL_UP: ByteArray = byteArrayOf(0x01, 0x08)
    }
}
