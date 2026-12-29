package com.chanuk.auroratrigger.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** SharedPreferences-backed settings store exposed as a StateFlow for Compose. */
class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(AppSettings.fromJson(prefs.getString(KEY_SETTINGS, null)))
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        if (next == _settings.value) return
        _settings.value = next
        prefs.edit().putString(KEY_SETTINGS, next.toJson()).apply()
    }

    /** Switches the UI language between "ko" and "en"; the whole Compose UI recomposes instantly. */
    fun setLanguage(lang: String) {
        val normalized = if (lang.lowercase() == "en") "en" else "ko"
        update { it.copy(language = normalized) }
    }

    fun toggleLanguage() {
        setLanguage(if (_settings.value.language == "en") "ko" else "en")
    }

    fun reset() {
        _settings.value = AppSettings()
        prefs.edit().remove(KEY_SETTINGS).apply()
    }

    companion object {
        private const val PREFS_NAME = "aurora_settings"
        private const val KEY_SETTINGS = "settings_json"
    }
}
