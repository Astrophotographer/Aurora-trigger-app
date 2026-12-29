package com.chanuk.auroratrigger.canon

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.chanuk.auroratrigger.core.AppSettings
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Canon EOS 6D controller over USB Host (PTP).
 *
 * Connection sequence (libgphoto2 camera_init / ShutterCtrl USB start):
 *   drain pending bulk-in → OpenSession(session 1, tid 0, retries) → GetDeviceInfo →
 *   EOS SetRemoteMode(1) → EOS SetEventMode(1) → first EOS GetEvent.
 *
 * Shutter (libgphoto2 camera_trigger_canon_eos_capture, regular EOS):
 *   RemoteReleaseOn(1, AF?0:1) → 150 ms → RemoteReleaseOn(2, AF?0:1) → [bulb hold] →
 *   RemoteReleaseOff(2) → RemoteReleaseOff(1) → GetEvent drain.
 *
 * NOTE: this has NOT been run on a physical EOS 6D yet. Everything follows the verified
 * libgphoto2 / EDSDK opcodes and parameters, but the actual camera behaviour is untested here.
 */
class CanonPtpController(private val context: Context) {

    private val _state = MutableStateFlow(DeviceState())
    val state: StateFlow<DeviceState> = _state.asStateFlow()

    var onLog: ((String) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var transport: CanonUsbTransport? = null
    private var modelName: String = "Canon EOS"

    private fun log(msg: String) {
        onLog?.invoke(msg)
    }

    /** Canon USB devices currently attached (vendor 0x04A9). */
    fun findCanonDevices(): List<UsbDevice> {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        return try {
            manager.deviceList.values.filter { it.vendorId == PtpConstants.VENDOR_CANON }
        } catch (t: Throwable) {
            emptyList()
        }
    }

    fun connect(device: UsbDevice) {
        if (_state.value.status == LinkStatus.CONNECTING || _state.value.status == LinkStatus.CONNECTED) return
        scope.launch {
            mutex.withLock { connectLocked(device) }
        }
    }

    private fun connectLocked(device: UsbDevice) {
        _state.value = DeviceState(LinkStatus.CONNECTING, "USB PTP 세션 준비 중…")
        var tr: CanonUsbTransport? = null
        try {
            closeTransportLocked(closeSession = false)
            val t = CanonUsbTransport(context, device)
            tr = t
            t.open()
            t.drainPending()
            log("Canon USB 열림: ${"04X:%04X".format(device.vendorId, device.productId)}")

            val sessionCode = openSessionWithRetries(t)
            log("Canon OpenSession 응답: ${PtpConstants.rcName(sessionCode)}")
            if (sessionCode != PtpConstants.RC_OK && sessionCode != PtpConstants.RC_SESSION_ALREADY_OPEN) {
                throw PtpException("OpenSession 실패: ${PtpConstants.rcName(sessionCode)}", sessionCode)
            }

            // GetDeviceInfo — diagnostics only; failure is not fatal.
            val info = try {
                val r = t.transact(PtpConstants.OP_GET_DEVICE_INFO, wantData = true, answerTimeoutMs = 4000)
                if (r.code == PtpConstants.RC_OK) r.data?.let { PtpConstants.parseDeviceInfo(it) } else null
            } catch (e: Throwable) {
                log("Canon GetDeviceInfo 경고: ${e.message}")
                null
            }

            // EOS SetRemoteMode(1) — libgphoto2 camera_init
            val rm = t.transact(PtpConstants.OP_EOS_SET_REMOTE_MODE, intArrayOf(1))
            if (rm.code != PtpConstants.RC_OK) {
                throw PtpException("SetRemoteMode 실패: ${PtpConstants.rcName(rm.code)}", rm.code)
            }

            // EOS SetEventMode(1) — libgphoto2 does not require it, treat failure as warning.
            val em = t.transact(PtpConstants.OP_EOS_SET_EVENT_MODE, intArrayOf(1))
            if (em.code != PtpConstants.RC_OK) {
                log("Canon SetEventMode 경고: ${PtpConstants.rcName(em.code)} — 계속 진행")
            }

            // First GetEvent to clear the initial event burst (non-fatal warning only).
            try {
                val ev = t.transact(PtpConstants.OP_EOS_GET_EVENT, wantData = true, answerTimeoutMs = 3000)
                if (ev.code != PtpConstants.RC_OK) log("Canon GetEvent 경고: ${PtpConstants.rcName(ev.code)}")
            } catch (e: Throwable) {
                log("Canon GetEvent 경고: ${e.message}")
            }

            transport = t
            modelName = info?.model?.takeIf { it.isNotBlank() }
                ?: runCatching { device.productName }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: "Canon EOS"
            val supportsRelease = info?.operations?.contains(PtpConstants.OP_EOS_REMOTE_RELEASE_ON)
            val fw = info?.deviceVersion?.takeIf { it.isNotBlank() }
            _state.value = DeviceState(
                LinkStatus.CONNECTED,
                buildString {
                    append(modelName)
                    if (fw != null) append(" · fw ").append(fw)
                    when (supportsRelease) {
                        true -> append(" · RemoteRelease 지원 ✓")
                        false -> append(" · RemoteRelease 미보고")
                        null -> {}
                    }
                },
            )
            log(
                "Canon 연결됨: $modelName" +
                    (if (fw != null) " (fw $fw)" else "") +
                    if (supportsRelease == true) " — RemoteReleaseOn(0x9128) 지원 확인" else "",
            )
        } catch (e: Throwable) {
            runCatching { tr?.close() }
            transport = null
            _state.value = DeviceState(LinkStatus.ERROR, "Canon 연결 실패: ${e.message}")
            log("Canon 연결 실패: ${e.message}")
        }
    }

    /**
     * OpenSession with libgphoto2's retry rules:
     *  - OK / SessionAlreadyOpen → done
     *  - InvalidTransactionID → try the next session id (up to 10 tries)
     *  - no answer → Device Reset once, retry (up to 3 tries)
     *  - other response → retry without reset (up to 3 tries)
     */
    private fun openSessionWithRetries(tr: CanonUsbTransport): Int {
        var sessionId = 1
        var tries = 0
        var lastCode: Int? = null
        while (tries < 12) {
            tries++
            var code: Int? = null
            var noAnswer = false
            try {
                val r = tr.transact(PtpConstants.OP_OPEN_SESSION, intArrayOf(sessionId), answerTimeoutMs = 1500)
                code = r.code
                lastCode = r.code
                log("OpenSession($sessionId) 시도 $tries: ${PtpConstants.rcName(r.code)}")
            } catch (e: UsbTimeoutException) {
                noAnswer = true
                log("OpenSession($sessionId) 시도 $tries: 응답 없음")
            } catch (e: Throwable) {
                noAnswer = true
                log("OpenSession($sessionId) 시도 $tries: ${e.message}")
            }
            when {
                code == PtpConstants.RC_OK || code == PtpConstants.RC_SESSION_ALREADY_OPEN -> return code!!
                code == PtpConstants.RC_INVALID_TRANSACTION_ID -> {
                    if (tries <= 10) {
                        sessionId++
                        continue
                    }
                    tr.deviceReset()
                    sessionId = 1
                    continue
                }
                noAnswer -> {
                    if (tries >= 3) return lastCode ?: throw UsbTimeoutException("OpenSession 응답 없음 (${tries}회 시도)")
                    if (tries >= 2) tr.deviceReset()
                    continue
                }
                else -> {
                    if (tries >= 3) return code!!
                    continue
                }
            }
        }
        return lastCode ?: throw UsbTimeoutException("OpenSession 실패")
    }

    /**
     * Fires the Canon shutter.
     * @return true = shutter command succeeded, false = failed, null = not connected (skipped)
     */
    suspend fun fire(settings: AppSettings, source: String): Boolean? {
        if (_state.value.status != LinkStatus.CONNECTED) {
            log("Canon 6D 미연결 — 건너뜀")
            return null
        }
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val tr = transport
                if (tr == null || !tr.isOpen) {
                    log("Canon 6D 연결 상태 이상 — 셔터 불가")
                    return@withLock false
                }
                try {
                    shutterLocked(tr, settings, source)
                    true
                } catch (e: Throwable) {
                    log("Canon 셔터 실패: ${e.message}")
                    handleTransportFailureLocked(tr, e)
                    false
                }
            }
        }
    }

    private suspend fun shutterLocked(tr: CanonUsbTransport, settings: AppSettings, source: String) {
        val afParam = if (settings.canonAf) 0 else 1 // 0 = AF enabled, 1 = AF disabled (MF)
        // 1) Half press (focus/AE)
        val half = tr.transact(PtpConstants.OP_EOS_REMOTE_RELEASE_ON, intArrayOf(1, afParam))
        if (half.code != PtpConstants.RC_OK) {
            throw PtpException("절반 누름 실패: ${PtpConstants.rcName(half.code)}", half.code)
        }
        delay(150)
        // 2) Full press — with AF enabled this call may block until focus finishes (several seconds)
        val full = tr.transact(PtpConstants.OP_EOS_REMOTE_RELEASE_ON, intArrayOf(2, afParam), answerTimeoutMs = 12000)
        if (full.code != PtpConstants.RC_OK) {
            runCatching { tr.transact(PtpConstants.OP_EOS_REMOTE_RELEASE_OFF, intArrayOf(1)) }
            throw PtpException("완전 누름 실패: ${PtpConstants.rcName(full.code)}", full.code)
        }
        // 3) Optional Bulb hold: keep the full press down for the exposure time
        if (settings.canonBulbHoldMs > 0) {
            delay(settings.canonBulbHoldMs.toLong())
        }
        // 4) Full release then half release
        val offFull = tr.transact(PtpConstants.OP_EOS_REMOTE_RELEASE_OFF, intArrayOf(2))
        if (offFull.code != PtpConstants.RC_OK) log("Canon 완전 해제 경고: ${PtpConstants.rcName(offFull.code)}")
        val offHalf = tr.transact(PtpConstants.OP_EOS_REMOTE_RELEASE_OFF, intArrayOf(1))
        if (offHalf.code != PtpConstants.RC_OK) log("Canon 절반 해제 경고: ${PtpConstants.rcName(offHalf.code)}")
        // 5) Drain events (libgphoto2 ptp_check_eos_events). A timeout here means the stream is
        //    out of sync, so let the exception bubble up.
        val ev = tr.transact(PtpConstants.OP_EOS_GET_EVENT, wantData = true, answerTimeoutMs = 3000)
        if (ev.code != PtpConstants.RC_OK) log("Canon GetEvent 경고: ${PtpConstants.rcName(ev.code)}")
        log("Canon 6D 셔터 완료 ($source, ${if (settings.canonAf) "AF" else "MF"}${if (settings.canonBulbHoldMs > 0) ", B홀드 ${settings.canonBulbHoldMs}ms" else ""})")
    }

    private fun handleTransportFailureLocked(tr: CanonUsbTransport, e: Throwable) {
        val fatal = e is UsbTimeoutException || e is UsbTransportException || (e is PtpException && e.responseCode == null)
        if (fatal) {
            runCatching { tr.close() }
            transport = null
            _state.value = DeviceState(LinkStatus.ERROR, "Canon 통신 오류: ${e.message} — USB를 다시 연결하세요")
            log("Canon 연결 종료: ${e.message}")
        }
    }

    fun disconnect() {
        scope.launch {
            mutex.withLock {
                closeTransportLocked(closeSession = true)
                _state.value = DeviceState(LinkStatus.DISCONNECTED, "")
                log("Canon 연결 해제")
            }
        }
    }

    private fun closeTransportLocked(closeSession: Boolean) {
        val tr = transport
        transport = null
        if (tr == null) return
        if (closeSession && tr.isOpen) {
            runCatching { tr.transact(PtpConstants.OP_CLOSE_SESSION, answerTimeoutMs = 1500) }
        }
        runCatching { tr.close() }
    }

    /** USB cable pulled / camera switched off. */
    fun onUsbDetached() {
        scope.launch {
            mutex.withLock {
                closeTransportLocked(closeSession = false)
                if (_state.value.status != LinkStatus.DISCONNECTED) {
                    _state.value = DeviceState(LinkStatus.DISCONNECTED, "USB 연결 끊김")
                    log("Canon USB 분리됨")
                }
            }
        }
    }
}
