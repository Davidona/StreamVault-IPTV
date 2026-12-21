package com.streamvault.domain.provider

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Result

/** Playback resolution surface consumed by the player feature. */
interface PlayerPlaybackResolver {
    fun isInternalStreamUrl(url: String?): Boolean

    suspend fun resolveAndCommitMetadata(
        url: String,
        fallbackProviderId: Long? = null,
        fallbackStreamId: Long? = null,
        fallbackContentType: ContentType? = null,
        fallbackContainerExtension: String? = null,
        preferStableUrl: Boolean = false
    ): Result<ResolvedPlayback?>
}

open class PlayerCredentialFailure(
    message: String,
    cause: Throwable? = null
) : IllegalStateException(message, cause)

/**
 * [isUnexpected] marks a failure the resolver did not anticipate (I/O, parsing, programming errors).
 * Its message is diagnostic only; the player shows its own localized text instead.
 */
class PlayerPlaybackResolutionFailure(
    message: String,
    cause: Throwable? = null,
    val isUnexpected: Boolean = false
) : IllegalStateException(message, cause)
