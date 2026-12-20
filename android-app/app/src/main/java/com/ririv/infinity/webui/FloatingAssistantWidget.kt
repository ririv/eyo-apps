package com.ririv.infinity.webui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.ririv.infinity.R
import com.ririv.infinity.floatingchat.FloatingChatService

/** 只有用户点击 RemoteViews 时才启动悬浮服务；Widget 刷新不启动任何会话。 */
class FloatingAssistantWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, widgetIds: IntArray) {
        val intent = Intent(context, FloatingChatService::class.java).setAction(FloatingChatService.ACTION_OPEN_WIDGET)
        val open = PendingIntent.getForegroundService(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        for (id in widgetIds) {
            manager.updateAppWidget(id, RemoteViews(context.packageName, R.layout.floating_assistant_widget).apply {
                setOnClickPendingIntent(R.id.floating_widget_button, open)
            })
        }
    }
}
