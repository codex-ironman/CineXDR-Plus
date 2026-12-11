package com.cinexdr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** A list pulled down past its top, by a finger: let go far enough and it asks again. */
class Pull(private val far: Float, private val go: () -> Unit, private val scope: kotlinx.coroutines.CoroutineScope) : NestedScrollConnection {
    val drag = Animatable(0f)
    var onGo: () -> Unit = {}
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        // Back up while pulled: the pull gives way before the list moves.
        if (drag.value <= 0f || available.y >= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
        val left = drag.value; val took = maxOf(available.y, -left)
        scope.launch { drag.snapTo(left + took) }
        return Offset(0f, took)
    }
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (available.y <= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
        val now = drag.value; scope.launch { drag.snapTo(now + available.y * .5f) }
        return Offset(0f, available.y)
    }
    override suspend fun onPreFling(available: Velocity): Velocity {
        if (drag.value <= 0f) return Velocity.Zero
        if (drag.value >= far) { onGo(); go() }
        scope.launch { drag.animateTo(0f, tween(260)) }
        return available
    }
}

/** For a phone's list: [busy] while it is being asked for. Elsewhere it does nothing. */
@Composable
fun rememberPull(busy: Boolean, go: () -> Unit): Pair<Modifier, @Composable BoxScope.() -> Unit> {
    val store = LocalStore.current
    if (store.platform.keys) return Modifier to none
    val far = with(LocalDensity.current) { 84.dp.toPx() }
    val scope = rememberCoroutineScope(); val latest by rememberUpdatedState(go)
    val pull = remember(far) { Pull(far, { latest() }, scope) }
    // Asked by a pull: shown turning until it is done.
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(busy) { if (!busy) asked = false }
    pull.onGo = { asked = true }
    val mark: @Composable BoxScope.() -> Unit = {
        val d = pull.drag.value; val showing = d > 1f || (asked && busy)
        if (showing) Box(Modifier.align(Alignment.TopCenter).clearOfTop().graphicsLayer {
            val down = if (asked && busy && d < far) far else d
            translationY = minOf(down, far * 1.4f) - 20.dp.toPx(); alpha = (down / far).coerceIn(0f, 1f)
            // Pulled, the arrow turns with the finger; asked, the blob waits in its place, as everywhere.
            rotationZ = if (asked && busy) 0f else d / far * 270f
        }.size(40.dp).background(Ink.raised, CircleShape), Alignment.Center) { if (asked && busy) Busy(width = 24.dp, blob = 24.dp) else Icon(Icons.refresh, 20.dp, if (d >= far) Ink.pandan else Ink.ivory) }
    }
    return Modifier.nestedScroll(pull) to mark
}
private val none: @Composable BoxScope.() -> Unit = {}
