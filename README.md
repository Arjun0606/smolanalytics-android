# smolanalytics (Android / Kotlin)

Cookieless, offline-safe product analytics for **Android**, in a few lines. Open source (MIT), part of [smolanalytics](https://smolanalytics.com).

- **Offline-safe queue** — batched, persisted (SharedPreferences), retried until events land.
- **Sessions + lifecycle, automatic** — `app_open` on foreground (via activity callbacks), session rollover, flush on background.
- **Device context on every event** — platform, OS version, device, screen size, app version.
- **Cookieless** `$anon` default resolved server-side; `identify()` / `reset()`.
- **Zero dependencies** — HttpURLConnection + the framework. No OkHttp, no androidx required.

## Install (JitPack — easiest)

`settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories { google(); mavenCentral(); maven("https://jitpack.io") }
}
```

`build.gradle.kts`:

```kotlin
implementation("com.github.Arjun0606:smolanalytics-android:v0.1.0")
```

## Use

```kotlin
import com.smolanalytics.SmolAnalytics

// once, in Application.onCreate()
SmolAnalytics.initialize(this, "sa_your_write_key", "https://your-instance.smolanalytics.com")

SmolAnalytics.track("signup", mapOf("plan" to "pro"))
SmolAnalytics.screen("Checkout")

// on login / logout
SmolAnalytics.identify("user-123", mapOf("plan" to "pro"))
SmolAnalytics.reset()
```

Add the internet permission (in the manifest): `<uses-permission android:name="android.permission.INTERNET" />`. The write key is **public** (send-only) and safe to ship. Find your host + key on your project's install card at [smolanalytics.com](https://smolanalytics.com).

## Architecture

`SmolCore` (the engine — offline queue, batching, retry, sessions, context) is **pure JVM (no Android imports)** and verified with `kotlinc` (7 checks: batching, offline retry, persist/restore across restart, sessions, identify/reset, queue cap). The queue holds pre-encoded event JSON so it needs no JSON dependency. `SmolAnalytics` is the thin Android wiring (SharedPreferences, activity-lifecycle callbacks, HttpURLConnection, device context), mirroring the RN + Swift SDKs so all three behave identically.

Run the engine checks: `kotlinc src/main/kotlin/com/smolanalytics/SmolCore.kt test/SmolCoreTest.kt -include-runtime -d /tmp/t.jar && java -jar /tmp/t.jar`.
