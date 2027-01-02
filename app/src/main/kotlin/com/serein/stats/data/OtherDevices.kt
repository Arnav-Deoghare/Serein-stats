package com.serein.stats.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.serein.devices.Added
import com.serein.devices.AllUse
import com.serein.devices.DeviceException
import com.serein.devices.DeviceKind
import com.serein.devices.DeviceReader
import com.serein.devices.DeviceStore
import com.serein.devices.Sql
import com.serein.devices.allUse
import com.serein.devices.identityCsv
import com.serein.devices.import
import com.serein.devices.readHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** The name someone gave this phone in Android's settings, or else its model. */
fun thisDeviceName(ctx: Context): String =
    Settings.Global.getString(ctx.contentResolver, Settings.Global.DEVICE_NAME)?.trim()?.ifEmpty { null } ?: Build.MODEL ?: "Phone"

fun thisDeviceKind(ctx: Context) = if (ctx.resources.configuration.smallestScreenWidthDp >= 600) DeviceKind.TABLET else DeviceKind.PHONE

/** The history of other devices on this phone. */
object OtherDevices {
    @Volatile private var store: DeviceStore? = null

    /** In a folder that Android leaves out of its own backup, because the other devices have this history themselves. */
    internal fun store(ctx: Context): DeviceStore = store ?: synchronized(this) {
        store ?: DeviceStore(AndroidSql(File(ctx.noBackupFilesDir, "devices.db"))).also { store = it }
    }

    suspend fun load(ctx: Context, first: LocalDate, last: LocalDate): AllUse = withContext(Dispatchers.IO) {
        val store = store(ctx)
        val here = DeviceReader(null, if (thisDeviceKind(ctx) == DeviceKind.TABLET) "This tablet" else "This phone", thisDeviceKind(ctx), null) { from, end -> UsageHelper.getUse(ctx, from, end) }
        allUse(listOf(here) + store.devices().map { DeviceReader(it.id, it.name, it.kind, it.asOf) { from, end -> store.use(it.id, from, end) } }, first, last)
    }

    suspend fun firstDay(ctx: Context): LocalDate? = withContext(Dispatchers.IO) { store(ctx).firstDay() }

    /** For a backup: this phone's id, and a number higher than the last one. */
    internal fun identity(ctx: Context) = store(ctx).let { identityCsv(it.ownId, it.nextRevision()) }

    /** Adds the backup at [uri]. Returns what to tell or ask the person. */
    suspend fun add(ctx: Context, uri: Uri): Added = withContext(Dispatchers.IO) {
        try {
            val input = ctx.contentResolver.openInputStream(uri) ?: throw DeviceException("That file couldn't be opened.")
            val history = input.use { readHistory(it) }
            val starts = UsageHelper.getStarts(ctx, history.visits.minOfOrNull { it.startedAt } ?: 0, history.visits.maxOfOrNull { it.startedAt } ?: 0)
            store(ctx).import(history) { _, _ -> starts }
        } catch (e: DeviceException) {
            Added(e.message.orEmpty())
        } catch (e: java.io.IOException) {
            Added("That file couldn't be opened.")
        }
    }

    suspend fun remove(ctx: Context, id: String) = withContext(Dispatchers.IO) {
        store(ctx).remove(id)
        PhoneSync.removed(ctx, id)
    }

    /** For tests, which each start with their own database. */
    @androidx.annotation.VisibleForTesting
    fun close() = synchronized(this) { store?.close(); store = null }
}

internal class AndroidSql(file: File) : Sql {
    private val db = SQLiteDatabase.openOrCreateDatabase(file, null)

    override fun run(sql: String, vararg values: Any?) = db.execSQL(sql, values)

    override fun <T> rows(sql: String, vararg values: Any?, read: (Sql.Row) -> T): List<T> =
        // Android only takes text here, and text never equals a number unless it's turned back into one.
        db.rawQueryWithFactory({ _, driver, table, query ->
            values.forEachIndexed { i, value -> if (value is Long) query.bindLong(i + 1, value) else query.bindString(i + 1, value.toString()) }
            android.database.sqlite.SQLiteCursor(driver, table, query)
        }, sql, null, "").use { cursor ->
            val row = object : Sql.Row {
                override fun long(column: Int) = cursor.getLong(column)
                override fun text(column: Int): String = cursor.getString(column)
            }
            buildList { while (cursor.moveToNext()) add(read(row)) }
        }

    override fun <T> transaction(work: () -> T): T {
        db.beginTransaction()
        try {
            return work().also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    override fun close() = db.close()
}
