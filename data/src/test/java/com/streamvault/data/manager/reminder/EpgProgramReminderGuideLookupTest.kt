package com.streamvault.data.manager.reminder

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.ChannelEpgMappingDao
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.domain.model.Program
import com.streamvault.domain.repository.EpgRepository
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class EpgProgramReminderGuideLookupTest {

    private val epgRepository = mock<EpgRepository>()
    private val mappingDao = mock<ChannelEpgMappingDao>()
    private val lookup = EpgProgramReminderGuideLookup(
        epgRepository = dagger.Lazy<EpgRepository> { epgRepository },
        channelEpgMappingDao = mappingDao
    )

    private fun mapping(xmltvId: String?, providerChannelId: Long) = ChannelEpgMappingEntity(
        providerChannelId = providerChannelId,
        providerId = PROVIDER,
        xmltvChannelId = xmltvId
    )

    private fun programme(channelId: String, title: String, start: Long) =
        Program(channelId = channelId, title = title, startTime = start, endTime = start + 1_000L, providerId = PROVIDER)

    @Test
    fun `no reminder channels returns nothing without touching the guide`() = runBlocking<Unit> {
        val result = lookup.programmesByChannel(PROVIDER, emptySet(), 0L, 10_000L)

        assertThat(result).isEmpty()
        verify(mappingDao, never()).getForProvider(any())
    }

    @Test
    fun `mapped channel is read from the resolved guide sorted and de-duplicated`() = runBlocking<Unit> {
        whenever(mappingDao.getForProvider(PROVIDER)).thenReturn(listOf(mapping("ch1", 5L)))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(PROVIDER), eq(listOf(5L)), any(), any()))
            .thenReturn(
                mapOf(
                    "5" to listOf(
                        programme("ch1", "Late", 3_000L),
                        programme("ch1", "Early", 1_000L),
                        programme("ch1", "Early", 1_000L)
                    )
                )
            )

        val result = lookup.programmesByChannel(PROVIDER, setOf("ch1"), 0L, 10_000L)

        assertThat(result.keys).containsExactly("ch1")
        assertThat(result.getValue("ch1").map { it.title }).containsExactly("Early", "Late").inOrder()
    }

    @Test
    fun `resolved programmes of other channels are not attributed to the reminder channel`() = runBlocking<Unit> {
        whenever(mappingDao.getForProvider(PROVIDER)).thenReturn(listOf(mapping("ch1", 5L)))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(PROVIDER), eq(listOf(5L)), any(), any()))
            .thenReturn(mapOf("5" to listOf(programme("other", "Not mine", 1_000L))))
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(PROVIDER), eq(listOf("ch1")), any(), any()))
            .thenReturn(emptyMap())

        val result = lookup.programmesByChannel(PROVIDER, setOf("ch1"), 0L, 10_000L)

        assertThat(result).isEmpty()
    }

    @Test
    fun `unmapped channels fall back to provider native programmes sorted by start`() = runBlocking<Unit> {
        whenever(mappingDao.getForProvider(PROVIDER)).thenReturn(emptyList())
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(PROVIDER), eq(listOf("ch2")), any(), any()))
            .thenReturn(
                mapOf(
                    "ch2" to listOf(programme("ch2", "B", 5_000L), programme("ch2", "A", 2_000L))
                )
            )

        val result = lookup.programmesByChannel(PROVIDER, setOf("ch2"), 0L, 10_000L)

        assertThat(result.getValue("ch2").map { it.title }).containsExactly("A", "B").inOrder()
        verify(epgRepository, never()).getResolvedProgramsForChannels(any(), any(), any(), any())
    }

    @Test
    fun `a mapped channel without resolved programmes also falls back to native programmes`() = runBlocking<Unit> {
        whenever(mappingDao.getForProvider(PROVIDER)).thenReturn(listOf(mapping("ch1", 5L)))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(PROVIDER), eq(listOf(5L)), any(), any()))
            .thenReturn(emptyMap())
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(PROVIDER), eq(listOf("ch1")), any(), any()))
            .thenReturn(mapOf("ch1" to listOf(programme("ch1", "Native", 1_000L))))

        val result = lookup.programmesByChannel(PROVIDER, setOf("ch1"), 0L, 10_000L)

        assertThat(result.getValue("ch1").single().title).isEqualTo("Native")
    }

    @Test
    fun `native fallback ignores unrequested channels and empty lists`() = runBlocking<Unit> {
        whenever(mappingDao.getForProvider(PROVIDER)).thenReturn(emptyList())
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(PROVIDER), any(), any(), any()))
            .thenReturn(
                mapOf(
                    "ch1" to emptyList(),
                    "intruder" to listOf(programme("intruder", "X", 1_000L)),
                    "ch2" to listOf(programme("ch2", "Y", 1_000L))
                )
            )

        val result = lookup.programmesByChannel(PROVIDER, setOf("ch1", "ch2"), 0L, 10_000L)

        assertThat(result.keys).containsExactly("ch2")
    }

    @Test
    fun `mappings without an xmltv id or for other guide ids are ignored`() = runBlocking<Unit> {
        whenever(mappingDao.getForProvider(PROVIDER)).thenReturn(
            listOf(mapping(null, 1L), mapping("unrelated", 2L))
        )
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(PROVIDER), eq(listOf("ch1")), any(), any()))
            .thenReturn(mapOf("ch1" to listOf(programme("ch1", "Native", 1_000L))))

        val result = lookup.programmesByChannel(PROVIDER, setOf("ch1"), 0L, 10_000L)

        assertThat(result.keys).containsExactly("ch1")
        verify(epgRepository, never()).getResolvedProgramsForChannels(any(), any(), any(), any())
    }

    @Test
    fun `an xmltv id with surrounding whitespace still matches the reminder channel`() = runBlocking<Unit> {
        whenever(mappingDao.getForProvider(PROVIDER)).thenReturn(listOf(mapping("  ch1 ", 5L)))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(PROVIDER), eq(listOf(5L)), any(), any()))
            .thenReturn(mapOf("5" to listOf(programme(" ch1 ", "Padded", 1_000L))))

        val result = lookup.programmesByChannel(PROVIDER, setOf("ch1"), 0L, 10_000L)

        assertThat(result.getValue("ch1").single().title).isEqualTo("Padded")
    }

    @Test
    fun `two internal channels mapped to one guide id are read together`() = runBlocking<Unit> {
        whenever(mappingDao.getForProvider(PROVIDER)).thenReturn(
            listOf(mapping("ch1", 5L), mapping("ch1", 6L))
        )
        whenever(epgRepository.getResolvedProgramsForChannels(eq(PROVIDER), eq(listOf(5L, 6L)), any(), any()))
            .thenReturn(
                mapOf(
                    "5" to listOf(programme("ch1", "Show", 1_000L)),
                    "6" to listOf(programme("ch1", "Show", 1_000L), programme("ch1", "Next", 2_000L))
                )
            )

        val result = lookup.programmesByChannel(PROVIDER, setOf("ch1"), 0L, 10_000L)

        assertThat(result.getValue("ch1").map { it.title }).containsExactly("Show", "Next").inOrder()
    }

    private companion object {
        const val PROVIDER = 1L
    }
}
