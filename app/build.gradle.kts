import java.util.Properties
import java.io.FileInputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
}

// Release signing credentials come from keystore.properties locally (gitignored,
// see keystore.properties.example) or from environment variables in CI. Neither
// being present is fine for everyday debug builds — only `assembleRelease` needs them.
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
}
fun signingProp(key: String, env: String): String? =
    keystoreProperties.getProperty(key) ?: System.getenv(env)

android {
    namespace = "com.serein.stats"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.serein.stats"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "1.0.0"
        // versionName is the base version; it only changes when you edit it. GitHub Actions builds
        // (see .github/workflows/release.yml) add a timestamp: 1.0.0-202612121200 for stable
        // releases from main, 1.0.0-dev.202612121130 for test builds from develop, and a
        // time-based versionCode so each one installs over the last. Local builds keep these values.
        (project.findProperty("sereinVersionName") as String?)?.let { versionName = it }
        (project.findProperty("sereinVersionCode") as String?)?.toIntOrNull()?.let { versionCode = it }

        // GitHub repository whose Releases "Check for updates" looks at, as "owner/repo" (must be public).
        buildConfigField("String", "UPDATE_REPO", "\"Arnav-Deoghare/Serein-stats\"")
    }

    signingConfigs {
        create("release") {
            signingProp("storeFile", "SEREIN_STORE_FILE")?.let { storeFile = file(it) }
            storePassword = signingProp("storePassword", "SEREIN_STORE_PASSWORD")
            keyAlias      = signingProp("keyAlias", "SEREIN_KEY_ALIAS")
            keyPassword   = signingProp("keyPassword", "SEREIN_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
        }
    }

    // Serein's look, which the Windows app compiles too.
    sourceSets.getByName("main") {
        kotlin.srcDir("../shared/kotlin")
        res.srcDir("../shared/res")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.8" }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    // The database and widget tests run on the computer, in Robolectric's copy of Android.
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric needs this to open files on Java 17 and newer.
        unitTests.all { it.jvmArgs("--add-opens=java.base/java.io=ALL-UNNAMED") }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling)
    implementation(libs.activity.compose)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.appcompat)
    implementation(libs.work.runtime.ktx)
    // For sync: signing in to Google, and Nook's key exchange.
    implementation(libs.play.services.auth)
    implementation(libs.tink.android)
    ksp(libs.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
