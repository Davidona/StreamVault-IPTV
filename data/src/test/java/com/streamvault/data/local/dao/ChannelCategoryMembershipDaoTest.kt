package com.streamvault.data.local.dao

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.util.caseInsensitiveContainsGlob
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ProgramEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Real-SQLite checks of the queries that include secondary M3U category memberships. */
@RunWith(RobolectricTestRunner::class)
class ChannelCategoryMembershipDaoTest {
    private lateinit var db: StreamVaultDatabase
    private var shared = 0L
    private var primaryOnly = 0L
    private var inB = 0L

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.providerDao().insert(ProviderEntity(id = P, name = "Playlist", type = ProviderType.M3U))
        // The browse queries read the provider's guide and logo policies from its config row.
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO provider_configs (provider_id, type, schema_version, configuration_generation, identity_key, " +
                "encrypted_config_json, guide_source_policy, channel_logo_source_policy, updated_at) " +
                "VALUES ($P, 'M3U', 1, 1, 'fixture', '{}', 'AUTO', 'SUPPLIER_PREFERRED', 0)"
        )
        db.categoryDao().insertAll(
            listOf(
                CategoryEntity(categoryId = A, name = "A", type = ContentType.LIVE, providerId = P),
                CategoryEntity(categoryId = B, name = "B", type = ContentType.LIVE, providerId = P)
            )
        )
        // "Shared" is primary in A and also listed in B; "Solo" is only in A; "Native" is only in B.
        shared = db.channelDao().insert(channel(1, "Shared", A, number = 1, epg = "shared.epg"))
        primaryOnly = db.channelDao().insert(channel(2, "Solo", A, number = 2))
        inB = db.channelDao().insert(channel(3, "Native", B, number = 3))
        membership(shared, B)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `category lists include secondary members once and keep number order`() = runBlocking<Unit> {
        val dao = db.channelDao()
        assertThat(dao.getByCategory(P, B).first().map { it.id }).containsExactly(shared, inB).inOrder()
        assertThat(dao.getByCategory(P, A).first().map { it.id }).containsExactly(shared, primaryOnly).inOrder()
        assertThat(dao.getByCategoryBrowsePage(P, B, 10).first().map { it.id }).containsExactly(shared, inB).inOrder()
        assertThat(dao.getByCategoryBrowsePage(P, B, 1).first().map { it.id }).containsExactly(shared)
        assertThat(dao.getByCategoryBrowsePageOffset(P, B, 10, 1).map { it.id }).containsExactly(inB)
        assertThat(dao.getByCategoryWithoutErrors(P, B).first().map { it.id }).containsExactly(shared, inB).inOrder()
        assertThat(dao.getByCategoryWithoutErrorsBrowsePageOffset(P, B, 10, 0).map { it.id }).containsExactly(shared, inB).inOrder()
        assertThat(dao.getByCategoryPage(P, B, 10, 0).first().map { it.id }).containsExactly(shared, inB).inOrder()
        assertThat(dao.getByCategorySync(P, B).map { it.id }).containsExactly(shared, inB)
        // The browse row keeps the channel's own (primary) category.
        assertThat(dao.getByCategory(P, B).first().first { it.id == shared }.categoryId).isEqualTo(A)
    }

    @Test
    fun `a stale membership in the primary category does not list the channel twice`() = runBlocking<Unit> {
        membership(shared, A)

        assertThat(db.channelDao().getByCategory(P, A).first().map { it.id }).containsExactly(shared, primaryOnly)
    }

    @Test
    fun `search within a category finds secondary members`() = runBlocking<Unit> {
        assertThat(db.channelDao().searchByCategoryFallback(P, B, "%shar%", 10).first().map { it.id }).containsExactly(shared)
        assertThat(db.channelDao().searchByCategoryFallback(P, A, "%nat%", 10).first()).isEmpty()
    }

    @Test
    fun `category counts include secondary members and the primary counts add up to the distinct total`() = runBlocking<Unit> {
        val counts = db.channelDao().getRawCategoryCounts(P).first().associateBy { it.categoryId }
        assertThat(counts.getValue(A).itemCount).isEqualTo(2)
        assertThat(counts.getValue(B).itemCount).isEqualTo(2)
        assertThat(counts.getValue(A).primaryCount).isEqualTo(2)
        assertThat(counts.getValue(B).primaryCount).isEqualTo(1)
        assertThat(counts.values.sumOf { it.primaryCount }).isEqualTo(db.channelDao().getRawCount(P).first())
        assertThat(db.channelDao().getRawCount(P).first()).isEqualTo(3)

        val decorative = db.channelDao().getCategoryCounts(P).first().associateBy { it.categoryId }
        assertThat(decorative.getValue(B).itemCount).isEqualTo(2)
    }

    @Test
    fun `decorative header rows are left out of the counts of every category they are in`() = runBlocking<Unit> {
        val header = db.channelDao().insert(channel(4, "## Sports ##", A, number = 4))
        membership(header, B)

        assertThat(db.channelDao().getRawCategoryCounts(P).first().associateBy { it.categoryId }.getValue(B).itemCount).isEqualTo(3)
        val filtered = db.channelDao().getCategoryCounts(P).first().associateBy { it.categoryId }
        assertThat(filtered.getValue(B).itemCount).isEqualTo(2)
        assertThat(filtered.getValue(B).primaryCount).isEqualTo(1)
        assertThat(filtered.getValue(A).itemCount).isEqualTo(2)
    }

    @Test
    fun `grouped counts count a logical group once per category and by primary for the total`() = runBlocking<Unit> {
        db.channelDao().updateAll(
            db.channelDao().getByProviderSync(P).map {
                if (it.id == shared || it.id == inB) it.copy(logicalGroupId = "lg-1") else it
            }
        )

        val counts = db.channelDao().getRawGroupedCategoryCounts(P).first().associateBy { it.categoryId }
        assertThat(counts.getValue(B).itemCount).isEqualTo(1)
        assertThat(counts.getValue(B).primaryCount).isEqualTo(1)
        assertThat(counts.getValue(A).itemCount).isEqualTo(2)
        assertThat(db.channelDao().getGroupedCategoryCounts(P).first().associateBy { it.categoryId }.getValue(A).primaryCount)
            .isEqualTo(2)
    }

    @Test
    fun `programs of a category include the secondary members`() = runBlocking<Unit> {
        db.programDao().insertAll(
            listOf(
                ProgramEntity(providerId = P, channelId = "shared.epg", title = "Match", startTime = 100, endTime = 200),
                ProgramEntity(providerId = P, channelId = "3", title = "Local", startTime = 100, endTime = 200)
            )
        )

        val inCategoryB = db.programDao().getForCategory(P, B, 0, 1_000).first()
        assertThat(inCategoryB.map { it.title }).containsExactly("Match", "Local")
        assertThat(db.programDao().getForCategory(P, A, 0, 1_000).first().map { it.title }).containsExactly("Match")
        val search = db.programDao().searchPrograms(P, caseInsensitiveContainsGlob("Match"), null, 0, 1_000, B, 10).first()
        assertThat(search.map { it.title }).containsExactly("Match")
    }

    @Test
    fun `a channel is protected while any of its categories is protected`() = runBlocking<Unit> {
        val categories = db.categoryDao()
        categories.updateProtectionStatus(P, B, ContentType.LIVE.name, true)
        db.channelDao().updateProtectionStatus(P, B, true)
        assertThat(protectedIds()).containsExactly(shared, inB)

        // Unprotecting A leaves the channel that is still in protected B protected.
        categories.updateProtectionStatus(P, A, ContentType.LIVE.name, false)
        db.channelDao().updateProtectionStatus(P, A, false)
        assertThat(protectedIds()).containsExactly(shared, inB)

        categories.updateProtectionStatus(P, B, ContentType.LIVE.name, false)
        db.channelDao().updateProtectionStatus(P, B, false)
        assertThat(protectedIds()).isEmpty()

        categories.updateProtectionStatus(P, B, ContentType.LIVE.name, true)
        db.channelDao().resetProtectionToCategoryState(P)
        assertThat(protectedIds()).containsExactly(shared, inB)
    }

    @Test
    fun `deleting a channel removes its memberships`() = runBlocking<Unit> {
        db.channelDao().deleteByProvider(P)

        assertThat(db.channelDao().getSecondaryMembershipsSync(P)).isEmpty()
    }

    private suspend fun protectedIds(): List<Long> =
        db.channelDao().getByProviderSync(P).filter { it.isUserProtected }.map { it.id }

    private fun membership(channelId: Long, categoryId: Long) {
        db.openHelper.writableDatabase.execSQL(
            "INSERT OR IGNORE INTO channel_category_memberships (channel_id, provider_id, category_id) VALUES ($channelId, $P, $categoryId)"
        )
    }

    private fun channel(streamId: Long, name: String, categoryId: Long, number: Int, epg: String? = null) = ChannelEntity(
        streamId = streamId,
        name = name,
        streamUrl = "http://fixture.invalid/live/$streamId.ts",
        providerId = P,
        categoryId = categoryId,
        categoryName = if (categoryId == A) "A" else "B",
        number = number,
        epgChannelId = epg
    )

    private companion object {
        const val P = 1L
        const val A = 10L
        const val B = 20L
    }
}
