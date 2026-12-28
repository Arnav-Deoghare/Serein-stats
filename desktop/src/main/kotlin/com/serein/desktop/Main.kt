package com.serein.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.serein.desktop.data.*
import com.serein.desktop.ui.Actions
import com.serein.desktop.ui.SereinApp
import com.serein.desktop.ui.Theme
import com.serein.desktop.ui.Widget
import com.serein.desktop.windows.Sites
import com.serein.desktop.windows.Startup
import com.serein.desktop.windows.WindowsWatcher
import kotlinx.coroutines.delay
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Point
import java.io.File
import java.io.RandomAccessFile
import java.time.LocalDate
import kotlin.concurrent.thread

/**
 * Starts Serein, or passes the request on if it's already running.
 *   --tray  start without opening the window, as Windows does when you sign in
 *   --quit  close the Serein that's running, which run-windows.bat does before replacing it
 */
fun main(args: Array<String>) {
    val folder = File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "Serein").apply { mkdirs() }
    val request = File(folder, "request")
    // Held until this program ends, however it ends.
    val lock = RandomAccessFile(File(folder, "running"), "rw").channel.tryLock()
    if (lock == null) {
        request.writeText(if ("--quit" in args) "quit" else "open")
        return
    }
    if ("--quit" in args) return
    request.delete()

    val store = Store(File(folder, "serein.db"))
    val siteStore = Store(File(folder, "sites.db"), windows = null)
    val recorders = Recorders(Recorder(store), Recorder(object : VisitSink by siteStore {
        override fun unlocked(at: Long) = Unit   // already in the other one
    }))
    val sites = Sites(folder)
    val shared = SharedSettings(store)
    Runtime.getRuntime().addShutdownHook(Thread { runCatching { recorders.stop() }; runCatching { store.close() }; runCatching { siteStore.close() } })

    var open by mutableStateOf("--tray" !in args)
    // Counts the requests to open the window, so that one that is already open comes to the front.
    var opens by mutableStateOf(0)
    fun openWindow() { open = true; opens++ }
    var quit by mutableStateOf(false)
    thread(isDaemon = true, name = "recorder") {
        val watcher = WindowsWatcher()
        while (true) {
            // One failed look, such as a program closing halfway through, must not end the recording.
            try {
                val sample = watcher.sample()
                recorders.tick(System.currentTimeMillis(), sample, sites.inFront(sample.app))
                if (request.exists()) {
                    if (request.readText() == "quit") quit = true else openWindow()
                    request.delete()
                }
            } catch (e: Exception) {
                System.err.println("Serein couldn't record: $e")
            }
            Thread.sleep(1_000)
        }
    }

    application {
        if (quit) LaunchedEffect(Unit) { exitApplication() }
        val icon = painterResource("serein.png")
        Tray(icon, tooltip = "Serein", onAction = ::openWindow, menu = {
            Item("Open Serein", onClick = ::openWindow)
            Item(if (shared.widget) "Hide widget" else "Show widget", onClick = { shared.widget = !shared.widget })
            Item("Quit and stop recording", onClick = ::exitApplication)
        })
        if (shared.widget) Widget(shared.theme, shared.widgetOnTop, read = { recorders.save(); store.day(LocalDate.now()) },
            savedAt = { shared.widgetAt }, onMoved = { shared.widgetAt = it }, onOpen = ::openWindow)
        if (open) Window(onCloseRequest = { open = false }, title = "Serein", icon = icon,
            state = rememberWindowState(width = 440.dp, height = 780.dp)) {
            LaunchedEffect(opens) {
                window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
                window.toFront()
            }
            val actions = remember { DesktopActions(store, siteStore, sites, recorders, shared, window) }
            var now by remember { mutableStateOf(System.currentTimeMillis()) }
            LaunchedEffect(Unit) {
                while (true) {
                    recorders.save()
                    now = System.currentTimeMillis()
                    delay(5_000)
                }
            }
            SereinApp(actions, LocalDate.now(), now)
        }
    }
}

/** Apps, and the websites within them, by the same rules. */
class Recorders(private val apps: Recorder, private val sites: Recorder) {
    fun tick(now: Long, sample: Sample, site: App?) {
        apps.tick(now, sample)
        sites.tick(now, sample.copy(app = site))
    }
    fun save() { apps.save(); sites.save() }
    fun stop() { apps.stop(); sites.stop() }
}

/** Settings that the window, the widget and the tray menu share. Changing one updates all three. */
private class SharedSettings(private val store: Store) {
    private val themeNow = mutableStateOf(Theme.values().firstOrNull { it.name == store.setting("theme") } ?: Theme.SYSTEM)
    var theme: Theme
        get() = themeNow.value
        set(value) { themeNow.value = value; store.setSetting("theme", value.name) }

    private val widgetNow = mutableStateOf(store.setting("widget") == "yes")
    var widget: Boolean
        get() = widgetNow.value
        set(value) { widgetNow.value = value; store.setSetting("widget", if (value) "yes" else "no") }

    private val onTopNow = mutableStateOf(store.setting("widget_on_top") == "yes")
    var widgetOnTop: Boolean
        get() = onTopNow.value
        set(value) { onTopNow.value = value; store.setSetting("widget_on_top", if (value) "yes" else "no") }

    /** The widget's top left corner, or null if it was never moved. */
    var widgetAt: Point?
        get() = store.setting("widget_at")?.split(",")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }?.let { (x, y) -> Point(x, y) }
        set(value) { if (value != null) store.setSetting("widget_at", "${value.x},${value.y}") }
}

private class DesktopActions(private val store: Store, private val siteStore: Store, private val sites: Sites,
    private val recorders: Recorders, private val shared: SharedSettings, private val window: Frame) : Actions {
    override fun day(date: LocalDate) = store.day(date)
    override fun firstDay() = store.firstDay()
    override fun apps() = store.apps()
    override fun sites(browser: AppRecord, date: LocalDate) = siteStore.day(date).apps.filter { it.app.id.startsWith("${browser.id}/") }
    override fun connectedBrowsers() = sites.connected()
    override fun setCounted(app: AppRecord, counted: Boolean) = store.setCounted(app.key, counted)

    override var startsWithWindows: Boolean?
        get() = if (Startup.available) Startup.enabled else null
        set(value) { Startup.enabled = value == true }
    override var startupAsked: Boolean
        get() = store.setting("startup_asked") != null
        set(value) { if (value) store.setSetting("startup_asked", "yes") }
    override var theme: Theme
        get() = shared.theme
        set(value) { shared.theme = value }
    override var widget: Boolean
        get() = shared.widget
        set(value) { shared.widget = value }
    override var widgetOnTop: Boolean
        get() = shared.widgetOnTop
        set(value) { shared.widgetOnTop = value }

    override fun saveBackup(): String? {
        val file = pick(FileDialog.SAVE, "Save a backup", "Serein computer backup ${LocalDate.now()}.zip") ?: return null
        recorders.save()
        // Written next to it first, so a failure can't ruin an older backup with the same name.
        val part = File(file.path + ".part")
        return try {
            val visits = part.outputStream().use { Backup.write(store, siteStore, it) }
            java.nio.file.Files.move(part.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            "Saved $visits visits to ${file.name}."
        } catch (e: Exception) {
            part.delete()
            "The backup couldn't be saved there. Try another folder."
        }
    }

    override fun restoreBackup(): String? {
        val file = pick(FileDialog.LOAD, "Restore a backup", "*.zip") ?: return null
        return try {
            "Restored ${file.inputStream().use { Backup.restore(store, siteStore, it) }} visits."
        } catch (e: BackupException) {
            e.message
        } catch (e: java.io.IOException) {
            "That file couldn't be opened."
        }
    }

    private fun pick(mode: Int, title: String, name: String): File? {
        val dialog = FileDialog(window, title, mode).apply { file = name; isVisible = true }
        return dialog.file?.let { File(dialog.directory, it) }
    }
}
