package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.models.ArtistProfile
import com.example.core.models.ArtistProfileTemplates
import com.example.core.models.MetadataDraft
import com.example.core.models.QuickTagPlanner
import com.example.core.storage.UaoStorageManager
import com.example.data.UaoRepository
import com.example.data.db.ArtistProfileEntity
import com.example.data.db.UaoDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoPhase3ProfilesTest {

    @Test
    fun `migration 2 to 3 preserves tracks playlists folders and creates artist_profiles`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "uao_migration_v2_v3_${System.nanoTime()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val config = androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `audio_tracks` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `displayName` TEXT NOT NULL, `filePath` TEXT NOT NULL,
                            `sourceUri` TEXT NOT NULL, `format` TEXT NOT NULL,
                            `codec` TEXT NOT NULL, `sampleRate` INTEGER NOT NULL,
                            `bitDepth` INTEGER NOT NULL, `channels` INTEGER NOT NULL,
                            `durationMs` INTEGER NOT NULL, `sizeBytes` INTEGER NOT NULL,
                            `sha256` TEXT NOT NULL, `folderCategory` TEXT NOT NULL,
                            `isProcessed` INTEGER NOT NULL, `parentTrackId` INTEGER,
                            `importedAt` INTEGER NOT NULL, `lastLufs` REAL,
                            `lastTruePeakDb` REAL, `lastClippingCount` INTEGER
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
                        CREATE TABLE IF NOT EXISTS `playlists` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `name` TEXT NOT NULL, `description` TEXT NOT NULL,
                            `createdAt` INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `playlist_tracks` (
                            `playlistId` INTEGER NOT NULL, `trackId` INTEGER NOT NULL,
                            `addedAt` INTEGER NOT NULL,
                            PRIMARY KEY(`playlistId`, `trackId`)
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_tracks_trackId` ON `playlist_tracks` (`trackId`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `watched_folders` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `treeUri` TEXT NOT NULL, `displayName` TEXT NOT NULL,
                            `addedAt` INTEGER NOT NULL, `lastScannedAt` INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_watched_folders_treeUri` ON `watched_folders` (`treeUri`)")
                    db.execSQL(
                        """
                        INSERT INTO `audio_tracks` (
                            displayName, filePath, sourceUri, format, codec,
                            sampleRate, bitDepth, channels, durationMs, sizeBytes,
                            sha256, folderCategory, isProcessed, parentTrackId, importedAt,
                            lastLufs, lastTruePeakDb, lastClippingCount
                        ) VALUES (
                            'keep_me.wav', '/tmp/keep_me.wav', '', 'WAV', 'PCM 24-bit',
                            44100, 24, 2, 5000, 25000,
                            'hash_keep', 'MUSIC', 0, NULL, 1700000001,
                            NULL, NULL, NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL("INSERT INTO `playlists` (name, description, createdAt) VALUES ('My Set', '', 1700000001)")
                    db.execSQL("INSERT INTO `watched_folders` (treeUri, displayName, addedAt, lastScannedAt) VALUES ('content://tree/a', 'Folder A', 1700000001, 0)")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase.close()

        val migratedDb = Room.databaseBuilder(context, UaoDatabase::class.java, dbName)
            .addMigrations(UaoDatabase.MIGRATION_1_2, UaoDatabase.MIGRATION_2_3, UaoDatabase.MIGRATION_3_4, UaoDatabase.MIGRATION_4_5, UaoDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals("keep_me.wav", migratedDb.audioTrackDao().observeAll().first().single().displayName)
            assertEquals("My Set", migratedDb.playlistDao().observePlaylists().first().single().name)
            assertEquals("Folder A", migratedDb.watchedFolderDao().observeAll().first().single().displayName)

            val insertedId = migratedDb.artistProfileDao().upsert(
                ArtistProfileEntity(profileName = "Independent Artist", artistName = "Alex")
            )
            assertTrue(insertedId > 0L)
            assertEquals(1, migratedDb.artistProfileDao().count())
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `mfth studio seeds optionally with isDefault false and exact metadata`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, UaoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = UaoRepository(db, UaoStorageManager(context))
            repo.seedDefaultArtistProfilesIfEmpty()
            repo.seedDefaultArtistProfilesIfEmpty() // idempotent

            val profiles = repo.artistProfilesFlow.first()
            assertEquals(1, profiles.size)
            val mfth = profiles.single()
            assertEquals("MFTH Studio", mfth.profileName)
            assertEquals("Mahmoud Zuine", mfth.artistName)
            assertEquals("MFTH Studio", mfth.studio)
            assertEquals("MUSIC FROM THE HEART", mfth.signature)
            assertEquals("Morocco", mfth.country)
            assertFalse("MFTH Studio must never be imposed as default", mfth.isDefault)
            assertTrue(mfth.isReferencePreset)
        } finally {
            db.close()
        }
    }

    @Test
    fun `artist profile dao crud maintains single default flag`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, UaoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = UaoRepository(db, UaoStorageManager(context))
            val id1 = repo.saveArtistProfile(ArtistProfile(profileName = "Profile One", artistName = "Artist 1", isDefault = true))
            val id2 = repo.saveArtistProfile(ArtistProfile(profileName = "Profile Two", artistName = "Artist 2", isDefault = false))

            var profiles = repo.artistProfilesFlow.first()
            assertEquals(2, profiles.size)
            assertEquals(listOf(id1), profiles.filter { it.isDefault }.map { it.id })

            repo.setDefaultArtistProfile(id2)
            profiles = repo.artistProfilesFlow.first()
            assertEquals(listOf(id2), profiles.filter { it.isDefault }.map { it.id })

            val copyId = repo.duplicateArtistProfile(profiles.first { it.id == id2 })
            assertTrue(copyId != id2)
            profiles = repo.artistProfilesFlow.first()
            assertEquals(3, profiles.size)
            assertFalse(profiles.first { it.id == copyId }.isDefault)

            repo.deleteArtistProfile(id1)
            assertEquals(2, repo.artistProfilesFlow.first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `quick tag planner preserves existing metadata unless overwriteExisting is true`() {
        val existing = MetadataDraft(
            title = "Midnight Sketch",
            artist = "Existing Artist",
            album = "",
            genre = "Ambient",
            year = "",
            trackNumber = "03",
            comment = ""
        )
        val profile = ArtistProfileTemplates.mfthStudioReference().copy(
            defaultAlbum = "Studio Sessions",
            primaryGenre = "Electronic",
            year = "2026"
        )

        val safePreview = QuickTagPlanner.planForTrack(
            trackId = 7L,
            trackName = "sketch.wav",
            existing = existing,
            profile = profile,
            overwriteExisting = false
        )
        assertEquals("Midnight Sketch", safePreview.draft.title)
        assertEquals("03", safePreview.draft.trackNumber)
        assertEquals("Existing Artist", safePreview.draft.artist)
        assertEquals("Ambient", safePreview.draft.genre)
        assertEquals("Studio Sessions", safePreview.draft.album)
        assertEquals("2026", safePreview.draft.year)
        assertTrue(safePreview.draft.comment.contains("MFTH Studio"))
        assertTrue(safePreview.fieldsPreserved.any { it.startsWith("Artist:") })
        assertTrue(safePreview.fieldsPreserved.any { it.startsWith("Genre:") })
        assertTrue(safePreview.fieldsToApply.any { it.startsWith("Album:") })

        val overwritePreview = QuickTagPlanner.planForTrack(
            trackId = 7L,
            trackName = "sketch.wav",
            existing = existing,
            profile = profile,
            overwriteExisting = true
        )
        assertEquals("Midnight Sketch", overwritePreview.draft.title)
        assertEquals("Mahmoud Zuine", overwritePreview.draft.artist)
        assertEquals("Electronic", overwritePreview.draft.genre)
        assertTrue(overwritePreview.fieldsPreserved.isEmpty())
    }
}
