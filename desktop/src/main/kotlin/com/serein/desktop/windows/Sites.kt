package com.serein.desktop.windows

import com.serein.desktop.data.App
import java.io.File
import java.io.IOException

/**
 * Which site is open in each browser. The Driftlog extension knows that, and SereinBrowser.exe (see
 * desktop/browser) keeps the newest one in a small file here for as long as the browser runs. Every
 * profile of a browser has its own file, and only the one whose window is in front names a site.
 */
class Sites(private val folder: File, private val isRunning: (Long) -> Boolean = ::helperIsRunning) {
    /** The site in front in [browser], as an app of its own, such as "chrome.exe/example.com". */
    fun inFront(browser: App?): App? {
        if (browser == null || browser.id !in BROWSERS) return null
        val site = open().firstOrNull { (id, site) -> id == browser.id && site != "" }?.second ?: return null
        return App("${browser.id}/$site", site, null)
    }

    /** The browsers that Driftlog is telling Serein about now. */
    fun connected(): Set<String> = open().map { it.first }.toSet()

    private fun open(): List<Pair<String, String>> =
        folder.listFiles { file -> FILE.matches(file.name) }.orEmpty().mapNotNull { file ->
            if (!isRunning(FILE.matchEntire(file.name)!!.groupValues[1].toLong())) {
                file.delete()   // the PC or the browser stopped before it could be removed
                return@mapNotNull null
            }
            // It's replaced or removed at any moment, and then the next look has it.
            val lines = try { java.nio.file.Files.readAllLines(file.toPath()) } catch (e: IOException) { return@mapNotNull null }
            val site = lines.getOrElse(1) { "" }
            lines.firstOrNull()?.let { it to if (HOST.matches(site)) site else "" }
        }

    companion object {
        /** The browsers that Driftlog can run in and run-windows.bat connects. */
        val BROWSERS = mapOf("brave.exe" to "Brave", "chrome.exe" to "Chrome", "msedge.exe" to "Edge")

        private val FILE = Regex("browser-(\\d{1,10})\\.site")
        /** The same rule as in SereinBrowser.cs: a host name, never an address. */
        private val HOST = Regex("(?=.{1,253}$)([a-z0-9_-]+(\\.[a-z0-9_-]+)*\\.?|\\[[0-9a-f:.]+])")

        private fun helperIsRunning(process: Long) = ProcessHandle.of(process)
            .flatMap { it.info().command() }.map { it.endsWith("\\SereinBrowser.exe", ignoreCase = true) }.orElse(false)
    }
}
