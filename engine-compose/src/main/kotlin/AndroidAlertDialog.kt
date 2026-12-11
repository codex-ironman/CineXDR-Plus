@file:JvmName("AndroidAlertDialog_androidKt")

package androidx.compose.material3

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cinexdr.compose.LocalMirror

/**
 * Android's material3 AlertDialog, as its extension calls it: its parts in a dialog of their own, read in their order.
 * How it looks is the app's; Back takes it away as its onDismissRequest says.
 */
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape = RectangleShape,
    containerColor: Color = Color.Unspecified,
    iconContentColor: Color = Color.Unspecified,
    titleContentColor: Color = Color.Unspecified,
    textContentColor: Color = Color.Unspecified,
    tonalElevation: Dp = 0.dp,
    properties: DialogProperties = DialogProperties(),
) {
    val dismiss = rememberUpdatedState(onDismissRequest)
    val mirror = LocalMirror.current
    DisposableEffect(mirror) { val d = { dismiss.value() }; mirror?.dismissers?.add(d); onDispose { mirror?.dismissers?.remove(d) } }
    Dialog(onDismissRequest, properties) {
        Column(modifier) {
            icon?.invoke(); title?.invoke(); text?.invoke()
            Row { dismissButton?.invoke(); confirmButton() }
        }
    }
}
