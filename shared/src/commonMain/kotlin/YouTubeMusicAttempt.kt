package com.cinexdr

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** A resolver's timeout must not cancel the song. A skip or stop must cancel it. */
internal suspend fun <T> musicAttempt(timeoutMs: Long, block: suspend () -> T?): T? =
    try {
        withTimeoutOrNull(timeoutMs) { block() }
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (_: Exception) {
        null
    }
