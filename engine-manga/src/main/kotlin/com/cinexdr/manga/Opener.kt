package com.cinexdr.manga

import java.io.File

/** An extension's file, opened: its code beside the host's ([host]), and what its manifest says. */
class Opened(val loader: ClassLoader, val packageName: String, val versionName: String?, val meta: Map<String, String>, val label: String?)

/** How this system opens an extension: Android its .apk, a computer or an iPhone its .jar. */
fun interface Opener { fun open(file: File, host: ClassLoader): Opened }
