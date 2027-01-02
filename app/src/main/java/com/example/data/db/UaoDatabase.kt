package com.example.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "audio_tracks")
data class AudioTrackEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val displayName: String,
    val filePath: String,
    val sourceUri: String,
    val format: String,
    val codec: String,
    val sampleRate: Int,
    val bitDepth: Int,
    val channels: Int,
    val durationMs: Long,
    val sizeBytes: Long,
    val sha256: String,
    val folderCategory: String,
    val isProcessed: Boolean,
    val parentTrackId: Long?,
    val importedAt: Long,
    val lastLufs: Double?,
    val lastTruePeakDb: Double?,
    val lastClippingCount: Long?,
    val artist: String = "",
    val album: String = "",
    val genre: String = "",
    val isFavorite: Boolean = false,
    val lastPlayedAt: Long = 0L,
    val playCount: Int = 0
)

@Entity(tableName = "operation_reports")
data class OperationReportEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val moduleId: String,
    val moduleTitle: String,
    val inputName: String,
    val inputPath: String,
    val outputName: String,
    val outputPath: String,
    val status: String, // SUCCESS, ERROR, CANCELED
    val summary: String,
    val parametersJson: String,
    val metricsBeforeJson: String,
    val metricsAfterJson: String,
    val fullReportJson: String,
    val reportFilePath: String,
    val errorMessage: String,
    val timestamp: Long
)

@Entity(tableName = "presets")
data class PresetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val moduleId: String, // analyze, cleaning, master, enhance, export
    val description: String,
    val parametersJson: String,
    val isBuiltIn: Boolean,
    val updatedAt: Long
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val coverUri: String = ""
)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "trackId"],
    indices = [Index("trackId")]
)
data class PlaylistTrackCrossRef(
    val playlistId: Long,
    val trackId: Long,
    val addedAt: Long = System.currentTimeMillis(),
    val position: Int = 0
)

@Entity(
    tableName = "watched_folders",
    indices = [Index(value = ["treeUri"], unique = true)]
)
data class WatchedFolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val treeUri: String,
    val displayName: String,
    val addedAt: Long = System.currentTimeMillis(),
    val lastScannedAt: Long = 0L
)

@Entity(tableName = "artist_profiles")
data class ArtistProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileName: String,
    val artistName: String = "",
    val stageName: String = "",
    val legalName: String = "",
    val studio: String = "",
    val label: String = "",
    val copyright: String = "",
    val rightsOwner: String = "",
    val country: String = "",
    val city: String = "",
    val year: String = "",
    val primaryGenre: String = "",
    val secondaryGenres: String = "",
    val defaultAlbum: String = "",
    val composer: String = "",
    val producer: String = "",
    val masteringEngineer: String = "",
    val comment: String = "",
    val signature: String = "",
    val language: String = "fr",
    val defaultArtworkUri: String = "",
    val musicBrainzArtistId: String = "",
    val isDefault: Boolean = false,
    val isReferencePreset: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "fingerprint_history")
data class FingerprintHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: String,
    val fileName: String,
    val filePath: String,
    val fileSha256: String,
    val compactCode: String,
    val localSignatureHex: String,
    val durationMs: Long,
    val acoustId: String = "",
    val musicBrainzRecordingId: String = "",
    val mfthReferenceProtected: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "v7_audit_reports")
data class V7AuditReportEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val reportId: String,
    val jobId: String,
    val sourceFileName: String,
    val finalStatus: String,
    val sectionCount: Int,
    val canonicalMasterPath: String = "",
    val canonicalMasterSha256: String = "",
    val jsonPath: String = "",
    val txtPath: String = "",
    val pdfPath: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface AudioTrackDao {
    @Query("SELECT * FROM audio_tracks ORDER BY importedAt DESC")
    fun observeAll(): Flow<List<AudioTrackEntity>>

    @Query("SELECT * FROM audio_tracks WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): AudioTrackEntity?

    @Query("SELECT * FROM audio_tracks WHERE sha256 = :hash LIMIT 1")
    suspend fun findBySha256(hash: String): AudioTrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: AudioTrackEntity): Long

    @Query("UPDATE audio_tracks SET lastLufs = :lufs, lastTruePeakDb = :truePeak, lastClippingCount = :clips WHERE id = :id")
    suspend fun updateAnalysisSummary(id: Long, lufs: Double, truePeak: Double, clips: Long)

    @Query("UPDATE audio_tracks SET isFavorite = :isFavorite WHERE id = :id")
    suspend fun updateFavorite(id: Long, isFavorite: Boolean)

    @Query("UPDATE audio_tracks SET lastPlayedAt = :playedAt, playCount = playCount + 1 WHERE id = :id")
    suspend fun recordPlayed(id: Long, playedAt: Long)

    @Query("UPDATE audio_tracks SET artist = :artist, album = :album, genre = :genre WHERE id = :id")
    suspend fun updateMetadataFields(id: Long, artist: String, album: String, genre: String)

    @Query("DELETE FROM audio_tracks WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface OperationReportDao {
    @Query("SELECT * FROM operation_reports ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<OperationReportEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: OperationReportEntity): Long

    @Query("DELETE FROM operation_reports WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM operation_reports")
    suspend fun clearAll()
}

@Dao
interface PresetDao {
    @Query("SELECT * FROM presets ORDER BY isBuiltIn DESC, moduleId ASC, name ASC")
    fun observeAll(): Flow<List<PresetEntity>>

    @Query("SELECT * FROM presets ORDER BY isBuiltIn DESC, moduleId ASC, name ASC")
    suspend fun getAllOnce(): List<PresetEntity>

    @Query("SELECT COUNT(*) FROM presets")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: PresetEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entities: List<PresetEntity>)

    @Query("DELETE FROM presets WHERE id = :id AND isBuiltIn = 0")
    suspend fun deleteCustomById(id: Long)
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists WHERE id = :id LIMIT 1")
    suspend fun getPlaylistById(id: Long): PlaylistEntity?

    @Query("SELECT trackId FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC, addedAt ASC")
    fun observeTrackIds(playlistId: Long): Flow<List<Long>>

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC, addedAt ASC")
    suspend fun getPlaylistRefsOnce(playlistId: Long): List<PlaylistTrackCrossRef>

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun maxPosition(playlistId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(entity: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :name, description = :description WHERE id = :playlistId")
    suspend fun renamePlaylist(playlistId: Long, name: String, description: String)

    @Query("UPDATE playlists SET coverUri = :coverUri WHERE id = :playlistId")
    suspend fun updatePlaylistCover(playlistId: Long, coverUri: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addTrackToPlaylist(ref: PlaylistTrackCrossRef)

    @Query("UPDATE playlist_tracks SET position = :position WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun updateTrackPosition(playlistId: Long, trackId: Long, position: Int)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun removeTrackFromPlaylist(playlistId: Long, trackId: Long)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun clearPlaylistTracks(playlistId: Long)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylistById(id: Long)
}

@Dao
interface WatchedFolderDao {
    @Query("SELECT * FROM watched_folders ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<WatchedFolderEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: WatchedFolderEntity): Long

    @Query("UPDATE watched_folders SET lastScannedAt = :timestamp WHERE id = :id")
    suspend fun markScanned(id: Long, timestamp: Long)

    @Query("DELETE FROM watched_folders WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface ArtistProfileDao {
    @Query("SELECT * FROM artist_profiles ORDER BY isDefault DESC, isReferencePreset DESC, profileName ASC")
    fun observeAll(): Flow<List<ArtistProfileEntity>>

    @Query("SELECT COUNT(*) FROM artist_profiles")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ArtistProfileEntity): Long

    @Query("UPDATE artist_profiles SET isDefault = 0")
    suspend fun clearDefaultFlags()

    @Query("UPDATE artist_profiles SET isDefault = 1 WHERE id = :id")
    suspend fun setDefaultFlag(id: Long)

    @Query("DELETE FROM artist_profiles WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface FingerprintHistoryDao {
    @Query("SELECT * FROM fingerprint_history ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<FingerprintHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: FingerprintHistoryEntity): Long

    @Query("SELECT * FROM fingerprint_history WHERE fileSha256 = :sha256 LIMIT 1")
    suspend fun findBySha256(sha256: String): FingerprintHistoryEntity?

    @Query("DELETE FROM fingerprint_history WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface V7AuditReportDao {
    @Query("SELECT * FROM v7_audit_reports ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<V7AuditReportEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: V7AuditReportEntity): Long

    @Query("DELETE FROM v7_audit_reports WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Entity(tableName = "batch_queue_items")
data class BatchQueueItemEntity(
    @PrimaryKey val trackId: Long,
    val displayName: String,
    val moduleName: String,
    val status: String,
    val progress: Float,
    val outputPath: String,
    val message: String,
    val position: Int,
    val updatedAt: Long
)

@Dao
interface BatchQueueDao {
    @Query("SELECT * FROM batch_queue_items ORDER BY position ASC")
    fun observeAll(): Flow<List<BatchQueueItemEntity>>

    @Query("SELECT * FROM batch_queue_items ORDER BY position ASC")
    suspend fun getAll(): List<BatchQueueItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<BatchQueueItemEntity>)

    @Query("DELETE FROM batch_queue_items")
    suspend fun clearAll()
}

@Database(
    entities = [
        AudioTrackEntity::class,
        OperationReportEntity::class,
        PresetEntity::class,
        PlaylistEntity::class,
        PlaylistTrackCrossRef::class,
        WatchedFolderEntity::class,
        ArtistProfileEntity::class,
        FingerprintHistoryEntity::class,
        V7AuditReportEntity::class,
        BatchQueueItemEntity::class
    ],
    version = 6,
    exportSchema = true
)
abstract class UaoDatabase : RoomDatabase() {
    abstract fun audioTrackDao(): AudioTrackDao
    abstract fun reportDao(): OperationReportDao
    abstract fun presetDao(): PresetDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun watchedFolderDao(): WatchedFolderDao
    abstract fun artistProfileDao(): ArtistProfileDao
    abstract fun fingerprintHistoryDao(): FingerprintHistoryDao
    abstract fun v7AuditReportDao(): V7AuditReportDao
    abstract fun batchQueueDao(): BatchQueueDao

    companion object {
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playlists` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playlist_tracks` (
                        `playlistId` INTEGER NOT NULL,
                        `trackId` INTEGER NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`playlistId`, `trackId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_playlist_tracks_trackId` ON `playlist_tracks` (`trackId`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `watched_folders` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `treeUri` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        `lastScannedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_watched_folders_treeUri` ON `watched_folders` (`treeUri`)"
                )
            }
        }

        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `artist_profiles` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `profileName` TEXT NOT NULL,
                        `artistName` TEXT NOT NULL,
                        `stageName` TEXT NOT NULL,
                        `legalName` TEXT NOT NULL,
                        `studio` TEXT NOT NULL,
                        `label` TEXT NOT NULL,
                        `copyright` TEXT NOT NULL,
                        `rightsOwner` TEXT NOT NULL,
                        `country` TEXT NOT NULL,
                        `city` TEXT NOT NULL,
                        `year` TEXT NOT NULL,
                        `primaryGenre` TEXT NOT NULL,
                        `secondaryGenres` TEXT NOT NULL,
                        `defaultAlbum` TEXT NOT NULL,
                        `composer` TEXT NOT NULL,
                        `producer` TEXT NOT NULL,
                        `masteringEngineer` TEXT NOT NULL,
                        `comment` TEXT NOT NULL,
                        `signature` TEXT NOT NULL,
                        `language` TEXT NOT NULL,
                        `defaultArtworkUri` TEXT NOT NULL,
                        `musicBrainzArtistId` TEXT NOT NULL,
                        `isDefault` INTEGER NOT NULL,
                        `isReferencePreset` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `fingerprint_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `profileId` TEXT NOT NULL,
                        `fileName` TEXT NOT NULL,
                        `filePath` TEXT NOT NULL,
                        `fileSha256` TEXT NOT NULL,
                        `compactCode` TEXT NOT NULL,
                        `localSignatureHex` TEXT NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `acoustId` TEXT NOT NULL,
                        `musicBrainzRecordingId` TEXT NOT NULL,
                        `mfthReferenceProtected` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `v7_audit_reports` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `reportId` TEXT NOT NULL,
                        `jobId` TEXT NOT NULL,
                        `sourceFileName` TEXT NOT NULL,
                        `finalStatus` TEXT NOT NULL,
                        `sectionCount` INTEGER NOT NULL,
                        `canonicalMasterPath` TEXT NOT NULL,
                        `canonicalMasterSha256` TEXT NOT NULL,
                        `jsonPath` TEXT NOT NULL,
                        `txtPath` TEXT NOT NULL,
                        `pdfPath` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `audio_tracks` ADD COLUMN `artist` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `audio_tracks` ADD COLUMN `album` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `audio_tracks` ADD COLUMN `genre` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `audio_tracks` ADD COLUMN `isFavorite` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `audio_tracks` ADD COLUMN `lastPlayedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `audio_tracks` ADD COLUMN `playCount` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `playlists` ADD COLUMN `coverUri` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `playlist_tracks` ADD COLUMN `position` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `batch_queue_items` (
                        `trackId` INTEGER NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `moduleName` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `progress` REAL NOT NULL,
                        `outputPath` TEXT NOT NULL,
                        `message` TEXT NOT NULL,
                        `position` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`trackId`)
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var INSTANCE: UaoDatabase? = null

        fun getInstance(context: android.content.Context): UaoDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    UaoDatabase::class.java,
                    "uao_system_local.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .build().also { INSTANCE = it }
            }
        }
    }
}
