package com.streamvault.data.parser

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class M3uLiveChannelClassifierTest {

    private fun genres(
        name: String?,
        groups: List<String> = emptyList(),
        tvgId: String? = null,
        tvgName: String? = null,
        epg: List<String> = emptyList()
    ): List<LiveChannelGenre> =
        M3uLiveChannelClassifier.classify(name, groups, tvgId, tvgName, epg).genres

    @Test
    fun `english channel names map to canonical genres`() {
        assertThat(genres("BBC News")).containsExactly(LiveChannelGenre.NEWS)
        assertThat(genres("Sky Sports")).containsExactly(LiveChannelGenre.SPORT)
        assertThat(genres("beIN SPORTS 1")).containsExactly(LiveChannelGenre.SPORT)
        assertThat(genres("Eurosport 1")).containsExactly(LiveChannelGenre.SPORT)
        assertThat(genres("Cartoon Network")).containsExactly(LiveChannelGenre.KIDS)
        assertThat(genres("Nickelodeon")).containsExactly(LiveChannelGenre.KIDS)
        assertThat(genres("Discovery Channel")).containsExactly(LiveChannelGenre.DOCUMENTARY)
        assertThat(genres("National Geographic")).containsExactly(LiveChannelGenre.DOCUMENTARY)
        assertThat(genres("MTV")).containsExactly(LiveChannelGenre.MUSIC)
        assertThat(genres("MTV Hits")).containsExactly(LiveChannelGenre.MUSIC)
        assertThat(genres("TCM")).containsExactly(LiveChannelGenre.MOVIES)
        assertThat(genres("Film4")).containsExactly(LiveChannelGenre.MOVIES)
        assertThat(genres("Comedy Central")).containsExactly(LiveChannelGenre.ENTERTAINMENT)
        assertThat(genres("Al Jazeera")).containsExactly(LiveChannelGenre.NEWS)
        assertThat(genres("beIN Series 1")).containsExactly(LiveChannelGenre.SERIES)
    }

    @Test
    fun `brand plus modifier resolves to the specific genre only`() {
        assertThat(genres("Al Jazeera Documentary")).containsExactly(LiveChannelGenre.DOCUMENTARY)
        assertThat(genres("Discovery Kids")).containsExactly(LiveChannelGenre.KIDS)
        assertThat(genres("Drama Movies")).containsExactly(LiveChannelGenre.MOVIES)
        assertThat(genres("Anime Series")).containsExactly(LiveChannelGenre.ANIME)
    }

    @Test
    fun `comedy central is entertainment not movies`() {
        val result = M3uLiveChannelClassifier.classify("Comedy Central")
        assertThat(result.genres).containsExactly(LiveChannelGenre.ENTERTAINMENT)
        assertThat(result.genres).doesNotContain(LiveChannelGenre.MOVIES)
    }

    @Test
    fun `multi genre channel has deterministic primary and secondary`() {
        val result = M3uLiveChannelClassifier.classify("Sky Sports News")
        assertThat(result.genres).containsExactly(LiveChannelGenre.SPORT, LiveChannelGenre.NEWS).inOrder()
        assertThat(result.primaryGenre).isEqualTo(LiveChannelGenre.SPORT)
        assertThat(result.secondaryGenres).containsExactly(LiveChannelGenre.NEWS)
    }

    @Test
    fun `french channel names map to genres`() {
        assertThat(genres("France Info")).containsExactly(LiveChannelGenre.NEWS)
        assertThat(genres("BFM TV")).containsExactly(LiveChannelGenre.NEWS)
        assertThat(genres("LCI")).containsExactly(LiveChannelGenre.NEWS)
        assertThat(genres("Canal+ Sport")).containsExactly(LiveChannelGenre.SPORT)
        assertThat(genres("L'Équipe")).containsExactly(LiveChannelGenre.SPORT)
        assertThat(genres("RMC Découverte")).containsExactly(LiveChannelGenre.DOCUMENTARY)
        assertThat(genres("Planète+")).containsExactly(LiveChannelGenre.DOCUMENTARY)
        assertThat(genres("Gulli")).containsExactly(LiveChannelGenre.KIDS)
        assertThat(genres("Cinéma Premier")).containsExactly(LiveChannelGenre.MOVIES)
        assertThat(genres("Comédie+")).containsExactly(LiveChannelGenre.ENTERTAINMENT)
        assertThat(genres("Série Club")).containsExactly(LiveChannelGenre.SERIES)
        assertThat(genres("Musique TV")).containsExactly(LiveChannelGenre.MUSIC)
        assertThat(genres("Cuisine TV")).containsExactly(LiveChannelGenre.LIFESTYLE)
    }

    @Test
    fun `arabic channel names map to genres`() {
        assertThat(genres("الجزيرة")).containsExactly(LiveChannelGenre.NEWS)
        assertThat(genres("قناة الجزيرة الإخبارية")).containsExactly(LiveChannelGenre.NEWS)
        assertThat(genres("الجزيرة الوثائقية")).containsExactly(LiveChannelGenre.DOCUMENTARY)
        assertThat(genres("دبي الرياضية")).containsExactly(LiveChannelGenre.SPORT)
        assertThat(genres("أفلام")).containsExactly(LiveChannelGenre.MOVIES)
        assertThat(genres("أطفال")).containsExactly(LiveChannelGenre.KIDS)
        assertThat(genres("موسيقى")).containsExactly(LiveChannelGenre.MUSIC)
        assertThat(genres("مسلسلات")).containsExactly(LiveChannelGenre.SERIES)
        assertThat(genres("طبخ")).containsExactly(LiveChannelGenre.LIFESTYLE)
    }

    @Test
    fun `spanish channel names map to genres`() {
        assertThat(genres("Noticias 24")).containsExactly(LiveChannelGenre.NEWS)
        assertThat(genres("Deportes")).containsExactly(LiveChannelGenre.SPORT)
        assertThat(genres("Fútbol TV")).containsExactly(LiveChannelGenre.SPORT)
        assertThat(genres("Películas")).containsExactly(LiveChannelGenre.MOVIES)
        assertThat(genres("Niños")).containsExactly(LiveChannelGenre.KIDS)
        assertThat(genres("Documental")).containsExactly(LiveChannelGenre.DOCUMENTARY)
        assertThat(genres("Telenovelas")).containsExactly(LiveChannelGenre.SERIES)
        assertThat(genres("Cocina")).containsExactly(LiveChannelGenre.LIFESTYLE)
    }

    @Test
    fun `ambiguous or brand only channels stay unclassified`() {
        listOf(
            "MBC 1", "MBC 2", "MBC 4", "TF1", "France 2", "Canal+", "BBC One", "ITV",
            "Zee TV", "Brazzers", "Hits", "New TV", "Sportsman Channel"
        ).forEach { name ->
            val result = M3uLiveChannelClassifier.classify(name)
            assertThat(result.isEmpty).isTrue()
            assertThat(result.primaryGenre).isNull()
            assertThat(result.confidence).isEqualTo(0f)
        }
    }

    @Test
    fun `group title tokens are used when channel name is not decisive`() {
        assertThat(
            M3uLiveChannelClassifier.classify("Channel X", groupTitles = listOf("News")).also {
                assertThat(it.source).isEqualTo(LiveChannelClassificationSource.GROUP_TITLE)
            }.genres
        ).containsExactly(LiveChannelGenre.NEWS)
        assertThat(genres("Channel X", groups = listOf("Cinema Live"))).containsExactly(LiveChannelGenre.MOVIES)
        assertThat(genres("Channel X", groups = listOf("Anime"))).containsExactly(LiveChannelGenre.ANIME)
        assertThat(genres("Channel X", groups = listOf("Kids"))).containsExactly(LiveChannelGenre.KIDS)
        assertThat(genres("MBC 1", groups = listOf("English"))).isEmpty()
        assertThat(genres("MBC 1", groups = listOf("Arabe"))).isEmpty()
        assertThat(genres("MBC 1", groups = listOf("France"))).isEmpty()
        assertThat(genres("MBC 1", groups = listOf("Algérie"))).isEmpty()
        assertThat(genres("MBC 1", groups = listOf("Uncategorized"))).isEmpty()
        assertThat(genres("MBC 1", groups = listOf("beIN"))).isEmpty()
    }

    @Test
    fun `channel name takes precedence over group title`() {
        val result = M3uLiveChannelClassifier.classify("BBC News", groupTitles = listOf("English"))
        assertThat(result.source).isEqualTo(LiveChannelClassificationSource.CHANNEL_NAME)
        assertThat(result.genres).containsExactly(LiveChannelGenre.NEWS)
    }

    @Test
    fun `tvg id and name hints split camel case and digits`() {
        val fromId = M3uLiveChannelClassifier.classify("Channel 5", tvgId = "SkySportsF1.uk")
        assertThat(fromId.source).isEqualTo(LiveChannelClassificationSource.TVG_HINT)
        assertThat(fromId.genres).containsExactly(LiveChannelGenre.SPORT)

        val fromName = M3uLiveChannelClassifier.classify("Channel 5", tvgName = "CartoonNetwork")
        assertThat(fromName.genres).containsExactly(LiveChannelGenre.KIDS)

        assertThat(genres("Channel 5", tvgId = "MBC1")).isEmpty()
    }

    @Test
    fun `epg category hints classify channels with no clear name match`() {
        val news = M3uLiveChannelClassifier.classify("MBC 1", epgCategories = listOf("News"))
        assertThat(news.source).isEqualTo(LiveChannelClassificationSource.EPG_CATEGORY)
        assertThat(news.genres).containsExactly(LiveChannelGenre.NEWS)

        assertThat(genres("BBC One", epg = listOf("Sports", "Football"))).containsExactly(LiveChannelGenre.SPORT)
        assertThat(genres("BBC One", epg = listOf("Movie"))).containsExactly(LiveChannelGenre.MOVIES)
        assertThat(genres("BBC One", epg = listOf("Children's"))).containsExactly(LiveChannelGenre.KIDS)
    }

    @Test
    fun `epg hints do not override a decisive channel name`() {
        val result = M3uLiveChannelClassifier.classify("BBC News", epgCategories = listOf("Movies"))
        assertThat(result.source).isEqualTo(LiveChannelClassificationSource.CHANNEL_NAME)
        assertThat(result.genres).containsExactly(LiveChannelGenre.NEWS)
    }

    @Test
    fun `generic group titles are detected`() {
        listOf(
            "", "  ", "Uncategorized", "Live", "Live TV", "HD", "FHD", "4K", "HD Channels",
            "1080p", "General", "TV", "Other", "Divers"
        ).forEach { group ->
            assertThat(M3uLiveChannelClassifier.isGenericGroupTitle(group)).isTrue()
        }
        listOf(
            "News", "Sport", "Entertainment", "Cinema Live", "beIN", "MBC", "Anime", "A",
            "English", "English TV", "Arabe", "France", "Algérie", "Français"
        ).forEach { group ->
            assertThat(M3uLiveChannelClassifier.isGenericGroupTitle(group)).isFalse()
        }
    }

    @Test
    fun `normalization strips punctuation accents and camel boundaries`() {
        assertThat(M3uLiveChannelClassifier.normalize("BBCNews.uk")).isEqualTo("bbc news uk")
        assertThat(M3uLiveChannelClassifier.normalize("Cinéma+")).isEqualTo("cinema")
        assertThat(M3uLiveChannelClassifier.normalize("أطفال")).isEqualTo("اطفال")
    }
}
