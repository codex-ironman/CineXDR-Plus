package com.cinexdr

import kotlinx.coroutines.CompletableDeferred

/** Between the app and its Google sign-in page (an activity of its own, a WebView on Google's page). */
object GoogleSignIn {
    @Volatile var waiting: CompletableDeferred<String?>? = null
    fun done(cookies: String?) { waiting?.complete(cookies); waiting = null }
}
