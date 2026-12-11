package com.cinexdr

import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.*

/** A stream kept as pieces becomes one file other players open, or stays as it is where it can't. */
class HlsJoinTest {
    private val dir = kotlin.io.path.createTempDirectory("join").toFile()
    @AfterTest fun end() { dir.deleteRecursively() }
    private fun put(name: String, b: ByteArray) = File(dir, name).writeBytes(b)
    private fun put(name: String, t: String) = File(dir, name).writeText(t)
    private fun ts(n: Int, size: Int = 376) = ByteArray(size) { if (it % 188 == 0) 0x47 else (n + it).toByte() }
    private fun lock(b: ByteArray, key: ByteArray, iv: ByteArray) = Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }.doFinal(b)

    @Test fun plain() {
        put("index.m3u8", "#EXTM3U\n#EXTINF:4,\nvs0\n#EXTINF:4,\nvs1\n#EXT-X-ENDLIST\n"); put("plan", "2 x"); put("vs0", ts(1)); put("vs1", ts(2))
        val f = joinKept(dir, "A film")!!
        assertEquals("A film.ts", f.name); assertContentEquals(ts(1) + ts(2), f.readBytes()); assertEquals(listOf("A film.ts"), dir.list()!!.toList())
    }

    @Test fun locked() {
        val key = ByteArray(16) { (it * 7).toByte() }; val given = ByteArray(16) { (200 - it).toByte() }
        fun seq(n: Long) = ByteArray(16) { i -> if (i < 8) 0 else (n shr (8 * (15 - i))).toByte() }
        // By its number in the list (from MEDIA-SEQUENCE), then by an IV given, then not locked.
        put("index.m3u8", "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:300\n#EXT-X-KEY:METHOD=AES-128,URI=\"vk0\"\n#EXTINF:4,\nvs0\n#EXTINF:4,\nvs1\n#EXT-X-KEY:METHOD=AES-128,URI=\"vk0\",IV=0x${given.joinToString("") { "%02x".format(it) }}\n#EXTINF:4,\nvs2\n#EXT-X-KEY:METHOD=NONE\n#EXTINF:4,\nvs3\n#EXT-X-ENDLIST\n")
        put("vk0", key); put("vs0", lock(ts(1), key, seq(300))); put("vs1", lock(ts(2), key, seq(301))); put("vs2", lock(ts(3), key, given)); put("vs3", ts(4))
        assertContentEquals(ts(1) + ts(2) + ts(3) + ts(4), joinKept(dir, "Ep")!!.readBytes())
        assertFalse(File(dir, "vk0").exists())
    }

    @Test fun fmp4() {
        val init = byteArrayOf(0, 0, 0, 16) + "ftypisom".toByteArray() + ByteArray(4)
        put("index.m3u8", "#EXTM3U\n#EXT-X-MAP:URI=\"vi0\"\n#EXTINF:4,\nvs0\n#EXTINF:4,\nvs1\n#EXT-X-ENDLIST\n"); put("vi0", init); put("vs0", "moof1".toByteArray()); put("vs1", "moof2".toByteArray())
        val f = joinKept(dir, "Ep")!!
        assertEquals("Ep.mp4", f.name); assertContentEquals(init + "moof1moof2".toByteArray(), f.readBytes())
    }

    /** What can't be one file without a muxer, or isn't whole, stays a list CineXDR+ plays. */
    @Test fun leftAsItIs() {
        put("index.m3u8", "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",LANGUAGE=\"ja\",DEFAULT=YES,URI=\"r0.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO=\"a\"\nv.m3u8\n")
        put("v.m3u8", "#EXTM3U\n#EXTINF:4,\nvs0\n#EXT-X-ENDLIST\n"); put("r0.m3u8", "#EXTM3U\n#EXTINF:4,\nr0s0\n#EXT-X-ENDLIST\n"); put("vs0", ts(1)); put("r0s0", ts(2))
        assertNull(joinKept(dir, "Ep")); assertTrue(File(dir, "vs0").exists() && File(dir, "index.m3u8").exists())
        // A piece missing.
        put("index.m3u8", "#EXTM3U\n#EXTINF:4,\nvs0\n#EXTINF:4,\nvs1\n#EXT-X-ENDLIST\n"); assertNull(joinKept(dir, "Ep"))
        // Not a video's pieces.
        put("vs1", "<html>".toByteArray()); put("vs0", "<html>".toByteArray()); assertNull(joinKept(dir, "Ep"))
        // A second beginning (two maps).
        assertNull(hlsJoin { if (it == "index.m3u8") "#EXT-X-MAP:URI=\"vi0\"\n#EXTINF:4,\nvs0\n#EXT-X-MAP:URI=\"vi1\"\n#EXTINF:4,\nvs1\n" else null })
        assertTrue(dir.list()!!.none { it.endsWith(".ts") || it.endsWith(".part") })
    }
}
