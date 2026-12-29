package com.chanuk.auroratrigger.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import com.chanuk.auroratrigger.core.AppSettings
import com.chanuk.auroratrigger.core.DeviceState
import com.chanuk.auroratrigger.core.FrameStats
import com.chanuk.auroratrigger.core.LinkStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/**
 * Camera2 controller for the Galaxy S24+ camera.
 *
 * Outputs (no preview surface — the phone points at the sky):
 *  - detection ImageReader (YUV_420_888, small size, ~640x480) → FrameStats callback
 *  - JPEG ImageReader (largest JPEG size) → MediaStore Pictures/AuroraTrigger
 *
 * Manual exposure: when the device reports REQUEST_AVAILABLE_CAPABILITY_MANUAL_SENSOR, requests
 * are sent with CONTROL_AE_MODE = OFF and SENSOR_EXPOSURE_TIME / SENSOR_SENSITIVITY set to the
 * user's values (clamped to the device ranges). Otherwise auto exposure is used.
 */
class PhoneCameraController(private val context: Context) {

    private val _state = MutableStateFlow(DeviceState())
    val state: StateFlow<DeviceState> = _state.asStateFlow()

    var onStats: ((FrameStats) -> Unit)? = null
    var onLog: ((String) -> Unit)? = null
    var onPhotoSaved: ((String) -> Unit)? = null
    var onPhotoFailed: ((String) -> Unit)? = null

    @Volatile private var handler: Handler? = null
    private var thread: HandlerThread? = null
    private val manager: CameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    @Volatile private var cameraDevice: CameraDevice? = null
    @Volatile private var session: CameraCaptureSession? = null
    private var detectReader: ImageReader? = null
    private var jpegReader: ImageReader? = null

    private var detectionSize: Size = Size(640, 480)
    private var jpegSize: Size = Size(1920, 1080)
    private var manualSupported: Boolean = false
    private var exposureRange: Range<Long>? = null
    private var sensitivityRange: Range<Int>? = null
    private var cameraId: String? = null

    @Volatile private var connecting = false
    private var checkInFlight = false
    private var checkToken = 0
    private var photoInFlight = false
    private var photoToken = 0

    @Volatile private var roiTopPct: Int = 0
    @Volatile private var roiBottomPct: Int = 100

    private fun log(msg: String) {
        Log.d(TAG, msg)
        onLog?.invoke(msg)
    }

    // ------------------------------------------------------------------ public API

    fun connect() {
        if (connecting || cameraDevice != null) return
        connecting = true
        _state.value = DeviceState(LinkStatus.CONNECTING, "후면 카메라 여는 중…")
        try {
            val ht = HandlerThread("phone-camera").also { it.start() }
            thread = ht
            val h = Handler(ht.looper)
            handler = h
            val id = chooseCameraId() ?: throw IllegalStateException("사용 가능한 후면 카메라가 없습니다")
            cameraId = id
            val ch = manager.getCameraCharacteristics(id)
            readCharacteristics(ch)
            @SuppressLint("MissingPermission")
            manager.openCamera(id, deviceCallback, h)
        } catch (t: Throwable) {
            connecting = false
            closeInternal()
            handler = null
            thread?.quitSafely()
            thread = null
            _state.value = DeviceState(LinkStatus.ERROR, "카메라 열기 실패: ${t.message}")
            log("폰 카메라 오류: ${t.message}")
        }
    }

    fun disconnect() {
        val h = handler
        val t = thread
        handler = null
        thread = null
        connecting = false
        _state.value = DeviceState(LinkStatus.DISCONNECTED, "")
        if (h != null) {
            h.removeCallbacksAndMessages(null)
            h.post {
                closeInternal()
                t?.quitSafely()
            }
        } else {
            closeInternal()
            t?.quitSafely()
        }
    }

    /** Issues ONE detection capture. Silently skipped if a previous detection frame is still pending. */
    fun requestCheckFrame(settings: AppSettings) {
        val cam = cameraDevice ?: return
        val s = session ?: return
        val reader = detectReader ?: return
        val h = handler ?: return
        if (checkInFlight) return
        roiTopPct = settings.roiTopPct
        roiBottomPct = settings.roiBottomPct
        checkInFlight = true
        val token = ++checkToken
        try {
            val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            req.addTarget(reader.surface)
            applyExposure(req, settings, detect = true)
            s.capture(req.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                    if (checkToken == token) checkInFlight = false
                    log("감지 프레임 캡처 실패 (reason=${failure.reason})")
                }
            }, h)
            h.postDelayed({
                if (checkToken == token && checkInFlight) {
                    checkInFlight = false
                    log("감지 프레임 시간 초과 — 다음 주기로")
                }
            }, FRAME_TIMEOUT_MS)
        } catch (t: Throwable) {
            checkInFlight = false
            log("감지 프레임 요청 실패: ${t.message}")
        }
    }

    /** Full-resolution JPEG capture saved into Pictures/AuroraTrigger via MediaStore. */
    fun capturePhoto(settings: AppSettings, label: String) {
        val cam = cameraDevice
        val s = session
        val reader = jpegReader
        val h = handler
        if (cam == null || s == null || reader == null || h == null) {
            onPhotoFailed?.invoke("폰 카메라가 연결되어 있지 않습니다")
            return
        }
        if (photoInFlight) {
            log("이전 사진 저장 중 — 건너뜀")
            return
        }
        photoInFlight = true
        val token = ++photoToken
        try {
            val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            req.addTarget(reader.surface)
            applyExposure(req, settings, detect = false)
            s.capture(req.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                    if (photoToken == token) photoInFlight = false
                    onPhotoFailed?.invoke("JPEG 캡처 실패 (reason=${failure.reason})")
                }
            }, h)
            h.postDelayed({
                if (photoToken == token && photoInFlight) {
                    photoInFlight = false
                    onPhotoFailed?.invoke("JPEG 캡처 시간 초과")
                }
            }, PHOTO_TIMEOUT_MS)
            log("JPEG 촬영 요청 ($label)")
        } catch (t: Throwable) {
            photoInFlight = false
            onPhotoFailed?.invoke("사진 캡처 요청 실패: ${t.message}")
        }
    }

    // ------------------------------------------------------------------ camera open

    private fun chooseCameraId(): String? {
        val ids = manager.cameraIdList
        if (ids.isEmpty()) return null
        val back = ids.filter {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
        val pool = if (back.isNotEmpty()) back else ids.toList()
        // main rear sensor = the one with the largest JPEG output (S24+: the wide 50MP/12MP sensor)
        return pool.maxByOrNull { id ->
            val ch = manager.getCameraCharacteristics(id)
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            map?.getOutputSizes(ImageFormat.JPEG)?.maxOfOrNull { it.width.toLong() * it.height } ?: 0L
        }
    }

    private fun readCharacteristics(ch: CameraCharacteristics) {
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        if (map != null) {
            val yuvSizes = map.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
            detectionSize = pickDetectionSize(yuvSizes)
            val jpegSizes = map.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
            jpegSize = pickJpegSize(jpegSizes)
        }
        val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        manualSupported = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
        exposureRange = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        sensitivityRange = ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        Log.d(TAG, "camera=$cameraId detect=$detectionSize jpeg=$jpegSize manual=$manualSupported exposure=$exposureRange iso=$sensitivityRange")
    }

    private fun pickDetectionSize(sizes: List<Size>): Size {
        if (sizes.isEmpty()) return Size(640, 480)
        val target = 640L * 480L
        val capped = sizes.filter { it.width.toLong() * it.height <= 1280L * 720L }.ifEmpty { sizes }
        return capped.minByOrNull { abs(it.width.toLong() * it.height - target) } ?: Size(640, 480)
    }

    /** Largest JPEG output up to ~12 MP (memory-friendly, plenty for aurora); falls back to the smallest. */
    private fun pickJpegSize(sizes: List<Size>): Size {
        if (sizes.isEmpty()) return Size(1920, 1080)
        val cap = 4032L * 3024L
        val capped = sizes.filter { it.width.toLong() * it.height <= cap }
        return capped.maxByOrNull { it.width.toLong() * it.height }
            ?: sizes.minByOrNull { it.width.toLong() * it.height }
            ?: Size(1920, 1080)
    }

    private val deviceCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            connecting = false
            cameraDevice = camera
            _state.value = DeviceState(LinkStatus.CONNECTING, "캡처 세션 준비 중…")
            try {
                val dr = ImageReader.newInstance(detectionSize.width, detectionSize.height, ImageFormat.YUV_420_888, 3)
                val jr = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2)
                detectReader = dr
                jpegReader = jr
                val h = handler
                dr.setOnImageAvailableListener({ r -> handleDetectionImage(r) }, h)
                jr.setOnImageAvailableListener({ r -> handleJpegImage(r) }, h)
                val surfaces = listOf(dr.surface, jr.surface)
                @Suppress("DEPRECATION")
                camera.createCaptureSession(surfaces, sessionCallback, h)
            } catch (t: Throwable) {
                _state.value = DeviceState(LinkStatus.ERROR, "세션 생성 실패: ${t.message}")
                log("폰 카메라 세션 오류: ${t.message}")
            }
        }

        override fun onDisconnected(camera: CameraDevice) {
            connecting = false
            runCatching { camera.close() }
            if (cameraDevice === camera) cameraDevice = null
            session = null
            _state.value = DeviceState(LinkStatus.DISCONNECTED, "카메라 연결 해제됨")
            disposeThreadFromCallback()
        }

        override fun onError(camera: CameraDevice, error: Int) {
            connecting = false
            runCatching { camera.close() }
            if (cameraDevice === camera) cameraDevice = null
            session = null
            _state.value = DeviceState(LinkStatus.ERROR, "카메라 오류 코드 $error")
            log("폰 카메라 오류 코드 $error")
            disposeThreadFromCallback()
        }
    }

    private val sessionCallback = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(s: CameraCaptureSession) {
            if (cameraDevice == null) {
                runCatching { s.close() }
                return
            }
            session = s
            val manualText = if (manualSupported) "수동 노출 지원" else "수동 노출 미지원(자동)"
            _state.value = DeviceState(
                LinkStatus.CONNECTED,
                "감지 ${detectionSize.width}×${detectionSize.height} · 촬영 ${jpegSize.width}×${jpegSize.height} · $manualText",
            )
            log("폰 카메라 연결됨 ($manualText, 감지 ${detectionSize.width}×${detectionSize.height})")
        }

        override fun onConfigureFailed(s: CameraCaptureSession) {
            _state.value = DeviceState(LinkStatus.ERROR, "캡처 세션 구성 실패")
            log("폰 카메라 세션 구성 실패")
        }
    }

    // ------------------------------------------------------------------ requests

    private fun applyExposure(b: CaptureRequest.Builder, settings: AppSettings, detect: Boolean) {
        if (settings.phoneManualExposure && manualSupported) {
            val expMs = if (detect) settings.phoneDetectExposureMs else settings.phonePhotoExposureMs
            val iso = if (detect) settings.phoneDetectIso else settings.phonePhotoIso
            b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            val expNs = expMs.coerceAtLeast(1).toLong() * 1_000_000L
            val er = exposureRange
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, if (er != null) expNs.coerceIn(er.lower, er.upper) else expNs)
            val sr = sensitivityRange
            b.set(CaptureRequest.SENSOR_SENSITIVITY, if (sr != null) iso.coerceIn(sr.lower, sr.upper) else iso)
            b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
        } else {
            b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
        }
    }

    // ------------------------------------------------------------------ image handling (camera thread)

    private fun handleDetectionImage(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (t: Throwable) {
            null
        } ?: return
        try {
            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]
            val yBuf = yPlane.buffer
            val uBuf = uPlane.buffer
            val vBuf = vPlane.buffer
            val yArr = ByteArray(yBuf.remaining())
            yBuf.get(yArr)
            val uArr = ByteArray(uBuf.remaining())
            uBuf.get(uArr)
            val vArr = ByteArray(vBuf.remaining())
            vBuf.get(vArr)
            val stats = FrameStats.fromYuvPlanes(
                y = yArr, u = uArr, v = vArr,
                width = image.width, height = image.height,
                yRowStride = yPlane.rowStride,
                uvRowStride = uPlane.rowStride,
                uvPixelStride = uPlane.pixelStride,
                roiTopPct = roiTopPct,
                roiBottomPct = roiBottomPct,
            )
            onStats?.invoke(stats)
        } catch (t: Throwable) {
            log("폰 프레임 분석 오류: ${t.message}")
        } finally {
            image.close()
            checkInFlight = false
        }
    }

    private fun handleJpegImage(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (t: Throwable) {
            null
        } ?: return
        try {
            val buf = image.planes[0].buffer
            val bytes = ByteArray(buf.remaining())
            buf.get(bytes)
            val saved = saveJpeg(bytes)
            if (saved != null) onPhotoSaved?.invoke(saved) else onPhotoFailed?.invoke("사진을 갤러리에 저장하지 못했습니다")
        } catch (t: Throwable) {
            onPhotoFailed?.invoke("JPEG 처리 오류: ${t.message}")
        } finally {
            image.close()
            photoInFlight = false
        }
    }

    private fun saveJpeg(bytes: ByteArray): String? {
        val name = "Aurora_${DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS").format(LocalDateTime.now())}.jpg"
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/AuroraTrigger")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("MediaStore insert 실패")
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("출력 스트림 열기 실패")
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                return "Pictures/AuroraTrigger/$name"
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "AuroraTrigger")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, name)
                FileOutputStream(file).use { it.write(bytes) }
                MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("image/jpeg"), null)
                return file.absolutePath
            }
        } catch (t: Throwable) {
            Log.e(TAG, "saveJpeg failed", t)
            return null
        }
    }

    /** Runs on the camera handler thread: close readers/session and let this thread finish. */
    private fun disposeThreadFromCallback() {
        closeInternal()
        val t = thread
        thread = null
        handler = null
        t?.quitSafely()
    }

    private fun closeInternal() {
        runCatching { session?.close() }
        session = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { detectReader?.close() }
        detectReader = null
        runCatching { jpegReader?.close() }
        jpegReader = null
        checkInFlight = false
        photoInFlight = false
    }

    companion object {
        private const val TAG = "PhoneCamera"
        private const val FRAME_TIMEOUT_MS = 20_000L
        private const val PHOTO_TIMEOUT_MS = 25_000L
    }
}
