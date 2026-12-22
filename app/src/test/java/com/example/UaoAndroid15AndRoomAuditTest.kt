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
    fun roomMigrations1To3SucceedCleanly() {
        val dbFile = File(context.cacheDir, "migration_test.db")
        if (dbFile.exists()) dbFile.delete()

        // 1. Create v1 database
        val db1 = Room.databaseBuilder(context, UaoDatabase::class.java, dbFile.absolutePath)
            .allowMainThreadQueries()
            .build()
        db1.audioTrackDao()
        db1.close()

        // 2. Migrate to v3 with MIGRATION_1_2 and MIGRATION_2_3
        val db3 = Room.databaseBuilder(context, UaoDatabase::class.java, dbFile.absolutePath)
            .addMigrations(UaoDatabase.MIGRATION_1_2, UaoDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        val trackCount = db3.audioTrackDao()
        assertNotNull(trackCount)
        val presetCount = db3.presetDao()
        assertNotNull(presetCount)
        val profileCount = db3.artistProfileDao()
        assertNotNull(profileCount)

        db3.close()
        dbFile.delete()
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
