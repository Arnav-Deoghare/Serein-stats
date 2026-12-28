package com.serein.stats.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.drawable.toBitmap
import com.serein.stats.R
import com.serein.stats.data.DayUsage
import com.serein.stats.data.Recording
import com.serein.stats.data.UsageHelper
import com.serein.stats.ui.MainActivity
import com.serein.stats.ui.fmt
import com.serein.stats.ui.fmtTime
import com.serein.stats.worker.Timers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Date

/**
 * Today's screen time and most used apps on the home screen. [Timers] plans the updates: while the
 * phone is in use, and never by waking it.
 */
class TodayWidget : AppWidgetProvider() {

    /** Runs when a widget is added, and after the phone restarts. */
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) = inBackground(ctx) {
        // Records first, which also draws the widgets.
        if (UsageHelper.hasPermission(it)) {
            Timers.check(it)
            Recording.ranInBackground(it)
        } else refresh(it)
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        inBackground(ctx) { refresh(it) }

    private fun inBackground(ctx: Context, work: suspend (Context) -> Unit) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                work(ctx.applicationContext)
            } catch (e: Exception) {
                // The next planned update tries again.
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val MOST_APPS = 5
        private const val DEFAULT_HEIGHT = 170
        // In dp, as laid out in widget_today.xml and widget_app.xml.
        private const val HEADER_HEIGHT = 88
        private const val APP_HEIGHT = 27

        private fun ids(ctx: Context): IntArray = AppWidgetManager.getInstance(ctx)
            ?.getAppWidgetIds(ComponentName(ctx, TodayWidget::class.java)) ?: IntArray(0)

        fun isPlaced(ctx: Context) = ids(ctx).isNotEmpty()

        /** Draws every widget again from what is saved. */
        suspend fun refresh(ctx: Context) {
            val ids = ids(ctx)
            if (ids.isEmpty()) return
            val today = if (UsageHelper.hasPermission(ctx)) UsageHelper.getDay(ctx, UsageHelper.startOfToday()) else null
            val manager = AppWidgetManager.getInstance(ctx)
            ids.forEach { id ->
                // Launchers give the height in portrait as the largest one.
                val height = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
                manager.updateAppWidget(id, views(ctx, today, appsThatFit(height)))
            }
        }

        internal fun appsThatFit(height: Int): Int =
            (((if (height > 0) height else DEFAULT_HEIGHT) - HEADER_HEIGHT) / APP_HEIGHT).coerceIn(0, MOST_APPS)

        /** [today] is null when Serein isn't allowed to read usage. */
        internal fun views(ctx: Context, today: DayUsage?, count: Int, now: Long = System.currentTimeMillis()): RemoteViews {
            val views = RemoteViews(ctx.packageName, R.layout.widget_today)
            views.setOnClickPendingIntent(R.id.widget, PendingIntent.getActivity(ctx, 0,
                Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            views.removeAllViews(R.id.widget_apps)
            if (today == null) {
                views.setTextViewText(R.id.widget_total, "Serein")
                views.setTextViewText(R.id.widget_updated, "Open to allow usage access")
                return views
            }
            views.setTextViewText(R.id.widget_total, fmt(today.minutes))
            views.setTextViewText(R.id.widget_updated, "Updated ${DateFormat.getTimeFormat(ctx).format(Date(now))}")
            today.apps.take(count).forEach { app ->
                val row = RemoteViews(ctx.packageName, R.layout.widget_app)
                row.setTextViewText(R.id.widget_app_name, app.label)
                row.setTextViewText(R.id.widget_app_time, fmtTime(app.millis))
                val size = (20 * ctx.resources.displayMetrics.density).toInt()
                val icon = runCatching { ctx.packageManager.getApplicationIcon(app.packageName).toBitmap(size, size) }.getOrNull()
                if (icon != null) row.setImageViewBitmap(R.id.widget_app_icon, icon)
                else row.setViewVisibility(R.id.widget_app_icon, View.INVISIBLE)
                views.addView(R.id.widget_apps, row)
            }
            return views
        }
    }
}
