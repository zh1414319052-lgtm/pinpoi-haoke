package io.github.fvasco.pinpoi.util

import android.util.Log
import io.github.fvasco.pinpoi.dao.AbstractDao
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class InvalidBackupException(message: String) : IOException(message)

/**
 * Create and restore backup safely using staging and SQLite header verification.
 *
 * @author Francesco Vasco
 */
class BackupManager(private vararg val daos: AbstractDao) {

    @Throws(IOException::class)
    fun create(outputStream: OutputStream) {
        Log.i(BackupManager::class.java.simpleName, "Create backup $outputStream")
        ZipOutputStream(outputStream).use { zipOutputStream ->
            for (dao in daos) {
                synchronized(dao) {
                    val databaseFile: File
                    dao.open()
                    val database = dao.database!!
                    try {
                        databaseFile = File(database.path)
                    } finally {
                        database.close()
                        dao.close()
                    }
                    val zipEntry = ZipEntry(databaseFile.name)
                    zipOutputStream.putNextEntry(zipEntry)
                    val databaseInputStream = FileInputStream(databaseFile)
                    try {
                        dao.lock()
                        databaseInputStream.copyTo(zipOutputStream)
                    } finally {
                        try {
                            databaseInputStream.close()
                        } finally {
                            dao.reset()
                        }
                    }
                    zipOutputStream.closeEntry()
                }
            }
        }
    }

    @Throws(IOException::class)
    fun restore(fileInputStream: InputStream) {
        Log.i(BackupManager::class.java.simpleName, "Restore backup $fileInputStream")
        val targetMap = LinkedHashMap<String, Pair<AbstractDao, File>>()
        for (dao in daos) {
            synchronized(dao) {
                val databasePath: File
                dao.open()
                val database = dao.database!!
                try {
                    databasePath = File(database.path)
                } finally {
                    database.close()
                    dao.close()
                }
                targetMap[databasePath.name] = dao to databasePath
            }
        }

        // Phase 1: Stage matching entries to temp files and validate SQLite header before touching live DBs
        val stagedFiles = LinkedHashMap<String, File>()
        try {
            ZipInputStream(fileInputStream).use { zipInputStream ->
                var zipEntry = zipInputStream.nextEntry
                while (zipEntry != null) {
                    if (!zipEntry.isDirectory) {
                        val entryName = zipEntry.name.substringAfterLast('/')
                        val target = targetMap[entryName]
                        if (target != null) {
                            val dbParent = target.second.parentFile
                            val tempFile = File.createTempFile("restore_${entryName}_", ".tmp", dbParent)
                            stagedFiles[entryName] = tempFile
                            FileOutputStream(tempFile).use { out ->
                                ZipGuardInputStream(zipInputStream).copyTo(out)
                            }
                            if (!isValidSqliteFile(tempFile)) {
                                throw InvalidBackupException("Invalid SQLite database in backup: $entryName")
                            }
                        }
                    }
                    zipEntry = zipInputStream.nextEntry
                }
            }

            if (stagedFiles.isEmpty()) {
                throw InvalidBackupException("No PinPoi database entries found in backup archive")
            }

            // Phase 2: Replace live databases atomically after validation succeeds
            for ((databaseName, tempFile) in stagedFiles) {
                val (dao, databasePath) = targetMap[databaseName] ?: continue
                synchronized(dao) {
                    try {
                        Log.i(
                            BackupManager::class.java.simpleName,
                            "restore database $databaseName"
                        )
                        dao.lock()
                        File(databasePath.path + "-wal").delete()
                        File(databasePath.path + "-shm").delete()
                        File(databasePath.path + "-journal").delete()
                        FileInputStream(tempFile).use { input ->
                            FileOutputStream(databasePath).use { output ->
                                input.copyTo(output)
                            }
                        }
                    } finally {
                        dao.reset()
                    }
                }
            }
        } finally {
            stagedFiles.values.forEach { it.delete() }
        }
    }

    companion object {
        private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

        internal fun isValidSqliteFile(file: File): Boolean {
            if (!file.exists() || file.length() < SQLITE_MAGIC.size) return false
            val header = ByteArray(SQLITE_MAGIC.size)
            FileInputStream(file).use { input ->
                var read = 0
                while (read < header.size) {
                    val count = input.read(header, read, header.size - read)
                    if (count <= 0) return false
                    read += count
                }
            }
            return header.contentEquals(SQLITE_MAGIC)
        }
    }
}
