package com.cinexdr

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.*
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.test.*

/** A remote keyboard's Backspace: the text without its last letter, then the cursor, with no frame in between. */
@OptIn(ExperimentalTestApi::class)
class FieldTest {
    private fun backspace(node: SemanticsNode, text: String) {
        val to = text.dropLast(1)
        node.config[SemanticsActions.SetText].action!!(AnnotatedString(to))
        node.config[SemanticsActions.SetSelection].action!!(to.length, to.length, true)
    }

    @Test fun backspaceDeletes() = runComposeUiTest {
        val text = TextFieldState("love story")
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val store = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope)
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType()) { Field(text, "hint") {} } }
        val node = onNode(hasSetTextAction()).fetchSemanticsNode()
        runOnUiThread { repeat(4) { backspace(node, text.text.toString()) } }
        waitForIdle()
        assertEquals("love s", text.text.toString()); assertEquals(6, text.selection.end)
    }

    /** Why a field here isn't handed its text as a value. */
    @Test fun aValueFieldPutsTheOldTextBack() = runComposeUiTest {
        var text by mutableStateOf("love story")
        setContent { BasicTextField(text, { text = it }, Modifier) }
        val node = onNode(hasSetTextAction()).fetchSemanticsNode()
        runOnUiThread { backspace(node, text) }
        waitForIdle()
        assertEquals("love story", text)
    }
}
