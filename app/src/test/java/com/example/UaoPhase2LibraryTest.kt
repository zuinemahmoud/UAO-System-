package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.WavCodec
import com.example.core.library.LibraryDiagnostics
import com.example.core.models.AudioTrackItem
import com.example.core.models.SyntheticSignalType
import com.example.data.db.PlaylistEntity
import com.example.data.db.PlaylistTrackCrossRef
import com.example.data.db.UaoDatabase
import com.example.data.db.WatchedFolderEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoPhase2LibraryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `migration 1 to 2 preserves existing tracks and creates new tables`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "uao_migration_test_${System.nanoTime()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        // Create a v1 schema manually and insert one existing track row
        val config = androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `audio_tracks` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `displayName` TEXT NOT NULL,
                            `filePath` TEXT NOT NULL,
                            `sourceUri` TEXT NOT NULL,
                            `format` TEXT NOT NULL,
                            `codec` TEXT NOT NULL,
                            `sampleRate` INTEGER NOT NULL,
                            `bitDepth` INTEGER NOT NULL,
                            `channels` INTEGER NOT NULL,
                            `durationMs` INTEGER NOT NULL,
                            `sizeBytes` INTEGER NOT NULL,
                            `sha256` TEXT NOT NULL,
                            `folderCategory` TEXT NOT NULL,
                            `isProcessed` INTEGER NOT NULL,
                            `parentTrackId` INTEGER,
                            `importedAt` INTEGER NOT NULL,
                            `lastLufs` REAL,
                            `lastTruePeakDb` REAL,
                            `lastClippingCount` INTEGER
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `operation_reports` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `moduleId` TEXT NOT NULL, `moduleTitle` TEXT NOT NULL,
                            `inputName` TEXT NOT NULL, `inputPath` TEXT NOT NULL,
                            `outputName` TEXT NOT NULL, `outputPath` TEXT NOT NULL,
                            `status` TEXT NOT NULL, `summary` TEXT NOT NULL,
                            `parametersJson` TEXT NOT NULL, `metricsBeforeJson` TEXT NOT NULL,
                            `metricsAfterJson` TEXT NOT NULL, `fullReportJson` TEXT NOT NULL,
                            `reportFilePath` TEXT NOT NULL, `errorMessage` TEXT NOT NULL,
                            `timestamp` INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `presets` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `name` TEXT NOT NULL, `moduleId` TEXT NOT NULL,
                            `description` TEXT NOT NULL, `parametersJson` TEXT NOT NULL,
                            `isBuiltIn` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        INSERT INTO `audio_tracks` (
                            displayName, filePath, sourceUri, format, codec,
                            sampleRate, bitDepth, channels, durationMs, sizeBytes,
                            sha256, folderCategory, isProcessed, parentTrackId, importedAt,
                            lastLufs, lastTruePeakDb, lastClippingCount
                        ) VALUES (
                            'legacy_master.wav', '/tmp/legacy.wav', '', 'WAV', 'PCM 24-bit',
                            48000, 24, 2, 10000, 50000,
                            'abc123', 'MUSIC', 0, NULL, 1700000000,
                            NULL, NULL, NULL
                        )
                        """.trimIndent()
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase.close()

        // Reopen with current Room schema (v4) and full migration path 1->2->3->4
        val migratedDb = Room.databaseBuilder(context, UaoDatabase::class.java, dbName)
            .addMigrations(UaoDatabase.MIGRATION_1_2, UaoDatabase.MIGRATION_2_3, UaoDatabase.MIGRATION_3_4, UaoDatabase.MIGRATION_4_5, UaoDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()
        try {
            val existing = migratedDb.audioTrackDao().observeAll().first()
            assertEquals(1, existing.size)
            assertEquals("legacy_master.wav", existing.first().displayName)

            val playlistId = migratedDb.playlistDao().insertPlaylist(PlaylistEntity(name = "Album A"))
            migratedDb.playlistDao().addTrackToPlaylist(PlaylistTrackCrossRef(playlistId, existing.first().id))
            val trackIds = migratedDb.playlistDao().observeTrackIds(playlistId).first()
            assertEquals(listOf(existing.first().id), trackIds)

            migratedDb.watchedFolderDao().insert(
                WatchedFolderEntity(treeUri = "content://tree/music", displayName = "Music")
            )
            assertEquals(1, migratedDb.watchedFolderDao().observeAll().first().size)
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `library diagnostics detects SHA-256 duplicates and corrupt or missing files`() {
        val validFile = tempFolder.newFile("valid.wav")
        WavCodec.generateSyntheticWav(validFile, SyntheticSignalType.CALIBRATION_SINE, durationSeconds = 1.0)
        val emptyFile = tempFolder.newFile("empty.wav")
        val missingPath = tempFolder.root.resolve("missing.wav").absolutePath

        val tracks = listOf(
            AudioTrackItem(1, "valid_copy_1.wav", validFile.absolutePath, "", "WAV", "PCM", 44100, 16, 2, 1000, validFile.length(), "SAMEHASH"),
            AudioTrackItem(2, "valid_copy_2.wav", validFile.absolutePath, "", "WAV", "PCM", 44100, 16, 2, 1000, validFile.length(), "SAMEHASH"),
            AudioTrackItem(3, "empty.wav", emptyFile.absolutePath, "", "WAV", "PCM", 44100, 16, 2, 0, 0, "HASH_EMPTY"),
            AudioTrackItem(4, "missing.wav", missingPath, "", "WAV", "PCM", 44100, 16, 2, 1000, 100, "HASH_MISS")
        )

        val summary = LibraryDiagnostics.scanLibrary(tracks)
        assertEquals(4, summary.totalTracks)
        assertEquals(1, summary.duplicateGroups.size)
        assertEquals(2, summary.duplicateGroups.first().tracks.size)
        assertEquals(2, summary.issueTracks.size)
        assertTrue(summary.issueTracks.any { it.displayName == "empty.wav" })
        assertTrue(summary.issueTracks.any { it.displayName == "missing.wav" })
    }
}
