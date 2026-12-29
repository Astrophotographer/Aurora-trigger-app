package com.chanuk.auroratrigger.canon

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Raised on PTP protocol errors; [responseCode] is set when the camera answered with a PTP error code. */
class PtpException(message: String, val responseCode: Int? = null) : Exception(message)

/**
 * PTP over USB (USB Still Image Capture Device class, PIMA 15740 annex D).
 *
 * Every container: length (u32 LE, including the 12-byte header), type (u16: 1 command, 2 data,
 * 3 response, 4 event), code (u16), transaction id (u32), then parameters or data.
 *
 * Canon EOS vendor operation codes verified against libgphoto2 (camlibs/ptp2/ptp.h),
 * Canon's EDSDK operation names and the ShutterCtrl PTP implementation:
 *   OpenSession           0x1002  (param: session id)
 *   GetDeviceInfo         0x1001
 *   CloseSession          0x1003
 *   EOS SetRemoteMode     0x9114  (param: 1 = enable)
 *   EOS SetEventMode      0x9115  (param: 1 = enable)
 *   EOS GetEvent          0x9116  (data-in phase)
 *   EOS RemoteReleaseOn   0x9128  (param1: 1 = half, 2 = full, 3 = half+full; param2: 0 = AF, 1 = MF)
 *   EOS RemoteReleaseOff  0x9129  (param: 1 = release half, 2 = release full, 3 = release all)
 */
object PtpConstants {
    const val TYPE_COMMAND = 1
    const val TYPE_DATA = 2
    const val TYPE_RESPONSE = 3
    const val TYPE_EVENT = 4
    const val HEADER_SIZE = 12
    const val UNKNOWN_LENGTH = 0xFFFFFFFFL
    const val MAX_SMALL_CONTAINER = 64

    const val CLASS_STILL_IMAGE = 6
    const val SUBCLASS_STILL_IMAGE = 1
    const val PROTOCOL_PTP = 1
    const val VENDOR_CANON = 0x04A9

    // Standard PTP operations
    const val OP_GET_DEVICE_INFO = 0x1001
    const val OP_OPEN_SESSION = 0x1002
    const val OP_CLOSE_SESSION = 0x1003

    // Canon EOS vendor operations
    const val OP_EOS_SET_REMOTE_MODE = 0x9114
    const val OP_EOS_SET_EVENT_MODE = 0x9115
    const val OP_EOS_GET_EVENT = 0x9116
    const val OP_EOS_REMOTE_RELEASE_ON = 0x9128
    const val OP_EOS_REMOTE_RELEASE_OFF = 0x9129

    // PTP response codes
    const val RC_OK = 0x2001
    const val RC_GENERAL_ERROR = 0x2002
    const val RC_SESSION_NOT_OPEN = 0x2003
    const val RC_INVALID_TRANSACTION_ID = 0x2004
    const val RC_DEVICE_BUSY = 0x2019
    const val RC_SESSION_ALREADY_OPEN = 0x201E

    // USB Still Image class-specific control requests (bRequest)
    const val REQ_CANCEL = 0x64
    const val REQ_DEVICE_RESET = 0x66
    const val REQ_GET_DEVICE_STATUS = 0x67
    const val REQUEST_TYPE_OUT = 0x21
    const val REQUEST_TYPE_IN = 0xA1
    const val CANCEL_CODE = 0x4001

    data class Header(val length: Long, val type: Int, val code: Int, val transactionId: Int) {
        /** Bytes after the header, or -1 when the length is the "unknown" (4 GiB+) marker. */
        val payloadLength: Long get() = if (length == UNKNOWN_LENGTH) -1 else length - HEADER_SIZE
    }

    fun container(type: Int, code: Int, transactionId: Int, params: IntArray): ByteArray {
        require(params.size <= 5) { "PTP allows at most 5 parameters" }
        val len = HEADER_SIZE + 4 * params.size
        val bb = ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(len)
        bb.putShort(type.toShort())
        bb.putShort(code.toShort())
        bb.putInt(transactionId)
        for (p in params) bb.putInt(p)
        return bb.array()
    }

    fun command(code: Int, transactionId: Int, params: IntArray = IntArray(0)): ByteArray =
        container(TYPE_COMMAND, code, transactionId, params)

    fun parseHeader(b: ByteArray, off: Int = 0): Header {
        if (b.size - off < HEADER_SIZE) throw PtpException("PTP 헤더가 짧습니다 (${b.size - off} bytes)")
        val bb = ByteBuffer.wrap(b, off, HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        val length = bb.int.toLong() and 0xFFFFFFFFL
        val type = bb.short.toInt() and 0xFFFF
        val code = bb.short.toInt() and 0xFFFF
        val tid = bb.int
        if (length < HEADER_SIZE) throw PtpException("PTP 컨테이너 길이 이상: $length")
        if (type !in TYPE_COMMAND..TYPE_EVENT) throw PtpException("PTP 컨테이너 타입 이상: $type")
        if (type != TYPE_DATA && length > MAX_SMALL_CONTAINER) throw PtpException("PTP 컨테이너 길이 이상: $length (type $type)")
        return Header(length, type, code, tid)
    }

    /** The u32 parameters after a header. */
    fun params(b: ByteArray, off: Int, len: Int): IntArray {
        val count = len / 4
        if (count <= 0) return IntArray(0)
        val bb = ByteBuffer.wrap(b, off, count * 4).order(ByteOrder.LITTLE_ENDIAN)
        return IntArray(count) { bb.int }
    }

    /** A transfer that fills its last USB packet exactly needs a trailing zero-length packet. */
    fun needsZeroLengthPacket(totalLength: Long, maxPacketSize: Int): Boolean =
        maxPacketSize > 0 && totalLength > 0 && totalLength % maxPacketSize == 0L

    fun cancelRequestData(transactionId: Int): ByteArray =
        ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(CANCEL_CODE.toShort())
            .putInt(transactionId)
            .array()

    /** A whole bulk-in packet is a complete response container (end of left-over data). */
    fun isWholeResponse(b: ByteArray, n: Int): Boolean {
        if (n < HEADER_SIZE) return false
        val bb = ByteBuffer.wrap(b, 0, HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        val length = bb.int.toLong() and 0xFFFFFFFFL
        val type = bb.short.toInt() and 0xFFFF
        return length == n.toLong() && type == TYPE_RESPONSE
    }

    fun rcName(code: Int): String = when (code) {
        RC_OK -> "OK(0x2001)"
        RC_GENERAL_ERROR -> "GeneralError(0x2002)"
        RC_SESSION_NOT_OPEN -> "SessionNotOpen(0x2003)"
        RC_INVALID_TRANSACTION_ID -> "InvalidTransactionID(0x2004)"
        RC_DEVICE_BUSY -> "DeviceBusy(0x2019)"
        RC_SESSION_ALREADY_OPEN -> "SessionAlreadyOpen(0x201E)"
        0x2005 -> "OperationNotSupported(0x2005)"
        0x2006 -> "ParameterNotSupported(0x2006)"
        0x2007 -> "IncompleteTransfer(0x2007)"
        0x2009 -> "InvalidStorageId(0x2009)"
        0x2011 -> "StoreNotAvailable(0x2011)"
        0x2012 -> "StoreFull(0x2012)"
        0x2016 -> "AccessDenied(0x2016)"
        0x2018 -> "DevicePropNotSupported(0x2018)"
        0x201A -> "InvalidParentObject(0x201A)"
        0x201D -> "InvalidObjectPropCode(0x201D)"
        0x2020 -> "StorageReadOnly(0x2020)"
        0xA001 -> "Canon: GeneralError(0xA001)"
        0xA102 -> "Canon: NotReady(0xA102)"
        else -> "0x%04X".format(code)
    }

    fun opName(op: Int): String = when (op) {
        OP_GET_DEVICE_INFO -> "GetDeviceInfo(0x1001)"
        OP_OPEN_SESSION -> "OpenSession(0x1002)"
        OP_CLOSE_SESSION -> "CloseSession(0x1003)"
        OP_EOS_SET_REMOTE_MODE -> "EOS_SetRemoteMode(0x9114)"
        OP_EOS_SET_EVENT_MODE -> "EOS_SetEventMode(0x9115)"
        OP_EOS_GET_EVENT -> "EOS_GetEvent(0x9116)"
        OP_EOS_REMOTE_RELEASE_ON -> "EOS_RemoteReleaseOn(0x9128)"
        OP_EOS_REMOTE_RELEASE_OFF -> "EOS_RemoteReleaseOff(0x9129)"
        else -> "0x%04X".format(op)
    }

    /** PTP DeviceInfo dataset subset: model strings and the supported operations. */
    data class DeviceInfo(
        val manufacturer: String,
        val model: String,
        val deviceVersion: String,
        val serialNumber: String,
        val operations: Set<Int>,
    )

    fun parseDeviceInfo(data: ByteArray): DeviceInfo? = try {
        val r = PtpReader(data)
        r.u16() // StandardVersion
        r.u32() // VendorExtensionID
        r.u16() // VendorExtensionVersion
        r.ptpString() // VendorExtensionDesc
        r.u16() // FunctionalMode
        val ops = r.u16Array().toSet()
        r.u16Array() // EventsSupported
        r.u16Array() // DevicePropertiesSupported
        r.u16Array() // CaptureFormats
        r.u16Array() // ImageFormats
        val manufacturer = r.ptpString()
        val model = r.ptpString()
        val version = r.ptpString()
        val serial = r.ptpString()
        DeviceInfo(manufacturer, model, version, serial, ops)
    } catch (t: Throwable) {
        null
    }

    private class PtpReader(private val data: ByteArray) {
        private var pos = 0

        fun u8(): Int {
            if (pos >= data.size) throw PtpException("DeviceInfo 데이터가 짧습니다")
            val v = data[pos].toInt() and 0xFF
            pos += 1
            return v
        }

        fun u16(): Int {
            val lo = u8()
            val hi = u8()
            return lo or (hi shl 8)
        }

        fun u32(): Int {
            val a = u16()
            val b = u16()
            return a or (b shl 16)
        }

        fun u16Array(): IntArray {
            val count = u32().coerceIn(0, 4096)
            return IntArray(count) { u16() }
        }

        /** PTP string: 1-byte count (including the null terminator) then UTF-16LE characters. */
        fun ptpString(): String {
            val len = u8()
            if (len <= 1) return ""
            val chars = len - 1
            val sb = StringBuilder()
            for (i in 0 until chars) {
                if (pos + 1 >= data.size) break
                val c = u16()
                if (c != 0) sb.append(c.toChar())
            }
            return sb.toString().trim()
        }
    }
}
