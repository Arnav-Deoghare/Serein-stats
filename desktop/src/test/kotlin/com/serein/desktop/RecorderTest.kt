package com.serein.desktop

import com.serein.desktop.data.App
import com.serein.desktop.data.AppBehindLock
import com.serein.desktop.data.PauseRules
import com.serein.desktop.data.Recorder
import com.serein.desktop.data.Sample
import com.serein.desktop.data.Visit
import com.serein.desktop.data.VisitSink
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RecorderTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val chrome = App("chrome.exe", "Chrome", null)
    private val code = App("code.exe", "VS Code", null)

    private val visits = linkedMapOf<Pair<Long, String>, Visit>()
    private val unlocks = mutableListOf<Long>()
    private var rules = PauseRules()
    private val recorder = Recorder(object : VisitSink {
        override fun save(app: App, visit: Visit) { visits[visit.startedAt to visit.appId] = visit }
        override fun unlocked(at: Long) { unlocks += at }
    }, { rules }) { zone }

    private fun at(day: Int, hour: Int, minute: Int = 0) =
        LocalDateTime.of(2026, 12, day, hour, minute).atZone(zone).toInstant().toEpochMilli()
    private var now = at(28, 10)

    /** The same thing on screen for [seconds]. */
    private fun run(seconds: Int, sample: (Int) -> Sample) = repeat(seconds) { recorder.tick(now, sample(it)); now += 1000 }
    private fun use(app: App?, seconds: Int) = run(seconds) { Sample(app) }
    private fun result() = recorder.stop().let { visits.values.map { it.appId to it.millis / 1000 } }

    @Test fun `switching apps ends one visit and starts the next`() {
        use(chrome, 60); use(code, 30); use(chrome, 11)
        assertEquals(listOf("chrome.exe" to 60L, "code.exe" to 30L, "chrome.exe" to 10L), result())
    }

    @Test fun `no window in front for a moment is still one visit`() {
        use(chrome, 60); use(null, 2); use(chrome, 11)
        assertEquals(listOf("chrome.exe" to 70L), result())
        assertEquals(72_000L, visits.values.single().let { it.endedAt - it.startedAt })
    }

    @Test fun `no window for longer is two visits`() {
        use(chrome, 60); use(null, 20); use(chrome, 11)
        assertEquals(listOf("chrome.exe" to 60L, "chrome.exe" to 10L), result())
    }

    @Test fun `counting stops five minutes after the last touch`() {
        run(1800) { Sample(chrome, idleMillis = it * 1000L) }
        assertEquals(listOf("chrome.exe" to 300L), result())
    }

    @Test fun `a video keeps counting without a touch`() {
        run(1801) { Sample(chrome, idleMillis = it * 1000L, watching = true) }
        assertEquals(listOf("chrome.exe" to 1800L), result())
    }

    @Test fun `the time without a touch can be changed, also halfway through`() {
        rules = PauseRules(idleMinutes = 1)
        run(600) { Sample(chrome, idleMillis = it * 1000L) }
        rules = PauseRules(idleMinutes = 15)
        run(600) { Sample(chrome, idleMillis = (600 + it) * 1000L) }
        assertEquals(listOf("chrome.exe" to 60L, "chrome.exe" to 300L), result())
    }

    @Test fun `counting never stops without a touch when that is chosen`() {
        rules = PauseRules(idleMinutes = null)
        run(7201) { Sample(chrome, idleMillis = it * 1000L) }
        assertEquals(listOf("chrome.exe" to 7200L), result())
    }

    @Test fun `a video can be left out`() {
        rules = PauseRules(watchingCounts = false)
        run(1800) { Sample(chrome, idleMillis = it * 1000L, watching = true) }
        assertEquals(listOf("chrome.exe" to 300L), result())
    }

    @Test fun `a dark display can count, but still not for longer than without a touch`() {
        rules = PauseRules(whenDisplayOff = false)
        run(1800) { Sample(chrome, displayOn = false, idleMillis = it * 1000L) }
        assertEquals(listOf("chrome.exe" to 300L), result())
    }

    @Test fun `locked time can count for the app from before, and unlocks are still noted`() {
        rules = PauseRules(whenLocked = false)
        val behindLock = AppBehindLock()
        run(60) { behindLock.of(Sample(chrome)) }
        run(60) { behindLock.of(Sample(if (it < 5) App("lockapp.exe", "Lock screen", null) else null, locked = true)) }
        run(61) { behindLock.of(Sample(chrome)) }
        assertEquals(listOf("chrome.exe" to 180L), result())
        assertEquals(listOf(at(28, 10) + 120_000), unlocks)
    }

    @Test fun `a locked computer or a dark display doesn't count, even with a video on`() {
        use(chrome, 60)
        run(600) { Sample(chrome, locked = true, watching = true) }
        use(chrome, 60)
        run(600) { Sample(chrome, displayOn = false, watching = true) }
        assertEquals(listOf("chrome.exe" to 60L, "chrome.exe" to 60L), result())
        assertEquals(listOf(at(28, 10) + 660_000), unlocks)
    }

    @Test fun `sleep doesn't count`() {
        use(chrome, 61)
        now += 8 * 3_600_000
        use(chrome, 31)
        assertEquals(listOf("chrome.exe" to 60L, "chrome.exe" to 30L), result())
    }

    @Test fun `a visit over midnight is split`() {
        now = at(28, 23, 59)
        use(chrome, 121)
        assertEquals(listOf("chrome.exe" to 60L, "chrome.exe" to 60L), result())
        assertEquals(at(29, 0), visits.values.last().startedAt)
        assertEquals(at(29, 0), visits.values.first().endedAt)
    }

    @Test fun `setting the clock back never makes a visit negative`() {
        use(chrome, 61)
        now -= 3_600_000
        use(chrome, 31)
        assertEquals(listOf("chrome.exe" to 60L, "chrome.exe" to 30L), result())
    }

    @Test fun `a visit is saved while it's still going on`() {
        use(chrome, 45)
        assertEquals(30L, visits.values.single().millis / 1000)
    }
}
