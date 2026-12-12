package com.cinexdr

/** YouTube lists the original first. An alternate dub is opened only after it is selected. */
internal class YouTubeAudio(private val files: List<AudioFile>) {
    private var selected = 0
    val current get() = files[selected]

    fun tracks(): List<Track> = files.mapIndexed { i, file ->
        Track("yt:$i", file.lang, null, i == selected)
    }

    fun select(id: String): Boolean {
        if (!id.startsWith("yt:")) return false
        val index = id.substringAfter(':').toIntOrNull() ?: return false
        if (index !in files.indices || index == selected) return false
        selected = index
        return true
    }
}
