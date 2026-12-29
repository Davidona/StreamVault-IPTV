package com.streamvault.data.manager

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Headers and DRM of playlist items the user moved to Series. The episodes table has no column for
 * them, so each one is a small file in app-private storage, keyed by provider and stream id. A
 * playlist refresh writes them again from the playlist.
 */
@Singleton
class M3uEpisodeMetadataStore internal constructor(private val filesDir: File) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(context.filesDir)

    suspend fun get(providerId: Long, streamId: Long): String? = withContext(Dispatchers.IO) {
        fileFor(filesDir, providerId, streamId).takeIf(File::isFile)?.readText()
    }

    /** Null [metadata] removes what was stored. */
    suspend fun put(providerId: Long, streamId: Long, metadata: String?) = withContext(Dispatchers.IO) {
        val file = fileFor(filesDir, providerId, streamId)
        if (metadata == null) {
            file.delete()
        } else if (!file.isFile || file.readText() != metadata) {
            file.parentFile?.mkdirs()
            file.writeText(metadata)
        }
        Unit
    }

    companion object {
        private const val DIRECTORY_NAME = "m3u_episode_metadata"

        fun deleteProvider(filesDir: File, providerId: Long) {
            providerDirectory(filesDir, providerId).deleteRecursively()
        }

        private fun providerDirectory(filesDir: File, providerId: Long) =
            File(File(filesDir, DIRECTORY_NAME), providerId.toString())

        private fun fileFor(filesDir: File, providerId: Long, streamId: Long) =
            File(providerDirectory(filesDir, providerId), "$streamId.json")
    }
}
