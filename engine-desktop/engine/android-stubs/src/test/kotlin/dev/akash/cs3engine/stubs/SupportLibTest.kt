package dev.akash.cs3engine.stubs

import android.webkit.WebView
import java.lang.reflect.InvocationHandler
import kotlin.test.Test
import kotlin.test.assertEquals

class SupportLibTest {
    /** As androidx.webkit (and keiyoushi's copy, BatCave's guard) reaches Chromium's support library: found, with no features, so it keeps to plain web view calls. */
    @Test
    fun `the web view's support library is there and has no features`() {
        val util = Class.forName("org.chromium.support_lib_glue.SupportLibReflectionUtil", false, WebView.getWebViewClassLoader())
        val factory = util.getDeclaredMethod("createWebViewProviderFactory").invoke(null) as InvocationHandler
        val asked = Any::class.java.getMethod("toString")
        val features = factory.invoke(null, FeaturesOnly::class.java.getMethod("getSupportedFeatures"), null) as Array<*>
        assertEquals(0, features.size)
        assertEquals("No support library features", factory.invoke(null, asked, null))
    }

    private interface FeaturesOnly { fun getSupportedFeatures(): Array<String> }
}
