package com.streamvault.data.remote.jellyfin

import com.streamvault.domain.provider.ProviderSetupFailure
import com.streamvault.domain.provider.ProviderSetupFailureKind
import com.streamvault.domain.provider.ProviderSetupProgress
import com.streamvault.domain.provider.ProviderSetupStep
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.remote.http.useCancellableResponse
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderAvailabilityStatus
import com.streamvault.domain.model.SidecarSubtitle
import com.streamvault.domain.model.Result
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import java.net.URLEncoder

@Singleton
class JellyfinProvider @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val gson: Gson,
    private val installIds: JellyfinInstallIdProvider
) {
    private companion object {
        private const val TAG = "JellyfinProvider"
        private const val MOVIE_CATEGORY_ID = 1L
        private const val SERIES_CATEGORY_ID = 2L
        private const val REQUEST_TIMEOUT_SECONDS = 60L
        private const val SUBTITLE_LOOKUP_TIMEOUT_SECONDS = 4L
        private const val QUICK_CONNECT_TIMEOUT_MILLIS = 120_000L
        private const val QUICK_CONNECT_POLL_INTERVAL_MILLIS = 2_000L
        private const val QUICK_CONNECT_MAX_FAILED_POLLS = 10
        /** Kept deliberately small: catalog endpoints are explicitly paged. */
        const val PAGE_SIZE = 100
        const val MAX_PAGE_BYTES = 4L * 1024L * 1024L
        const val MAX_EPISODES_PER_SERIES = 10_000
        const val MAX_ITEM_FIELD_CHARS = 65_536
        const val MAX_ITEM_COLLECTION_ENTRIES = 128
    }

    private val itemsResponseType = object : TypeToken<JellyfinItemsResponseDto>() {}.type
    private val seriesResponseType = object : TypeToken<JellyfinSeriesEpisodesResponseDto>() {}.type
    private val authResultType = object : TypeToken<JellyfinAuthenticationResultDto>() {}.type

    suspend fun authenticate(serverUrl: String, username: String, password: String): Result<String> {
        return try {
            val session = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                authenticateSession(serverUrl, username, password)
            }
            Result.success(session.accessToken)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.error("Jellyfin authentication failed: ${e.message}", e)
        }
    }

    suspend fun checkAvailability(
        serverUrl: String,
        username: String,
        accessToken: String
    ): ProviderAvailabilityStatus = try {
        val request = Request.Builder()
            .url(buildUrl(serverUrl, "/Users/Me", emptyMap()))
            .header("Authorization", buildJellyfinAuthorizationHeader(installIds.installId(), serverUrl, username, accessToken))
            .header("Accept", "application/json")
            .get()
            .build()
        okHttpClient.newBuilder()
            .callTimeout(4, TimeUnit.SECONDS)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build()
            .newCall(request)
            .useCancellableResponse { response ->
                when {
                    response.isSuccessful -> ProviderAvailabilityStatus.ONLINE
                    response.code == 401 || response.code == 403 ->
                        ProviderAvailabilityStatus.AUTHENTICATION_REQUIRED
                    response.code == 429 -> ProviderAvailabilityStatus.UNKNOWN
                    else -> ProviderAvailabilityStatus.UNAVAILABLE
                }
            }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        ProviderAvailabilityStatus.UNAVAILABLE
    } catch (_: Exception) {
        ProviderAvailabilityStatus.UNKNOWN
    }

    suspend fun authenticateQuickConnect(
        serverUrl: String,
        onCode: ((String) -> Unit)? = null,
        onProgress: ((ProviderSetupProgress) -> Unit)? = null
    ): Result<JellyfinQuickConnectAuthenticationResult> {
        return try {
            onProgress?.invoke(ProviderSetupProgress.Step(ProviderSetupStep.REQUESTING_QUICK_CONNECT_CODE))
            val initiation = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                initiateQuickConnect(serverUrl)
            }
            val secret = initiation.secret?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Jellyfin Quick Connect did not return a secret")
            val code = initiation.code?.takeIf { it.isNotBlank() } ?: secret
            onCode?.invoke(code)
            onProgress?.invoke(ProviderSetupProgress.Step(ProviderSetupStep.WAITING_FOR_QUICK_CONNECT_APPROVAL))
            val deadline = System.currentTimeMillis() + QUICK_CONNECT_TIMEOUT_MILLIS
            var failedPolls = 0
            while (System.currentTimeMillis() < deadline) {
                // A short network drop must not throw away the code the user is typing.
                val state = try {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        pollQuickConnectState(serverUrl, secret)
                    }.also { failedPolls = 0 }
                } catch (e: IOException) {
                    if (++failedPolls > QUICK_CONNECT_MAX_FAILED_POLLS) throw e
                    null
                }
                if (state?.authenticated == true) {
                    return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        authenticateWithQuickConnect(serverUrl, secret)
                    }
                }
                delay(QUICK_CONNECT_POLL_INTERVAL_MILLIS)
            }
            Result.error("Quick Connect timed out waiting for approval")
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.error("Jellyfin Quick Connect failed: ${e.message}", e)
        }
    }

    suspend fun fetchMoviesPage(provider: Provider, startIndex: Int): Result<JellyfinPage<MovieEntity>> = try {
        val page = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            fetchItemsPage(provider, "/Items", startIndex, mapOf(
                "IncludeItemTypes" to "Movie",
                "Recursive" to "true",
                "EnableImages" to "false",
                "EnableUserData" to "false",
                "Fields" to "Overview,ProviderIds,ProductionYear,PremiereDate,RunTimeTicks,Genres,CommunityRating,ImageTags,BackdropImageTags,MediaSources,DateCreated,Path"
            ))
        }
        Result.success(page.map { item -> buildMovieEntity(item, provider) })
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        Result.error("Failed to load Jellyfin movies: ${e.message}", e)
    }

    suspend fun fetchSeriesPage(provider: Provider, startIndex: Int): Result<JellyfinPage<SeriesEntity>> = try {
        val page = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            fetchItemsPage(provider, "/Items", startIndex, mapOf(
                "IncludeItemTypes" to "Series",
                "Recursive" to "true",
                "EnableImages" to "false",
                "EnableUserData" to "false",
                "Fields" to "Overview,ProviderIds,ProductionYear,PremiereDate,RunTimeTicks,Genres,CommunityRating,ImageTags,BackdropImageTags,DateCreated,DateLastMediaAdded,Path"
            ))
        }
        Result.success(page.map { item -> buildSeriesEntity(item, provider) })
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        Result.error("Failed to load Jellyfin series: ${e.message}", e)
    }

    suspend fun fetchEpisodes(provider: Provider, seriesRemoteId: String, seriesLocalId: Long): Result<List<EpisodeEntity>> = try {
        val episodes = ArrayList<EpisodeEntity>()
        val seenEpisodeIds = HashSet<Long>()
        var startIndex = 0
        var expectedTotal: Int? = null
        do {
            val page = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                fetchSeriesEpisodesPage(provider, seriesRemoteId, startIndex)
            }
            if (page.totalRecordCount > MAX_EPISODES_PER_SERIES) {
                throw JellyfinCatalogLimitException("Jellyfin series exceeds $MAX_EPISODES_PER_SERIES episodes")
            }
            expectedTotal = expectedTotal ?: page.totalRecordCount
            if (page.totalRecordCount != expectedTotal || page.rawCount == 0 && startIndex < expectedTotal) {
                throw JellyfinPaginationException("Jellyfin episode catalog changed or ended early")
            }
            page.items.map { item -> buildEpisodeEntity(item, provider, seriesLocalId) }.forEach { episode ->
                if (!seenEpisodeIds.add(episode.episodeId)) {
                    throw JellyfinPaginationException("Jellyfin episode pagination repeated an item")
                }
                episodes += episode
            }
            if (episodes.size > MAX_EPISODES_PER_SERIES) {
                throw JellyfinCatalogLimitException("Jellyfin series exceeds $MAX_EPISODES_PER_SERIES episodes")
            }
            startIndex = page.nextStartIndex
        } while (startIndex < (expectedTotal ?: 0))
        Result.success(episodes)
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        Result.error("Failed to load Jellyfin episodes: ${e.message}", e)
    }

    private suspend fun authenticateSession(serverUrl: String, username: String, password: String): JellyfinAuthenticatedSession {
        val url = "${serverUrl.trimEnd('/')}/Users/AuthenticateByName"
        val payload = gson.toJson(JellyfinAuthenticateRequestDto(username = username, password = password))
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .header("Authorization", buildJellyfinAuthorizationHeader(installIds.installId(), serverUrl, username))
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        val body = executeRequest(request, "Jellyfin login failed")
        val parsed = gson.fromJson<JellyfinAuthenticationResultDto>(body, authResultType)
        val token = parsed.accessToken?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Jellyfin login did not return an access token")
        val userId = parsed.user?.id?.takeIf { it.isNotBlank() }
            ?: parsed.sessionInfo?.userId?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Jellyfin login did not return a user id")
        return JellyfinAuthenticatedSession(accessToken = token, userId = userId, userName = parsed.user?.name ?: username)
    }

    private suspend fun initiateQuickConnect(serverUrl: String): JellyfinQuickConnectInitiateResponseDto {
        val url = buildUrl(serverUrl, "/QuickConnect/Initiate", emptyMap())
        val request = Request.Builder()
            .url(url)
            .header("Authorization", buildJellyfinAuthorizationHeader(installIds.installId(), serverUrl, "StreamVault"))
            .header("Accept", "application/json")
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()
        return executeJsonRequest(request, object : TypeToken<JellyfinQuickConnectInitiateResponseDto>() {}.type, "Quick Connect initiation failed")
    }

    private suspend fun pollQuickConnectState(serverUrl: String, secret: String): JellyfinQuickConnectStatusResponseDto {
        val url = buildUrl(serverUrl, "/QuickConnect/Connect", mapOf("Secret" to secret))
        val request = Request.Builder()
            .url(url)
            .header("Authorization", buildJellyfinAuthorizationHeader(installIds.installId(), serverUrl, "StreamVault"))
            .header("Accept", "application/json")
            .get()
            .build()
        return executeJsonRequest(request, object : TypeToken<JellyfinQuickConnectStatusResponseDto>() {}.type, "Quick Connect status failed")
    }

    private suspend fun authenticateWithQuickConnect(serverUrl: String, secret: String): Result<JellyfinQuickConnectAuthenticationResult> {
        return try {
            val url = buildUrl(serverUrl, "/Users/AuthenticateWithQuickConnect", emptyMap())
            val request = Request.Builder()
                .url(url)
                .header("Authorization", buildJellyfinAuthorizationHeader(installIds.installId(), serverUrl, "StreamVault"))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .post(gson.toJson(JellyfinQuickConnectAuthenticateRequestDto(secret)).toRequestBody("application/json".toMediaType()))
                .build()
            val body = executeRequest(request, "Quick Connect authentication failed")
            val auth = gson.fromJson<JellyfinAuthenticationResultDto>(body, authResultType)
            val accessToken = auth.accessToken?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Quick Connect did not return an access token")
            val userId = auth.user?.id?.takeIf { it.isNotBlank() }
                ?: auth.sessionInfo?.userId?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Quick Connect did not return a user id")
            Result.success(JellyfinQuickConnectAuthenticationResult(accessToken, userId, auth.user?.name ?: ""))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.error("Quick Connect authentication failed: ${e.message}", e)
        }
    }

    /**
     * The Authorization header for playback and per-item requests of a signed-in account: the
     * per-install DeviceId plus the stored access token. Kept here so callers outside this class
     * cannot build it without the install id.
     */
    internal fun playbackAuthorizationHeader(provider: Provider): String =
        buildJellyfinAuthorizationHeader(installIds.installId(), provider.serverUrl, provider.username, provider.password)

    /**
     * Subtitle files stored next to the video. They are not part of the container, so the player
     * cannot discover them; Jellyfin serves each from its own URL. Fails open: a slow or failing
     * lookup must never delay or block playback.
     */
    suspend fun fetchSidecarSubtitles(provider: Provider, itemId: String): List<SidecarSubtitle> = try {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val request = Request.Builder()
                .url(buildUrl(provider.serverUrl, "/Items", mapOf(
                    "Ids" to itemId,
                    "Fields" to "MediaSources",
                    "EnableImages" to "false",
                    "EnableUserData" to "false"
                )))
                .header("Authorization", playbackAuthorizationHeader(provider))
                .header("Accept", "application/json")
                .get()
                .build()
            okHttpClient.newBuilder().callTimeout(SUBTITLE_LOOKUP_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
                .newCall(request)
                .useCancellableResponse { response ->
                    if (!response.isSuccessful) {
                        android.util.Log.w(TAG, "Sidecar subtitle lookup failed with HTTP ${response.code}")
                        return@useCancellableResponse emptyList()
                    }
                    val body = response.body ?: return@useCancellableResponse emptyList()
                    val reader = InputStreamReader(
                        BoundedInputStream(body.byteStream(), MAX_PAGE_BYTES),
                        body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                    )
                    val lookup = reader.use { gson.fromJson(it, JellyfinSubtitleLookupDto::class.java) }
                    val source = lookup?.items?.firstOrNull()?.mediaSources?.firstOrNull()
                        ?: return@useCancellableResponse emptyList()
                    source.mediaStreams.orEmpty().mapNotNull {
                        it.toSidecarSubtitle(provider.serverUrl, itemId, source.id ?: itemId)
                    }
                }
        }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        android.util.Log.w(TAG, "Sidecar subtitle lookup failed: ${e::class.java.simpleName}")
        emptyList()
    }

    private fun JellyfinMediaStreamDto.toSidecarSubtitle(baseUrl: String, itemId: String, sourceId: String): SidecarSubtitle? {
        if (type != "Subtitle" || isExternal != true || index == null) return null
        val (format, mimeType) = when (codec?.lowercase()) {
            "srt", "subrip" -> "srt" to "application/x-subrip"
            "vtt", "webvtt" -> "vtt" to "text/vtt"
            "ass", "ssa" -> "ass" to "text/x-ssa"
            else -> return null
        }
        return SidecarSubtitle(
            url = "${baseUrl.trimEnd('/')}/Videos/$itemId/$sourceId/Subtitles/$index/Stream.$format",
            mimeType = mimeType,
            language = language?.takeIf { it.isNotBlank() && it != "und" },
            label = title?.takeIf { it.isNotBlank() }
        )
    }

    private suspend fun fetchItemsPage(provider: Provider, path: String, startIndex: Int, query: Map<String, String>): JellyfinPage<JellyfinItemDto> {
        val url = buildUrl(provider.serverUrl, path, query + mapOf("StartIndex" to startIndex.toString(), "Limit" to PAGE_SIZE.toString()))
        val request = Request.Builder()
            .url(url)
            .header("Authorization", buildJellyfinAuthorizationHeader(installIds.installId(), provider.serverUrl, provider.username, provider.password))
            .header("Accept", "application/json")
            .get()
            .build()
        return executeItemsPage(request, "Jellyfin request failed", startIndex)
    }

    private suspend fun fetchSeriesEpisodesPage(provider: Provider, seriesRemoteId: String, startIndex: Int): JellyfinPage<JellyfinItemDto> {
        try {
            val url = buildUrl(provider.serverUrl, "/Shows/$seriesRemoteId/Episodes", mapOf(
                "Fields" to "Overview,ProviderIds,PremiereDate,RunTimeTicks,Genres,CommunityRating,ImageTags,MediaSources,ParentIndexNumber,IndexNumber",
                "EnableImages" to "false",
                "EnableUserData" to "false",
                "StartIndex" to startIndex.toString(),
                "Limit" to PAGE_SIZE.toString()
            ))
            val request = Request.Builder()
                .url(url)
                .header("Authorization", buildJellyfinAuthorizationHeader(installIds.installId(), provider.serverUrl, provider.username, provider.password))
                .header("Accept", "application/json")
                .get()
                .build()
            return executeItemsPage(request, "Jellyfin episodes request failed", startIndex)
        } catch (e: Exception) {
            android.util.Log.e("JellyfinEps", "fetchSeriesEpisodes error for seriesRemoteId=$seriesRemoteId url=${provider.serverUrl}: ${e::class.java.simpleName} msg='${e.message}'", e)
            throw e
        }
    }

    private fun buildMovieEntity(item: JellyfinItemDto, provider: Provider): MovieEntity {
        val remoteId = item.id.orEmpty()
        return MovieEntity(
            streamId = stableRemoteId(remoteId),
            name = item.name.orEmpty(),
            posterUrl = buildImageUrl(provider.serverUrl, provider.id, remoteId, "Primary", item.imageTags?.get("Primary")),
            backdropUrl = item.backdropImageTags?.firstOrNull()?.let { tag ->
                buildImageUrl(provider.serverUrl, provider.id, remoteId, "Backdrop", tag, imageIndex = 0)
            },
            categoryId = MOVIE_CATEGORY_ID,
            categoryName = "Movies",
            streamUrl = buildStreamUrl(provider.serverUrl, remoteId, item.primaryMediaSource?.id),
            containerExtension = item.primaryMediaSource?.container?.takeIf { it.isNotBlank() },
            plot = item.overview,
            genre = item.genres?.joinToString(", "),
            releaseDate = item.premiereDate?.take(10),
            duration = item.runTimeTicks?.let(::ticksToDurationString),
            durationSeconds = item.runTimeTicks?.let(::ticksToSeconds)?.toInt() ?: 0,
            rating = item.communityRating?.toFloat() ?: 0f,
            year = item.productionYear?.toString(),
            tmdbId = item.providerIds?.get("Tmdb")?.toLongOrNull(),
            providerId = provider.id,
            isAdult = false,
            addedAt = item.dateCreated?.let(::parseJellyfinDateMillis) ?: System.currentTimeMillis()
        )
    }

    private fun buildSeriesEntity(item: JellyfinItemDto, provider: Provider): SeriesEntity {
        val remoteId = item.id.orEmpty()
        return SeriesEntity(
            seriesId = stableRemoteId(remoteId),
            providerSeriesId = remoteId,
            name = item.name.orEmpty(),
            posterUrl = buildImageUrl(provider.serverUrl, provider.id, remoteId, "Primary", item.imageTags?.get("Primary")),
            backdropUrl = item.backdropImageTags?.firstOrNull()?.let { tag ->
                buildImageUrl(provider.serverUrl, provider.id, remoteId, "Backdrop", tag, imageIndex = 0)
            },
            categoryId = SERIES_CATEGORY_ID,
            categoryName = "Series",
            plot = item.overview,
            genre = item.genres?.joinToString(", "),
            releaseDate = item.premiereDate?.take(10),
            rating = item.communityRating?.toFloat() ?: 0f,
            tmdbId = item.providerIds?.get("Tmdb")?.toLongOrNull(),
            episodeRunTime = item.runTimeTicks?.let(::ticksToDurationString),
            lastModified = (item.dateLastMediaAdded?.let(::parseJellyfinDateMillis)
                ?: item.dateCreated?.let(::parseJellyfinDateMillis)
                ?: System.currentTimeMillis()).coerceAtLeast(0L),
            providerId = provider.id,
            isAdult = false
        )
    }

    private fun buildEpisodeEntity(item: JellyfinItemDto, provider: Provider, seriesLocalId: Long): EpisodeEntity {
        val remoteId = item.id.orEmpty()
        return EpisodeEntity(
            episodeId = stableRemoteId(remoteId),
            title = item.name.orEmpty(),
            episodeNumber = item.indexNumber ?: 0,
            seasonNumber = item.parentIndexNumber ?: 0,
            streamUrl = buildStreamUrl(provider.serverUrl, remoteId, item.primaryMediaSource?.id),
            containerExtension = item.primaryMediaSource?.container?.takeIf { it.isNotBlank() },
            coverUrl = buildImageUrl(provider.serverUrl, provider.id, remoteId, "Primary", item.imageTags?.get("Primary")),
            plot = item.overview,
            duration = item.runTimeTicks?.let(::ticksToDurationString),
            durationSeconds = item.runTimeTicks?.let(::ticksToSeconds)?.toInt() ?: 0,
            rating = item.communityRating?.toFloat() ?: 0f,
            releaseDate = item.premiereDate?.take(10),
            seriesId = seriesLocalId,
            providerId = provider.id,
            isAdult = false
        )
    }

    private suspend fun <T> executeJsonRequest(request: Request, responseType: java.lang.reflect.Type, errorPrefix: String): T {
        val body = executeRequest(request, errorPrefix)
        @Suppress("UNCHECKED_CAST")
        return gson.fromJson<T>(body, responseType)
    }

    private suspend fun executeRequest(request: Request, errorPrefix: String): String {
        okHttpClient.newBuilder()
            .callTimeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
            .newCall(request)
            .useCancellableResponse { response ->
                if (!response.isSuccessful) {
                    throw JellyfinHttpException("$errorPrefix with HTTP ${response.code}", response.code)
                }
                return response.body?.string().orEmpty()
            }
    }

    /** Decodes the response envelope incrementally; neither a String nor a whole JSON tree is retained. */
    private suspend fun executeItemsPage(request: Request, errorPrefix: String, startIndex: Int): JellyfinPage<JellyfinItemDto> {
        okHttpClient.newBuilder().callTimeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS).build().newCall(request).useCancellableResponse { response ->
            if (!response.isSuccessful) throw JellyfinHttpException("$errorPrefix with HTTP ${response.code}", response.code)
            val body = response.body ?: throw IllegalStateException("$errorPrefix with an empty body")
            if (body.contentLength() > MAX_PAGE_BYTES) throw JellyfinResponseTooLargeException(body.contentLength(), MAX_PAGE_BYTES)
            val reader = com.google.gson.stream.JsonReader(InputStreamReader(BoundedInputStream(body.byteStream(), MAX_PAGE_BYTES), body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8))
            var total: Int? = null
            var returnedStartIndex: Int? = null
            val items = ArrayList<JellyfinItemDto>(PAGE_SIZE)
            // Rows the server returned, including id-less ones that are dropped from [items].
            // The paging cursor must follow the server's row count, not the accepted count.
            var rawRows = 0
            reader.use {
                it.beginObject()
                while (it.hasNext()) when (it.nextName()) {
                    "TotalRecordCount" -> total = it.nextInt()
                    "StartIndex" -> returnedStartIndex = it.nextInt()
                    "Items" -> { it.beginArray(); while (it.hasNext()) { if (rawRows >= PAGE_SIZE) throw JellyfinPaginationException("Jellyfin ignored requested page limit $PAGE_SIZE"); rawRows++; gson.fromJson<JellyfinItemDto>(it, JellyfinItemDto::class.java)?.also(::validateCatalogItem)?.takeIf { dto -> !dto.id.isNullOrBlank() }?.let(items::add) }; it.endArray() }
                    else -> it.skipValue()
                }
                it.endObject()
            }
            val count = total ?: throw JellyfinPaginationException("Jellyfin response omitted TotalRecordCount")
            if (
                count < 0 ||
                startIndex > count ||
                returnedStartIndex?.let { it != startIndex } == true ||
                rawRows > count - startIndex ||
                rawRows == 0 && startIndex < count
            ) throw JellyfinPaginationException("Invalid Jellyfin pagination response")
            return JellyfinPage(startIndex, count, items, rawRows)
        }
    }

    private fun validateCatalogItem(item: JellyfinItemDto) {
        val scalarFields = listOf(
            item.id,
            item.name,
            item.overview,
            item.premiereDate,
            item.dateCreated,
            item.dateLastMediaAdded,
            item.primaryMediaSource?.id,
            item.primaryMediaSource?.container
        )
        if (scalarFields.any { it != null && it.length > MAX_ITEM_FIELD_CHARS }) {
            throw JellyfinItemLimitException("Jellyfin item field exceeded $MAX_ITEM_FIELD_CHARS characters")
        }
        val collections = listOf(
            item.providerIds.orEmpty().entries.map { it.key to it.value },
            item.genres.orEmpty(),
            item.imageTags.orEmpty().entries.map { it.key to it.value },
            item.backdropImageTags.orEmpty(),
            item.mediaSources.orEmpty()
        )
        if (collections.any { it.size > MAX_ITEM_COLLECTION_ENTRIES }) {
            throw JellyfinItemLimitException("Jellyfin item collection exceeded $MAX_ITEM_COLLECTION_ENTRIES entries")
        }
        val collectionStrings = buildList {
            item.providerIds.orEmpty().forEach { (key, value) -> add(key); add(value) }
            addAll(item.genres.orEmpty())
            item.imageTags.orEmpty().forEach { (key, value) -> add(key); add(value) }
            addAll(item.backdropImageTags.orEmpty())
            item.mediaSources.orEmpty().forEach { source -> add(source.id); add(source.container) }
        }
        if (collectionStrings.any { it != null && it.length > MAX_ITEM_FIELD_CHARS }) {
            throw JellyfinItemLimitException("Jellyfin item field exceeded $MAX_ITEM_FIELD_CHARS characters")
        }
    }

    private fun buildUrl(baseUrl: String, path: String, query: Map<String, String>): String {
        val normalized = baseUrl.trimEnd('/')
        val qs = query.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
        return "$normalized$path${if (qs.isNotBlank()) "?$qs" else ""}"
    }

    /**
     * `static=true` asks Jellyfin to serve the original file (direct play) instead of starting a
     * transcode with default settings; `MediaSourceId` picks the version when an item has several.
     */
    private fun buildStreamUrl(baseUrl: String, itemId: String, mediaSourceId: String?): String =
        buildUrl(
            baseUrl,
            "/Videos/$itemId/stream",
            buildMap {
                put("static", "true")
                mediaSourceId?.takeIf { it.isNotBlank() }?.let { put("MediaSourceId", it) }
            }
        )

    private fun buildImageUrl(baseUrl: String, providerId: Long, itemId: String, imageType: String, tag: String?, imageIndex: Int? = null): String {
        val qs = buildList {
            tag?.takeIf { it.isNotBlank() }?.let { add("tag=${enc(it)}") }
        }.joinToString("&")
        val path = if (imageIndex != null) "/Items/$itemId/Images/$imageType/$imageIndex" else "/Items/$itemId/Images/$imageType"
        val providerQuery = "streamvault_provider_id=$providerId"
        return "${baseUrl.trimEnd('/')}$path?${listOf(qs, providerQuery).filter { it.isNotBlank() }.joinToString("&")}"
    }

    private fun stableRemoteId(value: String): Long {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        var result = 0L
        for (i in 0 until 8) result = (result shl 8) or (digest[i].toLong() and 0xff)
        return result and Long.MAX_VALUE
    }

    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
    private fun ticksToSeconds(ticks: Long): Long = ticks / 10_000_000L
    private fun ticksToDurationString(ticks: Long): String {
        val total = ticksToSeconds(ticks)
        val h = total / 3600; val m = (total % 3600) / 60; val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }
    private fun parseJellyfinDateMillis(value: String): Long? = parseJellyfinDateMillisOrNull(value)
}

private data class JellyfinAuthenticateRequestDto(
    @SerializedName("Username") val username: String,
    @SerializedName("Pw") val password: String
)

private data class JellyfinAuthenticationResultDto(
    @SerializedName("AccessToken") val accessToken: String? = null,
    @SerializedName("User") val user: JellyfinAuthenticatedUserDto? = null,
    @SerializedName("SessionInfo") val sessionInfo: JellyfinSessionInfoDto? = null
)

private data class JellyfinItemsResponseDto(
    @SerializedName("Items") val items: List<JellyfinItemDto>? = emptyList()
)

data class JellyfinPage<T>(
    val startIndex: Int,
    val totalRecordCount: Int,
    val items: List<T>,
    /** Rows the server returned for this page; may exceed [items] when id-less rows were dropped. */
    val rawCount: Int = items.size
) {
    val nextStartIndex: Int get() = startIndex + rawCount
    fun <R> map(transform: (T) -> R): JellyfinPage<R> =
        JellyfinPage(startIndex, totalRecordCount, items.map(transform), rawCount)
}

/** A non-success Jellyfin response. Typed so setup can tell bad credentials from a busy or failing server. */
class JellyfinHttpException(message: String, override val statusCode: Int) :
    IllegalStateException(message), ProviderSetupFailure {
    override val kind: ProviderSetupFailureKind
        get() = if (statusCode == 401) ProviderSetupFailureKind.AUTHENTICATION else ProviderSetupFailureKind.REQUEST
}

class JellyfinResponseTooLargeException(val observedBytes: Long, val maxAllowedBytes: Long) : IOException("Jellyfin response exceeded safe page budget ($observedBytes B > $maxAllowedBytes B)")
class JellyfinPaginationException(message: String) : IOException(message)
class JellyfinCatalogLimitException(message: String) : IOException(message)
class JellyfinItemLimitException(message: String) : IOException(message)

private class BoundedInputStream(delegate: InputStream, private val limit: Long) : FilterInputStream(delegate) {
    private var count = 0L
    override fun read(): Int = super.read().also { if (it >= 0) record(1) }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = super.read(buffer, offset, length).also { if (it > 0) record(it.toLong()) }
    private fun record(read: Long) { count += read; if (count > limit) throw JellyfinResponseTooLargeException(count, limit) }
}

private data class JellyfinSeriesEpisodesResponseDto(
    @SerializedName("Items") val items: List<JellyfinItemDto>? = emptyList()
)

private data class JellyfinItemDto(
    @SerializedName("Id") val id: String? = null,
    @SerializedName("Name") val name: String? = null,
    @SerializedName("Overview") val overview: String? = null,
    @SerializedName("PremiereDate") val premiereDate: String? = null,
    @SerializedName("ProductionYear") val productionYear: Int? = null,
    @SerializedName("RunTimeTicks") val runTimeTicks: Long? = null,
    @SerializedName("CommunityRating") val communityRating: Double? = null,
    @SerializedName("ProviderIds") val providerIds: Map<String, String>? = null,
    @SerializedName("Genres") val genres: List<String>? = null,
    @SerializedName("DateCreated") val dateCreated: String? = null,
    @SerializedName("DateLastMediaAdded") val dateLastMediaAdded: String? = null,
    @SerializedName("ImageTags") val imageTags: Map<String, String>? = null,
    @SerializedName("BackdropImageTags") val backdropImageTags: List<String>? = null,
    @SerializedName("ParentIndexNumber") val parentIndexNumber: Int? = null,
    @SerializedName("IndexNumber") val indexNumber: Int? = null,
    @SerializedName("MediaSources") val mediaSources: List<JellyfinMediaSourceDto>? = null
) {
    val primaryMediaSource: JellyfinMediaSourceDto? get() = mediaSources?.firstOrNull()
}

private data class JellyfinMediaSourceDto(
    @SerializedName("Id") val id: String? = null,
    @SerializedName("Container") val container: String? = null
)

// Separate from the catalog DTOs so a sync of thousands of items never parses stream lists.
private data class JellyfinSubtitleLookupDto(
    @SerializedName("Items") val items: List<JellyfinSubtitleLookupItemDto>? = null
)

private data class JellyfinSubtitleLookupItemDto(
    @SerializedName("MediaSources") val mediaSources: List<JellyfinSubtitleLookupSourceDto>? = null
)

private data class JellyfinSubtitleLookupSourceDto(
    @SerializedName("Id") val id: String? = null,
    @SerializedName("MediaStreams") val mediaStreams: List<JellyfinMediaStreamDto>? = null
)

private data class JellyfinMediaStreamDto(
    @SerializedName("Type") val type: String? = null,
    @SerializedName("Index") val index: Int? = null,
    @SerializedName("IsExternal") val isExternal: Boolean? = null,
    @SerializedName("Codec") val codec: String? = null,
    @SerializedName("Language") val language: String? = null,
    @SerializedName("Title") val title: String? = null
)

private data class JellyfinAuthenticatedSession(val accessToken: String, val userId: String, val userName: String)
private data class JellyfinAuthenticatedUserDto(@SerializedName("Id") val id: String? = null, @SerializedName("Name") val name: String? = null)
private data class JellyfinSessionInfoDto(@SerializedName("UserId") val userId: String? = null)

private data class JellyfinQuickConnectInitiateResponseDto(
    @SerializedName("Code") val code: String? = null,
    @SerializedName("Secret") val secret: String? = null
)

private data class JellyfinQuickConnectStatusResponseDto(@SerializedName("Authenticated") val authenticated: Boolean = false)

private data class JellyfinQuickConnectAuthenticateRequestDto(@SerializedName("Secret") val secret: String)

data class JellyfinQuickConnectAuthenticationResult(val accessToken: String, val userId: String, val userName: String)

/** Parses an ISO-8601 instant, with or without a `Z`; returns null when unparsable so callers can fall back. */
internal fun parseJellyfinDateMillisOrNull(value: String): Long? {
    val text = value.trim()
    if (text.isEmpty()) return null
    runCatching { return java.time.Instant.parse(text).toEpochMilli() }
    runCatching { return java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli() }
    runCatching {
        return java.time.LocalDateTime.parse(text).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
    }
    return null
}
