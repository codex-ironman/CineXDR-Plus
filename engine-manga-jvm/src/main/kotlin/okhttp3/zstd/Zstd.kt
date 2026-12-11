// Stands in for okhttp-zstd's, whose decoder is native code an iPhone's Java can't load: aircompressor's, in Java.
package okhttp3.zstd

import com.squareup.zstd.okio.zstdDecompress
import okhttp3.CompressionInterceptor
import okio.BufferedSource
import okio.Source

object Zstd : CompressionInterceptor.DecompressionAlgorithm {
    override val encoding: String get() = "zstd"
    override fun decompress(compressedSource: BufferedSource): Source = compressedSource.zstdDecompress()
}
