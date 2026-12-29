package com.streamvault.data.preferences

import com.google.common.truth.Truth.assertThat
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import org.junit.Test

class Pbkdf2Sha256Test {
    @Test
    fun `the fallback for old Android derives the same hash as the platform`() {
        val salt = ByteArray(16) { it.toByte() }
        listOf("1234", "123456789012").forEach { secret ->
            val platform = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(PBEKeySpec(secret.toCharArray(), salt, 120_000, 256))
                .encoded

            assertThat(pbkdf2Sha256WithMac(secret, salt, 120_000)).isEqualTo(platform)
        }
    }
}
