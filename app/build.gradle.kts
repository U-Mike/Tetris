import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// Release-Signierung aus keystore.properties (liegt im Projekt-Root, NICHT eingecheckt).
// Fehlt die Datei, wird das Release-APK unsigniert gebaut.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val hasReleaseKey = !keystoreProps.getProperty("storeFile").isNullOrBlank()

android {
    namespace = "com.example.tetris"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.tetris"
        minSdk = 24
        targetSdk = 37
        // GitHub-Build setzt VERSION_CODE/VERSION_NAME (.github/workflows/build.yml): Minuten seit 1.1.2026 –
        // jede neue Version hat eine höhere Nummer und installiert sich als Update über die vorhandene.
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull()
            ?: ((System.currentTimeMillis() / 1000 - 1767225600L) / 60).toInt()
        versionName = System.getenv("VERSION_NAME") ?: "1.1-lokal"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R8-Optimierung AUS: Das Verschieben von Kotlin-Bibliotheksklassen führte auf
            // Fire OS 6 / Android 7.1 (Fire TV Stick 4K) beim Start zu IllegalAccessError.
            // Bei ~2,5 MB APK-Größe bringt R8 hier ohnehin kaum Nutzen.
            optimization {
                enable = false
            }
            if (hasReleaseKey) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
