package com.example.sleepguard

import android.service.notification.NotificationListenerService

/**
 * 비어 있는 서비스입니다.
 * 사용자가 "알림 접근"을 허용하면, 앱이 MediaSessionManager로
 * 현재 재생 중인 미디어 세션(유튜브 등)을 조회할 수 있게 됩니다.
 */
class MediaNotificationListener : NotificationListenerService()
