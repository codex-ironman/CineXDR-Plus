package com.cinexdr

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class FacesTest {
    @Test fun namesGetTmdbFaces() {
        val scope = CoroutineScope(Dispatchers.Default)
        val explore = Explore(DesktopPlatform(File("/tmp/sl-faces"), File("/tmp/none"), scope), scope) { "" }
        val cast = listOf(Person("Tim Robbins", null, null), Person("Anne-Marie Duff", null, "Ellie"), Person("Nobody Known", null, null), Person("Own", "https://own.jpg", null))
        val tmdb = listOf(Person("Tim Robbins", "https://t/1.jpg", "Andy Dufresne", "504"), Person("Anne Marie Duff", "https://t/2.jpg", "Eleanor", "9"), Person("Own", "https://t/3.jpg", null, "3"), Person("No Face", null, "X", "4"))
        assertEquals(listOf(
            Person("Tim Robbins", "https://t/1.jpg", "Andy Dufresne", "504"),
            Person("Anne-Marie Duff", "https://t/2.jpg", "Ellie", "9"),
            Person("Nobody Known", null, null),
            Person("Own", "https://own.jpg", null),
        ), explore.withFaces(cast, tmdb))
    }
}
