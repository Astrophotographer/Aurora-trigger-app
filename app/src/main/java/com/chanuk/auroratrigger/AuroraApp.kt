package com.chanuk.auroratrigger

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.chanuk.auroratrigger.camera.PhoneCameraController
import com.chanuk.auroratrigger.canon.CanonPtpController
import com.chanuk.auroratrigger.core.AuroraController
import com.chanuk.auroratrigger.core.SettingsStore
import com.chanuk.auroratrigger.sony.SonyBleController

class AuroraApp : Application() {

    lateinit var settingsStore: SettingsStore
        private set
    lateinit var controller: AuroraController
        private set

    override fun onCreate() {
        super.onCreate()
        settingsStore = SettingsStore(this)
        val phone = PhoneCameraController(this)
        val canon = CanonPtpController(this)
        val sony = SonyBleController(this)
        controller = AuroraController(this, settingsStore, phone, canon, sony)
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    companion object {
        const val CHANNEL_ID = "aurora_monitor"
    }
}
