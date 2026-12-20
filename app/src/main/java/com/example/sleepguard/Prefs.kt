package com.example.sleepguard

import android.content.Context

/** 설정값은 기기 안에만 저장됩니다. */
object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun sleepMode(c: Context): Boolean = sp(c).getBoolean("sleep_mode", false)
    fun setSleepMode(c: Context, v: Boolean) = sp(c).edit().putBoolean("sleep_mode", v).apply()

    fun timeoutMin(c: Context): Int = sp(c).getInt("timeout_min", 15)
    fun setTimeoutMin(c: Context, v: Int) = sp(c).edit().putInt("timeout_min", v).apply()
}
