package com.example.georeminder

import android.app.Application
import android.preference.PreferenceManager
import androidx.appcompat.app.AppCompatDelegate

class GeoReminderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val saved = PreferenceManager.getDefaultSharedPreferences(this)
            .getInt(PREF_NIGHT_MODE, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        AppCompatDelegate.setDefaultNightMode(saved)
    }

    companion object {
        const val PREF_NIGHT_MODE = "night_mode"
    }
}
