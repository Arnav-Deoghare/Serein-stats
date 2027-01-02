package com.serein.stats.data

import com.serein.devices.DeviceStore
import com.serein.sync.RemoteFile
import com.serein.sync.SentHistory
import com.serein.sync.Secrets
import com.serein.sync.SyncControl
import com.serein.sync.SyncFolder
import com.serein.sync.SyncState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.time.Instant

/** The sync itself is tested in the desktop project. This is about Android's database, encryption and history. */
class PhoneSyncTest : HistoryTest() {
    @After fun closeDevices() { PhoneSync.close(); OtherDevices.close() }

    private class Folder : SyncFolder {
        private val files = LinkedHashMap<String, Pair<RemoteFile, ByteArray>>()
        private var count = 0L
        @Synchronized override fun list() = files.values.map { it.first }
        @Synchronized override fun read(file: RemoteFile) = files[file.id]?.second
        @Synchronized override fun create(name: String, data: ByteArray) { count++; files["$count"] = RemoteFile("$count", name, Instant.ofEpochSecond(count).toString()) to data }
        @Synchronized override fun delete(file: RemoteFile) { files.remove(file.id) }
    }

    private fun control(store: DeviceStore, folder: SyncFolder, histories: suspend () -> List<SentHistory>) = SyncControl(store, object : Secrets {
        override fun get(name: String) = store.self("secret:$name")
        override fun set(name: String, value: String?) = store.setSelf("secret:$name", value)
    }, folder, histories, wait = { delay(5) })

    @Test fun `this phone's history reaches another device`() = runBlocking {
        dao.addApp(AppRecord(1, "a.mail", "Mail", counted = true))
        dao.addApp(AppRecord(2, "x.home", "Home", counted = false))
        save(visit(1, 3, 9, 30), visit(2, 3, 10, 50), visit(1, 80, 9, 5))
        dao.addOldDays(listOf(DailyUsage(today.minusDays(200).toString(), "a.mail", "Mail", 12)))
        val folder = Folder()
        val mine = OtherDevices.store(ctx)
        val phone = control(mine, folder) { listOfNotNull(UsageHelper.getHistory(ctx, mine.ownId)) }
        val theirs = DeviceStore(AndroidSql(File(ctx.cacheDir, "other${System.nanoTime()}.db")))
        val other = control(theirs, folder) { emptyList() }

        phone.turnOn()
        assertNull(phone.state.value.problem)
        other.turnOn()
        assertEquals(SyncState.Mode.NEEDS_CODE, other.state.value.mode)
        val invite = async(Dispatchers.IO) { phone.invite() }
        while (phone.state.value.invite == null) delay(1)
        other.enterCode(phone.state.value.invite!!)
        invite.await()
        assertNull(other.state.value.problem)

        fun minutes(daysAgo: Long) = today.minusDays(daysAgo).let { theirs.use(mine.ownId, it, it.plusDays(1)).millis / 60_000 }
        assertEquals(listOf(30L, 5L, 12L), listOf(3L, 80L, 200L).map(::minutes))
        assertEquals(thisDeviceName(ctx), theirs.devices().single().name)
        theirs.close()
    }
}
