package com.streamvault.data.manager.recording

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.R
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.util.LivePlaybackCaptureBackpressureException
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Edge cases for file naming, failure classification and persisted headers used by recordings. */
@RunWith(RobolectricTestRunner::class)
class RecordingSupportEdgeCasesTest {

    private val pattern = "ChannelName_yyyy-MM-dd_HH-mm_ProgramTitle.ts"

    // ---- file names ----

    @Test
    fun `blank channel and missing programme fall back to generic names`() {
        val name = sanitizeRecordingFileName("   ", null, 0L, pattern)

        assertThat(name).startsWith("Channel_")
        assertThat(name).endsWith("_Program.ts")
    }

    @Test
    fun `names made only of dots fall back to generic names`() {
        val name = sanitizeRecordingFileName("...", "..", 0L, pattern)

        assertThat(name).startsWith("Channel_")
        assertThat(name).endsWith("_Program.ts")
    }

    @Test
    fun `rendered start time uses the pattern's date format`() {
        val name = sanitizeRecordingFileName("A", "B", 1_700_000_000_000L, pattern)

        assertThat(name).matches("A_\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}_B\\.ts")
    }

    @Test
    fun `extension is added once and an upper case extension is kept`() {
        assertThat(sanitizeRecordingFileName("A", "B", 0L, "ChannelName-ProgramTitle"))
            .isEqualTo("A-B.ts")
        assertThat(sanitizeRecordingFileName("A", "B", 0L, "ChannelName-ProgramTitle.TS"))
            .isEqualTo("A-B.TS")
    }

    @Test
    fun `path separators and traversal cannot escape the recording folder`() {
        assertThat(sanitizeRecordingNamePart("../../etc/passwd")).isEqualTo("_.._etc_passwd")
        assertThat(sanitizeRecordingNamePart("C:\\Windows\\System32")).isEqualTo("C__Windows_System32")

        val name = sanitizeRecordingFileName("../x", "a\\b", 0L, pattern)
        assertThat(name).doesNotContain("/")
        assertThat(name).doesNotContain("\\")
    }

    @Test
    fun `control characters are replaced and surrounding whitespace trimmed`() {
        // Control characters become underscores before trimming, so only real spaces and dots are trimmed.
        assertThat(sanitizeRecordingNamePart("  Line\u0000One  ")).isEqualTo("Line_One")
        assertThat(sanitizeRecordingNamePart("\nA\t")).isEqualTo("_A_")
        assertThat(sanitizeRecordingNamePart("   ")).isEmpty()
    }

    @Test
    fun `truncation never splits a surrogate pair`() {
        val part = sanitizeRecordingNamePart("\uD83D\uDE00".repeat(100))

        assertThat(part.toByteArray(Charsets.UTF_8).size).isAtMost(MAX_RECORDING_NAME_PART_BYTES)
        // Every code unit is part of a complete pair, and 22 four-byte emoji fit in 90 bytes.
        assertThat(part.length).isEqualTo(44)
        assertThat(part.codePointCount(0, part.length)).isEqualTo(22)
    }

    @Test
    fun `a trailing dot or space left by truncation is trimmed`() {
        val raw = "a".repeat(MAX_RECORDING_NAME_PART_BYTES - 1) + ". tail"

        val part = sanitizeRecordingNamePart(raw)

        assertThat(part).isEqualTo("a".repeat(MAX_RECORDING_NAME_PART_BYTES - 1))
    }

    @Test
    fun `a name exactly at the byte limit is kept whole`() {
        val raw = "b".repeat(MAX_RECORDING_NAME_PART_BYTES)

        assertThat(sanitizeRecordingNamePart(raw)).isEqualTo(raw)
    }

    @Test
    fun `unique file creation numbers repeated names and creates missing folders`() {
        val directory = File("build/tmp/recording-support-edge-tests/${UUID.randomUUID()}/nested")
        assertThat(directory.exists()).isFalse()

        val first = createUniqueRecordingFile(directory, "Show.ts")
        val second = createUniqueRecordingFile(directory, "Show.ts")
        val third = createUniqueRecordingFile(directory, "Show.ts")

        assertThat(listOf(first.name, second.name, third.name))
            .containsExactly("Show.ts", "Show_1.ts", "Show_2.ts").inOrder()
        assertThat(third.parentFile?.name).isEqualTo("nested")
    }

    // ---- failure classification ----

    @Test
    fun `typed recording exceptions keep their own category`() {
        val error = UnsupportedRecordingException("anything", RecordingFailureCategory.DRM_UNSUPPORTED)

        assertThat(inferFailureCategory(error)).isEqualTo(RecordingFailureCategory.DRM_UNSUPPORTED)
    }

    @Test
    fun `capture backpressure is a storage failure`() {
        assertThat(inferFailureCategory(LivePlaybackCaptureBackpressureException()))
            .isEqualTo(RecordingFailureCategory.STORAGE)
    }

    @Test
    fun `socket level failures are network failures whatever the message says`() {
        assertThat(inferFailureCategory(SocketTimeoutException("disk full")))
            .isEqualTo(RecordingFailureCategory.NETWORK)
        assertThat(inferFailureCategory(UnknownHostException("provider.example")))
            .isEqualTo(RecordingFailureCategory.NETWORK)
        assertThat(inferFailureCategory(ConnectException("refused")))
            .isEqualTo(RecordingFailureCategory.NETWORK)
    }

    @Test
    fun `a network cause wrapped in another exception is a network failure`() {
        val wrapped = IOException("Capture failed", UnknownHostException("provider.example"))

        assertThat(inferFailureCategory(wrapped)).isEqualTo(RecordingFailureCategory.NETWORK)
    }

    @Test
    fun `connection messages are network or provider limit, never credentials`() {
        assertThat(inferFailureCategory(IOException("Connection reset")))
            .isEqualTo(RecordingFailureCategory.NETWORK)
        assertThat(inferFailureCategory(IOException("Recording requires Wi-Fi connection.")))
            .isEqualTo(RecordingFailureCategory.NETWORK)
        assertThat(inferFailureCategory(IOException("Recording exceeds the provider connection limit for this account.")))
            .isEqualTo(RecordingFailureCategory.PROVIDER_LIMIT)
        assertThat(inferFailureCategory(IOException("Too many connections for this line")))
            .isEqualTo(RecordingFailureCategory.PROVIDER_LIMIT)
    }

    @Test
    fun `messages map to categories`() {
        assertThat(inferFailureCategory(IOException("Insufficient disk space")))
            .isEqualTo(RecordingFailureCategory.STORAGE)
        assertThat(inferFailureCategory(IOException("Recording folder is not writable")))
            .isEqualTo(RecordingFailureCategory.STORAGE)
        assertThat(inferFailureCategory(IOException("Widevine DRM protected")))
            .isEqualTo(RecordingFailureCategory.DRM_UNSUPPORTED)
        assertThat(inferFailureCategory(IOException("Schedule conflict")))
            .isEqualTo(RecordingFailureCategory.SCHEDULE_CONFLICT)
        assertThat(inferFailureCategory(IOException("HTTP 403 Forbidden")))
            .isEqualTo(RecordingFailureCategory.AUTH)
        assertThat(inferFailureCategory(IOException("Stream URL expired")))
            .isEqualTo(RecordingFailureCategory.TOKEN_EXPIRED)
        assertThat(inferFailureCategory(IOException("Unsupported container")))
            .isEqualTo(RecordingFailureCategory.FORMAT_UNSUPPORTED)
        assertThat(inferFailureCategory(IOException("HTTP 502")))
            .isEqualTo(RecordingFailureCategory.NETWORK)
    }

    @Test
    fun `missing or blank messages use the fallback`() {
        assertThat(inferFailureCategory(null)).isEqualTo(RecordingFailureCategory.UNKNOWN)
        assertThat(inferFailureCategory(IOException())).isEqualTo(RecordingFailureCategory.UNKNOWN)
        assertThat(inferFailureCategory(IOException("   "), RecordingFailureCategory.NETWORK))
            .isEqualTo(RecordingFailureCategory.NETWORK)
        assertThat(inferFailureCategory(IOException("something odd"), RecordingFailureCategory.STORAGE))
            .isEqualTo(RecordingFailureCategory.STORAGE)
    }

    @Test
    fun `failure category matching is case insensitive`() {
        assertThat(inferFailureCategory(IOException("DRM Required")))
            .isEqualTo(RecordingFailureCategory.DRM_UNSUPPORTED)
    }

    // ---- persisted headers ----

    @Test
    fun `headers survive a json round trip`() {
        val headers = mapOf("User-Agent" to "VLC/3.0", "Referer" to "http://x.example/?a=\"b\"")

        assertThat(headersFromJson(headersToJson(headers))).isEqualTo(headers)
    }

    @Test
    fun `missing blank or malformed header json decodes to no headers`() {
        assertThat(headersFromJson(null)).isEmpty()
        assertThat(headersFromJson("")).isEmpty()
        assertThat(headersFromJson("   ")).isEmpty()
        assertThat(headersFromJson("{not json")).isEmpty()
        assertThat(headersFromJson("[1,2]")).isEmpty()
    }

    @Test
    fun `no headers encode as an empty object`() {
        assertThat(headersFromJson(headersToJson(emptyMap()))).isEmpty()
    }

    // ---- notification text ----

    @Test
    fun `the stream ended reason wins over every category`() {
        RecordingFailureCategory.values().forEach { category ->
            assertThat(recordingFailureNotificationTextRes(category, STREAM_ENDED_EARLY_REASON))
                .isEqualTo(R.string.recording_failure_stream_ended)
        }
    }

    @Test
    fun `the background start refused reason has its own notification text`() {
        RecordingFailureCategory.values().forEach { category ->
            assertThat(recordingFailureNotificationTextRes(category, BACKGROUND_START_REFUSED_REASON))
                .isEqualTo(R.string.recording_failure_background_start)
        }
    }

    @Test
    fun `categories map to distinct notification groups`() {
        fun res(category: RecordingFailureCategory) = recordingFailureNotificationTextRes(category, null)

        assertThat(res(RecordingFailureCategory.AUTH)).isEqualTo(res(RecordingFailureCategory.TOKEN_EXPIRED))
        assertThat(res(RecordingFailureCategory.DRM_UNSUPPORTED)).isEqualTo(res(RecordingFailureCategory.FORMAT_UNSUPPORTED))
        assertThat(res(RecordingFailureCategory.NONE)).isEqualTo(res(RecordingFailureCategory.UNKNOWN))
        assertThat(res(RecordingFailureCategory.NETWORK)).isEqualTo(R.string.recording_failure_network)
        assertThat(res(RecordingFailureCategory.SCHEDULE_CONFLICT)).isEqualTo(R.string.recording_failure_conflict)
        assertThat(res(RecordingFailureCategory.PROVIDER_LIMIT)).isEqualTo(R.string.recording_failure_provider_limit)
        assertThat(
            setOf(
                res(RecordingFailureCategory.NETWORK),
                res(RecordingFailureCategory.STORAGE),
                res(RecordingFailureCategory.AUTH),
                res(RecordingFailureCategory.DRM_UNSUPPORTED),
                res(RecordingFailureCategory.SCHEDULE_CONFLICT),
                res(RecordingFailureCategory.PROVIDER_LIMIT),
                res(RecordingFailureCategory.UNKNOWN)
            )
        ).hasSize(7)
    }

    @Test
    fun `a near match of the stream ended reason does not take the special text`() {
        val nearMiss = STREAM_ENDED_EARLY_REASON.removeSuffix(".")

        assertThat(recordingFailureNotificationTextRes(RecordingFailureCategory.NETWORK, nearMiss))
            .isEqualTo(R.string.recording_failure_network)
    }

    // ---- deleting ----

    @Test
    fun `a file on an unplugged drive is not taken for deleted`() {
        val mounted = setOf("/storage/emulated/0")

        assertThat(isStorageVolumeMissing("/storage/1A2B-3C4D/rec/a.ts") { it in mounted }).isTrue()
        assertThat(isStorageVolumeMissing("/storage/emulated/0/Movies/a.ts") { it in mounted }).isFalse()
        assertThat(isStorageVolumeMissing("/data/user/0/app/files/a.ts") { false }).isFalse()
    }

    @Test
    fun `a write past the file size limit is a storage failure`() {
        val error = java.io.IOException("write failed", java.io.IOException("write failed: EFBIG (File too large)"))

        assertThat(isFileSizeLimitFailure(error)).isTrue()
        assertThat(isFileSizeLimitFailure(java.io.IOException("Connection reset"))).isFalse()
        assertThat(inferFailureCategory(error)).isEqualTo(com.streamvault.domain.model.RecordingFailureCategory.STORAGE)
    }
}
