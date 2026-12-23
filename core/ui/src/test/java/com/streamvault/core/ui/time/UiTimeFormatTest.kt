package com.streamvault.core.ui.time

import com.google.common.truth.Truth.assertThat
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UiTimeFormatTest {

    private val evening = LocalTime.of(20, 30)

    @Test
    fun `twenty four hour formatter preserves padded 24 hour output`() {
        val formatted = UiTimeFormat.TWENTY_FOUR_HOUR
            .createTimeFormatter(Locale.US)
            .format(LocalTime.of(13, 5))

        assertThat(formatted).isEqualTo("13:05")
    }

    @Test
    fun `explicit twelve hour ignores device setting`() {
        assertThat(UiTimeFormat.TWELVE_HOUR.createTimeFormatter(Locale.US, is24Hour = true).format(evening))
            .isEqualTo("8:30 PM")
    }

    @Test
    fun `explicit twenty four hour ignores device setting`() {
        assertThat(UiTimeFormat.TWENTY_FOUR_HOUR.createTimeFormatter(Locale.US, is24Hour = false).format(evening))
            .isEqualTo("20:30")
    }

    @Test
    fun `system en-US honours 24 hour device setting`() {
        assertThat(UiTimeFormat.SYSTEM.createTimeFormatter(Locale.US, is24Hour = true).format(evening))
            .isEqualTo("20:30")
        assertThat(UiTimeFormat.SYSTEM.createTimeFormatter(Locale.US, is24Hour = false).format(evening))
            .containsMatch("8:30.PM")
    }

    @Test
    fun `system en-GB honours 12 hour device setting`() {
        assertThat(UiTimeFormat.SYSTEM.createTimeFormatter(Locale.UK, is24Hour = false).format(evening).lowercase())
            .containsMatch("8:30.pm")
        assertThat(UiTimeFormat.SYSTEM.createTimeFormatter(Locale.UK, is24Hour = true).format(evening))
            .isEqualTo("20:30")
    }

    @Test
    fun `system pattern selection follows flag for several locales`() {
        listOf(Locale.US, Locale.UK, Locale.GERMANY, Locale.forLanguageTag("ar"), Locale.JAPAN).forEach { locale ->
            val p24 = systemTimePattern(locale, true)
            val p12 = systemTimePattern(locale, false)
            assertThat(p24).contains("H")
            assertThat(p24).doesNotContain("a")
            assertThat(p12.contains("h") || p12.contains("K")).isTrue()
            assertThat(p12.contains("a")).isTrue()
        }
    }

    @Test
    fun `system date time format honours flag`() {
        val dt = LocalDateTime.of(2026, 1, 2, 20, 30)
        val f = java.time.format.DateTimeFormatter.ofPattern(systemDateTimePattern(Locale.US, true), Locale.US)
        assertThat(f.format(dt)).contains("20:30")
    }

    @Test
    fun `full date time keeps the year and follows the chosen clock`() {
        val dt = LocalDateTime.of(2026, 1, 2, 20, 30)

        val twentyFour = UiTimeFormat.TWENTY_FOUR_HOUR.createFullDateTimeFormatter(Locale.US, is24Hour = false)
        val twelve = UiTimeFormat.TWELVE_HOUR.createFullDateTimeFormatter(Locale.US, is24Hour = true)
        val device = UiTimeFormat.SYSTEM.createFullDateTimeFormatter(Locale.US, is24Hour = true)

        assertThat(twentyFour.format(dt)).contains("20:30")
        assertThat(twentyFour.format(dt)).contains("2026")
        assertThat(twelve.format(dt)).containsMatch("8:30.PM")
        assertThat(device.format(dt)).isEqualTo(twentyFour.format(dt))
    }

    @Test
    fun `formatter uses the locale digits for Persian`() {
        val formatted = UiTimeFormat.TWENTY_FOUR_HOUR
            .createTimeFormatter(Locale.forLanguageTag("fa"))
            .format(LocalTime.of(13, 5))

        assertThat(formatted).isEqualTo("\u06F1\u06F3:\u06F0\u06F5")
    }
}
