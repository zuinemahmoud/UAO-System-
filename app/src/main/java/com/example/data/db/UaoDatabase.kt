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
    val lastClippingCount: Long?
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

@Dao
interface AudioTrackDao {
    @Query("SELECT * FROM audio_tracks ORDER BY importedAt DESC")
    fun observeAll(): Flow<List<AudioTrackEntity>>

    @Query("SELECT * FROM audio_tracks WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): AudioTrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: AudioTrackEntity): Long

    @Query("UPDATE audio_tracks SET lastLufs = :lufs, lastTruePeakDb = :truePeak, lastClippingCount = :clips WHERE id = :id")
    suspend fun updateAnalysisSummary(id: Long, lufs: Double, truePeak: Double, clips: Long)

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

    @Query("SELECT COUNT(*) FROM presets")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: PresetEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entities: List<PresetEntity>)

    @Query("DELETE FROM presets WHERE id = :id AND isBuiltIn = 0")
    suspend fun deleteCustomById(id: Long)
}

@Database(
    entities = [AudioTrackEntity::class, OperationReportEntity::class, PresetEntity::class],
    version = 1,
    exportSchema = false
)
abstract class UaoDatabase : RoomDatabase() {
    abstract fun audioTrackDao(): AudioTrackDao
    abstract fun reportDao(): OperationReportDao
    abstract fun presetDao(): PresetDao

    companion object {
        @Volatile
        private var INSTANCE: UaoDatabase? = null

        fun getInstance(context: android.content.Context): UaoDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    UaoDatabase::class.java,
                    "uao_system_local.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
