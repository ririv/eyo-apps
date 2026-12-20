package com.ririv.infinity.androiddeviceapi.apis

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner

object NotificationApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val notificationId = intent.getIntExtra(ApiContract.EXTRA_NOTIFICATION_ID, DEFAULT_NOTIFICATION_ID)
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (intent.getBooleanExtra(ApiContract.EXTRA_REMOVE, false)) {
            notificationManager.cancel(notificationId)
            ResultReturner.returnPlainText(receiver, intent, "$notificationId\n")
            return
        }

        val title = intent.getStringExtra(ApiContract.EXTRA_TITLE)
        val content = intent.getStringExtra(ApiContract.EXTRA_CONTENT)
        if (title.isNullOrBlank() || content.isNullOrBlank()) {
            ResultReturner.returnPlainText(receiver, intent, "Notification title and content are required\n")
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ResultReturner.returnPlainText(receiver, intent, "POST_NOTIFICATIONS permission is not granted\n")
            return
        }

        ResultReturner.returnData(receiver, intent) { out ->
            val channelId = intent.getStringExtra(ApiContract.EXTRA_CHANNEL_ID).orEmpty().ifBlank { DEFAULT_CHANNEL_ID }
            val channelName = intent.getStringExtra(ApiContract.EXTRA_CHANNEL_NAME).orEmpty().ifBlank { DEFAULT_CHANNEL_NAME }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(channelId, channelName, intent.readImportance())
                notificationManager.createNotificationChannel(channel)
            }

            val builder = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(content)
                .setPriority(intent.readPriority())
                .setOngoing(intent.getBooleanExtra(ApiContract.EXTRA_ONGOING, false))
                .setOnlyAlertOnce(intent.getBooleanExtra(ApiContract.EXTRA_ALERT_ONCE, false))
                .setAutoCancel(!intent.getBooleanExtra(ApiContract.EXTRA_ONGOING, false))

            val bigText = intent.getStringExtra(ApiContract.EXTRA_BIG_TEXT)
            if (!bigText.isNullOrBlank()) {
                builder.setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            } else {
                builder.setStyle(NotificationCompat.BigTextStyle().bigText(content))
            }

            notificationManager.notify(notificationId, builder.build())
            out.print(notificationId)
        }
    }

    private fun Intent.readPriority(): Int = when (getStringExtra(ApiContract.EXTRA_PRIORITY)) {
        "max" -> NotificationCompat.PRIORITY_MAX
        "high" -> NotificationCompat.PRIORITY_HIGH
        "low" -> NotificationCompat.PRIORITY_LOW
        "min" -> NotificationCompat.PRIORITY_MIN
        else -> NotificationCompat.PRIORITY_DEFAULT
    }

    private fun Intent.readImportance(): Int = when (getStringExtra(ApiContract.EXTRA_PRIORITY)) {
        "max", "high" -> NotificationManager.IMPORTANCE_HIGH
        "low" -> NotificationManager.IMPORTANCE_LOW
        "min" -> NotificationManager.IMPORTANCE_MIN
        else -> NotificationManager.IMPORTANCE_DEFAULT
    }

    private const val DEFAULT_CHANNEL_ID = "infinity-agent"
    private const val DEFAULT_CHANNEL_NAME = "Eyo Agent"
    private const val DEFAULT_NOTIFICATION_ID = 1001
}
