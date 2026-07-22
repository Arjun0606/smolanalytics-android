package com.smolanalytics

// A plain main()-based test so the engine can be verified with just `kotlinc` (no Gradle/JUnit).
// Mirrors the RN + Swift engine tests: batching, offline retry, persist/restore, sessions, cap.

class MockStore : SmolStore {
    var data: String? = null
    var id: String? = null
    override fun load() = data
    override fun save(d: String) { data = d }
    override fun loadId() = id
    override fun saveId(i: String) { id = i }
}

private var batches = mutableListOf<String>()
private var ok = true
private var clock = 1_000_000L
private var counter = 0

private fun makeCore(store: SmolStore? = null, flushAt: Int = 20, sessionTimeout: Long = 1_800_000, maxQueue: Int = 1000) =
    SmolCore(
        SmolConfig("https://h", flushAt = flushAt, flushIntervalMs = 0, sessionTimeoutMs = sessionTimeout, maxQueue = maxQueue),
        store,
        mapOf("platform" to "android"),
        { _, body -> batches.add(body); ok },
        { clock },
        { counter++; "id-$counter" },
    )

private fun reset() { batches = mutableListOf(); ok = true; clock = 1_000_000L; counter = 0 }

fun main() {
    // batching: nothing until flushAt, then one batch with all three
    reset()
    makeCore(flushAt = 3).let { c ->
        c.track("a"); c.track("b"); c.drain()
        check(batches.isEmpty()) { "must not send under flushAt" }
        c.track("c"); c.drain()
        check(batches.size == 1) { "one batch at flushAt" }
        check(c.pendingCount() == 0)
        check(batches[0].contains("\"a\"") && batches[0].contains("\"c\"")) { "batch has the events" }
    }

    // offline: failed send keeps events, later send drains them
    reset(); ok = false
    makeCore(flushAt = 2).let { c ->
        c.track("a"); c.track("b"); c.drain()
        check(c.pendingCount() == 2) { "failed send must not drop events" }
        ok = true
        c.flush(); c.drain()
        check(c.pendingCount() == 0)
    }

    // persist + restore across a "restart"
    reset(); ok = false
    val store = MockStore()
    makeCore(store, flushAt = 99).let { it.track("bought"); it.drain() }
    check(store.data != null) { "queue persisted" }
    makeCore(store, flushAt = 99).let { c -> c.load(); check(c.pendingCount() == 1) { "restored persisted queue" } }

    // identify then reset
    reset()
    makeCore(flushAt = 99).let { c ->
        check(c.currentDistinctId() == "\$anon")
        c.identify("user-42"); c.track("x"); c.drain()
        c.flush(); c.drain()
        check(batches[0].contains("user-42")) { "events carry the identified id" }
        check(batches[0].contains("\$identify")) { "identify emitted" }
        c.reset(); c.drain()
        check(c.currentDistinctId() == "\$anon")
    }

    // session rolls over only after the timeout
    reset()
    makeCore(flushAt = 99, sessionTimeout = 1000).let { c ->
        val s0 = c.currentSessionId()
        clock += 500; c.track("a"); c.drain()
        check(c.currentSessionId() == s0) { "within timeout keeps session" }
        clock += 2000; c.track("b"); c.drain()
        check(c.currentSessionId() != s0) { "gap over timeout starts a new session" }
    }

    // queue cap
    reset(); ok = false
    makeCore(flushAt = 999_999, maxQueue = 5).let { c ->
        for (i in 0 until 20) c.track("e$i")
        c.drain()
        check(c.pendingCount() == 5) { "queue capped at maxQueue" }
    }

    println("ALL KOTLIN CORE TESTS PASSED")
}
