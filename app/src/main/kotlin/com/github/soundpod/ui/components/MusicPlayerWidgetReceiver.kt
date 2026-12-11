package com.github.soundpod.ui.components

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import com.github.soundpod.service.PlayerService
import com.github.soundpod.service.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MusicPlayerWidgetReceiver : GlanceAppWidgetReceiver() {

    override val glanceAppWidget: GlanceAppWidget = MusicPlayerWidget()

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)

        if (PlayerService.isRunning) {
            val syncIntent = Intent(PlayerService.ACTION_SYNC_WIDGET).apply {
                setPackage(context.packageName)
            }
            context.sendBroadcast(syncIntent)
        } else {
            val pendingResult = goAsync()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    WidgetUpdater.syncFromPreferences(context)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }
}
