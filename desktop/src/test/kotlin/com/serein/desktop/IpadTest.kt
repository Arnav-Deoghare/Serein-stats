package com.serein.desktop

import com.serein.desktop.data.AppRecord
import com.serein.desktop.data.OtherDevices
import com.serein.desktop.data.Store
import com.serein.desktop.mac.*
import com.serein.devices.DeviceKind
import com.serein.devices.IPAD_FROM_MAC
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.sql.DriverManager
import java.time.Instant
import java.time.ZoneId
import java.util.zip.CRC32

/** All files here are made up by the test, in the layout that open-source readers describe. */
class IpadTest {
    @get:Rule val folder = TemporaryFolder()
    private val t0 = (815_000_000L + 978_307_200L) * 1000

    private fun switch(seconds: Int, app: String, inFront: Boolean) = Switch(t0 + seconds * 1000L, app, inFront)
    private fun visit(app: String, from: Int, to: Int) = IpadVisit(app, t0 + from * 1000L, t0 + to * 1000L)
    private fun little(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    private fun rounded(size: Int, to: Int) = (size + to - 1) / to * to

    /** Field 2 and field 9, the app's version, are in real records too and have to be skipped. */
    private fun message(it: Switch): ByteArray {
        val app = it.app.toByteArray()
        return little(20 + app.size).put(0x10).put(1).put(0x18).put(if (it.inFront) 1 else 0).put(0x21).putDouble(it.at / 1000.0 - 978_307_200)
            .put(0x32).put(app.size.toByte()).put(app).put(0x4A).put(3).put("1.0".toByteArray()).array()
    }

    /** The newer layout: records, room to grow, then a table with the newest record first and a slot that isn't used yet. */
    private fun segb(switches: List<Switch>, damaged: Int = 0, deleted: Int = 0): ByteArray {
        val messages = switches.map(::message)
        val table = 16 * (messages.size + 1)
        val file = little(32 + messages.sumOf { rounded(8 + it.size, 4) } + 100 + table)
        file.put("SEGB".toByteArray()).putInt(messages.size + 1)
        var at = 32
        val ends = messages.mapIndexed { i, message ->
            file.putInt(at, CRC32().apply { update(message) }.value.toInt() + if (i < damaged) 1 else 0).put(at + 8, message)
            val end = at + 8 + message.size
            at = rounded(end, 4)
            end - 32
        }
        file.position(file.capacity() - table)
        file.putInt(0).putInt(4).putDouble(0.0)
        ends.withIndex().reversed().forEach { (i, end) -> file.putInt(end).putInt(if (i < deleted) 3 else 1).putDouble(0.0) }
        return file.array()
    }

    private fun olderSegb(switches: List<Switch>): ByteArray {
        val messages = switches.map(::message)
        val size = 56 + messages.sumOf { rounded(32 + it.size, 8) }
        val file = little(size).putInt(0, size).put(52, "SEGB".toByteArray())
        var at = 56
        messages.forEach { file.putInt(at, it.size).putInt(at + 4, 1).put(at + 32, it); at += rounded(32 + it.size, 8) }
        return file.array()
    }

    private val biome get() = File(folder.root, "Biome")
    private fun file(device: String, name: String, switches: List<Switch>) =
        File(biome, "streams/restricted/App.InFocus/remote/$device/$name").apply { parentFile.mkdirs(); writeBytes(segb(switches)) }
    private fun peers(vararg rows: Triple<String, String?, Int>) {
        File(biome, "sync").mkdirs()
        DriverManager.getConnection("jdbc:sqlite:" + File(biome, "sync/sync.db").path).use { db ->
            db.createStatement().execute("CREATE TABLE DevicePeer (device_identifier TEXT, me INTEGER, model TEXT, platform INTEGER, name TEXT)")
            rows.forEach { (id, name, platform) ->
                db.prepareStatement("INSERT INTO DevicePeer VALUES (?, 0, '22H352', ?, ?)").use { it.setString(1, id); it.setInt(2, platform); it.setString(3, name); it.execute() }
            }
        }
    }
    private var wanted = true
    private val kept = mutableListOf<IpadVisit>()
    private fun import() = IpadImport(biome, { wanted }, { from, to -> kept.filter { it.startedAt < to && it.endedAt > from } }) { _, _, visits -> kept += visits }

    @Test fun `both layouts of Apple's files are read, without deleted records`() {
        val expected = listOf(switch(0, "com.example.chat", true), switch(600, "com.example.chat", false), switch(700, "com.example.notes", true),
            switch(1000, "com.apple.springboard.stand-by", true), switch(4000, "com.apple.springboard.stand-by", false),
            switch(4100, "com.example.music", true), switch(4400, "com.example.music", false))
        assertEquals(expected, readSwitches(segb(expected)))
        assertEquals(expected.drop(2), readSwitches(segb(expected, deleted = 2)))
        assertEquals(expected, readSwitches(olderSegb(expected)))
        assertEquals(listOf(visit("com.example.chat", 0, 600), visit("com.example.notes", 700, 1000), visit("com.example.music", 4100, 4400)), visitsFrom(expected))
    }

    @Test fun `a changed layout is an error and never wrong numbers`() {
        val switches = List(20) { switch(it * 10, "a", it % 2 == 0) }
        assertEquals(18, readSwitches(segb(switches, damaged = 2)).size)
        assertThrows(UnknownFormat::class.java) { readSwitches(segb(switches, damaged = 10)) }
        assertThrows(UnknownFormat::class.java) { readSwitches(segb(switches).also { it[7] = 1 }) }
        assertEquals(emptyList<Switch>(), readSwitches(ByteArray(0)))
        assertEquals(emptyList<Switch>(), readSwitches(ByteArray(500)))
    }

    @Test fun `visits end when another app comes, and one that lasts for days isn't a visit`() {
        assertEquals(listOf(visit("a", 0, 50), visit("b", 50, 90)), visitsFrom(listOf(
            switch(0, "a", true), switch(20, "a", true), switch(50, "b", true), switch(51, "a", false), switch(90, "b", false), switch(100, "c", true))))
        assertEquals(emptyList<IpadVisit>(), visitsFrom(listOf(switch(0, "a", true), switch(8 * 86_400, "a", false))))
    }

    @Test fun `the iPad is picked from everything that sends to this Mac`() {
        file("IPAD", "100", listOf(switch(0, "a", true), switch(60, "a", false)))
        file("IPAD", "200", listOf(switch(100, "b", true), switch(160, "b", false)))
        file("PHONE", "100", listOf(switch(0, "phone", true), switch(60, "phone", false)))
        file("MAC", "100", listOf(switch(0, "mac", true), switch(60, "mac", false)))
        peers(Triple("IPAD", "My iPad", 1), Triple("PHONE", null, 2), Triple("MAC", null, 4))
        val import = import().apply { run() }
        assertEquals(IpadStatus.Found("My iPad", t0 + 160_000), import.status)
        assertEquals(listOf(visit("a", 0, 60), visit("b", 100, 160)), kept)
        assertEquals(listOf("sync.db"), File(biome, "sync").list()!!.toList())   // nothing of Apple's was touched
    }

    @Test fun `an unknown device counts unless it's another Mac`() {
        file("X", "100", listOf(switch(0, "a", true), switch(60, "a", false)))
        file("Y", "100", listOf(switch(0, "com.apple.finder", true), switch(60, "b", true), switch(90, "b", false)))
        import().run()
        assertEquals(listOf(visit("a", 0, 60)), kept)
    }

    @Test fun `a second import doesn't count a visit again after Apple deleted its start`() {
        val old = file("X", "100", listOf(switch(0, "a", true)))
        file("X", "200", listOf(switch(20, "a", true), switch(60, "a", false)))
        val import = import().apply { run() }
        assertEquals(listOf(visit("a", 0, 60)), kept)
        old.delete()
        file("X", "300", listOf(switch(200, "a", true), switch(260, "a", false)))
        import.run()
        assertEquals(listOf(visit("a", 0, 60), visit("a", 200, 260)), kept)
    }

    @Test fun `what is missing is told apart`() {
        assertEquals(IpadStatus.NoAccess, import().apply { run() }.status)
        File(biome, "streams/restricted").mkdirs()
        val import = import().apply { run() }
        assertEquals(IpadStatus.NoIpad, import.status)
        val switches = List(20) { switch(it * 10, "a", it % 2 == 0) }
        file("X", "100", switches).writeBytes(segb(switches, damaged = 10))
        assertEquals(IpadStatus.Unreadable, import.apply { run() }.status)
    }

    @Test fun `an iPad that was removed stays away until it's wanted again`() {
        file("X", "100", listOf(switch(0, "a", true), switch(60, "a", false)))
        val import = import().apply { run() }
        wanted = false
        kept.clear()
        assertEquals(IpadStatus.Off, import.apply { run() }.status)
        assertEquals(emptyList<IpadVisit>(), kept)
        wanted = true
        import.run()
        assertEquals(listOf(visit("a", 0, 60)), kept)
    }

    @Test fun `the iPad is saved as a device of its own, next to this Mac`() {
        file("X", "100", listOf(switch(0, "com.google.ios.youtube", true), switch(600, "com.google.ios.youtube", false)))
        peers(Triple("X", "My iPad", 1))
        val own = Store(null)
        val others = OtherDevices(own, null)
        ipadImport(own, others.store, biome).run()
        val device = others.store.devices().single()
        assertEquals(listOf(IPAD_FROM_MAC, "My iPad", DeviceKind.TABLET, t0 + 600_000), listOf(device.id, device.name, device.kind, device.asOf))
        val day = Instant.ofEpochMilli(t0).atZone(ZoneId.systemDefault()).toLocalDate()
        assertEquals(600_000L, others.store.use(device.id, day, day.plusDays(2)).spans.sumOf { it.millis })
        assertEquals(emptyList<AppRecord>(), own.apps())
        own.setSetting("ipad", "no")
        assertEquals(IpadStatus.Off, ipadImport(own, others.store, biome).apply { run() }.status)
    }

    @Test fun `apps have names`() {
        assertEquals("YouTube", ipadAppName("com.google.ios.youtube"))
        assertEquals("Files", ipadAppName("com.apple.DocumentsApp"))
        assertEquals("Flash Cards", ipadAppName("org.example.flashCards"))
        assertEquals("Example", ipadAppName("com.example.ios"))
        assertEquals("Com", ipadAppName("com"))
    }
}
