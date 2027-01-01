package com.serein.stats.worker

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.serein.stats.R
import com.serein.stats.data.AppTimer
import com.serein.stats.data.Recording
import com.serein.stats.data.UsageHelper
import com.serein.stats.ui.MainActivity
import com.serein.stats.ui.fmt
import com.serein.stats.ui.getPrefs
import com.serein.stats.widget.TodayWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/**
 * Warns when an app, a category or the whole day gets close to its daily limit and again when it reaches it.
 * It never blocks an app.
 *
 * Android doesn't tell apps like Serein when another app opens, so Serein looks at the usage log at the
 * earliest moment a limit could be reached. While the app is on screen that is exact. While it isn't,
 * Serein looks every ten minutes at most, so an app opened with little time left can be warned about
 * up to ten minutes late. The same looks keep the home screen widget up to date. The alarms never wake the phone: with the display off nothing is being used.
 */
object Timers {
    private const val CHANNEL = "timers"
    private const val MINUTE = 60_000L
    private const val WHILE_CLOSED = 10 * MINUTE
    private const val WIDGET = 15 * MINUTE
    private const val EARLY = 5

    private enum class Warning { NONE, SOON, REACHED }

    fun canNotify(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    /** The early warning is left out for short limits, where it would come almost at once. */
    private fun warnsEarly(timer: AppTimer) = timer.limitMinutes >= 3 * EARLY

    private fun dueNow(timer: AppTimer) = when {
        timer.left <= 0 -> Warning.REACHED
        warnsEarly(timer) && timer.left <= EARLY * MINUTE -> Warning.SOON
        else -> Warning.NONE
    }

    /** Records usage, gives any warnings that are due, updates the widget, and plans the next look. */
    suspend fun check(ctx: Context) {
        UsageHelper.sync(ctx)
        val timers = UsageHelper.getTimers(ctx)
        timers.forEach { timer ->
            val due = dueNow(timer)
            if (due > given(ctx, timer)) {
                remember(ctx, timer, due)
                notify(ctx, timer, due)
            }
        }
        plan(ctx, timers)
        TodayWidget.refresh(ctx)
        planWidget(ctx)
    }

    /** Sets or removes a limit. What is already used up by then needs no warning, since it is on screen. */
    suspend fun set(ctx: Context, target: String, minutes: Int) {
        UsageHelper.setTimer(ctx, target, minutes)
        val timers = UsageHelper.getTimers(ctx)
        timers.firstOrNull { it.target == target }?.let { remember(ctx, it, dueNow(it)) }
        plan(ctx, timers)
    }

    // The day and the limit are part of what is remembered, so a new day or a new limit starts over.
    private fun key(timer: AppTimer) = "timer_warned_${timer.target}"
    private fun stamp(timer: AppTimer) = "${LocalDate.now()} ${timer.limitMinutes} "

    private fun given(ctx: Context, timer: AppTimer): Warning {
        val saved = ctx.getPrefs().getString(key(timer), null) ?: return Warning.NONE
        return if (saved.startsWith(stamp(timer))) Warning.valueOf(saved.removePrefix(stamp(timer))) else Warning.NONE
    }

    private fun remember(ctx: Context, timer: AppTimer, warning: Warning) =
        ctx.getPrefs().edit().putString(key(timer), stamp(timer) + warning.name).apply()

    private fun alarm(ctx: Context, request: Int) = PendingIntent.getBroadcast(ctx, request, Intent(ctx, TimerReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** The widget has its own alarm. An alarm that came due with the display off goes off once the phone is awake. */
    private fun planWidget(ctx: Context) {
        val alarms = ctx.getSystemService(AlarmManager::class.java)
        if (TodayWidget.isPlaced(ctx)) alarms.set(AlarmManager.RTC, System.currentTimeMillis() + WIDGET, alarm(ctx, 1))
        else alarms.cancel(alarm(ctx, 1))
    }

    private fun plan(ctx: Context, timers: List<AppTimer>) {
        val alarms = ctx.getSystemService(AlarmManager::class.java)
        val alarm = alarm(ctx, 0)
        if (timers.isEmpty()) {
            alarms.cancel(alarm)
            return
        }
        val now = System.currentTimeMillis()
        val midnight = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val next = timers.minOf { timer ->
            val untilWarning = when (given(ctx, timer)) {
                Warning.NONE -> if (warnsEarly(timer)) timer.left - EARLY * MINUTE else timer.left
                Warning.SOON -> timer.left
                Warning.REACHED -> return@minOf midnight + WHILE_CLOSED
            }
            // A moment later, so the limit has really been passed by then.
            now + 1_000 + if (timer.openNow) untilWarning else maxOf(untilWarning, WHILE_CLOSED)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
            alarms.setExact(AlarmManager.RTC, next, alarm)
        } else {
            alarms.set(AlarmManager.RTC, next, alarm)
        }
    }

    private fun notify(ctx: Context, timer: AppTimer, warning: Warning) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Timers", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val limit = fmt(timer.limitMinutes.toLong())
        val used = fmt(timer.used / MINUTE)
        val usedText = when {
            timer.isTotal -> "You've been on your phone for $used today."
            timer.category != null -> "You've used these apps for $used today."
            else -> "You've used it for $used today."
        }
        NotificationManagerCompat.from(ctx).notify(timer.target.hashCode(), NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_timer)
            .setContentTitle(if (warning == Warning.REACHED) "${timer.label} limit reached"
                else "${fmt((timer.left + MINUTE - 1) / MINUTE)} left for ${if (timer.isTotal) "today" else timer.label}")
            .setContentText(if (warning == Warning.REACHED) "$usedText Your limit is $limit."
                else "Your limit is $limit a day.")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
    }
}

/** Runs [Timers.check] when its alarm goes off, and after a restart or an update, which clear alarms. */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (!UsageHelper.hasPermission(ctx)) {
                    TodayWidget.refresh(ctx.applicationContext)
                    return@launch
                }
                Timers.check(ctx.applicationContext)
                Recording.ranInBackground(ctx.applicationContext)
            } catch (e: Exception) {
                // The next scheduled snapshot plans the timers again.
            } finally {
                pending.finish()
            }
        }
    }
}
