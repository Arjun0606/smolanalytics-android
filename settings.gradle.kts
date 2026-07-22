pluginManagement {
    // AGP (com.android.library) lives in google(), not the plugin portal — without this a
    // clean build (e.g. JitPack) can't resolve the Android plugin.
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "smolanalytics"
