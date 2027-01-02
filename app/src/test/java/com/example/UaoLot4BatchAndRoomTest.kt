package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import com.example.core.models.BatchItemStatus
import com.example.core.models.ExportFormat
import com.example.data.db.BatchQueueItemEntity
import com.example.data.db.UaoDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * LOT 4 — Verification suite for:
 * - Room schema v6 export (`app/schemas/com.example.data.db.UaoDatabase/6.json`)
 * - Explicit MIGRATION_5_6 preserving existing v5 data without destructive fallback
 * - BatchQueueDao round-trip persistence (order, status, progress, outputPath, clearAll)
 * - Native export format filtering (OGG_VORBIS hidden when unbundled)
 * - Foreground service mediaProcessing manifest alignment (no dataSync on Android 15)
 */
@RunWith(RobolectricTestRunner::class)
class UaoLot4BatchAndRoomTest {

    @Test
    fun exportFormats_nativeFilter_includesAllSixBundledAndExcludesOggVorbis() {
        val nativeFormats = ExportFormat.entries.filter { it.supportedNatively }
        assertTrue(nativeFormats.contains(ExportFormat.WAV_16))
        assertTrue(nativeFormats.contains(ExportFormat.WAV_24))
        assertTrue(nativeFormats.contains(ExportFormat.FLAC))
        assertTrue(nativeFormats.contains(ExportFormat.AAC_M4A))
        assertTrue(nativeFormats.contains(ExportFormat.MP3))
        assertTrue(nativeFormats.contains(ExportFormat.OPUS))
        assertFalse("Unbundled OGG_VORBIS must be excluded from native formats", nativeFormats.contains(ExportFormat.OGG_VORBIS))
        assertEquals(6, nativeFormats.size)
    }

    @Test
    fun batchQueueDao_persistsOrderedItemsUpdatesAndClears() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, UaoDatabase::class.java)
            .addMigrations(
                UaoDatabase.MIGRATION_1_2,
                UaoDatabase.MIGRATION_2_3,
                UaoDatabase.MIGRATION_3_4,
                UaoDatabase.MIGRATION_4_5,
                UaoDatabase.MIGRATION_5_6
            )
            .allowMainThreadQueries()
            .build()

        try {
            val dao = db.batchQueueDao()
            val now = 1_767_225_600_000L
            val initial = listOf(
                BatchQueueItemEntity(
                    trackId = 10L,
                    displayName = "Track Alpha",
                    moduleName = "MASTER",
                    status = BatchItemStatus.COMPLETED.name,
                    progress = 1f,
                    outputPath = "/tmp/alpha_master.wav",
                    message = "OK",
                    position = 0,
                    updatedAt = now
                ),
                BatchQueueItemEntity(
                    trackId = 20L,
                    displayName = "Track Beta",
                    moduleName = "MASTER",
                    status = BatchItemStatus.FAILED.name,
                    progress = 0.4f,
                    outputPath = "",
                    message = "IO error",
                    position = 1,
                    updatedAt = now + 100
                ),
                BatchQueueItemEntity(
                    trackId = 30L,
                    displayName = "Track Gamma",
                    moduleName = "MASTER",
                    status = BatchItemStatus.PENDING.name,
                    progress = 0f,
                    outputPath = "",
                    message = "",
                    position = 2,
                    updatedAt = now + 200
                )
            )
            dao.insertAll(initial)

            val loaded = dao.getAll()
            assertEquals(3, loaded.size)
            assertEquals(listOf(10L, 20L, 30L), loaded.map { it.trackId })
            assertEquals(BatchItemStatus.COMPLETED.name, loaded[0].status)
            assertEquals("/tmp/alpha_master.wav", loaded[0].outputPath)
            assertEquals("MASTER", loaded[1].moduleName)
            assertEquals(0.4f, loaded[1].progress, 0.0001f)
            assertEquals(BatchItemStatus.PENDING.name, loaded[2].status)

            // Retry FAILED item should replace in place while preserving COMPLETED item
            dao.insertAll(
                listOf(
                    loaded[1].copy(
                        status = BatchItemStatus.PENDING.name,
                        progress = 0f,
                        message = "Retry queued",
                        updatedAt = now + 300
                    )
                )
            )
            val afterRetry = dao.getAll()
            assertEquals(BatchItemStatus.COMPLETED.name, afterRetry[0].status)
            assertEquals(BatchItemStatus.PENDING.name, afterRetry[1].status)
            assertEquals(0f, afterRetry[1].progress, 0.0001f)

            dao.clearAll()
            assertTrue(dao.getAll().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun migration5To6_createsBatchQueueItemsWithoutDroppingAudioTracks() {
        val dbFile = File.createTempFile("uao_mig_5_6_", ".db")
        try {
            val callback = object : SupportSQLiteOpenHelper.Callback(5) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `audio_tracks` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `displayName` TEXT NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL("INSERT INTO `audio_tracks` (`id`, `displayName`) VALUES (7, 'Legacy Master.wav')")
                }

                override fun onUpgrade(
                    db: androidx.sqlite.db.SupportSQLiteDatabase,
                    oldVersion: Int,
                    newVersion: Int
                ) = Unit
            }

            val config = SupportSQLiteOpenHelper.Configuration.builder(
                ApplicationProvider.getApplicationContext()
            )
                .name(dbFile.absolutePath)
                .callback(callback)
                .build()

            val helper = FrameworkSQLiteOpenHelperFactory().create(config)
            try {
                val sqlite = helper.writableDatabase
                UaoDatabase.MIGRATION_5_6.migrate(sqlite)

                // Existing v5 track must survive intact
                sqlite.query("SELECT id, displayName FROM audio_tracks").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(7L, cursor.getLong(0))
                    assertEquals("Legacy Master.wav", cursor.getString(1))
                }

                // New v6 table must exist and accept writes
                sqlite.execSQL(
                    """
                    INSERT INTO `batch_queue_items`
                    (`trackId`, `displayName`, `moduleName`, `status`, `progress`, `outputPath`, `message`, `position`, `updatedAt`)
                    VALUES (7, 'Legacy Master.wav', 'CLEAN', 'PENDING', 0.0, '', '', 0, 123456)
                    """.trimIndent()
                )
                sqlite.query("SELECT trackId, moduleName, status FROM batch_queue_items").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(7L, cursor.getLong(0))
                    assertEquals("CLEAN", cursor.getString(1))
                    assertEquals("PENDING", cursor.getString(2))
                }
            } finally {
                helper.close()
            }
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun roomSchemaV6_andManifestMediaProcessing_arePresent() {
        val schemaFile = listOf(
            File("schemas/com.example.data.db.UaoDatabase/6.json"),
            File("app/schemas/com.example.data.db.UaoDatabase/6.json")
        ).firstOrNull { it.exists() }
        assertTrue(
            "Expected KSP-exported Room schema file 6.json (checked schemas/ and app/schemas/)",
            schemaFile != null && schemaFile.length() > 100L
        )
        val schemaText = schemaFile!!.readText()
        assertTrue(schemaText.contains("\"version\": 6"))
        assertTrue(schemaText.contains("\"tableName\": \"batch_queue_items\""))

        val manifestFile = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        ).firstOrNull { it.exists() }
        assertTrue("AndroidManifest.xml should be readable from test cwd", manifestFile != null)
        val manifestText = manifestFile!!.readText()
        assertTrue(manifestText.contains("FOREGROUND_SERVICE_MEDIA_PROCESSING"))
        assertTrue(manifestText.contains("foregroundServiceType=\"mediaProcessing\""))
        assertFalse(
            "Deprecated dataSync FGS permission should be removed for media processing",
            manifestText.contains("FOREGROUND_SERVICE_DATA_SYNC")
        )
    }
}
