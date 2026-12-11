@file:OptIn(InternalCoroutinesApi::class)

package com.cinexdr.manga.jvm

import dev.akash.cs3engine.stubs.MainThread
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.internal.MainDispatcherFactory
import kotlin.coroutines.CoroutineContext

/**
 * `Dispatchers.Main` for the host's own kotlinx.coroutines: the engine's main thread, as the engine's own Main is
 * (its EngineMainDispatcherFactory, of the engine's copy, which this copy can't take). Extensions' web views run on
 * it: keiyoushi's helper (BatCave's guard) failed at once without it. Registered through META-INF/services.
 */
class HostMainDispatcherFactory : MainDispatcherFactory {
    override val loadPriority: Int = 0
    override fun createDispatcher(allFactories: List<MainDispatcherFactory>): MainCoroutineDispatcher = HostMainDispatcher(false)
}

private class HostMainDispatcher(private val invokeImmediately: Boolean) : MainCoroutineDispatcher() {
    override val immediate: MainCoroutineDispatcher = if (invokeImmediately) this else HostMainDispatcher(true)
    override fun isDispatchNeeded(context: CoroutineContext): Boolean = !invokeImmediately || !MainThread.isMainThread()
    override fun dispatch(context: CoroutineContext, block: Runnable) = MainThread.post(block)
}
