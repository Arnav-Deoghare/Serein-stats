package com.serein.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.serein.desktop.data.*
import com.serein.desktop.ui.Actions
import com.serein.desktop.ui.SereinApp
import com.serein.desktop.ui.TrayMenu
import com.serein.desktop.ui.Widget
import com.serein.desktop.sync.ComputerSync
import com.serein.desktop.mac.IpadImport
import com.serein.desktop.mac.IpadVisit
import com.serein.desktop.mac.ipadAppName
import com.serein.desktop.windows.Sites
import com.serein.devices.Added
import com.serein.devices.Device
import com.serein.devices.DeviceApp
import com.serein.devices.DeviceKind
import com.serein.devices.DeviceStore
import com.serein.devices.DeviceVisit
import com.serein.devices.IPAD_FROM_MAC
import com.serein.theme.ColorScheme
import com.serein.theme.colors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Point
import java.awt.desktop.AppReopenedListener
import java.io.File
import java.io.RandomAccessFile
import java.time.LocalDate
import java.time.LocalDateTime
import javax.swing.SwingUtilities
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Starts Serein, or passes the request on if it's already running.
 *   --tray  start without opening the window, as the computer does when you sign in
 *   --quit  close the Serein that's running, which run-windows.bat and run-mac.command do before replacing it
 */
fun main(args: Array<String>) {
    val folder = sereinFolder().apply { mkdirs() }
    val request = File(folder, "request")
    // Held until this program ends, however it ends.
    val lock = RandomAccessFile(File(folder, "running"), "rw").channel.tryLock()
    if (lock == null) {
        request.writeText(if ("--quit" in args) "quit" else "open")
        return
    }
    if ("--quit" in args) return
    request.delete()

    val store = Store(File(folder, "serein.db"), File(folder, if (onMac) "mac.db" else "windows.db"))
    val siteStore = Store(File(folder, "sites.db"), windows = null)
    val devices = OtherDevices(store, File(folder, "devices.db"))
    val shared = SharedSettings(store)
    val recorders = Recorders(Recorder(store, { shared.pauseRules }), Recorder(object : VisitSink by siteStore {
        override fun unlocked(at: Long) = Unit   // already in the other one
    }, { shared.pauseRules }))
    val sites = Sites(folder)
    val ipad = if (onMac) ipadImport(store, devices.store) else null
    val sync = ComputerSync(store, devices, recorders::save, removeIpad = { store.setSetting("ipad", "no"); ipad?.run(); devices.store.remove(IPAD_FROM_MAC) })
    Runtime.getRuntime().addShutdownHook(Thread { runCatching { recorders.stop() }; runCatching { store.close() }; runCatching { siteStore.close() }; runCatching { devices.close() } })

    // Counts the requests to open the window, so that one that is already open comes to the front.
    var opens by mutableStateOf(0)
    val opening = java.util.concurrent.Semaphore(0)
    fun openWindow() { opens++; opening.release() }
    // On a thread of its own, because the hook above waits for whatever is being recorded.
    fun quit() { thread { exitProcess(0) } }
    if ("--tray" !in args) openWindow()
    if (onMac) onOpenedAgain(::openWindow)
    thread(isDaemon = true, name = "recorder") {
        val look = watcher()
        val behindLock = AppBehindLock()
        while (true) {
            // One failed look, such as a program closing halfway through, must not end the recording.
            try {
                val sample = behindLock.of(look())
                recorders.tick(System.currentTimeMillis(), sample, sites.inFront(sample.app))
                if (request.exists()) {
                    if (request.readText() == "quit") quit() else openWindow()
                    request.delete()
                }
            } catch (e: Exception) {
                System.err.println("Serein couldn't record: $e")
            }
            Thread.sleep(1_000)
        }
    }

    if (ipad != null) thread(isDaemon = true, name = "ipad") {
        while (true) {
            try { ipad.run() } catch (e: Exception) { System.err.println("Serein couldn't bring in the iPad's time: $e") }
            Thread.sleep(15 * 60_000)
        }
    }

    sync.start()

    // The tray and the widget are there all day, and the window hardly ever. So Compose, which takes
    // far more memory than the rest of Serein, only starts once the window is opened.
    SwingUtilities.invokeLater {
        val tray = TrayMenu(::openWindow, onWidget = { shared.widget = !shared.widget }, ::quit)
        var widget: Widget? = null
        fun update() {
            tray.showWidgetState(shared.widget)
            if (!shared.widget) {
                widget?.close()
                widget = null
            } else {
                widget?.update() ?: run {
                    widget = Widget({ shared.theme.colors(shared.theme == ColorScheme.SYSTEM && deviceIsDark()) }, { shared.widgetOnTop },
                        read = { recorders.save(); store.day(LocalDate.now()) },
                        savedAt = { shared.widgetAt }, onMoved = { shared.widgetAt = it }, onOpen = ::openWindow)
                }
            }
        }
        shared.onChange = { SwingUtilities.invokeLater(::update) }
        update()
    }

    while (true) {
        opening.acquire()
        showWindow(store, siteStore, devices, sites, recorders, shared, ipad, sync) { opens }
        // Requests from while it was open have been answered.
        opening.drainPermits()
        System.gc()   // Compose itself stays loaded until Serein is started again.
    }
}

/** Shows Serein's window until it's closed. [opens] changes when it has to come to the front. */
private fun showWindow(store: Store, siteStore: Store, devices: OtherDevices, sites: Sites, recorders: Recorders, shared: SharedSettings,
    ipad: IpadImport?, sync: ComputerSync, opens: () -> Int) =
    application(exitProcessOnExit = false) {
        Window(onCloseRequest = ::exitApplication, title = "Serein", icon = painterResource("serein.png"),
            state = rememberWindowState(width = 440.dp, height = 780.dp)) {
            LaunchedEffect(opens()) {
                window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
                window.toFront()
                // A Mac leaves the window of an app without a Dock icon behind the others.
                if (onMac) Desktop.getDesktop().requestForeground(true)
            }
            val actions = remember { DesktopActions(store, siteStore, devices, sites, recorders, shared, ipad, sync, window) }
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

/** Serein has no Dock icon, so opening it again in Finder or Spotlight has to bring its window up. */
private fun onOpenedAgain(open: () -> Unit) = Desktop.getDesktop().addAppEventListener(AppReopenedListener { open() })

/** Where macOS keeps what other devices send it for Screen Time. */
private val BIOME = File(System.getProperty("user.home"), "Library/Biome")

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
    /** For the widget and the tray, which aren't drawn by Compose. */
    @Volatile var onChange: () -> Unit = {}

    private val themeNow = mutableStateOf(ColorScheme.values().firstOrNull { it.name == store.setting("theme") } ?: ColorScheme.SYSTEM)
    var theme: ColorScheme
        get() = themeNow.value
        set(value) { themeNow.value = value; store.setSetting("theme", value.name); onChange() }

    private val widgetNow = mutableStateOf(store.setting("widget") == "yes")
    var widget: Boolean
        get() = widgetNow.value
        set(value) { widgetNow.value = value; store.setSetting("widget", if (value) "yes" else "no"); onChange() }

    private val onTopNow = mutableStateOf(store.setting("widget_on_top") == "yes")
    var widgetOnTop: Boolean
        get() = onTopNow.value
        set(value) { onTopNow.value = value; store.setSetting("widget_on_top", if (value) "yes" else "no"); onChange() }

    /** Read every second by the recorder. */
    @Volatile var pauseRules: PauseRules = store.pauseRules()
        set(value) { store.setPauseRules(value); field = value }

    /** The widget's top left corner, or null if it was never moved. */
    var widgetAt: Point?
        get() = store.setting("widget_at")?.split(",")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }?.let { (x, y) -> Point(x, y) }
        set(value) { if (value != null) store.setSetting("widget_at", "${value.x},${value.y}") }
}

private class DesktopActions(private val store: Store, private val siteStore: Store, private val devices: OtherDevices, private val sites: Sites,
    private val recorders: Recorders, private val shared: SharedSettings, private val ipad: IpadImport?, override val sync: ComputerSync, private val window: Frame) : Actions {
    override fun day(date: LocalDate) = store.day(date)
    override fun usedBy(moment: LocalDateTime) = store.usedBy(moment)
    override fun firstDay() = store.firstDay()
    override fun apps() = store.apps()
    override fun sites(browser: AppRecord, date: LocalDate) = siteStore.day(date).apps.filter { it.app.id.startsWith("${browser.id}/") }
    override fun connectedBrowsers() = sites.connected()
    override fun setCounted(app: AppRecord, counted: Boolean) = store.setCounted(app.key, counted)

    override var startsWithWindows: Boolean?
        get() = startsAtSignIn
        set(value) { startsAtSignIn = value }
    override var startupAsked: Boolean
        get() = store.setting("startup_asked") != null
        set(value) { if (value) store.setSetting("startup_asked", "yes") }
    override var theme: ColorScheme
        get() = shared.theme
        set(value) { shared.theme = value }
    override var widget: Boolean
        get() = shared.widget
        set(value) { shared.widget = value }
    override var widgetOnTop: Boolean
        get() = shared.widgetOnTop
        set(value) { shared.widgetOnTop = value }
    override var pauseRules: PauseRules
        get() = shared.pauseRules
        set(value) { shared.pauseRules = value }

    override fun ipad() = ipad?.status

    override fun bringIpad() {
        store.setSetting("ipad", "yes")
        sync.ipadWanted()
        thread(isDaemon = true) { ipad?.run() }
    }

    override fun allowIpad() {
        // Choosing the folder is how a Mac app is allowed to read it.
        System.setProperty("apple.awt.fileDialogForDirectories", "true")
        val chosen = try {
            FileDialog(window, "Choose the Biome folder to let Serein read the iPad's time", FileDialog.LOAD).apply {
                directory = BIOME.path
                isVisible = true
            }.file
        } finally {
            System.setProperty("apple.awt.fileDialogForDirectories", "false")
        }
        if (chosen != null) thread(isDaemon = true) { ipad?.run() }
    }

    override fun saveBackup(): String? {
        val file = pick(FileDialog.SAVE, "Save a backup", "Serein computer backup ${LocalDate.now()}.zip") ?: return null
        recorders.save()
        // Written next to it first, so a failure can't ruin an older backup with the same name.
        val part = File(file.path + ".part")
        return try {
            val visits = part.outputStream().use { Backup.write(store, siteStore, it, devices = devices.store) }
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

    override suspend fun allDevices(first: LocalDate, last: LocalDate) = withContext(Dispatchers.IO) { devices.load(first, last) }
    override fun firstDayElsewhere() = devices.store.firstDay()
    override fun addDevice(): Added? = pick(FileDialog.LOAD, "Add a backup from another device", "*.zip")?.let(devices::add)
    override fun removeDevice(id: String) {
        // Otherwise the Mac would bring it back a moment later. Settings can turn it on again.
        if (id == IPAD_FROM_MAC) { store.setSetting("ipad", "no"); ipad?.run() }
        devices.store.remove(id)
        sync.removed(id)
    }

    private fun pick(mode: Int, title: String, name: String): File? {
        val dialog = FileDialog(window, title, mode).apply { file = name; isVisible = true }
        return dialog.file?.let { File(dialog.directory, it) }
    }
}

/** Puts the iPad's visits next to those of other devices, unless the iPad was removed there. */
internal fun ipadImport(store: Store, devices: DeviceStore, biome: File = BIOME) = IpadImport(biome, { store.setting("ipad") != "no" },
    saved = { from, to -> devices.visits(IPAD_FROM_MAC, from, to).map { IpadVisit(it.app, it.startedAt, it.endedAt) } },
    save = { name, until, visits ->
        devices.add(Device(IPAD_FROM_MAC, name, DeviceKind.TABLET, until),
            visits.map { it.app }.distinct().map { DeviceApp(it, ipadAppName(it), counted = true) },
            visits.map { DeviceVisit(it.app, it.startedAt, it.endedAt, it.endedAt - it.startedAt) })
    })
