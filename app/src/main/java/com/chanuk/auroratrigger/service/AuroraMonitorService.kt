package com.chanuk.auroratrigger.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.chanuk.auroratrigger.AuroraApp
import com.chanuk.auroratrigger.MainActivity
import com.chanuk.auroratrigger.R
import com.chanuk.auroratrigger.core.LinkStatus
import com.chanuk.auroratrigger.ui.stringsFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps detection + USB + BLE alive with the screen off in Yellowknife
 * weather: PARTIAL_WAKE_LOCK, an ongoing notification (score, connection dots, battery % and
 * battery temperature), and service types camera|connectedDevice.
 *
 * The monitoring loop itself lives in AuroraController; this service only keeps the process
 * foreground and mirrors state into the notification.
 */
class AuroraMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var notifJob: Job? = null
    @Volatile private var appliedLang: String? = null
    private val controller get() = (application as AuroraApp).controller

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat()
        acquireWakeLock()
        if (!controller.monitoring.value) controller.launchMonitoring()
        startNotifUpdates()
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val both = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            try {
                startForeground(NOTIF_ID, notification, both)
                return
            } catch (t: Throwable) {
                // e.g. BLUETOOTH_CONNECT not granted → connectedDevice type not allowed; camera only.
                controller.log("FGS(카메라+연결기기) 타입 시작 실패: ${t.message} — 카메라 타입만으로 재시도")
            }
            try {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
                return
            } catch (t: Throwable) {
                controller.log("포그라운드 서비스 시작 실패: ${t.message}")
                stopSelf()
            }
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val s = controller.settingsStore.settings.value
        val t = stringsFor(s.language)
        val d = controller.detection.value
        val bat = controller.battery.value
        val text = buildString {
            if (d != null) append("score ${"%.0f".format(d.score)}/${"%.0f".format(s.threshold)}") else append(t.notifWaiting)
            append(" · ").append(t.notifPhone).append(' ').append(stateDot(controller.phone.state.value.status))
            append(" 6D ").append(stateDot(controller.canon.state.value.status))
            append(" A7M4 ").append(stateDot(controller.sony.state.value.status))
            if (bat != null && bat.percent >= 0) append(t.notifBatteryFmt.format(bat.percent))
            if (bat != null && !bat.tempC.isNaN()) append(" ${"%.1f".format(bat.tempC)}°C")
        }
        val openFlags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            openFlags,
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, AuroraMonitorService::class.java).setAction(ACTION_STOP),
            openFlags,
        )
        return NotificationCompat.Builder(this, AuroraApp.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(t.notifTitle)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openIntent)
            .addAction(R.drawable.ic_notification, t.notifStop, stopIntent)
            .build()
    }

    private fun stateDot(status: LinkStatus): String = when (status) {
        LinkStatus.CONNECTED -> "●"
        LinkStatus.CONNECTING -> "◌"
        LinkStatus.ERROR -> "✕"
        LinkStatus.DISCONNECTED -> "○"
    }

    private fun startNotifUpdates() {
        if (notifJob?.isActive == true) return
        notifJob = serviceScope.launch {
            while (isActive) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val lang = controller.settingsStore.settings.value.language
                if (lang != appliedLang) {
                    appliedLang = lang
                    runCatching { updateChannel(nm, lang) }
                }
                runCatching { nm.notify(NOTIF_ID, buildNotification()) }
                controller.refreshBattery()
                delay(1500L)
            }
        }
    }

    /** Re-creates the same notification channel with the localized name/description. */
    private fun updateChannel(nm: NotificationManager, lang: String) {
        val t = stringsFor(lang)
        val ch = NotificationChannel(AuroraApp.CHANNEL_ID, t.notifChannelName, NotificationManager.IMPORTANCE_LOW).apply {
            description = t.notifChannelDesc
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AuroraTrigger:monitor").apply {
            setReferenceCounted(false)
            // Safety net: releases itself after 12 h if the service dies without onDestroy
            acquire(12 * 60 * 60 * 1000L)
        }
    }

    override fun onDestroy() {
        notifJob?.cancel()
        serviceScope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        controller.onServiceDestroyed()
        super.onDestroy()
    }

    companion object {
        const val NOTIF_ID = 1001
        const val ACTION_START = "com.chanuk.auroratrigger.action.START_MONITOR"
        const val ACTION_STOP = "com.chanuk.auroratrigger.action.STOP_MONITOR"

        fun start(context: Context) {
            val intent = Intent(context, AuroraMonitorService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AuroraMonitorService::class.java))
        }
    }
}
