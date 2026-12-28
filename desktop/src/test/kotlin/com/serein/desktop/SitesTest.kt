package com.serein.desktop

import com.serein.desktop.data.App
import com.serein.desktop.data.Recorder
import com.serein.desktop.data.Sample
import com.serein.desktop.data.Store
import com.serein.desktop.windows.Sites
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

class SitesTest {
    @get:Rule val folder = TemporaryFolder()
    private val running = mutableSetOf(1L, 2L, 3L)
    private val sites by lazy { Sites(folder.root) { it in running } }
    private val chrome = App("chrome.exe", "Chrome", null)
    private val brave = App("brave.exe", "Brave", null)
    private val code = App("code.exe", "VS Code", null)

    private fun helper(process: Int, browser: String, site: String) = File(folder.root, "browser-$process.site").apply { writeText("$browser\n$site\n") }

    @Test fun `the site comes from the browser in front, whichever profile it is`() {
        helper(1, "chrome.exe", ""); helper(2, "chrome.exe", "example.com"); helper(3, "brave.exe", "a.org")
        assertEquals(App("chrome.exe/example.com", "example.com", null), sites.inFront(chrome))
        assertEquals("brave.exe/a.org", sites.inFront(brave)?.id)
        assertEquals(null, sites.inFront(code))
        assertEquals(null, sites.inFront(null))
        assertEquals(setOf("chrome.exe", "brave.exe"), sites.connected())
    }

    @Test fun `a helper that is gone is forgotten`() {
        val file = helper(1, "chrome.exe", "example.com")
        running.clear()
        assertEquals(null, sites.inFront(chrome))
        assertEquals(emptySet<String>(), sites.connected())
        assertFalse(file.exists())
    }

    @Test fun `only a host name is a site`() {
        for (bad in listOf("", "https://example.com/a", "example.com/a?b", "two words", "a..b", "EXAMPLE.com", "a\tb", "a".repeat(254))) {
            helper(1, "chrome.exe", bad)
            assertEquals(bad, null, sites.inFront(chrome))
        }
        for (good in listOf("localhost", "xn--mnchen-3ya.de", "my_pc.lan", "192.168.0.1", "[::1]")) {
            helper(1, "chrome.exe", good)
            assertEquals(good, sites.inFront(chrome)?.label)
        }
    }

    @Test fun `sites get the browser's time and nothing is counted twice`() {
        val zone = ZoneId.of("Asia/Kolkata")
        val day = LocalDate.of(2026, 12, 28)
        val apps = Store(null, zone = { zone })
        val siteStore = Store(null, zone = { zone })
        val recorders = Recorders(Recorder(apps) { zone }, Recorder(siteStore) { zone })
        var now = day.atTime(23, 50).atZone(zone).toInstant().toEpochMilli()
        fun use(app: App, site: String, seconds: Int, sample: (Int) -> Sample = { Sample(app) }) {
            helper(1, "chrome.exe", site)
            repeat(seconds) { recorders.tick(now, sample(it), sites.inFront(app)); now += 1000 }
        }
        use(chrome, "example.com", 100)
        use(chrome, "", 50)                  // a new tab or a private window
        use(chrome, "b.org", 60)
        use(code, "b.org", 40)               // the browser is behind another program
        use(chrome, "b.org", 200) { Sample(chrome, locked = true) }
        use(chrome, "video.com", 400) { Sample(chrome, idleMillis = 1_000_000, watching = true) }   // past midnight
        recorders.stop()
        fun Store.seconds(date: LocalDate) = day(date).apps.associate { it.app.id to it.millis / 1000 }
        assertEquals(mapOf("chrome.exe" to 360L, "code.exe" to 40L), apps.seconds(day))   // 100 + 50 + 60 + 150, whatever the sites add up to
        assertEquals(mapOf("chrome.exe/example.com" to 100L, "chrome.exe/b.org" to 60L, "chrome.exe/video.com" to 150L), siteStore.seconds(day))
        assertEquals(mapOf("chrome.exe/video.com" to 249L), siteStore.seconds(day.plusDays(1)))
        assertEquals(mapOf("chrome.exe" to 249L), apps.seconds(day.plusDays(1)))
        assertEquals(400_000L, apps.day(day).millis)
    }
}
