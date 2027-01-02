package com.serein.stats.data

import android.net.Uri
import com.serein.devices.DeviceKind
import com.serein.devices.readHistory
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The sums themselves are tested in the desktop project. This is about Android's side of it. */
class OtherDevicesTest : HistoryTest() {
    @After fun closeDevices() { PhoneSync.close(); OtherDevices.close() }

    private fun fileOf(bytes: ByteArray) = Uri.fromFile(File.createTempFile("other", ".zip", ctx.cacheDir).apply { writeBytes(bytes) })

    private fun computerFile(start: Long, end: Long) = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { zip ->
        mapOf("serein.txt" to "Serein computer backup\n1", "device.csv" to "name,kind,saved_at\n\"Desk, PC\",COMPUTER,$end",
            "apps.csv" to "id,package,name,counted\n1,\"a, b.exe\",\"Editor\",\n2,desktop,\"Desktop\",", "counted.csv" to "package,counts\n\"a, b.exe\",true\ndesktop,false",
            "visits.csv" to "app_id,started_at,ended_at,on_screen_ms\n1,$start,$end,${end - start}\n2,$start,$end,${end - start}", "end.txt" to "2\n0",
        ).forEach { (name, text) -> zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
    } }.toByteArray()

    @Test fun `a computer's backup adds to this phone's total`() = runBlocking {
        dao.addApp(AppRecord(1, "a.mail", "Mail", counted = true))
        dao.addApp(AppRecord(2, "x.home", "Home", counted = false))
        save(visit(1, 3, 9, 30), visit(2, 3, 9, 50))
        val day = today.minusDays(3)
        val start = at(3, 9) + 10 * 60_000L

        assertEquals("Added Desk, PC.", OtherDevices.add(ctx, fileOf(computerFile(start, start + 60 * 60_000L))).message)
        val use = OtherDevices.load(ctx, day, day)
        assertEquals(listOf("This phone" to 30L, "Desk, PC" to 60L), use.devices.map { it.name to it.millis / 60_000 })
        assertEquals(listOf(90L, 20L, 70L), listOf(use.added, use.overlap.extra, use.once).map { it / 60_000 })
        assertEquals(day, OtherDevices.firstDay(ctx))

        OtherDevices.remove(ctx, use.devices[1].id!!)
        assertEquals(1, OtherDevices.load(ctx, day, day).devices.size)
    }

    @Test fun `this phone's backup says what counts, and isn't added to itself`() = runBlocking {
        dao.addApp(AppRecord(1, "a.mail", "Mail", counted = true))
        dao.addApp(AppRecord(2, "x.home", "Home", counted = false))
        save(visit(1, 3, 9, 30), visit(2, 3, 10, 50))
        val file = ByteArrayOutputStream().also { Backup.write(ctx, it) }.toByteArray()
        val history = readHistory(file.inputStream())
        assertEquals(mapOf("a.mail" to true, "x.home" to false), history.apps.associate { it.id to it.counted })
        assertEquals(thisDeviceName(ctx) to DeviceKind.PHONE, history.name to history.kind)
        assertEquals(2, history.visits.size)
        // Other tests write backups too, so the number isn't always 1. The next one has to be one higher.
        assertEquals(OtherDevices.store(ctx).ownId to OtherDevices.store(ctx).nextRevision() - 1, history.id to history.revision)
        assertEquals("That file is from this device. Its time already counts here.", OtherDevices.add(ctx, fileOf(file)).message)
    }
}
