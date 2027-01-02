package com.serein.desktop.data

import com.serein.desktop.onMac
import com.serein.desktop.thisComputer
import com.serein.devices.Added
import com.serein.devices.AllUse
import com.serein.devices.DeviceException
import com.serein.devices.DeviceKind
import com.serein.devices.DeviceReader
import com.serein.devices.DeviceStore
import com.serein.devices.Sql
import com.serein.devices.allUse
import com.serein.devices.import
import com.serein.devices.readHistory
import java.io.File
import java.net.InetAddress
import java.sql.DriverManager
import java.time.LocalDate
import java.time.ZoneId

/** The name this computer has in its own settings. */
fun computerName(): String = System.getenv("COMPUTERNAME")?.ifBlank { null }
    ?: (if (onMac) runCatching { ProcessBuilder("/usr/sbin/scutil", "--get", "ComputerName").start().inputStream.bufferedReader().readText().trim() }.getOrNull()?.ifBlank { null } else null)
    ?: runCatching { InetAddress.getLocalHost().hostName.substringBefore('.') }.getOrNull()?.ifBlank { null } ?: "Computer"

/** The history of other devices on this computer, in devices.db next to serein.db. */
class OtherDevices(private val own: Store, file: File?, zone: () -> ZoneId = ZoneId::systemDefault) : AutoCloseable {
    val store = DeviceStore(DesktopSql(file), zone)

    suspend fun load(first: LocalDate, last: LocalDate): AllUse {
        val here = DeviceReader(null, thisComputer, DeviceKind.COMPUTER, null) { from, end -> own.use(from, end) }
        return allUse(listOf(here) + store.devices().map { DeviceReader(it.id, it.name, it.kind, it.asOf) { from, end -> store.use(it.id, from, end) } }, first, last)
    }

    /** Adds the backup in [file]. Returns what to tell or ask the person. */
    fun add(file: File): Added = try {
        store.import(file.inputStream().use { readHistory(it) }, own::starts)
    } catch (e: DeviceException) {
        Added(e.message.orEmpty())
    } catch (e: java.io.IOException) {
        Added("That file couldn't be opened.")
    }

    override fun close() = store.close()
}

private class DesktopSql(file: File?) : Sql {
    private val db = DriverManager.getConnection("jdbc:sqlite:" + (file?.path ?: ":memory:"))

    override fun run(sql: String, vararg values: Any?) {
        db.prepareStatement(sql).use { statement ->
            values.forEachIndexed { i, value -> statement.setObject(i + 1, value) }
            statement.execute()
        }
    }

    override fun <T> rows(sql: String, vararg values: Any?, read: (Sql.Row) -> T): List<T> = db.prepareStatement(sql).use { statement ->
        values.forEachIndexed { i, value -> statement.setObject(i + 1, value) }
        statement.executeQuery().use { rows ->
            val row = object : Sql.Row {
                override fun long(column: Int) = rows.getLong(column + 1)
                override fun text(column: Int): String = rows.getString(column + 1)
            }
            buildList { while (rows.next()) add(read(row)) }
        }
    }

    override fun <T> transaction(work: () -> T): T {
        db.autoCommit = false
        try {
            return work().also { db.commit() }
        } catch (e: Throwable) {
            db.rollback()
            throw e
        } finally {
            db.autoCommit = true
        }
    }

    override fun close() = db.close()
}
