// From BitChord (github.com/kushagrasinghx/BitChord), GPL-3.0; adapted for CineXDR+ (GPL-3.0).
package com.cinexdr.yt

class PoTokenException(message: String) : Exception(message)

// to be thrown if the WebView provided by the system is broken
class BadWebViewException(message: String) : Exception(message)

fun buildExceptionForJsError(error: String): Exception {
    return if (error.contains("SyntaxError"))
        BadWebViewException(error)
    else
        PoTokenException(error)
}
