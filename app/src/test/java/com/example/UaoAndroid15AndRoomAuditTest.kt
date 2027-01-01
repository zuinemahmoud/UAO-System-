package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.UaoDatabase
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Forensic tests for Room migrations (MIGRATION_1_2 and MIGRATION_2_3)
 * and Android 15 foreground service/manifest compliance.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoAndroid15AndRoomAuditTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun roomMigrations1To4AndDataPreservationSucceedCleanly() {
        val dbFile = File(context.cacheDir, "migration_test.db")
        if (dbFile.exists()) dbFile.delete()

        // 1. Migrate DB through v1..v4
        val db = Room.databaseBuilder(context, UaoDatabase::class.java, dbFile.absolutePath)
            .addMigrations(UaoDatabase.MIGRATION_1_2, UaoDatabase.MIGRATION_2_3, UaoDatabase.MIGRATION_3_4, UaoDatabase.MIGRATION_4_5, UaoDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()

        assertNotNull(db.audioTrackDao())
        assertNotNull(db.presetDao())
        assertNotNull(db.artistProfileDao())
        assertNotNull(db.fingerprintHistoryDao())
        assertNotNull(db.v7AuditReportDao())
        db.close()

        // 2. Real SQLite v1 DB with pre-existing rows -> upgraded cleanly through MIGRATION_1_2 -> 2_3 -> 3_4
        val v1File = File(context.cacheDir, "migration_v1_to_v4.db")
        if (v1File.exists()) v1File.delete()
        val rawSqLite = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(v1File, null)
        rawSqLite.execSQL(
            """
            CREATE TABLE `audio_tracks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `displayName` TEXT NOT NULL, `filePath` TEXT NOT NULL, `sourceUri` TEXT NOT NULL, `format` TEXT NOT NULL, `codec` TEXT NOT NULL, `sampleRate` INTEGER NOT NULL, `bitDepth` INTEGER NOT NULL, `channels` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `sizeBytes` INTEGER NOT NULL, `sha256` TEXT NOT NULL, `folderCategory` TEXT NOT NULL, `isProcessed` INTEGER NOT NULL, `parentTrackId` INTEGER, `importedAt` INTEGER NOT NULL, `lastLufs` REAL, `lastTruePeakDb` REAL, `lastClippingCount` INTEGER)
            """.trimIndent()
        )
        rawSqLite.execSQL(
            """
            CREATE TABLE `operation_reports` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `moduleId` TEXT NOT NULL, `moduleTitle` TEXT NOT NULL, `inputName` TEXT NOT NULL, `inputPath` TEXT NOT NULL, `outputName` TEXT NOT NULL, `outputPath` TEXT NOT NULL, `status` TEXT NOT NULL, `summary` TEXT NOT NULL, `parametersJson` TEXT NOT NULL, `metricsBeforeJson` TEXT NOT NULL, `metricsAfterJson` TEXT NOT NULL, `fullReportJson` TEXT NOT NULL, `reportFilePath` TEXT NOT NULL, `errorMessage` TEXT NOT NULL, `timestamp` INTEGER NOT NULL)
            """.trimIndent()
        )
        rawSqLite.execSQL(
            """
            CREATE TABLE `presets` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `moduleId` TEXT NOT NULL, `description` TEXT NOT NULL, `parametersJson` TEXT NOT NULL, `isBuiltIn` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)
            """.trimIndent()
        )
        rawSqLite.execSQL(
            """
            INSERT INTO `audio_tracks` (`displayName`, `filePath`, `sourceUri`, `format`, `codec`, `sampleRate`, `bitDepth`, `channels`, `durationMs`, `sizeBytes`, `sha256`, `folderCategory`, `isProcessed`, `parentTrackId`, `importedAt`)
            VALUES ('legacy_v1.wav', '/tmp/legacy_v1.wav', '', 'WAV', 'PCM', 48000, 24, 2, 1000, 192044, 'abc123', 'MUSIC', 0, NULL, 1700000000)
            """.trimIndent()
        )
        rawSqLite.execSQL("PRAGMA user_version = 1")
        rawSqLite.close()

        val upgraded = Room.databaseBuilder(context, UaoDatabase::class.java, v1File.absolutePath)
            .addMigrations(UaoDatabase.MIGRATION_1_2, UaoDatabase.MIGRATION_2_3, UaoDatabase.MIGRATION_3_4, UaoDatabase.MIGRATION_4_5, UaoDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()
        val helperDb = upgraded.openHelper.writableDatabase
        val cursor = helperDb.query("SELECT displayName FROM audio_tracks WHERE sha256 = 'abc123'")
        assertTrue("Existing v1 audio_tracks row must survive migration 1->4", cursor.moveToFirst())
        assertEquals("legacy_v1.wav", cursor.getString(0))
        cursor.close()
        val fpCursor = helperDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='fingerprint_history'")
        assertTrue(fpCursor.moveToFirst())
        fpCursor.close()
        val repCursor = helperDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='v7_audit_reports'")
        assertTrue(repCursor.moveToFirst())
        repCursor.close()
        upgraded.close()
        dbFile.delete()
        v1File.delete()
    }

    @Test
    fun android15ManifestForegroundServicesDeclared() {
        val pm = context.packageManager
        val pkgInfo = pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_SERVICES)
        val services = pkgInfo.services ?: emptyArray()
        assertTrue("Services must be declared in AndroidManifest", services.isNotEmpty())

        val serviceClasses = services.map { it.name }
        assertTrue(
            "UaoPlaybackService must be declared",
            serviceClasses.any { it.contains("UaoPlaybackService") }
        )
        assertTrue(
            "UaoSystemCaptureService must be declared",
            serviceClasses.any { it.contains("UaoSystemCaptureService") }
        )
    }
}
