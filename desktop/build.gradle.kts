import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Serein for computers. A build of its own, so nothing here can affect the Android app.
plugins {
    kotlin("jvm") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

// iCloud marks the folders in Desktop and Documents, and macOS refuses to sign an app with such a mark.
// So a Mac builds outside of them. run-mac.command reads the app from there.
if (System.getProperty("os.name").startsWith("Mac")) {
    layout.buildDirectory.set(File(System.getProperty("user.home"), "Library/Caches/Serein-build"))
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("net.java.dev.jna:jna-platform:5.15.0")
    implementation("org.xerial:sqlite-jdbc:3.47.1.0")
    // Nook's key exchange, for pairing devices.
    implementation("com.google.crypto.tink:tink:1.15.0")
    testImplementation("junit:junit:4.13.2")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

// Serein's look, which the Android app compiles too.
sourceSets.main {
    kotlin.srcDir("../shared/kotlin")
    resources.srcDir("../shared/res")
}

compose.desktop {
    application {
        mainClass = "com.serein.desktop.MainKt"
        // Serein sits in the tray all day, so it keeps its memory small and hands back what it doesn't use.
        jvmArgs("-Xmx192m", "-XX:+UseSerialGC", "-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=20",
            // The widget and the tray are drawn without the graphics card, whose driver would take more memory than all of Serein.
            "-Dsun.java2d.d3d=false")
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg)
            packageName = "Serein"
            packageVersion = "1.0.0"
            description = "Serein"
            vendor = "Serein"
            // Without jdk.accessibility, Serein can't start on a computer where Java is set up for screen readers.
            modules("java.sql", "jdk.unsupported", "jdk.accessibility",
                // Google's servers can't be reached without this one.
                "jdk.crypto.ec")
            windows { iconFile.set(project.file("src/main/icons/serein.ico")) }
            macOS {
                iconFile.set(project.file("src/main/icons/serein.icns"))
                bundleID = "com.serein.desktop"
                // No Dock icon, only the one in the menu bar. And macOS must not slow Serein down
                // while its window is closed, because then it would miss time.
                infoPlist { extraKeysRawXml = "<key>LSUIElement</key><true/><key>NSAppSleepDisabled</key><true/>" }
            }
        }
    }
}

// jpackage makes Serein.exe read-only, and then the next build can't replace it.
tasks.matching { it.name == "createDistributable" }.configureEach {
    val program = layout.buildDirectory.file("compose/binaries/main/app/Serein/Serein.exe")
    doLast { program.get().asFile.setWritable(true) }
}
