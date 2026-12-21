package com.example

import android.app.Application
import com.example.core.playback.AbAudioPlayer
import com.example.core.storage.UaoStorageManager
import com.example.data.UaoRepository
import com.example.data.db.UaoDatabase
import com.example.data.prefs.SettingsStore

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

    override fun onCreate() {
        super.onCreate()
        storageManager = UaoStorageManager(this)
        database = UaoDatabase.getInstance(this)
        repository = UaoRepository(database, storageManager)
        settingsStore = SettingsStore(this)
        audioPlayer = AbAudioPlayer(this)
        com.example.core.live.LiveAudioPlayer.onPlaybackStarting = {
            audioPlayer.stop()
        }
    }
}
