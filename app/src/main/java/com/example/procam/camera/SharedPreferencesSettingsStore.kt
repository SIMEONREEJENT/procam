package com.example.procam.camera

import android.content.Context

/**
 * Zero-dependency persistence adapter implementing [SettingsStore] via SharedPreferences.
 * Swap with a DataStore-backed implementation behind [SettingsStore] if DataStore is approved.
 */
class SharedPreferencesSettingsStore(context: Context) : SettingsStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): PersistedCameraSettings {
        val map = prefs.all.mapNotNull { (k, v) ->
            (v as? String)?.let { k to it }
        }.toMap()
        return SettingsCodec.fromMap(map)
    }

    override fun save(settings: PersistedCameraSettings) {
        val editor = prefs.edit()
        editor.clear()
        SettingsCodec.toMap(settings).forEach { (k, v) -> editor.putString(k, v) }
        editor.apply()
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS_NAME = "procam_settings"
    }
}
