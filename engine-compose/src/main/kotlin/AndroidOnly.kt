@file:JvmName("AndroidCompositionLocals_androidKt")

package androidx.compose.ui.platform

import android.content.Context
import android.view.View
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf

/** Android's own composition locals, given by [com.cinexdr.compose.Mirror]: the context and view of the ComposeView. */
val LocalContext: ProvidableCompositionLocal<Context> = staticCompositionLocalOf { error("no context") }
val LocalView: ProvidableCompositionLocal<View> = staticCompositionLocalOf { error("no view") }
