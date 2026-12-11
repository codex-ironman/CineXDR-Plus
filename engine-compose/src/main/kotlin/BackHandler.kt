@file:JvmName("BackHandlerKt")

package androidx.activity.compose

import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.cinexdr.compose.LocalMirror

/** activity-compose's BackHandler: Back, as the engine gives it to the screen's dialog, reaches [onBack] while [enabled]. */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val current = rememberUpdatedState(onBack)
    val mirror = LocalMirror.current
    val callback = remember { object : OnBackPressedCallback(enabled) { override fun handleOnBackPressed() = current.value() } }
    SideEffect { callback.isEnabled = enabled }
    DisposableEffect(mirror, callback) { mirror?.backs?.addCallback(callback); onDispose { callback.remove() } }
}
