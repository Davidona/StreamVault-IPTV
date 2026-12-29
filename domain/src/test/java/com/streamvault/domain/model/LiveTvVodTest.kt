package com.streamvault.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LiveTvVodTest {

    private fun program(
        title: String,
        category: String? = null,
        description: String = "",
        genre: String? = null,
        imageUrl: String? = null,
        startTime: Long = 1_000L,
        endTime: Long = 7_000L,
    ) = Program(
        channelId = "xmltv-1",
        title = title,
        description = description,
        category = category,
        genre = genre,
        imageUrl = imageUrl,
        startTime = startTime,
        endTime = endTime,
    )

    private fun channel(
        id: Long,
        name: String,
        number: Int = 0,
        logoUrl: String? = null,
        isAdult: Boolean = false,
        isUserProtected: Boolean = false,
        streamUrl: String = "https://stream.example/$id",
        categoryId: Long? = null,
        variants: List<LiveChannelVariant> = emptyList(),
    ) = Channel(
        id = id,
        name = name,
        logoUrl = logoUrl,
        number = number,
        isAdult = isAdult,
        isUserProtected = isUserProtected,
        streamUrl = streamUrl,
        categoryId = categoryId,
        variants = variants,
    )

    private fun variant(
        rawChannelId: Long,
        categoryId: Long? = null,
        isAdult: Boolean = false,
        isUserProtected: Boolean = false,
    ) = LiveChannelVariant(
        rawChannelId = rawChannelId,
        logicalGroupId = "group-$rawChannelId",
        providerId = 1L,
        originalName = "Variant",
        canonicalName = "Variant",
        streamUrl = "https://stream.example/$rawChannelId",
        categoryId = categoryId,
        isAdult = isAdult,
        isUserProtected = isUserProtected,
    )

    @Test
    fun `movie categories are recognized case-insensitively and across languages`() {
        val titles = listOf("Movie", "FILM", "Cinéma", "Película", "Cine", "فيلم", "Фильм")
        titles.forEach { category ->
            val result = LiveTvVodClassifier.classify(program("Some Title", category = category))
            assertThat(result?.kind).isEqualTo(LiveTvVodKind.MOVIE)
        }
    }

    @Test
    fun `series categories are recognized in several languages`() {
        listOf("Series", "Série", "TV Show", "Shows", "مسلسل", "Сериал").forEach { category ->
            val result = LiveTvVodClassifier.classify(program("Some Show", category = category))
            assertThat(result?.kind).isEqualTo(LiveTvVodKind.SERIES_EPISODE)
        }
    }

    @Test
    fun `non-movie and non-series categories are ignored without a marker or catalogue match`() {
        listOf(null, "", "News", "Documentary", "Sports", "Drama").forEach { category ->
            assertThat(LiveTvVodClassifier.classify(program("Evening Report", category = category))).isNull()
        }
    }

    @Test
    fun `episode marker in title is parsed and removed from the display title`() {
        val catalog = LiveTvVodCatalog.of(series = listOf(Series(id = 3L, name = "Friends")))
        val result = LiveTvVodClassifier.classify(
            program("Friends - S01E02", category = "Drama"),
            catalog,
        )
        assertThat(result).isNotNull()
        assertThat(result!!.kind).isEqualTo(LiveTvVodKind.SERIES_EPISODE)
        assertThat(result.title).isEqualTo("Friends")
        assertThat(result.seasonNumber).isEqualTo(1)
        assertThat(result.episodeNumber).isEqualTo(2)
        assertThat(result.matchedSeriesId).isEqualTo(3L)
        assertThat(result.key).isEqualTo("series:friends:s1:e2")
    }

    @Test
    fun `slash episode marker in description is parsed for series categories`() {
        val result = LiveTvVodClassifier.classify(
            program(
                title = "City Living",
                category = "Shows",
                description = "'S2/E95'. City Living is a live magazine-style show.",
            )
        )
        assertThat(result).isNotNull()
        assertThat(result!!.seasonNumber).isEqualTo(2)
        assertThat(result.episodeNumber).isEqualTo(95)
        assertThat(result.title).isEqualTo("City Living")
        assertThat(result.key).isEqualTo("series:city living:s2:e95")
    }

    @Test
    fun `xml style episode marker and 1x02 marker are supported`() {
        val seasonEpisode = LiveTvVodClassifier.classify(
            program("Some Show Season 2 Episode 5", category = "Series")
        )
        assertThat(seasonEpisode?.seasonNumber).isEqualTo(2)
        assertThat(seasonEpisode?.episodeNumber).isEqualTo(5)

        val nxm = LiveTvVodClassifier.classify(program("Some Show 1x07", category = "Drama"))
        assertThat(nxm?.seasonNumber).isEqualTo(1)
        assertThat(nxm?.episodeNumber).isEqualTo(7)
        assertThat(nxm?.title).isEqualTo("Some Show")
    }

    @Test
    fun `movie title matching adds catalogue metadata and parental flags`() {
        val movie = Movie(
            id = 7L,
            name = "Judy",
            posterUrl = "https://img.example/judy.jpg",
            isAdult = true,
        )
        val result = LiveTvVodClassifier.classify(
            program("Judy (2019)", category = "Movie", imageUrl = "https://img.example/epg.jpg"),
            LiveTvVodCatalog.of(movies = listOf(movie)),
        )
        assertThat(result).isNotNull()
        assertThat(result!!.kind).isEqualTo(LiveTvVodKind.MOVIE)
        assertThat(result.title).isEqualTo("Judy")
        assertThat(result.key).isEqualTo("movie:judy")
        assertThat(result.matchedMovieId).isEqualTo(7L)
        assertThat(result.posterUrl).isEqualTo("https://img.example/judy.jpg")
        assertThat(result.isAdult).isTrue()
    }

    @Test
    fun `title matching works without an XMLTV category`() {
        val movie = Movie(id = 11L, name = "Ben-Hur")
        val result = LiveTvVodClassifier.classify(
            program("Ben Hur", category = "Drama"),
            LiveTvVodCatalog.of(movies = listOf(movie)),
        )
        assertThat(result?.kind).isEqualTo(LiveTvVodKind.MOVIE)
        assertThat(result?.matchedMovieId).isEqualTo(11L)
        assertThat(result?.key).isEqualTo("movie:ben hur")

        val series = Series(id = 22L, name = "Alerte à Malibu")
        val seriesResult = LiveTvVodClassifier.classify(
            program("Alerte à Malibu: La vie est un cadeau", category = "Series"),
            LiveTvVodCatalog.of(series = listOf(series)),
        )
        assertThat(seriesResult?.kind).isEqualTo(LiveTvVodKind.SERIES_EPISODE)
        assertThat(seriesResult?.matchedSeriesId).isEqualTo(22L)
        assertThat(seriesResult?.title).isEqualTo("Alerte à Malibu: La vie est un cadeau")
        assertThat(seriesResult?.key).isEqualTo("series:alerte a malibu")
    }

    @Test
    fun `progress and remaining minutes handle boundaries and invalid timestamps`() {
        assertThat(liveTvVodProgress(now = 500L, startTime = 1_000L, endTime = 2_000L)).isEqualTo(0f)
        assertThat(liveTvVodProgress(now = 1_500L, startTime = 1_000L, endTime = 2_000L))
            .isWithin(0.0001f).of(0.5f)
        assertThat(liveTvVodProgress(now = 3_000L, startTime = 1_000L, endTime = 2_000L)).isEqualTo(1f)
        assertThat(liveTvVodProgress(now = 1_000L, startTime = 1_000L, endTime = 1_000L)).isEqualTo(0f)

        val minute = 60_000L
        assertThat(liveTvVodMinutesRemaining(now = 0L, endTime = 30_000L)).isEqualTo(1)
        assertThat(liveTvVodMinutesRemaining(now = 0L, endTime = 60_000L)).isEqualTo(1)
        assertThat(liveTvVodMinutesRemaining(now = 0L, endTime = 90 * minute)).isEqualTo(90)
        assertThat(liveTvVodMinutesRemaining(now = 100L, endTime = 100L)).isNull()
        assertThat(liveTvVodMinutesRemaining(now = 200L, endTime = 100L)).isNull()
    }

    @Test
    fun `same movie airing on multiple channels is grouped with channel choices`() {
        val classification = LiveTvVodClassification(
            kind = LiveTvVodKind.MOVIE,
            key = "movie:judy",
            title = "Judy",
            posterUrl = "https://img.example/judy.jpg",
        )
        val channelTwo = channel(id = 20L, name = "Zed Cinema", number = 8)
        val channelOne = channel(id = 10L, name = "Alpha Movies", number = 2, logoUrl = "https://img.example/alpha.png")
        val candidates = listOf(
            LiveTvVodCandidate(
                classification,
                channelTwo,
                program("Judy", "Movie", startTime = 1_000L, endTime = 9_000L),
            ),
            LiveTvVodCandidate(
                classification,
                channelOne,
                program("Judy", "Movie", startTime = 1_500L, endTime = 8_500L),
            ),
        )

        val aggregated = LiveTvVodAggregator.aggregate(candidates, LiveTvVodKind.MOVIE)

        assertThat(aggregated).hasSize(1)
        val airing = aggregated.single()
        assertThat(airing.key).isEqualTo("movie:judy")
        assertThat(airing.showings).hasSize(2)
        assertThat(airing.primaryShowing.channel.id).isEqualTo(10L)
        assertThat(airing.extraChannelCount).isEqualTo(1)
        assertThat(airing.posterUrl).isEqualTo("https://img.example/judy.jpg")
        assertThat(airing.primaryShowing.startTime).isEqualTo(1_500L)
        assertThat(airing.primaryShowing.endTime).isEqualTo(8_500L)
    }

    @Test
    fun `different episodes of the same series are not deduplicated together`() {
        val catalog = LiveTvVodCatalog.of(series = listOf(Series(id = 1L, name = "Friends")))
        val first = LiveTvVodClassifier.classify(program("Friends S01E01", category = "Series"), catalog)!!
        val second = LiveTvVodClassifier.classify(program("Friends S01E02", category = "Series"), catalog)!!
        assertThat(first.key).isNotEqualTo(second.key)

        val aggregated = LiveTvVodAggregator.aggregate(
            listOf(
                LiveTvVodCandidate(first, channel(1L, "Channel A"), program("Friends S01E01")),
                LiveTvVodCandidate(second, channel(2L, "Channel B"), program("Friends S01E02")),
            ),
            LiveTvVodKind.SERIES_EPISODE,
        )
        assertThat(aggregated).hasSize(2)
    }

    @Test
    fun `aggregator filters by requested section kind`() {
        val movie = LiveTvVodClassifier.classify(program("Judy", category = "Movie"))!!
        val series = LiveTvVodClassifier.classify(program("Friends S01E02", category = "Series"))!!
        val candidates = listOf(
            LiveTvVodCandidate(movie, channel(1L, "Movie Channel"), program("Judy")),
            LiveTvVodCandidate(series, channel(2L, "Series Channel"), program("Friends S01E02")),
        )

        assertThat(LiveTvVodAggregator.aggregate(candidates, LiveTvVodKind.MOVIE).map { it.kind })
            .containsExactly(LiveTvVodKind.MOVIE)
        assertThat(LiveTvVodAggregator.aggregate(candidates, LiveTvVodKind.SERIES_EPISODE).map { it.kind })
            .containsExactly(LiveTvVodKind.SERIES_EPISODE)
    }

    @Test
    fun `airing progress and remaining time use the primary showing`() {
        val airing = LiveTvVodAiring(
            kind = LiveTvVodKind.MOVIE,
            key = "movie:judy",
            title = "Judy",
            showings = listOf(
                LiveTvVodShowing(
                    channel = channel(1L, "Channel"),
                    program = program("Judy", "Movie", startTime = 1_000L, endTime = 2_000L),
                    startTime = 1_000L,
                    endTime = 2_000L,
                )
            ),
        )
        assertThat(airing.isLiveAt(999L)).isFalse()
        assertThat(airing.isLiveAt(1_000L)).isTrue()
        assertThat(airing.isLiveAt(2_000L)).isFalse()
        assertThat(airing.progressAt(1_500L)).isWithin(0.0001f).of(0.5f)
        assertThat(airing.minutesRemainingAt(1_500L)).isEqualTo(1)
        assertThat(airing.minutesRemainingAt(2_000L)).isNull()
    }

    @Test
    fun `unmarked non-series titles only match a series title exactly`() {
        val catalog = LiveTvVodCatalog.of(series = listOf(Series(id = 4L, name = "Friends")))
        assertThat(LiveTvVodClassifier.classify(program("Friends of the Zoo"), catalog)).isNull()
        assertThat(LiveTvVodClassifier.classify(program("Friends"), catalog)?.kind)
            .isEqualTo(LiveTvVodKind.SERIES_EPISODE)
    }

    @Test
    fun `eligibility hides hidden categories, blank streams and protected channels with parental control`() {
        val hiddenCategoryId = 40L
        val adultCategoryId = 50L
        val categories = listOf(
            Category(id = adultCategoryId, name = "Adult", type = ContentType.LIVE, isAdult = true),
        )
        val channels = listOf(
            channel(1L, "Visible", categoryId = 10L),
            channel(2L, "Hidden primary", categoryId = hiddenCategoryId),
            channel(3L, "Hidden variant", categoryId = 10L, variants = listOf(variant(103L, categoryId = hiddenCategoryId))),
            channel(4L, "No stream", streamUrl = "  "),
            channel(5L, "Adult channel", isAdult = true),
            channel(6L, "Protected channel", isUserProtected = true),
            channel(7L, "Protected category", categoryId = adultCategoryId),
            channel(8L, "Adult variant", variants = listOf(variant(108L, isAdult = true))),
        )

        val unrestricted = LiveTvVodEligibility.eligibleChannels(
            channels = channels,
            categories = categories,
            hiddenLiveCategoryIds = setOf(hiddenCategoryId),
            parentalControlLevel = 0,
        )
        assertThat(unrestricted.map { it.id }).containsExactly(1L, 5L, 6L, 7L, 8L)

        val parental = LiveTvVodEligibility.eligibleChannels(
            channels = channels,
            categories = categories,
            hiddenLiveCategoryIds = setOf(hiddenCategoryId),
            parentalControlLevel = 1,
        )
        assertThat(parental.map { it.id }).containsExactly(1L)
    }

    @Test
    fun `aggregated airing is adult when any channel variant is adult`() {
        val classification = LiveTvVodClassification(
            kind = LiveTvVodKind.MOVIE,
            key = "movie:judy",
            title = "Judy",
        )
        val adultVariantChannel = channel(
            id = 2L,
            name = "Variant Channel",
            variants = listOf(variant(202L, isAdult = true)),
        )
        val airing = LiveTvVodAggregator.aggregate(
            listOf(
                LiveTvVodCandidate(
                    classification,
                    channel(id = 1L, name = "Clean Channel"),
                    program("Judy", "Movie"),
                ),
                LiveTvVodCandidate(
                    classification,
                    adultVariantChannel,
                    program("Judy", "Movie"),
                ),
            ),
            LiveTvVodKind.MOVIE,
        ).single()
        assertThat(airing.isAdult).isTrue()
    }
}
