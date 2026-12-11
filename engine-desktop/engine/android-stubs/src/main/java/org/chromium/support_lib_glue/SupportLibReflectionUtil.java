package org.chromium.support_lib_glue;

import java.lang.reflect.InvocationHandler;

/**
 * Chromium's way in for androidx.webkit (and the copies of it extensions carry, as keiyoushi's web view helper): its
 * factory says which of the support library's features the web view has. The stand-in web view has none of them, as an
 * old Android's web view, so the library keeps to plain web view calls instead of failing on a missing provider.
 */
public final class SupportLibReflectionUtil {
    private SupportLibReflectionUtil() {}

    public static InvocationHandler createWebViewProviderFactory() {
        return (proxy, method, args) -> {
            switch (method.getName()) {
                case "getSupportedFeatures": return new String[0];
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == args[0];
                case "toString": return "No support library features";
                default: return null;
            }
        };
    }
}
