package com.chanuk.auroratrigger.core

import org.json.JSONObject

enum class TriggerMode { AUTO, INTERVAL }

/**
 * All user-adjustable settings, persisted as one JSON string in SharedPreferences.
 * Defaults are a sensible starting point for a dark Yellowknife sky with a phone on a tripod.
 */
data class AppSettings(
    /** UI language: "ko" (default) or "en". */
    val language: String = "ko",
    val mode: TriggerMode = TriggerMode.AUTO,
    // --- Detection ---
    val threshold: Float = 45f,            // aurora score 0..100 that fires a trigger
    val sensitivity: Float = 1.0f,         // 0.5..3.0 score multiplier
    val checkIntervalMs: Long = 3000L,     // detection frame interval (AUTO mode)
    val cooldownSec: Int = 30,             // min seconds between auto triggers
    val intervalMinutes: Int = 5,          // INTERVAL mode period
    val roiTopPct: Int = 0,                // sky ROI, start row (% of frame height)
    val roiBottomPct: Int = 100,           // sky ROI, end row (%)
    val useViolet: Boolean = true,         // add violet/magenta (N2+ / red) contribution
    val baselineAlpha: Float = 0.05f,      // rolling baseline adaptation per frame (0.01..0.20)
    // --- Trigger targets ---
    val targetPhone: Boolean = true,
    val targetCanon: Boolean = true,
    val targetSony: Boolean = true,
    // --- Phone camera exposure ---
    val phoneManualExposure: Boolean = true,
    val phoneDetectExposureMs: Int = 500,
    val phoneDetectIso: Int = 1600,
    val phonePhotoExposureMs: Int = 2000,
    val phonePhotoIso: Int = 1600,
    // --- Canon EOS 6D ---
    val canonAf: Boolean = false,          // false = MF (RemoteReleaseOn param2 = 1)
    val canonBulbHoldMs: Int = 0,          // 0 = normal release; >0 = hold full-press (Bulb mode)
    // --- Sony A7M4 ---
    val sonyHalfPress: Boolean = true,     // include half-press (focus) step 0x0107 / 0x0106
    val sonyHoldMs: Int = 400,             // full-press hold, >= 350 ms
    // --- Power ---
    val oledPowerSave: Boolean = false,    // pure-black overlay after 15 s idle
    // --- Instant QR share ---
    val shareUseExternal: Boolean = false, // false = local phone server QR, true = external link QR
    val shareExternalUrl: String = "",     // optional custom URL (e.g. Google Drive folder) shown as QR
) {
    fun toJson(): String = JSONObject().apply {
        put("language", language)
        put("mode", mode.name)
        put("threshold", threshold.toDouble())
        put("sensitivity", sensitivity.toDouble())
        put("checkIntervalMs", checkIntervalMs)
        put("cooldownSec", cooldownSec)
        put("intervalMinutes", intervalMinutes)
        put("roiTopPct", roiTopPct)
        put("roiBottomPct", roiBottomPct)
        put("useViolet", useViolet)
        put("baselineAlpha", baselineAlpha.toDouble())
        put("targetPhone", targetPhone)
        put("targetCanon", targetCanon)
        put("targetSony", targetSony)
        put("phoneManualExposure", phoneManualExposure)
        put("phoneDetectExposureMs", phoneDetectExposureMs)
        put("phoneDetectIso", phoneDetectIso)
        put("phonePhotoExposureMs", phonePhotoExposureMs)
        put("phonePhotoIso", phonePhotoIso)
        put("canonAf", canonAf)
        put("canonBulbHoldMs", canonBulbHoldMs)
        put("sonyHalfPress", sonyHalfPress)
        put("sonyHoldMs", sonyHoldMs)
        put("oledPowerSave", oledPowerSave)
        put("shareUseExternal", shareUseExternal)
        put("shareExternalUrl", shareExternalUrl)
    }.toString()

    companion object {
        private val DEFAULTS = AppSettings()

        fun fromJson(json: String?): AppSettings {
            if (json.isNullOrBlank()) return DEFAULTS
            return try {
                val o = JSONObject(json)
                val d = DEFAULTS
                AppSettings(
                    language = if (o.optString("language", d.language).lowercase() == "en") "en" else "ko",
                    mode = runCatching { TriggerMode.valueOf(o.optString("mode", d.mode.name)) }.getOrDefault(d.mode),
                    threshold = o.optDouble("threshold", d.threshold.toDouble()).toFloat(),
                    sensitivity = o.optDouble("sensitivity", d.sensitivity.toDouble()).toFloat(),
                    checkIntervalMs = o.optLong("checkIntervalMs", d.checkIntervalMs),
                    cooldownSec = o.optInt("cooldownSec", d.cooldownSec),
                    intervalMinutes = o.optInt("intervalMinutes", d.intervalMinutes),
                    roiTopPct = o.optInt("roiTopPct", d.roiTopPct),
                    roiBottomPct = o.optInt("roiBottomPct", d.roiBottomPct),
                    useViolet = o.optBoolean("useViolet", d.useViolet),
                    baselineAlpha = o.optDouble("baselineAlpha", d.baselineAlpha.toDouble()).toFloat(),
                    targetPhone = o.optBoolean("targetPhone", d.targetPhone),
                    targetCanon = o.optBoolean("targetCanon", d.targetCanon),
                    targetSony = o.optBoolean("targetSony", d.targetSony),
                    phoneManualExposure = o.optBoolean("phoneManualExposure", d.phoneManualExposure),
                    phoneDetectExposureMs = o.optInt("phoneDetectExposureMs", d.phoneDetectExposureMs),
                    phoneDetectIso = o.optInt("phoneDetectIso", d.phoneDetectIso),
                    phonePhotoExposureMs = o.optInt("phonePhotoExposureMs", d.phonePhotoExposureMs),
                    phonePhotoIso = o.optInt("phonePhotoIso", d.phonePhotoIso),
                    canonAf = o.optBoolean("canonAf", d.canonAf),
                    canonBulbHoldMs = o.optInt("canonBulbHoldMs", d.canonBulbHoldMs),
                    sonyHalfPress = o.optBoolean("sonyHalfPress", d.sonyHalfPress),
                    sonyHoldMs = o.optInt("sonyHoldMs", d.sonyHoldMs),
                    oledPowerSave = o.optBoolean("oledPowerSave", d.oledPowerSave),
                    shareUseExternal = o.optBoolean("shareUseExternal", d.shareUseExternal),
                    shareExternalUrl = o.optString("shareExternalUrl", d.shareExternalUrl),
                )
            } catch (t: Throwable) {
                DEFAULTS
            }
        }
    }
}
