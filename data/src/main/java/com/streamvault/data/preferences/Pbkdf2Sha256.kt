package com.streamvault.data.preferences

import java.security.NoSuchAlgorithmException
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * PBKDF2 with HMAC-SHA256 and a 256-bit result. Android offers it as a [SecretKeyFactory] only from API 26, so
 * older devices derive the same bytes from HMAC-SHA256, which they all have.
 */
internal fun pbkdf2Sha256(secret: String, salt: ByteArray, iterations: Int): ByteArray = try {
    SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(PBEKeySpec(secret.toCharArray(), salt, iterations, 256))
        .encoded
} catch (e: NoSuchAlgorithmException) {
    pbkdf2Sha256WithMac(secret, salt, iterations)
}

internal fun pbkdf2Sha256WithMac(secret: String, salt: ByteArray, iterations: Int): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    // HMAC pads its key with zeros, so one zero byte stands for the empty key that SecretKeySpec rejects.
    val key = secret.toByteArray(Charsets.UTF_8).takeIf { it.isNotEmpty() } ?: ByteArray(1)
    mac.init(SecretKeySpec(key, "HmacSHA256"))
    // The result is exactly one HMAC block long, so only block number 1 is needed.
    mac.update(salt)
    var block = mac.doFinal(byteArrayOf(0, 0, 0, 1))
    val result = block.copyOf()
    repeat(iterations - 1) {
        block = mac.doFinal(block)
        for (i in result.indices) result[i] = (result[i].toInt() xor block[i].toInt()).toByte()
    }
    return result
}
