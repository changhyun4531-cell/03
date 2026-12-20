package com.example.sleepguard

import android.accessibilityservice.AccessibilityService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.session.MediaSessionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent

class LockAccessibilityService : AccessibilityService() {

    companion object {
        const val YOUTUBE_PACKAGE = "com.google.android.youtube"
        const val ACTION_EXTEND = "com.example.sleepguard.EXTEND"
        private const val CHANNEL_ID = "warn"
        private const val NOTI_ID = 1
        private const val WARN_BEFORE_MS = 60_000L
        private const val EXTEND_MIN = 15

        @Volatile
        var instance: LockAccessibilityService? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var foregroundPackage: String? = null
    private var deadlineMs = 0L

    /** 타이머가 돌고 있는지 */
    var running = false
        private set
    /** 30초 테스트 중인지 */
    var testMode = false
        private set
    var lastResult: String = ""
        private set
    var interactionCount = 0
        private set
    var lastInteractionMs = 0L
        private set

    private val warnRunnable = Runnable { showWarning() }
    private val endRunnable = Runnable {
        running = false
        fire()
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_EXTEND -> extend()
                Intent.ACTION_SCREEN_OFF -> {
                    foregroundPackage = null
                    cancelAll()
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        createChannel()
        val filter = IntentFilter().apply {
            addAction(ACTION_EXTEND)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receiver, filter)
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cancelAll()
        try {
            unregisterReceiver(receiver)
        } catch (e: IllegalArgumentException) {
            // 이미 해제됨
        }
        instance = null
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    // ───────────── 이벤트 처리 ─────────────

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString()

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg == null || pkg == "com.android.systemui" || pkg.contains("inputmethod")) return
                if (pkg != foregroundPackage) {
                    foregroundPackage = pkg
                    if (pkg == YOUTUBE_PACKAGE) {
                        onYoutubeActive(countAsInteraction = false)
                    } else {
                        cancelSleepTimer()
                    }
                }
            }

            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                if (pkg == YOUTUBE_PACKAGE) {
                    foregroundPackage = YOUTUBE_PACKAGE
                    onYoutubeActive(countAsInteraction = true)
                }
            }

            // 터치 이벤트는 패키지 정보가 없을 수 있어, 유튜브가 앞에 있을 때만 인정
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_END -> {
                if (foregroundPackage == YOUTUBE_PACKAGE) {
                    onYoutubeActive(countAsInteraction = true)
                }
            }
        }
    }

    private fun onYoutubeActive(countAsInteraction: Boolean) {
        if (countAsInteraction) {
            interactionCount++
            lastInteractionMs = SystemClock.elapsedRealtime()
        }
        if (testMode && running) return // 테스트 중에는 건드리지 않음
        if (!Prefs.sleepMode(this)) return
        cancelWarning()
        scheduleAt(SystemClock.elapsedRealtime() + Prefs.timeoutMin(this) * 60_000L, warn = true)
    }

    // ───────────── 타이머 ─────────────

    private fun scheduleAt(deadline: Long, warn: Boolean) {
        handler.removeCallbacks(warnRunnable)
        handler.removeCallbacks(endRunnable)
        deadlineMs = deadline
        running = true
        val delay = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0)
        handler.postDelayed(endRunnable, delay)
        if (warn && delay > WARN_BEFORE_MS) {
            handler.postDelayed(warnRunnable, delay - WARN_BEFORE_MS)
        }
    }

    private fun cancelAll() {
        handler.removeCallbacks(warnRunnable)
        handler.removeCallbacks(endRunnable)
        running = false
        testMode = false
        cancelWarning()
    }

    /** 취침 모드 타이머만 취소 (테스트 중이면 유지) */
    private fun cancelSleepTimer() {
        if (testMode && running) return
        cancelAll()
    }

    /** 앱 화면에서 설정(취침 모드, 시간)을 바꿨을 때 호출 */
    fun onSettingsChanged() {
        if (testMode && running) return
        if (!Prefs.sleepMode(this)) {
            cancelAll()
        } else if (foregroundPackage == YOUTUBE_PACKAGE) {
            cancelWarning()
            scheduleAt(SystemClock.elapsedRealtime() + Prefs.timeoutMin(this) * 60_000L, warn = true)
        }
    }

    fun startTest(seconds: Int) {
        cancelAll()
        testMode = true
        lastResult = ""
        scheduleAt(SystemClock.elapsedRealtime() + seconds * 1000L, warn = false)
    }

    fun cancelTest() {
        if (testMode) {
            cancelAll()
            lastResult = "테스트를 취소했습니다."
        }
    }

    private fun extend() {
        cancelWarning()
        scheduleAt(SystemClock.elapsedRealtime() + EXTEND_MIN * 60_000L, warn = true)
        lastResult = "${EXTEND_MIN}분 연장했습니다."
    }

    fun remainingSeconds(): Int {
        if (!running) return 0
        val left = deadlineMs - SystemClock.elapsedRealtime()
        return ((left + 999) / 1000).toInt().coerceAtLeast(0)
    }

    // ───────────── 종료 동작 ─────────────

    private fun fire() {
        val wasTest = testMode
        testMode = false
        cancelWarning()

        if (foregroundPackage != YOUTUBE_PACKAGE) {
            lastResult = "유튜브 화면이 아니어서 실행하지 않았습니다. (현재 앱: ${foregroundPackage ?: "알 수 없음"})"
            return
        }

        val pausedCount = pauseYoutube()
        if (!wasTest) Prefs.setSleepMode(this, false) // 한 번 실행 후 취침 모드 해제

        // 일시정지 명령이 전달될 시간을 잠깐 준 뒤 화면을 잠급니다.
        handler.postDelayed({
            val locked = performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            lastResult = "일시정지 명령 ${pausedCount}개 전송 / 화면 잠금 " +
                if (locked) "성공" else "실패"
        }, 500)
    }

    /** 유튜브 미디어 세션에만 일시정지를 보냅니다. 보낸 개수를 반환(권한 없으면 0). */
    private fun pauseYoutube(): Int {
        return try {
            val manager = getSystemService(MediaSessionManager::class.java)
            val listener = ComponentName(this, MediaNotificationListener::class.java)
            val sessions = manager.getActiveSessions(listener)
                .filter { it.packageName == YOUTUBE_PACKAGE }
            sessions.forEach { it.transportControls.pause() }
            sessions.size
        } catch (e: SecurityException) {
            0 // 알림 접근 권한이 꺼져 있음
        }
    }

    // ───────────── 알림 ─────────────

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_HIGH
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun showWarning() {
        val extendIntent = Intent(ACTION_EXTEND).setPackage(packageName)
        val pending = PendingIntent.getBroadcast(
            this, 0, extendIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        @Suppress("DEPRECATION")
        val notification = android.app.Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle(getString(R.string.warn_title))
            .setContentText(getString(R.string.warn_text))
            .setAutoCancel(true)
            .addAction(android.R.drawable.ic_media_play, getString(R.string.warn_extend), pending)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTI_ID, notification)
    }

    private fun cancelWarning() {
        getSystemService(NotificationManager::class.java).cancel(NOTI_ID)
    }
}
