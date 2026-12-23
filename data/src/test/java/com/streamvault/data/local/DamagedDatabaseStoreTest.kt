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
