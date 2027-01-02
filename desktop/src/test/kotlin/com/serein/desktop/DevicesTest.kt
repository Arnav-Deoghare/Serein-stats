package com.serein.desktop

import com.serein.desktop.data.*
import com.serein.devices.Device
import com.serein.devices.DeviceApp
import com.serein.devices.DeviceException
import com.serein.devices.DeviceKind
import com.serein.devices.DeviceVisit
import com.serein.devices.Span
import com.serein.devices.import
import com.serein.devices.overlapOf
import com.serein.devices.readHistory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DevicesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026, 12, 28)
    private val minute = 60_000L
    private val chrome = App("chrome.exe", "Chrome", null)

    /** Not on a whole minute, as real visits aren't. */
    private fun at(date: LocalDate, minutes: Int) = date.atStartOfDay(zone).toInstant().toEpochMilli() + minutes * minute + 137
    private fun span(from: Int, to: Int, millis: Long = (to - from) * minute) = Span(from * minute, to * minute, millis)
    private fun pc(vararg visits: Pair<Int, Int>, date: LocalDate = day) = Store(null, zone = { zone }).apply {
        visits.forEach { (from, length) -> save(chrome, Visit(chrome.id, at(date, from), at(date, from + length), length * minute)) }
    }

    /** A phone's backup. [visits] are (day, minute, length) of app 1; app 2 is the home screen. */
    private fun phoneFile(vararg visits: Triple<LocalDate, Int, Int>, name: String? = "Pixel 8", savedAt: Long = at(day, 1200), counted: Boolean = true,
                          old: List<String> = emptyList(), id: String? = null, revision: Long = 1, home: Triple<LocalDate, Int, Int>? = null, count: Int? = null, title: String = "Serein backup"): ByteArray {
        val rows = visits.map { 1 to it } + listOfNotNull(home).map { 2 to it }
        return ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { zip ->
            fun file(name: String, vararg lines: String) { zip.putNextEntry(ZipEntry(name)); zip.write(lines.joinToString("\n").toByteArray()); zip.closeEntry() }
            file("serein.txt", title, "1")
            if (name != null) file("device.csv", "name,kind,saved_at", "\"$name\",PHONE,$savedAt")
            if (id != null) file("identity.csv", "id,revision", "$id,$revision")
            file("apps.csv", "id,package,name,counted", "1,a.video,\"Video, and more\",", "2,x.home,\"Home\",")
            if (counted) file("counted.csv", "package,counts", "a.video,true", "x.home,false")
            file("visits.csv", "app_id,started_at,ended_at,on_screen_ms", *rows.map { (app, v) -> "$app,${at(v.first, v.second)},${at(v.first, v.second + v.third)},${v.third * minute}" }.toTypedArray())
            file("older_days.csv", "date,package,name,minutes", *old.toTypedArray())
            file("end.txt", "${count ?: rows.size}")
        } }.toByteArray()
    }
    private fun OtherDevices.add(file: ByteArray, own: Store, same: Boolean? = null): String = store.import(readHistory(file.inputStream()), own::starts).let { added ->
        assertEquals(added.message, same != null, added.answer != null)
        if (same == null) added.message else added.answer!!(same)
    }
    private fun minutes(millis: Long) = (millis + minute / 2) / minute

    @Test fun `time on two devices at once is found`() {
        fun check(extra: Long, atOnce: Long, vararg devices: List<Span>) = overlapOf(devices.toList()).let { assertEquals(extra to atOnce, minutes(it.extra) to minutes(it.atOnce)) }
        check(0, 0)
        check(0, 0, listOf(span(0, 60)))
        check(0, 0, listOf(span(0, 60)), listOf(span(60, 90)))
        check(30, 30, listOf(span(0, 60)), listOf(span(30, 90)))
        check(20, 20, listOf(span(0, 60)), listOf(span(10, 20), span(40, 50)))
        // Three at once: two of them are extra.
        check(50, 30, listOf(span(0, 60)), listOf(span(30, 60)), listOf(span(40, 60)))
        // Two apps in a row, or side by side, on one device aren't an overlap between devices.
        check(60, 60, listOf(span(0, 30), span(30, 60)), listOf(span(0, 60)))
        check(0, 0, listOf(span(0, 60), span(0, 60)), emptyList())
        check(60, 60, listOf(span(0, 60), span(0, 60)), listOf(span(0, 60)))
        // Only half of the first one was really on screen.
        check(30, 30, listOf(span(0, 60, 30 * minute)), listOf(span(0, 60)))
        check(0, 0, listOf(span(0, 60, 0)), listOf(span(0, 60)))
    }

    @Test fun `every device adds up, and overlap counts once`() = runBlocking {
        val pc = pc(600 to 60, 900 to 30)
        val devices = OtherDevices(pc, null) { zone }
        assertEquals("Added Pixel 8.", devices.add(phoneFile(Triple(day, 630, 60), Triple(day.minusDays(40), 100, 15), home = Triple(day, 600, 600)), pc))
        val today = devices.load(day, day)
        assertEquals(listOf(thisComputer to 90L, "Pixel 8" to 60L), today.devices.map { it.name to minutes(it.millis) })
        assertEquals(listOf(150L, 30L, 120L), listOf(today.added, today.overlap.extra, today.once).map(::minutes))
        assertEquals(pc.day(day).millis, today.here.millis)
        // Across several months, which are read one at a time.
        val all = devices.load(devices.store.firstDay()!!, day)
        assertEquals(day.minusDays(40), devices.store.firstDay())
        assertEquals(listOf(165L, 30L), listOf(all.added, all.overlap.extra).map(::minutes))
    }

    @Test fun `a visit that crosses midnight is split between the days`() = runBlocking {
        val pc = pc()
        val devices = OtherDevices(pc, null) { zone }
        devices.store.add(Device("ipad-from-mac", "iPad", DeviceKind.TABLET, 0), listOf(DeviceApp("a", "A", true)), listOf(DeviceVisit("a", at(day, -30), at(day, 90), 120 * minute)))
        assertEquals(listOf(30L, 90L), listOf(day.minusDays(1), day).map { minutes(devices.load(it, it).added) })
        assertEquals(120L, minutes(devices.load(day.minusDays(1), day).added))
        // Added again, a visit gets longer and never shorter or double.
        devices.store.add(Device("ipad-from-mac", "iPad", DeviceKind.TABLET, 0), listOf(DeviceApp("a", "A", true)),
            listOf(DeviceVisit("a", at(day, -30), at(day, 60), 90 * minute), DeviceVisit("a", at(day, 200), at(day, 210), 10 * minute)))
        assertEquals(100L, minutes(devices.load(day, day).added))
        assertEquals(listOf("a"), devices.store.visits("ipad-from-mac", at(day, 205), at(day, 206)).map { it.app })
    }

    private val first = arrayOf(Triple(day, 10, 5), Triple(day, 20, 5), Triple(day, 30, 5))

    @Test fun `a newer backup updates its device, whatever the clock said`() = runBlocking {
        val pc = pc()
        val devices = OtherDevices(pc, null) { zone }
        // One visit is enough to know it again. Its clock was a month ahead.
        devices.add(phoneFile(first[0], id = "p", revision = 1, savedAt = at(day, 50_000)), pc)
        assertEquals("Updated Arnav's phone.", devices.add(phoneFile(Triple(day, 10, 5), Triple(day, 30, 9), name = "Arnav's phone", id = "p", revision = 2), pc))
        assertEquals(listOf("Arnav's phone" to 14L), devices.load(day, day).devices.drop(1).map { it.name to minutes(it.millis) })
        val old = assertThrows(DeviceException::class.java) { devices.add(phoneFile(*first, id = "p", revision = 1), pc) }
        assertEquals("You already have a newer history from Arnav's phone.", old.message)
        // It lost that day and only has the next one, so what is here stays.
        devices.add(phoneFile(Triple(day.plusDays(1), 50, 7), id = "p", revision = 3), pc)
        assertEquals(21L, minutes(devices.load(day, day.plusDays(1)).added))
    }

    @Test fun `a file without an id asks before it joins a device`() = runBlocking {
        val pc = pc()
        val devices = OtherDevices(pc, null) { zone }
        devices.add(phoneFile(*first), pc)
        // The same name alone never makes it the same device.
        assertEquals("Added Pixel 8 (2).", devices.add(phoneFile(Triple(day.plusDays(1), 50, 7), savedAt = at(day, 3000)), pc))
        devices.store.remove(devices.store.devices().single { it.name == "Pixel 8 (2)" }.id)
        // From then on it's known by its id.
        assertEquals("Updated Pixel 8.", devices.add(phoneFile(*first, Triple(day, 60, 10), id = "p", revision = 4, savedAt = at(day, 1300)), pc, same = true))
        assertEquals("Updated Pixel 8.", devices.add(phoneFile(Triple(day, 70, 1), id = "p", revision = 5), pc))
        assertEquals(1, devices.store.devices().size)
    }

    @Test fun `an old and a new phone with the same past both stay, and the past counts once`() = runBlocking {
        val pc = pc()
        val devices = OtherDevices(pc, null) { zone }
        devices.add(phoneFile(*first, Triple(day.plusDays(1), 10, 5), id = "old", revision = 9), pc)
        assertEquals("Added Pixel 8 (2).", devices.add(phoneFile(*first, Triple(day.plusDays(1), 100, 7), id = "new", revision = 1), pc, same = false))
        // The old one goes on, and doesn't touch the new one.
        devices.add(phoneFile(*first, Triple(day.plusDays(1), 10, 5), Triple(day.plusDays(1), 20, 5), id = "old", revision = 10), pc)
        assertEquals(listOf(15L, 17L), listOf(day, day.plusDays(1)).map { minutes(devices.load(it, it).added) })
        assertEquals(15L, minutes(devices.load(day, day).shared))
        assertEquals(0L, minutes(devices.load(day, day).overlap.extra))
    }

    @Test fun `two phones of the same model stay apart`() = runBlocking {
        val pc = pc()
        val devices = OtherDevices(pc, null) { zone }
        // Both were in use at midnight, for several days.
        fun nights(at: Int) = (0L..4L).map { Triple(day.minusDays(it), at, 3) }.toTypedArray()
        fun midnights(file: ByteArray) = file.inputStream().use(::readHistory).let { h ->
            com.serein.devices.DeviceHistory(h.name, h.kind, h.savedAt, h.apps, h.visits + (0L..4L).map { DeviceVisit("a.video", at(day.minusDays(it), 0) - 137, at(day.minusDays(it), 2), 2 * minute) }, h.oldDays) }
        devices.store.import(midnights(phoneFile(*nights(100)))) { _, _ -> emptyList() }
        assertEquals("Added Pixel 8 (2).", devices.store.import(midnights(phoneFile(*nights(200)))) { _, _ -> emptyList() }.message)
        devices.store.remove(devices.store.devices().first { it.name == "Pixel 8" }.id)
        assertEquals(listOf("Pixel 8 (2)"), devices.load(day, day).devices.drop(1).map { it.name })
        assertEquals(5L, minutes(devices.load(day, day).added))
    }

    @Test fun `this computer's own backup is refused, and another computer's is added`() {
        val pc = pc(10 to 5, 20 to 5, 30 to 5)
        val file = ByteArrayOutputStream().also { Backup.write(pc, Store(null, zone = { zone }), it) }.toByteArray()
        val devices = OtherDevices(pc, null) { zone }
        assertTrue(assertThrows(DeviceException::class.java) { devices.add(file, pc) }.message!!.startsWith("That file is from this device"))
        // With its id, it's known even when nothing in it matches.
        val withId = ByteArrayOutputStream().also { Backup.write(pc(700 to 5), Store(null, zone = { zone }), it, devices = devices.store) }.toByteArray()
        assertTrue(assertThrows(DeviceException::class.java) { devices.add(withId, pc) }.message!!.startsWith("That file is from this device"))
        val other = pc(500 to 5)
        assertEquals("Added ${computerName()}.", OtherDevices(other, null) { zone }.add(file, other))
    }

    @Test fun `older days without times add to the total but not to the overlap`() = runBlocking {
        val pc = pc(600 to 60)
        val devices = OtherDevices(pc, null) { zone }
        // 90 minutes saved as a total, of which 40 are also there as a visit.
        devices.add(phoneFile(Triple(day, 620, 40), old = listOf("$day,a.video,\"Video\",90", "$day,x.home,\"Home\",500")), pc)
        val use = devices.load(day, day)
        assertEquals(listOf(90L, 50L), listOf(use.devices[1].millis, use.devices[1].untimed).map(::minutes))
        assertEquals(listOf(150L, 40L), listOf(use.added, use.overlap.extra).map(::minutes))
    }

    @Test fun `files that can't be used say why, and change nothing`() {
        val pc = pc()
        val devices = OtherDevices(pc, null) { zone }
        fun refuse(file: ByteArray) = assertThrows(DeviceException::class.java) { devices.add(file, pc) }.message!!
        assertEquals("That isn't a Serein backup file.", refuse("hello".toByteArray()))
        assertEquals("That isn't a Serein backup file.", refuse(phoneFile(title = "Something else")))
        assertTrue(refuse(phoneFile(Triple(day, 1, 2), count = 7)).startsWith("That file is damaged"))
        assertEquals("There is no screen time in that file yet.", refuse(phoneFile()))
        assertEquals(0, devices.store.devices().size)
        // From before backups said which device they are from and what counts.
        assertEquals("Added Phone.", devices.add(phoneFile(Triple(day, 1, 2), name = null, counted = false), pc))
    }
}
