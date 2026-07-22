plugins {
    id("com.android.library") version "8.2.0"
    id("org.jetbrains.kotlin.android") version "1.9.22"
    id("maven-publish")
}

android {
    namespace = "com.smolanalytics"
    compileSdk = 34
    defaultConfig { minSdk = 21 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions { jvmTarget = "1.8" }
    publishing { singleVariant("release") }
}

// Publish via JitPack (tag the repo) or Maven. Consumers:
//   implementation("com.github.Arjun0606:smolanalytics:android-v0.1.0")   // JitPack
publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "com.smolanalytics"
            artifactId = "smolanalytics"
            version = "0.1.0"
            afterEvaluate { from(components["release"]) }
        }
    }
}
