package com.cinexdr

actual fun sha256(text: String): String = java.security.MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).joinToString("") { b -> (b.toInt() and 0xff).toString(16).padStart(2, '0') }

private fun hex(b: ByteArray) = b.joinToString("") { x -> (x.toInt() and 0xff).toString(16).padStart(2, '0') }
actual fun md5(text: String): String = hex(java.security.MessageDigest.getInstance("MD5").digest(text.encodeToByteArray()))
actual fun sha1(text: String): String = hex(java.security.MessageDigest.getInstance("SHA-1").digest(text.encodeToByteArray()))

private fun keyOf(code: String) = javax.crypto.spec.SecretKeySpec(java.security.MessageDigest.getInstance("SHA-256").digest("skystream-sync-keys:$code".encodeToByteArray()), "AES")
actual fun seal(code: String, plain: String): String {
    val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
    val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.ENCRYPT_MODE, keyOf(code), javax.crypto.spec.GCMParameterSpec(128, nonce)) }
    return kotlin.io.encoding.Base64.encode(nonce + c.doFinal(plain.encodeToByteArray()))
}
actual fun unseal(code: String, sealed: String): String? = runCatching {
    val b = kotlin.io.encoding.Base64.decode(sealed)
    val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.DECRYPT_MODE, keyOf(code), javax.crypto.spec.GCMParameterSpec(128, b.copyOfRange(0, 12))) }
    c.doFinal(b.copyOfRange(12, b.size)).decodeToString()
}.getOrNull()
actual fun secureRandom(): kotlin.random.Random = java.security.SecureRandom().let { r -> object : kotlin.random.Random() { override fun nextBits(bitCount: Int) = r.nextInt() ushr (32 - bitCount) and (if (bitCount == 0) 0 else -1) } }
actual fun sha1Of(bytes: ByteArray): String = hex(java.security.MessageDigest.getInstance("SHA-1").digest(bytes))
/** PBKDF2 (RFC 8018) over HmacSHA256, one block of 32 bytes: the password as UTF-8, as Java's own PBKDF2WithHmacSHA256 takes it.
 *  Written out because Android has that only from 8.0: on 6 and 7 asking for it threw, and locking a backup closed the app. */
actual fun passwordKey(password: String, salt: ByteArray, rounds: Int): ByteArray {
    val mac = javax.crypto.Mac.getInstance("HmacSHA256").apply { init(javax.crypto.spec.SecretKeySpec(password.encodeToByteArray(), "HmacSHA256")) }
    mac.update(salt); mac.update(byteArrayOf(0, 0, 0, 1))
    val u = mac.doFinal()
    val out = u.copyOf()
    repeat(rounds - 1) {
        mac.update(u); mac.doFinal(u, 0)
        for (i in out.indices) out[i] = (out[i].toInt() xor u[i].toInt()).toByte()
    }
    return out
}
actual fun sealWith(key: ByteArray, plain: String): String {
    val nonce = randomBytes(12)
    val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"), javax.crypto.spec.GCMParameterSpec(128, nonce)) }
    return kotlin.io.encoding.Base64.encode(nonce + c.doFinal(plain.encodeToByteArray()))
}
actual fun unsealWith(key: ByteArray, sealed: String): String? = runCatching {
    val b = kotlin.io.encoding.Base64.decode(sealed)
    val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"), javax.crypto.spec.GCMParameterSpec(128, b.copyOfRange(0, 12))) }
    c.doFinal(b.copyOfRange(12, b.size)).decodeToString()
}.getOrNull()
actual fun randomBytes(n: Int): ByteArray = ByteArray(n).also { java.security.SecureRandom().nextBytes(it) }
