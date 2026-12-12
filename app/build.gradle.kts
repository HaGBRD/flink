plugins {
    id("com.android.application")
}

// Version: am PC 1, bei GitHub die laufende Build-Nummer (damit Updates immer "neuer" sind)
val buildNumber = providers.environmentVariable("VERSION_CODE").orNull?.toIntOrNull() ?: 1
val geckoviewVersion = providers.gradleProperty("geckoviewVersion").get()
val ciKeystore = providers.environmentVariable("KEYSTORE_FILE").orNull

android {
    namespace = "de.sash.flink"
    compileSdk = 37

    defaultConfig {
        applicationId = "de.sash.flink"
        minSdk = 26
        targetSdk = 36
        versionCode = buildNumber
        versionName = "1.$buildNumber"
    }

    signingConfigs {
        // Bei GitHub: derselbe Schlüssel wie am Laptop -> Updates passen über die installierte App
        if (ciKeystore != null) {
            create("ci") {
                storeFile = file(ciKeystore)
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        debug {
            // Handy (ARM) + Emulator auf dem PC (x86_64)
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            // Nur 64-Bit-ARM (alle modernen Handys, auch das OnePlus 15).
            // Spart rund zwei Drittel der APK-Größe.
            ndk { abiFilters += "arm64-v8a" }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Zum Selbst-Installieren mit dem Debug-Schlüssel signiert
            signingConfig = signingConfigs.getByName(if (ciKeystore != null) "ci" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // GeckoView = die Engine von Firefox. Version steht in gradle.properties
    implementation("org.mozilla.geckoview:geckoview:$geckoviewVersion")
    implementation("androidx.appcompat:appcompat:1.7.1")
}
