package com.streamvault.data.local

import android.content.Context
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import java.io.File

/**
 * Keeps a database that SQLite reports as corrupt. The default handling deletes it, so the app
 * would come up empty without a word.
 *
 * One copy of the file set is kept next to the database, in the app's private storage, and a marker
 * file remembers that the user has not been told yet.
 */
class DamagedDatabaseStore(private val databaseFile: File) {
    constructor(context: Context) : this(context.getDatabasePath(DATABASE_NAME))

    private val copy = File(databaseFile.parentFile, "streamvault-damaged.db")
    private val notice = File(databaseFile.parentFile, "streamvault-damaged.notice")

    val isNoticePending: Boolean
        get() = notice.exists()

    fun dismissNotice() {
        notice.delete()
    }

    fun moveAside() {
        if (!databaseFile.isFile) return
        // A second failure before the user was told must not replace the copy that holds their data.
        if (!(notice.exists() && copy.exists())) {
            FILE_SUFFIXES.forEach { File(copy.path + it).delete() }
            FILE_SUFFIXES.forEach { File(databaseFile.path + it).renameTo(File(copy.path + it)) }
        }
        notice.createNewFile()
    }

    /** Wraps [delegate] so a corrupt database is moved aside before the usual handling runs. */
    fun keepingDamagedFiles(delegate: SupportSQLiteOpenHelper.Factory): SupportSQLiteOpenHelper.Factory =
        object : SupportSQLiteOpenHelper.Factory {
            override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper =
                delegate.create(
                    SupportSQLiteOpenHelper.Configuration.builder(configuration.context)
                        .name(configuration.name)
                        .callback(Callback(configuration.callback))
                        .noBackupDirectory(configuration.useNoBackupDirectory)
                        .allowDataLossOnRecovery(configuration.allowDataLossOnRecovery)
                        .build()
                )
        }

    private inner class Callback(
        private val delegate: SupportSQLiteOpenHelper.Callback
    ) : SupportSQLiteOpenHelper.Callback(delegate.version) {
        override fun onConfigure(db: SupportSQLiteDatabase) = delegate.onConfigure(db)
        override fun onCreate(db: SupportSQLiteDatabase) = delegate.onCreate(db)
        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
            delegate.onUpgrade(db, oldVersion, newVersion)
        override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
            delegate.onDowngrade(db, oldVersion, newVersion)
        override fun onOpen(db: SupportSQLiteDatabase) = delegate.onOpen(db)

        override fun onCorruption(db: SupportSQLiteDatabase) {
            runCatching { moveAside() }
                .onFailure { Log.e(TAG, "Could not keep the damaged database", it) }
            delegate.onCorruption(db)
        }
    }

    companion object {
        const val DATABASE_NAME = "streamvault.db"
        private const val TAG = "DamagedDatabaseStore"
        private val FILE_SUFFIXES = listOf("", "-wal", "-shm", "-journal")
    }
}
