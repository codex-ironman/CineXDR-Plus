// As Mihon's (Apache-2.0): what extensions may ask of the app.
package eu.kanade.tachiyomi

@Suppress("UNUSED")
object AppInfo {
    @JvmStatic var code = 1
    @JvmStatic var name = "1"
    fun getVersionCode(): Int = code
    fun getVersionName(): String = name
    fun getSupportedImageMimeTypes(): List<String> = listOf("image/jpeg", "image/png", "image/gif", "image/webp", "image/avif", "image/heif", "image/jxl")
}
