package com.cinexdr

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File

/**
 * A computer's own voices: a Mac's `say`, Windows' speech (System.Speech, in a PowerShell kept open so each sentence
 * starts at once, with the word being said), Linux's speech-dispatcher or espeak. Null where there is none.
 */
internal fun desktopVoice(): Voice? {
    val os = System.getProperty("os.name").lowercase()
    fun has(vararg path: String) = path.firstOrNull { File(it).canExecute() }
    return when {
        "mac" in os -> has("/usr/bin/say")?.let { MacVoice(it) }
        "win" in os -> WindowsVoice()
        else -> has("/usr/bin/spd-say", "/usr/local/bin/spd-say")?.let { LinuxVoice(it, dispatcher = true) }
            ?: has("/usr/bin/espeak-ng", "/usr/bin/espeak", "/usr/local/bin/espeak-ng")?.let { LinuxVoice(it, dispatcher = false) }
    }
}

/** Runs [command] to its end; cancelled, it is stopped. */
private suspend fun runToEnd(command: List<String>, input: String? = null, env: Map<String, String> = emptyMap(), read: ((java.io.InputStream) -> Unit)? = null, live: (Process) -> Unit = {}) = withContext(Dispatchers.IO) {
    val p = ProcessBuilder(command).redirectErrorStream(true).apply { environment().putAll(env) }.start()
    live(p)
    try {
        if (input != null) p.outputStream.use { it.write(input.toByteArray()) } else p.outputStream.close()
        // The output is read so that a full pipe never holds it up.
        launch { runCatching { if (read != null) read(p.inputStream) else p.inputStream.readBytes() } }
        runInterruptible { p.waitFor() }
    } finally { if (p.isAlive) p.destroy() }
}

/** Apple's voices that don't tell the system whether they are a woman's (true) or a man's. */
private val appleVoices = mapOf(
    "Eddy" to false, "Reed" to false, "Rocko" to false, "Grandpa" to false, "Junior" to false, "Ralph" to false, "Fred" to false, "Albert" to false, "Bruce" to false,
    "Flo" to true, "Sandy" to true, "Shelley" to true, "Grandma" to true, "Kathy" to true, "Vicki" to true, "Victoria" to true, "Agnes" to true, "Princess" to true,
)

private class MacVoice(private val say: String) : Voice {
    @Volatile private var now: Process? = null
    private var known: List<VoiceChoice>? = null
    /** As the system lists them (AVFoundation, asked through JavaScript for Automation): with their gender and quality. Not the toys (Bubbles, Bells), nor Siri's, which `say` can't use. */
    override suspend fun voices(): List<VoiceChoice> = known ?: withContext(Dispatchers.IO) {
        val js = "ObjC.import('AVFoundation'); var v = \$.AVSpeechSynthesisVoice.speechVoices; var o = []; for (var i = 0; i < v.count; i++) { var x = v.objectAtIndex(i); o.push([ObjC.unwrap(x.identifier), ObjC.unwrap(x.name), ObjC.unwrap(x.language), x.gender, x.quality].join('\\t')); } o.join('\\n')"
        val text = runCatching { ProcessBuilder("/usr/bin/osascript", "-l", "JavaScript", "-e", js).redirectErrorStream(true).start().let { p -> p.inputStream.bufferedReader().readText().also { p.waitFor() } } }.getOrDefault("")
        text.lines().mapNotNull { l ->
            val f = l.split('\t'); if (f.size < 5) return@mapNotNull null
            val id = f[0]
            if (".speech.synthesis.voice." in id && f[1] !in setOf("Fred", "Alex", "Victoria", "Agnes", "Kathy", "Ralph", "Junior", "Vicki", "Princess", "Bruce")) return@mapNotNull null
            if (".siri." in id || ".super-compact." in id) return@mapNotNull null
            VoiceChoice(id, f[1], f[2], when (f[3].trim()) { "1" -> false; "2" -> true; else -> appleVoices[f[1]] }, if (".premium" in id) 2 else ((f[4].trim().toIntOrNull() ?: 1) - 1).coerceIn(0, 2))
        }.distinctBy { it.id }.also { if (it.isNotEmpty()) known = it }
    }
    override suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (Int, Int) -> Unit) {
        val lang = language?.substringBefore('-')?.lowercase()
        val own = java.util.Locale.getDefault()
        // The one chosen, else the best for the language; none at all is the system's own, in the voice chosen in its settings.
        val id = voiceFor(voices(), voice, lang ?: own.language, own.toLanguageTag())
        // Shown "as on a terminal", it marks each word in bold as it is said: those marks are its words.
        runToEnd(listOfNotNull(say, "--interactive=bold", "-r", (185 * rate).toInt().toString()) + (if (id != null) listOf("-v", id) else emptyList()) + listOf("-f", "-"), text,
            mapOf("TERM" to "xterm-256color"), { marks(it, text, onWord) }) { now = it }
    }
    private val escape = Regex("\u001b(\\[[0-9;?]*[A-Za-z]|\\([A-Z0-9])")
    /**
     * Each line it draws (ended by a return) has the word being said between "bold" and "plain". It draws a long sentence
     * a line of 80 at a time, its places starting over on each: the word is found in the sentence itself, onward from the last.
     */
    private fun marks(input: java.io.InputStream, text: String, onWord: (Int, Int) -> Unit) {
        val r = input.reader(Charsets.UTF_8); val frame = StringBuilder()
        var from = 0
        fun seen() {
            val f = frame.toString(); frame.clear()
            val b = f.indexOf("\u001b[1m"); if (b < 0) return
            val e = f.indexOf("\u001b(B", b).takeIf { it >= 0 } ?: f.length
            val word = f.substring(b, e).replace(escape, "").trim()
            // Premium voices tell no words: the whole sentence comes marked at once, and the sentence alone is lit.
            if (word.any { it.isWhitespace() } || word.length >= text.trim().length) return
            val at = wordAt(text, word, from); if (at < 0) return
            from = at + word.length
            onWord(at, at + word.length)
        }
        while (true) { val c = r.read(); if (c < 0) break; if (c == '\r'.code) seen() else frame.append(c.toChar()) }
        seen()
    }
    override fun stop() { now?.destroy() }
    // System Settings, Accessibility, Spoken Content: where its natural voices (Ava, Zoe, Evan…) are downloaded.
    override fun more() = listOf("x-apple.systempreferences:com.apple.Accessibility-Settings.extension?SpokenContent", "x-apple.systempreferences:com.apple.preference.universalaccess?SpokenContent")
        .any { u -> runCatching { ProcessBuilder("/usr/bin/open", u).start().waitFor() == 0 }.getOrDefault(false) }
}

private class LinuxVoice(private val tool: String, private val dispatcher: Boolean) : Voice {
    @Volatile private var now: Process? = null
    override suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (Int, Int) -> Unit) {
        val lang = language?.substringBefore('-')?.lowercase()
        val command = if (dispatcher) listOfNotNull(tool, "-w", "-r", ((rate - 1f) * 100).toInt().coerceIn(-100, 100).toString()) + (if (lang != null) listOf("-l", lang) else emptyList()) + listOf("-e")
            else listOfNotNull(tool, "-s", (175 * rate).toInt().toString()) + (if (lang != null) listOf("-v", lang) else emptyList()) + listOf("--stdin")
        runToEnd(command, text) { now = it }
    }
    override fun stop() { now?.destroy(); if (dispatcher) runCatching { ProcessBuilder(tool, "-S").start() } }
}

private class WindowsVoice : Voice {
    private var shell: Process? = null
    /** Its answers, one reader for as long as it is open: a new one each sentence would lose what the last read ahead. */
    private var answers: java.io.BufferedReader? = null
    private val script = """
        ${'$'}ErrorActionPreference = 'SilentlyContinue'
        Add-Type -AssemblyName System.Speech
        ${'$'}s = New-Object System.Speech.Synthesis.SpeechSynthesizer
        ${'$'}s.SetOutputToDefaultAudioDevice()
        Register-ObjectEvent -InputObject ${'$'}s -EventName SpeakProgress -Action { [Console]::Out.WriteLine('w ' + ${'$'}Event.SourceEventArgs.CharacterPosition + ' ' + ${'$'}Event.SourceEventArgs.CharacterCount); [Console]::Out.Flush() } | Out-Null
        while (${'$'}true) {
          ${'$'}line = [Console]::In.ReadLine(); if (${'$'}line -eq ${'$'}null) { break }
          ${'$'}o = ${'$'}line | ConvertFrom-Json
          ${'$'}s.Rate = [int]${'$'}o.rate
          if (${'$'}o.voice) { try { ${'$'}s.SelectVoice(${'$'}o.voice) } catch {} } elseif (${'$'}o.lang) { try { ${'$'}s.SelectVoiceByHints('NotSet', 'NotSet', 0, [Globalization.CultureInfo]::GetCultureInfo(${'$'}o.lang)) } catch {} }
          ${'$'}p = ${'$'}s.SpeakAsync(${'$'}o.text)
          while (-not ${'$'}p.IsCompleted) { Start-Sleep -Milliseconds 30 }
          [Console]::Out.WriteLine('done'); [Console]::Out.Flush()
        }
    """.trimIndent()

    // The script goes as itself (UTF-16, base64), so that what comes in is only the sentences, a line of JSON each.
    private fun open(): Process = shell?.takeIf { it.isAlive } ?: ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-EncodedCommand",
        java.util.Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))).redirectErrorStream(true).start().also { shell = it; answers = it.inputStream.bufferedReader(Charsets.UTF_8) }

    private var known: List<VoiceChoice>? = null
    override suspend fun voices(): List<VoiceChoice> = known ?: withContext(Dispatchers.IO) {
        val ps = "Add-Type -AssemblyName System.Speech; (New-Object System.Speech.Synthesis.SpeechSynthesizer).GetInstalledVoices() | ForEach-Object { ${'$'}i = ${'$'}_.VoiceInfo; ${'$'}i.Name + \"`t\" + ${'$'}i.Culture.Name + \"`t\" + ${'$'}i.Gender }"
        val text = runCatching { ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-EncodedCommand", java.util.Base64.getEncoder().encodeToString(ps.toByteArray(Charsets.UTF_16LE)))
            .redirectErrorStream(true).start().let { p -> p.inputStream.bufferedReader().readText().also { p.waitFor() } } }.getOrDefault("")
        text.lines().mapNotNull { l -> val f = l.trim().split('\t'); if (f.size < 3) null else VoiceChoice(f[0], f[0].removePrefix("Microsoft ").removeSuffix(" Desktop"), f[1], when (f[2]) { "Female" -> true; "Male" -> false; else -> null }, 0) }
            .also { if (it.isNotEmpty()) known = it }
    }
    override suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (Int, Int) -> Unit) = withContext(Dispatchers.IO) {
        val p = open()
        val steps = (kotlin.math.ln(rate.toDouble()) / kotlin.math.ln(2.0) * 6).toInt().coerceIn(-10, 10)
        val line = buildJsonObject { put("text", text.replace('\n', ' ')); put("rate", steps); language?.let { put("lang", it) }; voice?.let { put("voice", it) } }.toString()
        try {
            p.outputStream.write((line + "\r\n").toByteArray(Charsets.UTF_8)); p.outputStream.flush()
            val read = answers ?: return@withContext
            // Only onward: a word told late is let go rather than lit behind the one before.
            var last = 0
            while (isActive) {
                val l = runInterruptible { read.readLine() } ?: break
                if (l == "done") break
                Regex("""^w (\d+) (\d+)""").find(l)?.let { m -> val a = m.groupValues[1].toInt(); if (a >= last) { last = a; onWord(a, a + m.groupValues[2].toInt()) } }
            }
        } catch (e: CancellationException) { stop(); throw e }
    }
    override fun more() = runCatching { ProcessBuilder("cmd", "/c", "start", "", "ms-settings:speech").start(); true }.getOrDefault(false)
    // Stopping mid-sentence: the shell goes, and the next sentence opens another.
    override fun stop() { shell?.destroy(); shell = null; answers = null }
}
