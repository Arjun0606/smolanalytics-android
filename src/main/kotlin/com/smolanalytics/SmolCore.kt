package com.smolanalytics

import java.util.UUID
import java.util.concurrent.Executors

/** Persistence for the offline queue + identity. Backed by SharedPreferences in production;
 *  inject a mock in tests. Optional — without it, the queue is in-memory only. */
interface SmolStore {
    fun load(): String?
    fun save(data: String)
    fun loadId(): String?
    fun saveId(id: String)
}

data class SmolConfig(
    val host: String,
    val flushAt: Int = 20,
    val flushIntervalMs: Long = 15_000,
    val sessionTimeoutMs: Long = 1_800_000,
    val maxQueue: Int = 1000,
)

/**
 * The analytics engine — pure JVM (no Android imports), so it compiles and unit-tests anywhere.
 * The queue holds pre-encoded event JSON strings, so it needs no JSON library (Android's org.json
 * isn't on plain JVM). Thread-safe via a single serial executor; behaviour matches the RN + Swift
 * engines (persisted, batched, retried offline queue; sessions; identity; context on every event).
 */
class SmolCore(
    config: SmolConfig,
    private val store: SmolStore?,
    private val context: Map<String, Any?>,
    private val transport: (String, String) -> Boolean, // (url, jsonBody) -> ok, synchronous
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val uuid: () -> String = { UUID.randomUUID().toString() },
) {
    private val cfg = config.copy(host = config.host.trimEnd('/'))
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "smolanalytics").apply { isDaemon = true } }
    private val queue = ArrayList<String>() // each entry is one event, already JSON-encoded
    private var distinctId = "\$anon"
    private var sessionId = uuid()
    private var lastActivity = clock()
    private var flushing = false

    fun load() {
        exec.submit {
            store?.load()?.let { data ->
                queue.clear()
                data.split("\n").filter { it.isNotBlank() }.takeLast(cfg.maxQueue).forEach { queue.add(it) }
            }
            store?.loadId()?.let { if (it.isNotEmpty()) distinctId = it }
        }.get()
    }

    fun track(name: String, properties: Map<String, Any?> = emptyMap()) {
        exec.execute {
            touchSession()
            enqueue(name, properties)
        }
    }

    fun screen(name: String, properties: Map<String, Any?> = emptyMap()) =
        track("\$screen", properties + ("screen" to name))

    fun identify(id: String, traits: Map<String, Any?> = emptyMap()) {
        exec.execute {
            if (id.isNotEmpty()) distinctId = id
            store?.saveId(distinctId)
            enqueue("\$identify", traits)
        }
    }

    fun reset() {
        exec.execute {
            distinctId = "\$anon"
            sessionId = uuid()
            lastActivity = clock()
            store?.saveId(distinctId)
        }
    }

    fun flush() {
        exec.execute { doFlush() }
    }

    // --- internals (all on the serial executor) ---

    private fun touchSession() {
        val now = clock()
        if (now - lastActivity > cfg.sessionTimeoutMs) sessionId = uuid()
        lastActivity = now
    }

    private fun enqueue(name: String, properties: Map<String, Any?>) {
        val props = LinkedHashMap<String, Any?>()
        props["session_id"] = sessionId
        props.putAll(context)
        props.putAll(properties)
        val event = linkedMapOf<String, Any?>(
            "name" to name,
            "distinct_id" to distinctId,
            "timestamp" to iso8601(clock()),
            "properties" to props,
        )
        queue.add(encode(event))
        while (queue.size > cfg.maxQueue) queue.removeAt(0)
        persist()
        if (queue.size >= cfg.flushAt) doFlush()
    }

    private fun doFlush() {
        if (flushing || queue.isEmpty()) return
        flushing = true
        try {
            val take = minOf(queue.size, maxOf(cfg.flushAt * 5, 100))
            val batch = queue.subList(0, take).toList()
            val body = "[" + batch.joinToString(",") + "]"
            if (transport(cfg.host + "/v1/events", body)) {
                repeat(take) { queue.removeAt(0) }
                persist()
            }
        } finally {
            flushing = false
        }
    }

    private fun persist() {
        store?.save(queue.joinToString("\n"))
    }

    // test/introspection helpers
    fun pendingCount(): Int = exec.submit<Int> { queue.size }.get()
    fun currentDistinctId(): String = exec.submit<String> { distinctId }.get()
    fun currentSessionId(): String = exec.submit<String> { sessionId }.get()
    fun drain() {
        exec.submit {}.get()
    }

    companion object {
        private val isoFmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        private fun iso8601(ms: Long): String = synchronized(isoFmt) { isoFmt.format(java.util.Date(ms)) }

        // Minimal JSON encoder — enough for our event maps, so the engine needs no JSON dependency.
        fun encode(v: Any?): String = when (v) {
            null -> "null"
            is String -> "\"" + v
                .replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\""
            is Boolean -> v.toString()
            is Int, is Long, is Short, is Byte -> v.toString()
            is Double, is Float -> v.toString()
            is Map<*, *> -> v.entries.joinToString(",", "{", "}") { "${encode(it.key.toString())}:${encode(it.value)}" }
            is Iterable<*> -> v.joinToString(",", "[", "]") { encode(it) }
            else -> encode(v.toString())
        }
    }
}
