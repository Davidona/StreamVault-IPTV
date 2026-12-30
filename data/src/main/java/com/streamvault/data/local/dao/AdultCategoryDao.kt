package com.streamvault.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType

data class CategoryNameRow(
    val providerId: Long,
    val categoryId: Long,
    val type: ContentType,
    val name: String,
    val providerType: ProviderType
)

/**
 * Marks categories that are already stored as adult, with everything in them. The sync fingerprints stay as they
 * are: they no longer match, so the next refresh writes its own result over these rows.
 */
@Dao
interface AdultCategoryDao {
    @Query(
        """
        SELECT c.provider_id AS providerId, c.category_id AS categoryId, c.type AS type, c.name AS name,
               p.type AS providerType
        FROM categories AS c INNER JOIN providers AS p ON p.id = c.provider_id
        WHERE c.is_adult = 0
        """
    )
    suspend fun getUnmarkedCategories(): List<CategoryNameRow>

    @Transaction
    suspend fun markAdult(providerId: Long, categoryId: Long, type: ContentType) {
        when (type) {
            ContentType.LIVE -> markChannels(providerId, categoryId)
            ContentType.MOVIE -> markMovies(providerId, categoryId)
            ContentType.SERIES, ContentType.SERIES_EPISODE -> {
                markSeries(providerId, categoryId)
                markEpisodes(providerId, categoryId)
            }
            ContentType.VOD -> {
                markMovies(providerId, categoryId)
                markSeries(providerId, categoryId)
                markEpisodes(providerId, categoryId)
            }
        }
        markIndexRows(providerId, categoryId, type.name)
        markCategory(providerId, categoryId, type.name)
    }

    @Query("UPDATE categories SET is_adult = 1 WHERE provider_id = :providerId AND category_id = :categoryId AND type = :type")
    suspend fun markCategory(providerId: Long, categoryId: Long, type: String)

    @Query("UPDATE movies SET is_adult = 1 WHERE provider_id = :providerId AND category_id = :categoryId AND is_adult = 0")
    suspend fun markMovies(providerId: Long, categoryId: Long)

    @Query("UPDATE series SET is_adult = 1 WHERE provider_id = :providerId AND category_id = :categoryId AND is_adult = 0")
    suspend fun markSeries(providerId: Long, categoryId: Long)

    @Query(
        """
        UPDATE episodes SET is_adult = 1
        WHERE provider_id = :providerId AND is_adult = 0
          AND series_id IN (SELECT id FROM series WHERE provider_id = :providerId AND category_id = :categoryId)
        """
    )
    suspend fun markEpisodes(providerId: Long, categoryId: Long)

    /** A playlist channel can be in several groups, and one adult group makes it adult at import too. */
    @Query(
        """
        UPDATE channels SET is_adult = 1
        WHERE provider_id = :providerId AND is_adult = 0 AND (
            category_id = :categoryId OR id IN (
                SELECT channel_id FROM channel_category_memberships
                WHERE provider_id = :providerId AND category_id = :categoryId
            )
        )
        """
    )
    suspend fun markChannels(providerId: Long, categoryId: Long)

    @Query(
        """
        UPDATE xtream_content_index SET is_adult = 1
        WHERE provider_id = :providerId AND content_type = :type AND category_id = :categoryId AND is_adult = 0
        """
    )
    suspend fun markIndexRows(providerId: Long, categoryId: Long, type: String)
}
