buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // Neuerer Kotlin-Compiler als der in AGP 9.1 eingebaute (2.2.10),
        // weil GeckoView/AndroidX schon mit neuerem Kotlin gebaut sind.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.20")
    }
}

plugins {
    id("com.android.application") version "9.1.1" apply false
}
