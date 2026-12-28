import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Serein for computers. A build of its own, so nothing here can affect the Android app.
plugins {
    kotlin("jvm") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("net.java.dev.jna:jna-platform:5.15.0")
    implementation("org.xerial:sqlite-jdbc:3.47.1.0")
    testImplementation("junit:junit:4.13.2")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

compose.desktop {
    application {
        mainClass = "com.serein.desktop.MainKt"
        // Serein sits in the tray all day, so it keeps its memory small and hands back what it doesn't use.
        jvmArgs("-Xmx192m", "-XX:+UseSerialGC", "-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=20")
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Serein"
            packageVersion = "1.0.0"
            description = "Serein"
            vendor = "Serein"
            // Without jdk.accessibility, Serein can't start on a computer where Java is set up for screen readers.
            modules("java.sql", "jdk.unsupported", "jdk.accessibility")
            windows { iconFile.set(project.file("src/main/icons/serein.ico")) }
        }
    }
}

// jpackage makes Serein.exe read-only, and then the next build can't replace it.
tasks.matching { it.name == "createDistributable" }.configureEach {
    val program = layout.buildDirectory.file("compose/binaries/main/app/Serein/Serein.exe")
    doLast { program.get().asFile.setWritable(true) }
}
