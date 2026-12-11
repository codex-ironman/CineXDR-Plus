// As Mihon's (Apache-2.0): an Observable waited for in a coroutine.
package tachiyomi.core.common.util.lang

import kotlinx.coroutines.suspendCancellableCoroutine
import rx.Observable
import rx.Subscriber
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

suspend fun <T> Observable<T>.awaitSingle(): T = suspendCancellableCoroutine { cont ->
    val sub = single().subscribe(object : Subscriber<T>() {
        override fun onNext(t: T) { if (cont.isActive) cont.resume(t) }
        override fun onError(e: Throwable) { if (cont.isActive) cont.resumeWithException(e) }
        override fun onCompleted() {}
    })
    cont.invokeOnCancellation { sub.unsubscribe() }
}
