package com.serein.desktop

import com.serein.desktop.mac.MacWatcher
import com.serein.desktop.mac.iconIn
import com.serein.desktop.mac.loginFile
import com.serein.desktop.mac.macIsDark
import com.serein.desktop.ui.programIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class MacTest {
    @Test fun `icons come from the app's own file, in the size that fits`() {
        val icns = File("src/main/icons/serein.icns").readBytes()
        assertEquals(64, iconIn(icns, 48)!!.width)
        assertEquals(1024, iconIn(icns, 5000)!!.width)
        assertEquals(null, iconIn(ByteArray(20), 48))
        assertEquals(null, iconIn(icns.copyOf(60), 48))
    }

    @Test fun `the file for starting at sign in is valid`() {
        val factory = DocumentBuilderFactory.newInstance().apply { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        val texts = factory.newDocumentBuilder().parse(loginFile("/Applications/A & B/Serein.app").byteInputStream()).getElementsByTagName("string")
        assertEquals(listOf("com.serein.desktop", "/usr/bin/open", "-g", "/Applications/A & B/Serein.app", "--args", "--tray"),
            (0 until texts.length).map { texts.item(it).textContent })
    }

    /** Only runs on a Mac, where run-mac.command does it before every install. It calls every macOS function that Serein uses to record. */
    @Test fun `this Mac answers`() {
        assumeTrue(onMac)
        val look = MacWatcher()
        repeat(3) { assertTrue(look.sample().idleMillis >= 0) }
        macIsDark()
        assertNotNull(programIcon("/System/Applications/Calculator.app"))
    }
}
