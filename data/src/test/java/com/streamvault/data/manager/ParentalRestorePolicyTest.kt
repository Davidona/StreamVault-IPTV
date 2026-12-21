package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.ParentalPinBackupData
import org.junit.Test

class ParentalRestorePolicyTest {
    private val pin = ParentalPinBackupData(hash = "h", saltBase64 = "s")

    @Test
    fun `backup without PIN does not clear device PIN or lower level when unverified`() {
        val d = decideParentalRestore(
            devicePinPresent = true, deviceLevel = 2, backupLevel = 0,
            backupPinPresent = true, backupPin = null, verified = false
        )
        assertThat(d.pin).isEqualTo(ParentalPinRestore.Keep)
        assertThat(d.level).isNull()
    }

    @Test
    fun `unverified backup with its own PIN cannot replace device PIN`() {
        val d = decideParentalRestore(true, 1, 0, true, pin, verified = false)
        assertThat(d.pin).isEqualTo(ParentalPinRestore.Keep)
        assertThat(d.level).isNull()
    }

    @Test
    fun `unverified backup may raise the level`() {
        val d = decideParentalRestore(true, 1, 2, false, null, verified = false)
        assertThat(d.level).isEqualTo(2)
    }

    @Test
    fun `verified import may replace PIN and lower level`() {
        val d = decideParentalRestore(true, 2, 0, true, pin, verified = true)
        assertThat(d.pin).isEqualTo(ParentalPinRestore.Replace(pin))
        assertThat(d.level).isEqualTo(0)
    }

    @Test
    fun `verified import of PIN-less backup clears the PIN`() {
        val d = decideParentalRestore(true, 2, 0, true, null, verified = true)
        assertThat(d.pin).isEqualTo(ParentalPinRestore.Clear)
    }

    @Test
    fun `device without PIN accepts backup PIN and level without verification`() {
        val d = decideParentalRestore(false, 0, 2, true, pin, verified = false)
        assertThat(d.pin).isEqualTo(ParentalPinRestore.Replace(pin))
        assertThat(d.level).isEqualTo(2)
    }

    @Test
    fun `device without PIN clearing from a PIN-less backup is a harmless no-op clear`() {
        val d = decideParentalRestore(false, 0, 0, true, null, verified = false)
        assertThat(d.pin).isEqualTo(ParentalPinRestore.Clear)
    }

    @Test
    fun `old backup without PIN keys always keeps the device PIN`() {
        val d = decideParentalRestore(true, 1, null, false, null, verified = true)
        assertThat(d.pin).isEqualTo(ParentalPinRestore.Keep)
        assertThat(d.level).isNull()
    }
}
