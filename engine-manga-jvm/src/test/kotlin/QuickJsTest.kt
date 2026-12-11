import app.cash.quickjs.QuickJs
import app.cash.quickjs.QuickJsException
import kotlin.test.*

/** QuickJS as extensions call it (app.cash.quickjs), run by Rhino. */
class QuickJsTest {
    interface Adder { fun add(a: Int, b: Int): Int; fun name(): String }
    interface Said { fun say(x: String): String }

    @Test fun asQuickJsGivesThem() { QuickJs.create().use { js ->
        assertEquals("ab", js.evaluate("'a' + 'b'")); assertEquals(3, js.evaluate("1 + 2")); assertEquals(1.5, js.evaluate("3 / 2"))
        assertEquals(true, js.evaluate("1 < 2")); assertNull(js.evaluate("undefined")); assertNull(js.evaluate("null"))
        assertEquals(listOf<Any?>(1, "x"), (js.evaluate("[1, 'x']") as Array<*>).toList())
        // What one evaluation leaves is there for the next, as with Mangahere's key and synchrony's console.
        js.evaluate("globalThis.console = { log: () => {} }; var key = 'k' + 1; function twice(s) { return s + s }")
        assertEquals("k1k1", js.evaluate("console.log(1); twice(key)"))
        assertEquals("abc", js.evaluate("`a${'b'}c`"))
        val e = assertFailsWith<QuickJsException> { js.evaluate("nothing.here") }; assertTrue("nothing" in e.message!!)
        assertFailsWith<QuickJsException> { js.evaluate("function (") }
    } }

    @Test fun compiledOnceRunElsewhere() {
        val code = QuickJs.create().use { it.compile("function pos(s) { return s.split('').reverse().join('') }", "pos.js") }
        QuickJs.create().use { js -> js.execute(code); assertEquals("cba", js.evaluate("pos('abc')")) }
    }

    @Test fun boundBothWays() = QuickJs.create().use { js ->
        js.set("host", Said::class.java, object : Said { override fun say(x: String) = "<$x>" })
        assertEquals("<hi>!", js.evaluate("host.say('hi') + '!'"))
        js.evaluate("var adder = { add: function (a, b) { return a + b }, name: function () { return 'js' } }")
        val a = js.get("adder", Adder::class.java); assertEquals(5, a.add(2, 3)); assertEquals("js", a.name())
    }
}
