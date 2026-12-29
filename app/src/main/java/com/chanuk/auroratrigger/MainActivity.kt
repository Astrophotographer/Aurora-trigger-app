package com.chanuk.auroratrigger

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.chanuk.auroratrigger.canon.PtpConstants
import com.chanuk.auroratrigger.ui.MainScreen
import com.chanuk.auroratrigger.ui.theme.AuroraTriggerTheme

class MainActivity : ComponentActivity() {

    private val controller get() = (application as AuroraApp).controller
    private val usbManager: UsbManager by lazy { getSystemService(Context.USB_SERVICE) as UsbManager }

    private var pendingUsbCallback: ((Boolean, UsbDevice?) -> Unit)? = null
    private var permissionsVersion by mutableIntStateOf(0)

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        permissionsVersion++
        val denied = result.filterValues { !it }.keys
        if (denied.isNotEmpty()) controller.log("권한 거부됨: ${denied.joinToString()}")
        else controller.log("권한 허용됨")
        controller.sony.refreshBonded()
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    val device = usbExtra(intent)
                    pendingUsbCallback?.invoke(granted, device)
                    pendingUsbCallback = null
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val device = usbExtra(intent)
                    if (device?.vendorId == PtpConstants.VENDOR_CANON) {
                        controller.log("Canon USB 연결 감지됨 — '6D USB 연결'을 누르세요")
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val device = usbExtra(intent)
                    if (device?.vendorId == PtpConstants.VENDOR_CANON) controller.canon.onUsbDetached()
                }
            }
        }
    }

    private fun usbExtra(intent: Intent): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerUsbReceiver()
        maybeRequestPermissions()
        handleUsbAttachIntent(intent)
        setContent {
            AuroraTriggerTheme {
                MainScreen(
                    controller = controller,
                    permissionsVersion = permissionsVersion,
                    onRequestPermissions = { requestRuntimePermissions() },
                    onConnectCanon = { connectCanon() },
                    onDisconnectCanon = { controller.canon.disconnect() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleUsbAttachIntent(intent)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(usbReceiver) }
        super.onDestroy()
    }

    private fun handleUsbAttachIntent(intent: Intent?) {
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            val device = usbExtra(intent)
            if (device != null) {
                controller.log("USB 장치 연결됨: %04X:%04X — '6D USB 연결'을 누르세요".format(device.vendorId, device.productId))
            }
        }
    }

    private fun registerUsbReceiver() {
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun connectCanon() {
        val devices = controller.canon.findCanonDevices()
        if (devices.isEmpty()) {
            controller.log("Canon 카메라가 USB에 보이지 않습니다 — 데이터 지원 Mini-B↔USB-C 케이블과 카메라 전원을 확인하세요")
            return
        }
        val device = devices.first()
        if (usbManager.hasPermission(device)) {
            controller.canon.connect(device)
            return
        }
        pendingUsbCallback = { granted, dev ->
            if (granted && dev != null) controller.canon.connect(dev)
            else controller.log("USB 접근 권한이 거부되었습니다")
        }
        try {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pi = PendingIntent.getBroadcast(
                this, 0,
                Intent(ACTION_USB_PERMISSION).setPackage(packageName),
                flags,
            )
            usbManager.requestPermission(device, pi)
            controller.log("USB 접근 권한 창이 떴습니다 — '허용'을 눌러주세요")
        } catch (t: Throwable) {
            controller.log("USB 권한 요청 실패: ${t.message}")
        }
    }

    private fun neededPermissions(): Array<String> {
        val list = mutableListOf<String>()
        list += Manifest.permission.CAMERA
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) list += Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list += Manifest.permission.BLUETOOTH_SCAN
            list += Manifest.permission.BLUETOOTH_CONNECT
        } else {
            list += Manifest.permission.ACCESS_FINE_LOCATION
            list += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) list += Manifest.permission.WRITE_EXTERNAL_STORAGE
        return list.toTypedArray()
    }

    private fun missingPermissions(): List<String> =
        neededPermissions().filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }

    private fun maybeRequestPermissions() {
        val missing = missingPermissions()
        if (missing.isNotEmpty()) {
            try {
                permissionLauncher.launch(missing.toTypedArray())
            } catch (t: Throwable) {
                controller.log("권한 요청 실패: ${t.message}")
            }
        }
    }

    private fun requestRuntimePermissions() {
        val missing = missingPermissions()
        if (missing.isEmpty()) {
            controller.log("필요한 권한이 모두 허용되어 있습니다")
            return
        }
        try {
            permissionLauncher.launch(missing.toTypedArray())
        } catch (t: Throwable) {
            controller.log("권한 요청 실패: ${t.message}")
        }
    }

    companion object {
        const val ACTION_USB_PERMISSION = "com.chanuk.auroratrigger.USB_PERMISSION"
    }
}
