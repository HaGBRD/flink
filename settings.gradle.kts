pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Hier liegt GeckoView (die Firefox-Engine)
        maven("https://maven.mozilla.org/maven2/")
    }
}

rootProject.name = "Flink"
include(":app")
