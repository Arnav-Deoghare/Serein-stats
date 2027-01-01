package com.serein.desktop.mac

import java.io.File

/**
 * Whether the Mac starts Serein when you sign in, by a small file that macOS reads then. It's also
 * listed in System Settings, under Login Items.
 */
object MacStartup {
    private val file = File(System.getProperty("user.home"), "Library/LaunchAgents/com.serein.desktop.plist")

    /** Serein.app. Null while running from the source code. */
    private val app: String? = System.getProperty("jpackage.app-path")?.substringBefore("/Contents/MacOS/")?.takeIf { it.endsWith(".app") }

    /** Null when Serein isn't installed. */
    var enabled: Boolean?
        get() = if (app == null) null else file.exists()
        set(on) {
            if (on == true && app != null) {
                file.parentFile.mkdirs()
                file.writeText(loginFile(app))
            } else file.delete()
        }
}

/** Opened the way Finder does, so that macOS sees Serein itself and keeps the access it was given. */
internal fun loginFile(app: String): String {
    val path = app.replace("&", "&amp;").replace("<", "&lt;")
    return """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
        <plist version="1.0">
        <dict>
            <key>Label</key><string>com.serein.desktop</string>
            <key>ProgramArguments</key>
            <array><string>/usr/bin/open</string><string>-g</string><string>$path</string><string>--args</string><string>--tray</string></array>
            <key>RunAtLoad</key><true/>
        </dict>
        </plist>
    """.trimIndent() + "\n"
}
