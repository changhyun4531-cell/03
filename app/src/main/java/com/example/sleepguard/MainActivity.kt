package com.example.sleepguard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            updateUi()
            handler.postDelayed(this, 500)
        }
    }

    private lateinit var statusAccessibility: TextView
    private lateinit var statusNotification: TextView
    private lateinit var permNeeded: TextView
    private lateinit var countdown: TextView
    private lateinit var interaction: TextView
    private lateinit var result: TextView
    private lateinit var switchSleep: Switch
    private lateinit var timeoutGroup: RadioGroup

    private val radioToMin = mapOf(R.id.radio5 to 5, R.id.radio10 to 10, R.id.radio15 to 15, R.id.radio30 to 30)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusAccessibility = findViewById(R.id.statusAccessibility)
        statusNotification = findViewById(R.id.statusNotification)
        permNeeded = findViewById(R.id.permNeeded)
        countdown = findViewById(R.id.countdown)
        interaction = findViewById(R.id.interaction)
        result = findViewById(R.id.result)
        switchSleep = findViewById(R.id.switchSleep)
        timeoutGroup = findViewById(R.id.timeoutGroup)

        // 저장된 시간 불러오기 (리스너 등록 전에 체크)
        val savedMin = Prefs.timeoutMin(this)
        timeoutGroup.check(radioToMin.entries.firstOrNull { it.value == savedMin }?.key ?: R.id.radio15)
        timeoutGroup.setOnCheckedChangeListener { _, checkedId ->
            radioToMin[checkedId]?.let {
                Prefs.setTimeoutMin(this, it)
                LockAccessibilityService.instance?.onSettingsChanged()
            }
        }

        switchSleep.setOnClickListener {
            Prefs.setSleepMode(this, switchSleep.isChecked)
            LockAccessibilityService.instance?.onSettingsChanged()
        }

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.btnNotification).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        findViewById<Button>(R.id.btnStart).setOnClickListener {
            LockAccessibilityService.instance?.startTest(30)
        }
        findViewById<Button>(R.id.btnCancel).setOnClickListener {
            LockAccessibilityService.instance?.cancelTest()
        }

        // Android 13 이상: 종료 예고 알림 권한 요청
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        switchSleep.isChecked = Prefs.sleepMode(this)
        handler.post(refresh)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresh)
    }

    private fun isNotificationAccessEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        return enabled?.contains(packageName) == true
    }

    private fun updateUi() {
        val service = LockAccessibilityService.instance
        val accessibilityOn = service != null
        val notificationOn = isNotificationAccessEnabled()

        statusAccessibility.text = "접근성: " + if (accessibilityOn) "켜짐 ✅" else "꺼짐 ❌"
        statusNotification.text = "알림 접근: " + if (notificationOn) "켜짐 ✅" else "꺼짐 ❌"
        permNeeded.visibility = if (accessibilityOn && notificationOn) View.GONE else View.VISIBLE

        // 취침 모드가 자동으로 꺼졌을 때 스위치도 맞춰줌
        val sleepOn = Prefs.sleepMode(this)
        if (switchSleep.isChecked != sleepOn) switchSleep.isChecked = sleepOn

        countdown.text = when {
            service?.running == true && service.testMode -> "테스트 ${service.remainingSeconds()}초 남음"
            service?.running == true -> {
                val s = service.remainingSeconds()
                "종료까지 %d:%02d".format(s / 60, s % 60)
            }
            sleepOn -> "유튜브 조작 대기 중"
            else -> "취침 모드 꺼짐"
        }

        // 조작 감지가 실제로 되는지 눈으로 확인하는 용도
        interaction.text = if (service == null) "" else {
            val last = service.lastInteractionMs
            val ago = if (last == 0L) "없음" else "${(SystemClock.elapsedRealtime() - last) / 1000}초 전"
            "유튜브 조작 감지: ${service.interactionCount}회 (마지막: $ago)"
        }

        result.text = service?.lastResult?.let { if (it.isEmpty()) "" else "결과: $it" } ?: ""
    }
}
