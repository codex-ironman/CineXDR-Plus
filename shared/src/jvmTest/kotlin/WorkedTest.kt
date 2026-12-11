package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

class WorkedTest {
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val dir = File.createTempFile("worked", "").let { it.delete(); it.mkdirs(); it }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @AfterTest fun done() { scope.cancel() }
    private val p by lazy { val real = DesktopPlatform(dir, dir, scope); object : Platform by real {
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
    } }

    /** Sources that found streams for others' titles, and those whose streams played, are asked first; by kind of title. */
    @Test fun workedFirst() = runBlocking<Unit> {
        val w = Worked(p, scope)
        assertEquals(.5, w.scores(listOf("x"), "anime")["x"])
        repeat(3) { w.asked("a", "anime", false).join(); w.asked("b", "anime", true).join() }; w.played("b", "anime").join()
        val sc = w.scores(listOf("a", "b", "c"), "anime"); assertTrue(sc["b"]!! > sc["c"]!! && sc["c"]!! > sc["a"]!!, sc.toString())
        // Another kind, asked too few times for its own: what it did of every kind counts.
        assertTrue(w.scores(listOf("a", "b"), "asian").let { it["b"]!! > it["a"]!! })
        // Kept on the device, read again.
        assertEquals(sc, Worked(p, scope).scores(listOf("a", "b", "c"), "anime"))
        // Lately counts most.
        val t = (1..60).fold(Tally()) { x, _ -> Tally(x.asked + 1, x.gave + 1, x.played).halved() }; assertTrue(t.asked < Tally.MOST)
    }
}
