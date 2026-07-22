package com.smolanalytics

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * smolanalytics for Android — cookieless, offline-safe product analytics in a few lines.
 *
 *     SmolAnalytics.initialize(context, "sa_your_write_key", "https://your-instance.smolanalytics.com")
 *     SmolAnalytics.track("signup", mapOf("plan" to "pro"))
 *     SmolAnalytics.screen("Checkout")
 *     SmolAnalytics.identify("user-123")   // on login
 *     SmolAnalytics.reset()                // on logout
 *
 * The engine (SmolCore) is pure JVM + unit-tested; this is the thin Android wiring
 * (SharedPreferences, activity lifecycle, HttpURLConnection, device context).
 */
object SmolAnalytics {
    private var core: SmolCore? = null
    private var timer: ScheduledExecutorService? = null

    @JvmStatic
    @JvmOverloads
    fun initialize(
        context: Context,
        writeKey: String,
        host: String,
        appVersion: String? = null,
        config: SmolConfig? = null,
        lifecycle: Boolean = true,
    ) {
        if (core != null) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("smolanalytics", Context.MODE_PRIVATE)
        val store = object : SmolStore {
            override fun load(): String? = prefs.getString("queue", null)
            override fun save(data: String) { prefs.edit().putString("queue", data).apply() }
            override fun loadId(): String? = prefs.getString("distinct_id", null)
            override fun saveId(id: String) { prefs.edit().putString("distinct_id", id).apply() }
        }
        val cfg = config ?: SmolConfig(host)
        val c = SmolCore(
            SmolConfig(host, cfg.flushAt, cfg.flushIntervalMs, cfg.sessionTimeoutMs, cfg.maxQueue),
            store,
            buildContext(app, appVersion),
            { url, body -> send(url, body, writeKey) },
        )
        c.load()
        c.flush()
        core = c
        startTimer(cfg.flushIntervalMs)

        if (lifecycle) {
            c.track("app_open")
            (app as? Application)?.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                private var started = 0
                override fun onActivityStarted(activity: Activity) {
                    if (started == 0) core?.track("app_open") // returned to foreground
                    started++
                }
                override fun onActivityStopped(activity: Activity) {
                    started--
                    if (started == 0) core?.flush() // went to background — get events out
                }
                override fun onActivityCreated(a: Activity, b: Bundle?) {}
                override fun onActivityResumed(a: Activity) {}
                override fun onActivityPaused(a: Activity) {}
                override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
                override fun onActivityDestroyed(a: Activity) {}
            })
        }
    }

    @JvmStatic @JvmOverloads
    fun track(name: String, properties: Map<String, Any?> = emptyMap()) { core?.track(name, properties) }
    @JvmStatic @JvmOverloads
    fun screen(name: String, properties: Map<String, Any?> = emptyMap()) { core?.screen(name, properties) }
    @JvmStatic @JvmOverloads
    fun identify(distinctId: String, traits: Map<String, Any?> = emptyMap()) { core?.identify(distinctId, traits) }
    @JvmStatic
    fun reset() { core?.reset() }
    @JvmStatic
    fun flush() { core?.flush() }

    // --- wiring ---

    private fun buildContext(app: Context, appVersion: String?): Map<String, Any?> {
        val ctx = LinkedHashMap<String, Any?>()
        ctx["platform"] = "android"
        ctx["os_version"] = Build.VERSION.RELEASE
        ctx["device"] = Build.MODEL
        val dm = app.resources.displayMetrics
        ctx["screen_width"] = dm.widthPixels
        ctx["screen_height"] = dm.heightPixels
        val ver = appVersion ?: try {
            app.packageManager.getPackageInfo(app.packageName, 0).versionName
        } catch (_: Exception) { null }
        if (ver != null) ctx["app_version"] = ver
        return ctx
    }

    private fun startTimer(intervalMs: Long) {
        if (intervalMs <= 0) return
        timer = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "smolanalytics-flush").apply { isDaemon = true }
        }
        timer?.scheduleAtFixedRate({ core?.flush() }, intervalMs, intervalMs, TimeUnit.MILLISECONDS)
    }

    private fun send(url: String, body: String, key: String): Boolean {
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Authorization", "Bearer $key")
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            conn.disconnect()
            code in 200..299
        } catch (_: Exception) {
            false
        }
    }
}
