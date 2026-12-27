package com.streamvault.data.local

import android.content.Context
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Keeps a database that SQLite reports as corrupt. The default handling deletes it, so the app
 * would come up empty without a word.
 *
 * One copy of the file set is kept next to the database, in the app's private storage, and a marker
 * file remembers that the user has not been told yet. The copy is as large as the library, so it
 * is deleted [COPY_RETENTION_MILLIS] after the damage.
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

    fun moveAside(now: Long = System.currentTimeMillis()) {
        synchronized(FILE_LOCK) {
            if (!databaseFile.isFile) return
            // A second failure before the user was told must not replace the copy that holds their data.
            if (!(notice.exists() && copy.exists())) {
                FILE_SUFFIXES.forEach { File(copy.path + it).delete() }
                FILE_SUFFIXES.forEach { File(databaseFile.path + it).renameTo(File(copy.path + it)) }
                // A rename keeps the last write time; the retention counts from the damage.
                copy.setLastModified(now)
            }
            notice.createNewFile()
        }
    }

    /** Deletes a copy that is old enough, unless the user has not been told about it yet. Does file I/O. */
    fun deleteExpiredCopy(now: Long = System.currentTimeMillis()) {
        synchronized(FILE_LOCK) {
            if (isNoticePending || !copy.exists()) return
            if (now - copy.lastModified() < COPY_RETENTION_MILLIS) return
            // The main file goes last, so a failed delete is tried again at the next start.
            FILE_SUFFIXES.asReversed().forEach { File(copy.path + it).delete() }
        }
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
        val COPY_RETENTION_MILLIS = TimeUnit.DAYS.toMillis(30)
        /** Shared by all instances: the database can fail while the old copy is being deleted. */
        private val FILE_LOCK = Any()
        private const val TAG = "DamagedDatabaseStore"
        private val FILE_SUFFIXES = listOf("", "-wal", "-shm", "-journal")
    }
}
