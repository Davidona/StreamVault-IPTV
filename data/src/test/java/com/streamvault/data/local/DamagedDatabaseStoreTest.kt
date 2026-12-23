package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DamagedDatabaseStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val database by lazy { File(folder.root, "streamvault.db") }
    private val copy by lazy { File(folder.root, "streamvault-damaged.db") }
    private val store by lazy { DamagedDatabaseStore(database) }

    @Test
    fun `moves the whole file set aside and remembers it until dismissed`() {
        database.writeText("data")
        File(database.path + "-wal").writeText("log")

        store.moveAside()

        assertThat(database.exists()).isFalse()
        assertThat(copy.readText()).isEqualTo("data")
        assertThat(File(copy.path + "-wal").readText()).isEqualTo("log")
        assertThat(store.isNoticePending).isTrue()
        store.dismissNotice()
        assertThat(DamagedDatabaseStore(database).isNoticePending).isFalse()
    }

    @Test
    fun `a second failure before the user was told keeps the first copy`() {
        database.writeText("user data")
        store.moveAside()
        database.writeText("empty")

        store.moveAside()

        assertThat(copy.readText()).isEqualTo("user data")
    }

    @Test
    fun `the copy is deleted thirty days after the damage`() {
        database.writeText("data")
        File(database.path + "-wal").writeText("log")
        File(database.path + "-shm").writeText("index")
        // Last written long before the damage.
        database.setLastModified(1_000L)
        val damagedAt = 1_700_000_000_000L
        store.moveAside(now = damagedAt)
        store.dismissNotice()

        store.deleteExpiredCopy(now = damagedAt + DamagedDatabaseStore.COPY_RETENTION_MILLIS - 1)
        assertThat(copy.exists()).isTrue()

        store.deleteExpiredCopy(now = damagedAt + DamagedDatabaseStore.COPY_RETENTION_MILLIS)
        assertThat(copy.exists()).isFalse()
        assertThat(File(copy.path + "-wal").exists()).isFalse()
        assertThat(File(copy.path + "-shm").exists()).isFalse()
    }

    @Test
    fun `the copy is kept while the user has not been told`() {
        database.writeText("data")
        val damagedAt = 1_700_000_000_000L
        store.moveAside(now = damagedAt)

        store.deleteExpiredCopy(now = damagedAt + 2 * DamagedDatabaseStore.COPY_RETENTION_MILLIS)

        assertThat(copy.readText()).isEqualTo("data")
    }

    @Test
    fun `a later failure replaces the old copy and its log`() {
        database.writeText("old")
        File(database.path + "-wal").writeText("old log")
        store.moveAside()
        store.dismissNotice()
        database.writeText("new")

        store.moveAside()

        assertThat(copy.readText()).isEqualTo("new")
        assertThat(File(copy.path + "-wal").exists()).isFalse()
    }
}
