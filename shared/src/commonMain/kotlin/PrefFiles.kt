package com.cinexdr

import kotlinx.serialization.json.*

/**
 * CloudStream extensions' settings where the engine keeps them as files (SkyStream's FilePreferences: Mac, Windows, Linux,
 * iPhone): `<engine>/shared_prefs/<store>.properties`, each value with its type before it. The engine reads a file once and
 * writes it whole at each change: while it runs, what comes from elsewhere is set through it ([setPrefsCall], as on Android);
 * when it doesn't, written into the file before it starts; and should the engine not take it, it waits in [waiting] for its next start.
 */
class PrefFiles(private val list: () -> List<String>, private val read: (String) -> String?, private val write: (String, String) -> Unit, private val waiting: String) {
    private fun file(store: String) = "$store.properties"
    private fun stored(store: String) = read(file(store))?.let(::parseProperties).orEmpty()
    private fun waits(): Map<String, Map<String, String?>> = runCatching {
        Json.parseToJsonElement(read(waiting) ?: return emptyMap()).jsonObject.mapValues { (_, v) -> v.jsonObject.mapValues { (_, x) -> (x as? JsonPrimitive)?.contentOrNull } }
    }.getOrDefault(emptyMap())
    private fun keepWaits(all: Map<String, Map<String, String?>>) = write(waiting, JsonObject(all.mapValues { (_, m) -> JsonObject(m.mapValues { JsonPrimitive(it.value) }) }).toString())

    /** As they are, with what waits for the engine's next start. */
    fun all(): Map<String, Map<String, String>> {
        val out = list().filter { it.endsWith(".properties") }.associate { it.removeSuffix(".properties") to stored(it.removeSuffix(".properties")) }.toMutableMap()
        for ((store, m) in waits()) { val now = out[store].orEmpty().toMutableMap(); for ((k, v) in m) if (v == null) now.remove(k) else now[k] = v; out[store] = now }
        return out
    }
    /** Into the file now ([running] false), else kept for the next start. */
    fun set(store: String, values: Map<String, String?>, running: Boolean): Boolean {
        if (!running) { put(store, values); return true }
        val w = waits().toMutableMap(); w[store] = w[store].orEmpty() + values; keepWaits(w); return false
    }
    /** The engine running took these itself: what waited for them is older. */
    fun applied(store: String, keys: Set<String>) {
        val w = waits().toMutableMap(); val left = w[store]?.filterKeys { it !in keys } ?: return
        if (left.isEmpty()) w.remove(store) else w[store] = left
        if (w.isEmpty()) write(waiting, "") else keepWaits(w)
    }
    /** Just before the engine starts. */
    fun beforeStart() {
        val w = waits(); if (w.isEmpty()) return
        for ((store, m) in w) put(store, m)
        write(waiting, "")
    }
    private fun put(store: String, values: Map<String, String?>) {
        val now = stored(store).toMutableMap(); for ((k, v) in values) if (v == null) now.remove(k) else now[k] = v
        write(file(store), writeProperties(now))
    }
}

/** The engine's call that sets [values] in [store] as the extension's own screen would (engine-android's and the computers' engine). */
fun setPrefsCall(store: String, values: Map<String, String?>): String =
    buildJsonObject { put("id", 1); put("method", "setPrefs"); putJsonObject("params") { put("store", store); putJsonObject("values") { values.forEach { (k, v) -> put(k, v) } } } }.toString()
/** Its answer: true when the store took them. */
fun prefsTaken(answer: String): Boolean = runCatching { (Json.parseToJsonElement(answer).jsonObject["result"] as? JsonPrimitive)?.booleanOrNull == true }.getOrDefault(false)

/** A .properties file as java.util.Properties reads it: comments, `=`, `:` or space between, escapes and lines that go on. */
fun parseProperties(text: String): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    val lines = text.split('\n').map { it.removeSuffix("\r") }
    var i = 0
    while (i < lines.size) {
        var line = lines[i++].trimStart(' ', '\t', '\u000c')
        if (line.isEmpty() || line[0] == '#' || line[0] == '!') continue
        // A line ending in an odd number of backslashes goes on.
        while (line.takeLastWhile { it == '\\' }.length % 2 == 1 && i < lines.size) line = line.dropLast(1) + lines[i++].trimStart(' ', '\t', '\u000c')
        var k = 0; var escaped = false
        while (k < line.length) { val c = line[k]; if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '=' || c == ':' || c == ' ' || c == '\t' || c == '\u000c') break; k++ }
        val key = line.substring(0, k)
        var v = k
        while (v < line.length && (line[v] == ' ' || line[v] == '\t' || line[v] == '\u000c')) v++
        if (v < line.length && (line[v] == '=' || line[v] == ':')) v++
        while (v < line.length && (line[v] == ' ' || line[v] == '\t' || line[v] == '\u000c')) v++
        out[unescape(key)] = unescape(line.substring(v))
    }
    return out
}
private fun unescape(s: String): String {
    if ('\\' !in s) return s
    val b = StringBuilder(); var i = 0
    while (i < s.length) {
        val c = s[i++]
        if (c != '\\' || i >= s.length) { b.append(c); continue }
        when (val e = s[i++]) {
            't' -> b.append('\t'); 'n' -> b.append('\n'); 'r' -> b.append('\r'); 'f' -> b.append('\u000c')
            'u' -> { b.append(s.substring(i, minOf(i + 4, s.length)).toIntOrNull(16)?.toChar() ?: 'u'); i += 4 }
            else -> b.append(e)
        }
    }
    return b.toString()
}
/** As java.util.Properties.store writes them (without its date), which it reads back the same. */
fun writeProperties(all: Map<String, String>): String = buildString {
    fun esc(s: String, key: Boolean) = buildString {
        s.forEachIndexed { n, c ->
            when {
                c == ' ' && (key || n == 0) -> append("\\ ")
                c == '\\' -> append("\\\\"); c == '\t' -> append("\\t"); c == '\n' -> append("\\n"); c == '\r' -> append("\\r"); c == '\u000c' -> append("\\f")
                c in "=:#!" -> append('\\').append(c)
                c.code < 0x20 || c.code > 0x7e -> append("\\u").append(c.code.toString(16).uppercase().padStart(4, '0'))
                else -> append(c)
            }
        }
    }
    for ((k, v) in all) append(esc(k, true)).append('=').append(esc(v, false)).append('\n')
}
