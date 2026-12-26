package com.example

import android.app.Application
import com.example.core.ai.ModelOrchestrator
import com.example.core.playback.AbAudioPlayer
import com.example.core.storage.UaoStorageManager
import com.example.data.UaoRepository
import com.example.data.db.UaoDatabase
import com.example.data.prefs.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class UaoApplication : Application() {
    lateinit var storageManager: UaoStorageManager
        private set
    lateinit var database: UaoDatabase
        private set
    lateinit var repository: UaoRepository
        private set
    lateinit var settingsStore: SettingsStore
        private set
    lateinit var audioPlayer: AbAudioPlayer
        private set
    lateinit var audioProcessingService: com.example.core.architecture.LocalAudioProcessingService
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        storageManager = UaoStorageManager(this)
        database = UaoDatabase.getInstance(this)
        repository = UaoRepository(database, storageManager)
        settingsStore = SettingsStore(this)
        audioPlayer = AbAudioPlayer(this)
        audioProcessingService = com.example.core.service.DefaultLocalAudioProcessingService(storageManager)
        com.example.core.live.LiveAudioPlayer.onPlaybackStarting = {
            audioPlayer.stop()
        }
        com.example.core.playback.UaoPlaybackService.onTogglePauseCallback = {
            audioPlayer.togglePause()
        }
        com.example.core.playback.UaoPlaybackService.onStopCallback = {
            audioPlayer.stop()
        }
        com.example.core.playback.UaoPlaybackService.onSeekCallback = { posMs ->
            audioPlayer.seekTo(posMs)
        }
        com.example.core.autopilot.DeviceThermalMonitor.startMonitoring(this)
        appScope.launch {
            ModelOrchestrator.ensureBundledAssetsInstalled(
                this@UaoApplication,
                storageManager.modelsDir,
                storageManager.tempDir
            )
            storageManager.cleanupStaleTempFiles()
            storageManager.cleanupAiTempArtifacts(maxAgeMs = 6L * 60L * 60L * 1000L)
            ModelOrchestrator.cleanupUnusedTempDownloads(storageManager.tempDir, maxAgeMs = 24L * 60L * 60L * 1000L)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        com.example.core.ai.LocalLlmRuntimeEngine.releaseMemoryOnTrim(this, level)
    }
}
