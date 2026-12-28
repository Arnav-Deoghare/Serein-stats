package com.serein.stats.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionsTest {
    @Test
    fun baseVersionDecidesFirst() {
        assertTrue(Versions.isNewer("1.0.1", "1.0.0-202612121200"))
        assertTrue(Versions.isNewer("1.10.0", "1.9.0"))
    }

    @Test
    fun laterTimestampWinsWithinABase() {
        assertTrue(Versions.isNewer("v1.0.0-202612121200", "1.0.0-dev.202612121130"))
        assertTrue(Versions.isNewer("1.0.0-dev.202612121300", "1.0.0-202612121200"))
        assertTrue(Versions.isNewer("1.0.0-dev.202612121130", "1.0.0"))
    }

    @Test
    fun sameVersionIsNotNewer() {
        assertEquals(0, Versions.compare("v1.0.0", "1.0.0"))
        assertFalse(Versions.isNewer("1.0.0-202612121200", "1.0.0-202612121200"))
    }

    @Test
    fun olderTestTagIsNotNewer() {
        assertFalse(Versions.isNewer("v0.1.0-test", "1.0.0"))
    }

    @Test
    fun stableBuildsOnlyMoveToStableReleases() {
        val all = listOf("1.0.0-202612121200", "1.0.0-dev.202612121300", "1.0.0")
        assertEquals("1.0.0-202612121200", Versions.newest(all, testBuilds = false))
        assertEquals("1.0.0-dev.202612121300", Versions.newest(all, testBuilds = true))
        assertEquals(null, Versions.newest(listOf("1.0.0-dev.202612121300"), testBuilds = false))
    }
}
