package com.ririv.infinity.floatingchat

import android.app.*
import android.content.Intent
import android.os.IBinder

/** 只维持用户主动开启的悬浮窗口，不在进程重启后静默恢复会话。 */
class FloatingChatService : Service() {
    interface WidgetHost {
        fun onFloatingWidgetTapped()
        fun onFloatingServiceStopped()
    }

    companion object {
        internal var onStopped: (() -> Unit)? = null
        private const val CHANNEL = "floating-chat"
        const val ACTION_OPEN_WIDGET = "com.ririv.infinity.floatingchat.OPEN_WIDGET"
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.floating_chat_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val close = PendingIntent.getService(this, 0, Intent(this, javaClass).setAction("close"), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(getString(R.string.floating_chat_notification))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.floating_chat_close), close).build())
            .build()
        if (android.os.Build.VERSION.SDK_INT >= 34)
            startForeground(42, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(42, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "close" -> stopSelf()
            ACTION_OPEN_WIDGET -> (application as WidgetHost).onFloatingWidgetTapped()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        val stopped = onStopped
        onStopped = null
        stopped?.invoke()
        (application as WidgetHost).onFloatingServiceStopped()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
