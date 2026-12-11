@file:OptIn(ExperimentalForeignApi::class, ExperimentalUnsignedTypes::class)
package com.cinexdr

import kotlinx.cinterop.*
import platform.CoreCrypto.*
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault

private fun hex(b: UByteArray) = b.joinToString("") { it.toString(16).padStart(2, '0') }
/** Never of no length, which has no address. */
private inline fun <R> ByteArray.pinned(f: (CPointer<ByteVar>) -> R): R = (if (isEmpty()) ByteArray(1) else this).usePinned { f(it.addressOf(0)) }
private fun sha256Of(b: ByteArray): ByteArray { val out = UByteArray(32); b.pinned { p -> out.usePinned { o -> CC_SHA256(p, b.size.convert(), o.addressOf(0)) } }; return out.asByteArray() }

actual fun sha256(text: String): String = hex(sha256Of(text.encodeToByteArray()).asUByteArray())
actual fun md5(text: String): String { val b = text.encodeToByteArray(); val out = UByteArray(16); b.pinned { p -> out.usePinned { o -> @Suppress("DEPRECATION") CC_MD5(p, b.size.convert(), o.addressOf(0)) } }; return hex(out) }
actual fun sha1(text: String): String { val b = text.encodeToByteArray(); val out = UByteArray(20); b.pinned { p -> out.usePinned { o -> CC_SHA1(p, b.size.convert(), o.addressOf(0)) } }; return hex(out) }

private fun keyOf(code: String) = sha256Of("skystream-sync-keys:$code".encodeToByteArray())
private fun random(n: Int): ByteArray { val b = ByteArray(n); b.usePinned { check(SecRandomCopyBytes(kSecRandomDefault, n.convert(), it.addressOf(0)) == 0) }; return b }

/** AES-GCM with a nonce of 12 and a tag of 16 bytes: Apple's own is only for Swift, so its AES makes the blocks and the rest is here. */
internal class Gcm(key: ByteArray) {
    private val key = key.copyOf()
    private fun aes(blocks: ByteArray): ByteArray {
        val out = ByteArray(blocks.size)
        if (blocks.isEmpty()) return out
        val s = key.usePinned { k -> blocks.usePinned { i -> out.usePinned { o -> CCCrypt(kCCEncrypt, kCCAlgorithmAES, kCCOptionECBMode.convert(), k.addressOf(0), key.size.convert(), null, i.addressOf(0), blocks.size.convert(), o.addressOf(0), out.size.convert(), null) } } }
        check(s == kCCSuccess); return out
    }
    private fun long(b: ByteArray, at: Int): ULong { var v = 0uL; for (i in 0 until 8) v = (v shl 8) or (if (at + i < b.size) b[at + i].toUByte().toULong() else 0uL); return v }
    private val h = aes(ByteArray(16))
    private fun ghash(data: ByteArray): ByteArray {
        val hh = long(h, 0); val hl = long(h, 8); var yh = 0uL; var yl = 0uL
        fun mix(ah: ULong, al: ULong) {
            yh = yh xor ah; yl = yl xor al
            var zh = 0uL; var zl = 0uL; var vh = hh; var vl = hl
            for (i in 0 until 128) {
                val bit = if (i < 64) (yh shr (63 - i)) and 1uL else (yl shr (127 - i)) and 1uL
                if (bit == 1uL) { zh = zh xor vh; zl = zl xor vl }
                val low = vl and 1uL
                vl = (vl shr 1) or (vh shl 63); vh = vh shr 1
                if (low == 1uL) vh = vh xor 0xE100000000000000uL
            }
            yh = zh; yl = zl
        }
        for (at in data.indices step 16) { mix(long(data, at), long(data, at + 8)) }
        mix(0uL, data.size.toULong() * 8uL)
        return ByteArray(16) { i -> ((if (i < 8) yh shr (56 - 8 * i) else yl shr (120 - 8 * i)) and 0xFFuL).toByte() }
    }
    private fun stream(nonce: ByteArray, from: Int, size: Int): ByteArray {
        val n = (size + 15) / 16; val c = ByteArray(n * 16)
        for (b in 0 until n) { nonce.copyInto(c, b * 16); val v = from + b; for (i in 0 until 4) c[b * 16 + 12 + i] = (v ushr (24 - 8 * i)).toByte() }
        return aes(c)
    }
    private fun xor(a: ByteArray, b: ByteArray) = ByteArray(a.size) { (a[it].toInt() xor b[it].toInt()).toByte() }
    fun seal(nonce: ByteArray, plain: ByteArray): ByteArray { val c = xor(plain, stream(nonce, 2, plain.size)); return c + xor(ghash(c), stream(nonce, 1, 16)) }
    fun open(nonce: ByteArray, sealed: ByteArray): ByteArray? {
        if (sealed.size < 16) return null
        val c = sealed.copyOf(sealed.size - 16); val tag = xor(ghash(c), stream(nonce, 1, 16))
        var off = 0; for (i in 0 until 16) off = off or (tag[i].toInt() xor sealed[c.size + i].toInt())
        return if (off == 0) xor(c, stream(nonce, 2, c.size)) else null
    }
}
actual fun seal(code: String, plain: String): String { val nonce = random(12); return kotlin.io.encoding.Base64.encode(nonce + Gcm(keyOf(code)).seal(nonce, plain.encodeToByteArray())) }
actual fun unseal(code: String, sealed: String): String? = runCatching { val b = kotlin.io.encoding.Base64.decode(sealed); Gcm(keyOf(code)).open(b.copyOf(12), b.copyOfRange(12, b.size))?.decodeToString(throwOnInvalidSequence = true) }.getOrNull()
actual fun secureRandom(): kotlin.random.Random = object : kotlin.random.Random() { override fun nextBits(bitCount: Int): Int { val b = random(4); val v = b.fold(0) { a, x -> (a shl 8) or (x.toInt() and 0xff) }; return v ushr (32 - bitCount) and (if (bitCount == 0) 0 else -1) } }
actual fun sha1Of(bytes: ByteArray): String { val out = UByteArray(20); bytes.pinned { p -> out.usePinned { o -> CC_SHA1(p, bytes.size.convert(), o.addressOf(0)) } }; return hex(out) }
actual fun passwordKey(password: String, salt: ByteArray, rounds: Int): ByteArray {
    val p = password.encodeToByteArray(); val out = ByteArray(32)
    val r = p.pinned { pp -> salt.pinned { sp -> out.usePinned { o -> CCKeyDerivationPBKDF(kCCPBKDF2, pp.reinterpret(), p.size.convert(), sp.reinterpret(), salt.size.convert(), kCCPRFHmacAlgSHA256, rounds.convert(), o.addressOf(0).reinterpret(), 32.convert()) } } }
    check(r == kCCSuccess); return out
}
actual fun sealWith(key: ByteArray, plain: String): String { val nonce = random(12); return kotlin.io.encoding.Base64.encode(nonce + Gcm(key).seal(nonce, plain.encodeToByteArray())) }
actual fun unsealWith(key: ByteArray, sealed: String): String? = runCatching { val b = kotlin.io.encoding.Base64.decode(sealed); Gcm(key).open(b.copyOf(12), b.copyOfRange(12, b.size))?.decodeToString(throwOnInvalidSequence = true) }.getOrNull()
actual fun randomBytes(n: Int): ByteArray = random(n)
