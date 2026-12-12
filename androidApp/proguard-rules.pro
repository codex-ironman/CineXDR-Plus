# The subtitles' outline is made thicker inside Media3, by name (outlineWidth in AndroidPlatform.kt).
-keepclassmembers class androidx.media3.ui.SubtitleView { androidx.media3.ui.SubtitleView$Output output; }
-keep class androidx.media3.ui.CanvasSubtitleOutput { java.util.List painters; }
-keep class androidx.media3.ui.SubtitlePainter { <init>(android.content.Context); float outlineWidth; }
# TorrServer (gomobile) is reached by name (AndroidPlatform.kt), and its Go side calls back into these by name.
-keep class torrServer.** { *; }
-keep class go.** { *; }
# Shared folders (smbj): its event bus finds its handlers by their annotations; Bouncy Castle is called directly.
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-dontwarn com.hierynomus.**
-dontwarn net.engio.mbassy.**
-dontwarn org.bouncycastle.**
-dontwarn org.slf4j.**
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
# The app's renamed classes go into a package of their own. Left at the top (xh, a, b…) they share names with an
# extension's own renamed classes, and as an extension's DEX asks the app first, it was given ours: IndStream failed
# with "No field a of type Lxh; in class Lxh;… declaration of 'xh' appears in …base.apk".
-repackageclasses 'com.cinexdr.r8'

# NewPipe's extractor (YouTube) and the JavaScript engine it deciphers with.
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn javax.script.**
-dontwarn java.beans.**
-dontwarn jdk.dynalink.**
-dontwarn org.jsoup.**
-dontwarn com.google.re2j.**

# YouTube's streams (InnerTubeX, from BitChord): its JavaScript engine is reached from native code, the PO-token page calls back by name.
-keep class com.metrolist.** { *; }
-keep class com.dokar.quickjs.** { *; }
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
-dontwarn io.ktor.**
-dontwarn com.metrolist.**
