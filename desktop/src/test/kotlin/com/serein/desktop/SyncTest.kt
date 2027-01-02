package com.serein.desktop

import com.serein.desktop.data.App
import com.serein.desktop.data.OtherDevices
import com.serein.desktop.data.Store
import com.serein.desktop.data.Visit
import com.serein.desktop.sync.DRIVE_SCOPE
import com.serein.desktop.sync.GoogleSignIn
import com.serein.desktop.sync.histories
import com.serein.desktop.sync.ipadId
import com.serein.devices.Device
import com.serein.devices.DeviceApp
import com.serein.devices.DeviceKind
import com.serein.devices.DeviceVisit
import com.serein.devices.IPAD_FROM_MAC
import com.serein.sync.*
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class SyncTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026, 12, 28)
    private val minute = 60_000L
    private fun at(date: LocalDate, minutes: Int) = date.atStartOfDay(zone).toInstant().toEpochMilli() + minutes * minute + 137

    /** A pretend Drive. [left] is how many more requests work before the network goes away. */
    private class Folder : SyncFolder {
        val files = LinkedHashMap<String, Pair<RemoteFile, ByteArray>>()
        var left = Int.MAX_VALUE
        var writes = 0
        private var clock = 1_800_000_000L
        private fun use() { if (left-- <= 0) throw IOException("no network") }
        @Synchronized override fun list(): List<RemoteFile> { use(); return files.values.map { it.first } }
        @Synchronized override fun read(file: RemoteFile): ByteArray? { use(); return files[file.id]?.second }
        @Synchronized override fun create(name: String, data: ByteArray) {
            use(); writes++
            val id = "id${clock++}"
            files[id] = RemoteFile(id, name, Instant.ofEpochSecond(clock).toString()) to data
        }
        @Synchronized override fun delete(file: RemoteFile) { use(); files.remove(file.id) }
        fun names(start: String) = files.values.map { it.first.name }.filter { it.startsWith(start) }
    }

    private inner class Computer(val folder: SyncFolder, val own: Store = Store(null, zone = { zone })) {
        val devices = OtherDevices(own, null) { zone }
        val kept = HashMap<String, String>()
        var time = 1_800_000_000_000L
        val gone = ArrayList<String>()
        val control = SyncControl(devices.store, object : Secrets {
            override fun get(name: String) = kept[name]
            override fun set(name: String, value: String?) { if (value == null) kept.remove(name) else kept[name] = value }
        }, folder, { histories(own, devices.store) }, setOf(ipadId(devices.store.ownId)), { gone += it }, { time }, { time += it; delay(1) })
        val state get() = control.state.value
        fun use(date: LocalDate, from: Int, length: Int, app: String = "chrome.exe") = own.save(App(app, app, null), Visit(app, at(date, from), at(date, from + length), length * minute))
        suspend fun total(date: LocalDate) = devices.load(date, date).let { it.added / minute to it.once / minute }
        suspend fun sync() { control.sync(); assertNull(state.problem) }
    }

    /** Lets [new] in with a code from [old]. */
    private suspend fun pair(old: Computer, new: Computer) = kotlinx.coroutines.coroutineScope {
        new.control.turnOn()
        assertEquals(SyncState.Mode.NEEDS_CODE, new.state.mode)
        val host = async(Dispatchers.IO) { old.control.invite() }
        while (old.state.invite == null) delay(1)
        new.control.enterCode(old.state.invite!!.lowercase().replace("-", " "))
        host.await()
        assertNull(new.state.problem)
        assertEquals(SyncState.Mode.ON, new.state.mode)
    }

    private fun three() = Folder().let { Triple(it, Computer(it), Computer(it)) }

    @Test fun `two computers add up by themselves`() = runBlocking {
        val (folder, a, b) = three()
        a.use(day, 600, 60); a.use(day.minusDays(70), 10, 5)
        b.use(day, 630, 60)
        a.control.turnOn()
        assertEquals(SyncState.Mode.ON, a.state.mode)
        pair(a, b)
        a.sync()
        assertEquals(120L to 90L, a.total(day)); assertEquals(120L to 90L, b.total(day))
        assertEquals(5L, b.total(day.minusDays(70)).first)
        assertTrue(folder.names("i-").isEmpty())
        // Nothing new: nothing is sent, and the same again after something is.
        val before = folder.writes
        a.sync(); b.sync(); a.control.sync(full = true)
        assertEquals(before, folder.writes)
        a.use(day, 700, 10)
        a.sync(); b.sync()
        assertEquals(before + 2, folder.writes)   // the month, and what the device says about itself
        assertEquals(130L, b.total(day).first)
        // No old files pile up, and nothing in Drive can be read.
        assertEquals(listOf(2, 3), listOf(folder.names("d-").size, folder.names("m-").size))
        assertTrue(folder.files.values.none { "chrome" in String(it.second) || "chrome" in it.first.name })
        // An app that no longer counts goes along, also for the past.
        a.own.setCounted(a.own.apps().single().key, false)
        a.sync(); b.sync()
        assertEquals(60L, b.total(day).first)
    }

    @Test fun `a sync that is cut off anywhere is made up for later`() = runBlocking {
        for (cut in 1..14) {
            val (folder, a, b) = three()
            a.use(day, 600, 60); a.use(day.minusDays(40), 10, 5)
            a.control.turnOn(); pair(a, b)
            a.use(day, 700, 10); b.use(day, 800, 10)
            folder.left = cut
            a.control.sync(full = true); b.control.sync(full = true)
            val seen = b.total(day).first
            assertTrue("$cut: $seen", seen == 70L || seen == 80L)
            folder.left = Int.MAX_VALUE
            repeat(2) { a.sync(); b.sync() }
            assertEquals(80L, a.total(day).first); assertEquals(80L, b.total(day).first)
            assertEquals(listOf(2, 3), listOf(folder.names("d-").size, folder.names("m-").size))
        }
    }

    @Test fun `files that were damaged, swapped or lost don't change anything`() = runBlocking {
        val (folder, a, b) = three()
        a.use(day, 600, 60); a.use(day.minusDays(40), 10, 5)
        a.control.turnOn(); pair(a, b)
        a.use(day, 700, 10); a.sync()
        val good = LinkedHashMap(folder.files)
        val months = good.entries.filter { it.value.first.name.startsWith("m-") }
        folder.files[months[0].key] = months[0].value.first to months[1].value.second
        folder.files[months[1].key] = months[1].value.first to months[1].value.second.also { }.copyOf().also { it[20] = (it[20] + 1).toByte() }
        b.sync()
        assertEquals(60L, b.total(day).first)
        folder.files.clear(); folder.files.putAll(good)
        b.sync()
        assertEquals(70L, b.total(day).first)
        // Someone removed Serein from their Drive: both send everything again.
        folder.files.clear()
        b.use(day, 900, 5)
        a.sync(); b.sync(); a.sync()
        assertEquals(75L, a.total(day).first)
        assertEquals(4, folder.names("d-").size + folder.names("m-").size - 1)
    }

    @Test fun `removing a device removes it everywhere until it's turned on again`() = runBlocking {
        val (folder, a, b) = three()
        val c = Computer(folder)
        listOf(a, b, c).forEachIndexed { i, it -> it.use(day, 100 * (i + 1), 10) }
        a.control.turnOn(); pair(a, b); pair(a, c)
        a.sync(); b.sync()
        assertEquals(listOf(30L, 30L, 30L), listOf(a, b, c).map { it.total(day).first })
        val id = c.devices.store.ownId
        a.devices.store.remove(id); a.devices.store.noteRemoval(id)
        a.sync()
        c.control.sync(); b.sync(); a.sync()
        assertEquals(SyncState.Mode.OFF, c.state.mode)
        assertEquals("This device was removed on another one, so it stopped syncing.", c.state.problem)
        assertEquals(listOf(20L, 20L), listOf(a, b).map { it.total(day).first })
        // Back without a code, as it still has the key.
        c.control.turnOn()
        assertNull(c.state.problem)
        a.sync(); b.sync(); a.sync()
        assertEquals(listOf(30L, 30L), listOf(a, b).map { it.total(day).first })
    }

    @Test fun `starting over shuts the others out, and deleting everything stops them`() = runBlocking {
        val (folder, a, b) = three()
        a.use(day, 1, 10); b.use(day, 100, 10)
        a.control.turnOn(); pair(a, b)
        b.control.startOver()
        a.control.sync()
        assertEquals(SyncState.Mode.NEEDS_CODE, a.state.mode)
        pair(b, a); b.sync()
        assertEquals(20L, b.total(day).first)
        a.control.deleteEverything()
        assertEquals(listOf("k-off"), folder.names(""))
        b.control.sync()
        assertEquals(SyncState.Mode.OFF, b.state.mode)
        assertEquals(listOf("k-off"), folder.names(""))
        assertEquals(20L, b.total(day).first)
        b.control.turnOn()
        assertEquals(SyncState.Mode.ON, b.state.mode)
        a.control.turnOn()
        assertEquals(SyncState.Mode.NEEDS_CODE, a.state.mode)
    }

    @Test fun `only the right code works`() = runBlocking {
        val (folder, a, b) = three()
        a.use(day, 1, 10)
        a.control.turnOn(); b.control.turnOn()
        b.control.enterCode("hello")
        assertTrue(b.state.problem!!.startsWith("A code has 12"))
        val host = async(Dispatchers.IO) { a.control.invite() }
        while (a.state.invite == null) delay(1)
        b.control.enterCode("0000-0000-0000")
        assertTrue(b.state.problem!!.startsWith("No device answered"))
        assertEquals(SyncState.Mode.NEEDS_CODE, b.state.mode)
        a.control.stopInviting(); host.join()
        assertNull(a.state.invite)
        assertTrue(folder.names("i-").isEmpty())
    }

    @Test fun `the iPad goes along with its Mac`() = runBlocking {
        val (_, mac, pc) = three()
        mac.use(day, 1, 10); pc.use(day, 100, 10)
        mac.devices.store.add(Device(IPAD_FROM_MAC, "iPad", DeviceKind.TABLET, at(day, 400)), listOf(DeviceApp("a", "A", true)), listOf(DeviceVisit("a", at(day, 300), at(day, 330), 30 * minute)))
        mac.control.turnOn(); pair(mac, pc); mac.sync()
        assertEquals(50L, pc.total(day).first); assertEquals(50L, mac.total(day).first)
        val ipad = pc.devices.store.devices().single { it.kind == DeviceKind.TABLET }
        pc.devices.store.remove(ipad.id); pc.devices.store.noteRemoval(ipad.id)
        pc.sync(); mac.sync(); pc.sync()
        assertEquals(listOf(ipad.id), mac.gone)
        assertEquals(20L, pc.total(day).first)
        assertEquals(SyncState.Mode.ON, mac.state.mode)
    }

    @Test fun `a device that was added by hand before isn't there twice`() = runBlocking {
        val (_, a, b) = three()
        listOf(1, 10, 20).forEach { a.use(day, it, 5) }
        b.devices.store.add(Device("by-hand", "Desk", DeviceKind.COMPUTER, 1), listOf(DeviceApp("chrome.exe", "Chrome", true)), listOf(1, 10, 20).map { DeviceVisit("chrome.exe", at(day, it), at(day, it + 5), 5 * minute) })
        a.control.turnOn(); pair(a, b)
        assertEquals(listOf(a.devices.store.ownId), b.devices.store.devices().map { it.id })
        assertEquals(15L, b.total(day).first)
    }

    @Test fun `history from before visits goes along`() = runBlocking {
        val (_, a, b) = three()
        a.own.run("INSERT INTO apps (packageName, label) VALUES ('a', 'A')")
        a.own.run("INSERT INTO daily_usage (date, packageName, appLabel, durationMinutes, recordedAt) VALUES ('2026-12-01', 'a', 'A', 40, 0)")
        a.own.rebuildTotals()
        a.control.turnOn(); pair(a, b)
        assertEquals(40L, b.total(LocalDate.of(2026, 12, 1)).first)
    }

    // ── Google ────────────────────────────────────────────────

    private fun server(answer: (method: String, uri: URI, token: String?, body: ByteArray) -> Pair<Int, ByteArray>): Pair<HttpServer, String> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { http ->
            val (code, body) = answer(http.requestMethod, http.requestURI, http.requestHeaders.getFirst("Authorization"), http.requestBody.readBytes())
            http.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
            http.responseBody.use { if (body.isNotEmpty()) it.write(body) }
        }
        server.start()
        return server to "http://127.0.0.1:${server.address.port}"
    }

    @Test fun `talks to Drive`() {
        val asked = ArrayList<String>()
        var sent = ByteArray(0)
        val (server, url) = server { method, uri, token, body ->
            asked += "$method ${uri.path} $token"
            when {
                token == "Bearer old" -> 401 to "{}".toByteArray()
                method == "POST" -> { sent = body; 200 to """{"id":"new"}""".toByteArray() }
                method == "DELETE" -> 204 to ByteArray(0)
                uri.path.endsWith("/gone") -> 404 to "{}".toByteArray()
                uri.path.endsWith("/files/one") -> 200 to byteArrayOf(1, 2, 3)
                "pageToken=more%2B" in uri.rawQuery -> 200 to """{"files":[{"id":"two","name":"m-\u0062","createdTime":"2027-01-01T00:00:01.000Z"}]}""".toByteArray()
                else -> 200 to """{ "nextPageToken": "more+", "files": [ {"id":"one","name":"d-a","createdTime":"2027-01-01T00:00:00.000Z"} ] }""".toByteArray()
            }
        }
        try {
            val drive = DriveFolder(object : GoogleAccount { override fun token(rejected: String?) = if (rejected == null) "old" else "new" }, url)
            val files = drive.list()
            assertEquals(listOf("d-a", "m-b"), files.map { it.name })
            assertArrayEquals(byteArrayOf(1, 2, 3), drive.read(files[0]))
            assertNull(drive.read(RemoteFile("gone", "x", "")))
            drive.create("m-b-1", byteArrayOf(9, 8, 7))
            assertTrue("\"parents\":[\"appDataFolder\"]" in String(sent) && "\"name\":\"m-b-1\"" in String(sent))
            assertTrue(String(sent, Charsets.ISO_8859_1).contains("\r\n\r\n\u0009\u0008\u0007\r\n--"))
            drive.delete(files[0])
            assertEquals("DELETE /drive/v3/files/one Bearer new", asked.last())
        } finally { server.stop(0) }
    }

    @Test fun `signs in to Google in the browser`() {
        var refused = false
        val forms = ArrayList<String>()
        val (server, url) = server { _, _, _, body ->
            forms += String(body)
            if (refused) 400 to """{"error":"invalid_grant"}""".toByteArray()
            else 200 to """{"access_token":"t${forms.size}","expires_in":3599,"refresh_token":"r","scope":"$DRIVE_SCOPE"}""".toByteArray()
        }
        try {
            val kept = HashMap<String, String>()
            val secrets = object : Secrets {
                override fun get(name: String) = kept[name]
                override fun set(name: String, value: String?) { if (value == null) kept.remove(name) else kept[name] = value }
            }
            val google = GoogleSignIn("""{"installed":{"client_id":"me","client_secret":"s"}}""", secrets, { page ->
                val query = page.query.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
                Thread {
                    fun call(path: String) = (URL(query["redirect_uri"] + path).openConnection() as HttpURLConnection).responseCode
                    assertEquals(404, call("/?code=evil&state=wrong"))
                    assertEquals(200, call("/?state=${query["state"]}&code=4%2Fabc"))
                }.start()
            }, "http://127.0.0.1/auth", url)
            assertThrows(SignInNeeded::class.java) { google.token() }
            google.signIn(10_000)
            assertTrue("code=4%2Fabc" in forms.single() && "code_verifier=" in forms.single())
            assertEquals("t1", google.token())
            assertEquals("t2", google.token(rejected = "t1"))
            refused = true
            assertThrows(SignInNeeded::class.java) { google.token(rejected = "t2") }
            assertFalse(google.isSignedIn)
        } finally { server.stop(0) }
    }
}
