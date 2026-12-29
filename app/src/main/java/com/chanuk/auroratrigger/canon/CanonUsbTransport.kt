package com.chanuk.auroratrigger.canon

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.SystemClock
import java.io.ByteArrayOutputStream

class UsbTransportException(message: String) : Exception(message)
class UsbTimeoutException(message: String) : Exception(message)

data class PtpResponse(val code: Int, val params: IntArray, val data: ByteArray?)

/**
 * Low-level PTP-over-USB transport for a Canon EOS body (USB Still Image class 6 / subclass 1 /
 * protocol 1, vendor 0x04A9).
 *
 * Follows libgphoto2's ptp_usb_* / ShutterCtrl's PtpUsbClient transfer rules:
 *  - bulk-out: command container (12 + 4*n bytes), whole-packet writes
 *  - bulk-in is read as a byte stream: a container may span several transfers and several packets;
 *    zero-length packets are skipped; data containers carry their total length in the header
 *  - a bulk-in call that fails immediately (not a timeout) → clear halt (CLEAR_FEATURE
 *    ENDPOINT_HALT) and retry once, then fall back to 16 KiB transfers
 *  - "unknown length" (0xFFFFFFFF) data containers are read until a short packet
 *  - stale responses (transaction id mismatch) are skipped
 */
class CanonUsbTransport(private val context: Context, private val device: UsbDevice) {

    private val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager

    private var connection: UsbDeviceConnection? = null
    private var iface: UsbInterface? = null
    private var epIn: UsbEndpoint? = null
    private var epOut: UsbEndpoint? = null
    private var epEvent: UsbEndpoint? = null

    private var maxPacketSize = 512
    private var chunkSize = 16 * 1024
    private var inBuf = ByteArray(0)
    private var inLen = 0
    private var inPos = 0
    private var inEnd = 0
    private var inErrors = 0
    private var lastShort = true
    private var lastTid = 0
    private var sessionOpen = false
    @Volatile private var closed = true

    val isOpen: Boolean get() = !closed && connection != null

    fun open() {
        val info = describeDevice(device)
        val ptpIface = findPtpInterface(device)
            ?: throw UsbTransportException("카메라에 PTP(Still Image) 인터페이스가 없습니다 — $info")
        var inEp: UsbEndpoint? = null
        var outEp: UsbEndpoint? = null
        var evEp: UsbEndpoint? = null
        for (i in 0 until ptpIface.endpointCount) {
            val ep = ptpIface.getEndpoint(i)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == UsbConstants.USB_DIR_IN && inEp == null) inEp = ep
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == UsbConstants.USB_DIR_OUT && outEp == null) outEp = ep
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_INT && ep.direction == UsbConstants.USB_DIR_IN && evEp == null) evEp = ep
        }
        if (inEp == null || outEp == null) {
            throw UsbTransportException("PTP 인터페이스에 bulk-in/bulk-out 엔드포인트가 없습니다 — $info")
        }
        if (!manager.hasPermission(device)) throw UsbTransportException("USB 접근 권한이 없습니다")
        val conn = manager.openDevice(device)
            ?: throw UsbTransportException("USB 장치를 열 수 없습니다 (다른 앱이 사용 중이거나 분리됨)")
        // force = true: take the interface from the system's own PTP handler if needed
        if (!conn.claimInterface(ptpIface, true)) {
            conn.close()
            throw UsbTransportException("USB 인터페이스 점유 실패 (다른 카메라 앱이 사용 중일 수 있습니다)")
        }
        connection = conn
        iface = ptpIface
        epIn = inEp
        epOut = outEp
        epEvent = evEp
        maxPacketSize = minOf(inEp.maxPacketSize, outEp.maxPacketSize).coerceAtLeast(8)
        chunkSize = ((16 * 1024) / maxPacketSize).coerceAtLeast(1) * maxPacketSize
        inBuf = ByteArray(chunkSize)
        inLen = chunkSize
        inPos = 0
        inEnd = 0
        inErrors = 0
        lastTid = 0
        sessionOpen = false
        closed = false
    }

    private fun findPtpInterface(device: UsbDevice): UsbInterface? {
        val all = (0 until device.interfaceCount).map { device.getInterface(it) }
        return all.firstOrNull {
            it.interfaceClass == PtpConstants.CLASS_STILL_IMAGE &&
                it.interfaceSubclass == PtpConstants.SUBCLASS_STILL_IMAGE &&
                it.interfaceProtocol == PtpConstants.PROTOCOL_PTP
        } ?: all.firstOrNull { it.interfaceClass == PtpConstants.CLASS_STILL_IMAGE }
    }

    private fun describeDevice(device: UsbDevice): String {
        val ifaces = (0 until device.interfaceCount).joinToString(", ") { i ->
            val itf = device.getInterface(i)
            "#${itf.id} class ${itf.interfaceClass}/${itf.interfaceSubclass}/${itf.interfaceProtocol}"
        }
        return "USB %04X:%04X \"%s\", 인터페이스: %s".format(
            device.vendorId, device.productId,
            runCatching { device.productName }.getOrNull().orEmpty(),
            ifaces.ifEmpty { "없음" },
        )
    }

    /**
     * libgphoto2's ptp_usb_drain_pending: an interrupted previous session can leave data or a
     * response on bulk-in, and then OpenSession is never answered. Read single packets with a
     * 15 ms timeout until nothing comes or a whole response container ends the stream.
     */
    fun drainPending() {
        val conn = connection ?: return
        val ep = epIn ?: return
        val size = maxPacketSize.coerceAtLeast(8)
        val buf = ByteArray(size)
        val until = SystemClock.elapsedRealtime() + 300L
        var guard = 0
        while (SystemClock.elapsedRealtime() < until && guard < 64) {
            guard++
            val n = conn.bulkTransfer(ep, buf, 0, size, 15)
            if (n <= 0) break
            if (PtpConstants.isWholeResponse(buf, n)) break
        }
        inPos = 0
        inEnd = 0
    }

    /**
     * One PTP transaction: command → optional data-in → response. Blocking; call from a
     * background thread. Only one transaction at a time (@Synchronized).
     */
    @Synchronized
    fun transact(
        op: Int,
        params: IntArray = IntArray(0),
        wantData: Boolean = false,
        answerTimeoutMs: Int = 4000,
    ): PtpResponse {
        val conn = connection
        if (conn == null || closed) throw UsbTransportException("USB 연결이 열려 있지 않습니다")
        val tid = if (!sessionOpen && (op == PtpConstants.OP_OPEN_SESSION || op == PtpConstants.OP_GET_DEVICE_INFO)) {
            0
        } else {
            ++lastTid
        }
        writeBulk(conn, PtpConstants.command(op, tid, params))
        val deadline = SystemClock.elapsedRealtime() + answerTimeoutMs.toLong()
        var data: ByteArray? = null
        while (true) {
            val headerBytes = readExact(PtpConstants.HEADER_SIZE, deadline, op)
            val header = PtpConstants.parseHeader(headerBytes)
            when (header.type) {
                PtpConstants.TYPE_DATA -> {
                    val payload = header.payloadLength
                    val bytes = if (payload >= 0) {
                        readExact(payload.toInt(), deadline, op)
                    } else {
                        readUntilShort(deadline, op)
                    }
                    if (wantData) data = bytes
                }
                PtpConstants.TYPE_RESPONSE -> {
                    val rest = (header.length - PtpConstants.HEADER_SIZE).toInt().coerceAtLeast(0)
                    val p = if (rest > 0) readExact(rest, deadline, op) else ByteArray(0)
                    if (header.transactionId != tid) {
                        // A late/left-over response to an earlier transaction — skip it.
                        continue
                    }
                    if (op == PtpConstants.OP_OPEN_SESSION &&
                        (header.code == PtpConstants.RC_OK || header.code == PtpConstants.RC_SESSION_ALREADY_OPEN)
                    ) {
                        sessionOpen = true
                        lastTid = 0
                    }
                    if (op == PtpConstants.OP_CLOSE_SESSION) {
                        sessionOpen = false
                        lastTid = 0
                    }
                    return PtpResponse(header.code, PtpConstants.params(p, 0, p.size), data)
                }
                else -> {
                    // Event or stray command container on bulk-in: consume and ignore.
                    val rest = (header.length - PtpConstants.HEADER_SIZE).toInt().coerceAtLeast(0)
                    if (rest > 0) readExact(rest, deadline, op)
                }
            }
        }
    }

    // ------------------------------------------------------------------ bulk-out

    private fun writeBulk(conn: UsbDeviceConnection, bytes: ByteArray) {
        val ep = epOut ?: throw UsbTransportException("bulk-out 엔드포인트가 없습니다")
        var off = 0
        var retried = false
        while (off < bytes.size) {
            val n = conn.bulkTransfer(ep, bytes, off, bytes.size - off, 3000)
            if (n > 0) {
                off += n
                continue
            }
            if (!retried) {
                retried = true
                clearHalt(conn, ep.address)
                continue
            }
            throw UsbTransportException("PTP 명령 전송 실패 (bulk-out 반환 $n)")
        }
    }

    // ------------------------------------------------------------------ bulk-in

    /**
     * One bulk-in transfer into [inBuf]. Returns true when bytes arrived, false for a zero-length
     * packet. Throws [UsbTimeoutException] when the answer deadline passes, [UsbTransportException]
     * when the device disappears or USB errors repeat.
     */
    private fun readTransfer(deadlineMs: Long, op: Int): Boolean {
        val conn = connection ?: throw UsbTransportException("USB 연결이 열려 있지 않습니다")
        val ep = epIn ?: throw UsbTransportException("bulk-in 엔드포인트가 없습니다")
        while (true) {
            if (closed) throw UsbTransportException("USB 연결이 닫혔습니다")
            val remaining = deadlineMs - SystemClock.elapsedRealtime()
            if (remaining <= 0) throw UsbTimeoutException("${PtpConstants.opName(op)} 응답 시간 초과")
            val perCall = minOf(remaining, 1500L).toInt().coerceAtLeast(50)
            val t0 = SystemClock.elapsedRealtime()
            val n = conn.bulkTransfer(ep, inBuf, 0, inLen, perCall)
            if (n >= 0) {
                inErrors = 0
                inPos = 0
                inEnd = n
                lastShort = n < inLen
                return n > 0
            }
            val elapsed = SystemClock.elapsedRealtime() - t0
            if (!isDeviceAttached()) throw UsbTransportException("카메라 USB 연결이 끊어졌습니다")
            if (elapsed < perCall / 2) {
                // Failed immediately → not a timeout: a stall or another USB error.
                inErrors++
                if (inErrors == 1) {
                    clearHalt(conn, ep.address)
                    continue
                }
                if (inErrors == 2 && inLen > SMALL_TRANSFER) {
                    inLen = SMALL_TRANSFER
                    continue
                }
                throw UsbTransportException("${PtpConstants.opName(op)} 중 USB 오류가 반복됩니다 (bulk-in)")
            }
            // Timeout of this call: keep waiting until the answer deadline.
        }
    }

    private fun fill(deadlineMs: Long, op: Int) {
        var zeroPackets = 0
        while (!readTransfer(deadlineMs, op)) {
            zeroPackets++
            if (zeroPackets > 8) throw UsbTransportException("${PtpConstants.opName(op)}: 빈 패킷만 반복됩니다")
        }
    }

    private fun readExact(n: Int, deadlineMs: Long, op: Int): ByteArray {
        val out = ByteArray(n)
        var o = 0
        while (o < n) {
            if (inPos >= inEnd) fill(deadlineMs, op)
            val k = minOf(n - o, inEnd - inPos)
            System.arraycopy(inBuf, inPos, out, o, k)
            inPos += k
            o += k
        }
        return out
    }

    private fun readUntilShort(deadlineMs: Long, op: Int): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            if (inPos >= inEnd) {
                val got = readTransfer(deadlineMs, op)
                if (!got) break
            }
            out.write(inBuf, inPos, inEnd - inPos)
            inPos = inEnd
            if (lastShort) break
        }
        return out.toByteArray()
    }

    // ------------------------------------------------------------------ control requests

    private fun clearHalt(conn: UsbDeviceConnection, endpointAddress: Int) {
        // USB 2.0 9.4.1: CLEAR_FEATURE(ENDPOINT_HALT) to an endpoint (standard, recipient endpoint)
        runCatching { conn.controlTransfer(0x02, 0x01, 0x0000, endpointAddress, null, 0, 1500) }
    }

    /** USB Still Image class Device Reset (0x66). Resets the transport state too. */
    fun deviceReset(): Boolean {
        val conn = connection ?: return false
        val i = iface ?: return false
        inPos = 0
        inEnd = 0
        inLen = chunkSize
        inErrors = 0
        sessionOpen = false
        lastTid = 0
        return runCatching {
            conn.controlTransfer(PtpConstants.REQUEST_TYPE_OUT, PtpConstants.REQ_DEVICE_RESET, 0, i.id, null, 0, 2000) >= 0
        }.getOrDefault(false)
    }

    private fun isDeviceAttached(): Boolean = try {
        manager.deviceList.containsKey(device.deviceName)
    } catch (t: Throwable) {
        false
    }

    @Synchronized
    fun close() {
        closed = true
        val conn = connection
        val i = iface
        connection = null
        iface = null
        epIn = null
        epOut = null
        epEvent = null
        runCatching { if (conn != null && i != null) conn.releaseInterface(i) }
        runCatching { conn?.close() }
    }

    companion object {
        private const val SMALL_TRANSFER = 16 * 1024
    }
}
