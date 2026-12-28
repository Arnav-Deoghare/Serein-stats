package com.serein.stats.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.PackageManagerCompat
import androidx.core.content.UnusedAppRestrictionsConstants
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Whether Serein gets to record while it's closed. Phones can stop apps in the background to save
 * battery, and after about ten days of that Android has deleted usage that was never copied.
 */
object Recording {
    private const val DAY = 86_400_000L
    private const val LAST_RUN = "background_ran_at"
    private const val WATCHING_SINCE = "background_watched_since"

    /** [lastRun] is the last recording made while Serein was closed. */
    data class Status(
        val lastRecorded: Long?,
        val lastRun: Long?,
        /** Nothing was recorded in the background for so long that the phone is probably stopping it. */
        val stalled: Boolean,
        /** Battery saving leaves Serein alone. */
        val unrestricted: Boolean,
        /** Android will restrict Serein if it isn't opened for a few months. Null where Android doesn't do that. */
        val pausedWhenUnused: Boolean?,
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("serein_recording", Context.MODE_PRIVATE)

    /** Call after recording from a job or an alarm, not from an open screen. */
    fun ranInBackground(ctx: Context, now: Long = System.currentTimeMillis()) =
        prefs(ctx).edit().putLong(LAST_RUN, now).apply()

    /** From here on a missing background run means something. Only the first call counts. */
    fun startWatching(ctx: Context, now: Long = System.currentTimeMillis()) {
        if (!prefs(ctx).contains(WATCHING_SINCE)) prefs(ctx).edit().putLong(WATCHING_SINCE, now).apply()
    }

    /** The job runs every six hours, but a phone that lies still overnight or for a day can hold it back. */
    fun isStalled(ctx: Context, now: Long = System.currentTimeMillis()): Boolean {
        val since = prefs(ctx).getLong(LAST_RUN, prefs(ctx).getLong(WATCHING_SINCE, now))
        return now - since > 2 * DAY
    }

    suspend fun status(ctx: Context): Status = Status(
        lastRecorded = UsageHelper.lastRecorded(ctx),
        lastRun = prefs(ctx).getLong(LAST_RUN, 0L).takeIf { it > 0 },
        stalled = isStalled(ctx),
        unrestricted = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName),
        pausedWhenUnused = pausedWhenUnused(ctx)
    )

    private suspend fun pausedWhenUnused(ctx: Context): Boolean? = suspendCancellableCoroutine { result ->
        val status = PackageManagerCompat.getUnusedAppRestrictionsStatus(ctx)
        status.addListener({
            result.resume(when (runCatching { status.get() }.getOrNull()) {
                UnusedAppRestrictionsConstants.DISABLED -> false
                UnusedAppRestrictionsConstants.API_30_BACKPORT, UnusedAppRestrictionsConstants.API_30,
                UnusedAppRestrictionsConstants.API_31 -> true
                else -> null
            })
        }, Runnable::run)
    }

    // ── Where to change it ────────────────────────────────────

    /** Samsung keeps its own list of apps it puts to sleep, on top of Android's battery saving. */
    val onSamsung get() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    /** Android's own question whether Serein may run in the background. */
    fun askUnrestricted(ctx: Context) {
        open(ctx, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))) ||
            open(ctx, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) || openAppInfo(ctx)
    }

    fun openBattery(ctx: Context) {
        open(ctx, Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) || openAppInfo(ctx)
    }

    private fun openAppInfo(ctx: Context) =
        open(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))

    private fun open(ctx: Context, intent: Intent): Boolean = try {
        ctx.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) { false } catch (e: SecurityException) { false }
}
