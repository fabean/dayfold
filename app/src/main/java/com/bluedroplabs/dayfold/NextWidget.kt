package com.bluedroplabs.dayfold

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class NextWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val action = Intent(context, NextWidget::class.java).setAction(NEXT)
        val next = PendingIntent.getBroadcast(context, 0, action, PendingIntent.FLAG_IMMUTABLE)
        val views = RemoteViews(context.packageName, R.layout.next_widget)
        views.setOnClickPendingIntent(R.id.next, next)
        manager.updateAppWidget(ids, views)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == NEXT) Library(context).advance()
        else super.onReceive(context, intent)
    }

    private companion object {
        const val NEXT = "com.bluedroplabs.dayfold.NEXT"
    }
}
