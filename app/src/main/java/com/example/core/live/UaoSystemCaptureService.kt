package com.example.core.live

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.core.audio.WavCodec
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class SystemCaptureStatus(
    val isCapturing: Boolean = false,
    val apiSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
    val sampleRate: Int = 48000,
    val framesCaptured: Long = 0L,
    val monitorOutput: Boolean = false,
    val activeOutputPath: String? = null,
    val error: String? = null
)

/**
 * Android 10+ (API 29+) System LIVE Audio Capture service powered by [AudioPlaybackCaptureConfiguration].
 * Captures app/media playback audio in real time through [LiveAudioPlayer.dspChain],
 * feeds live Spectrum/Peak/Correlation meters, optionally monitors with DSP applied,
 * and writes clean non-destructive PCM WAV recordings when an output target is provided.
 */
class UaoSystemCaptureService : Service() {

    private var serviceScope: CoroutineScope? = null
    private var captureJob: Job? = null
    private var mediaProjection: MediaProjection? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCaptureInternal()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            _status.value = _status.value.copy(
                isCapturing = false,
                apiSupported = false,
                error = "System LIVE AudioPlaybackCapture requires Android 10 (API 29+)."
            )
            stopSelf()
            return START_NOT_STICKY
        }

        val hasRecordPerm = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasRecordPerm) {
            _status.value = _status.value.copy(
                isCapturing = false,
                error = "RECORD_AUDIO runtime permission required for System LIVE capture."
            )
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        val outputPath = intent?.getStringExtra(EXTRA_OUTPUT_PATH)
        val monitorOut = intent?.getBooleanExtra(EXTRA_MONITOR, false) ?: false

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            _status.value = _status.value.copy(
                isCapturing = false,
                error = "MediaProjection authorization was not granted."
            )
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel(this)
        val notif = buildNotification("Capturing System Audio via LIVE DSP")
        try {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } catch (t: Throwable) {
            _status.value = _status.value.copy(isCapturing = false, error = t.message ?: "Foreground projection failed")
            stopSelf()
            return START_NOT_STICKY
        }

        startCaptureLoop(resultCode, resultData, outputPath, monitorOut)
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startCaptureLoop(resultCode: Int, resultData: Intent, outputPath: String?, monitorOut: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        captureJob?.cancel()
        serviceScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        serviceScope = scope

        captureJob = scope.launch {
            var recorder: AudioRecord? = null
            var monitorTrack: AudioTrack? = null
            var wavWriter: WavCodec.StreamingWavWriter? = null
            try {
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val projection = mpm.getMediaProjection(resultCode, resultData)
                    ?: throw IllegalStateException("MediaProjection returned null")
                mediaProjection = projection

                val sr = 48000
                LiveAudioPlayer.dspChain.setSampleRate(sr)

                val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()

                val minBuf = AudioRecord.getMinBufferSize(
                    sr,
                    AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)
                val bufBytes = minBuf * 2

                recorder = AudioRecord.Builder()
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufBytes)
                    .setAudioPlaybackCaptureConfig(config)
                    .build()

                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("AudioRecord playback capture failed to initialize")
                }

                if (monitorOut) {
                    val outMin = AudioTrack.getMinBufferSize(
                        sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
                    ).coerceAtLeast(4096)
                    monitorTrack = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setSampleRate(sr)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .build()
                        )
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .setBufferSizeInBytes(outMin * 2)
                        .build()
                    monitorTrack.play()
                }

                val outFile = outputPath?.takeIf { it.isNotBlank() }?.let { File(it) }
                if (outFile != null) {
                    outFile.parentFile?.mkdirs()
                    wavWriter = WavCodec.StreamingWavWriter(outFile, sr, 2, 16, dither = false)
                }

                val chunkFrames = 512
                val shortBuf = ShortArray(chunkFrames * 2)
                val floatStereo = FloatArray(chunkFrames * 2)
                val doubleStereo = DoubleArray(chunkFrames * 2)
                var totalFrames = 0L
                var lastUiNs = 0L

                recorder.startRecording()
                _status.value = SystemCaptureStatus(
                    isCapturing = true,
                    apiSupported = true,
                    sampleRate = sr,
                    framesCaptured = 0L,
                    monitorOutput = monitorOut,
                    activeOutputPath = outFile?.absolutePath,
                    error = null
                )

                while (isActive) {
                    val readShorts = recorder.read(shortBuf, 0, shortBuf.size)
                    if (readShorts <= 0) {
                        delay(10)
                        continue
                    }
                    val frames = readShorts / 2
                    for (i in 0 until frames * 2) {
                        floatStereo[i] = shortBuf[i] / 32768f
                    }
                    val nowNs = System.nanoTime()
                    val emitUi = (nowNs - lastUiNs) >= 40_000_000L
                    LiveAudioPlayer.dspChain.processInterleaved(floatStereo, frames, channels = 2, publishTelemetry = emitUi)

                    if (monitorTrack != null || wavWriter != null) {
                        for (i in 0 until frames * 2) {
                            val clamped = floatStereo[i].coerceIn(-1f, 1f)
                            doubleStereo[i] = clamped.toDouble()
                            if (monitorTrack != null) {
                                shortBuf[i] = (if (clamped < 0f) clamped * 32768f else clamped * 32767f)
                                    .toInt().coerceIn(-32768, 32767).toShort()
                            }
                        }
                        monitorTrack?.write(shortBuf, 0, frames * 2)
                        wavWriter?.writeInterleaved(doubleStereo, frames)
                    }

                    totalFrames += frames
                    if (emitUi) {
                        lastUiNs = nowNs
                        LiveAudioPlayer.publishExternalTelemetry(LiveAudioPlayer.dspChain.latestTelemetry)
                        _status.value = _status.value.copy(framesCaptured = totalFrames)
                    }
                }
            } catch (_: CancellationException) {
                // Normal stop
            } catch (t: Throwable) {
                _status.value = _status.value.copy(
                    isCapturing = false,
                    error = t.message ?: "System capture stopped with error"
                )
            } finally {
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                runCatching { monitorTrack?.pause() }
                runCatching { monitorTrack?.flush() }
                runCatching { monitorTrack?.release() }
                runCatching { wavWriter?.close() }
                runCatching { mediaProjection?.stop() }
                mediaProjection = null
                _status.value = _status.value.copy(isCapturing = false)
                onCaptureFinishedCallback?.invoke(_status.value.activeOutputPath)
            }
        }
    }

    private fun stopCaptureInternal() {
        captureJob?.cancel()
        captureJob = null
        serviceScope?.cancel()
        serviceScope = null
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        _status.value = _status.value.copy(isCapturing = false)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        stopSelf()
    }

    private fun buildNotification(text: String): Notification {
        val launchPi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getService(
            this, 3,
            Intent(this, UaoSystemCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder.setContentTitle("UAO System LIVE")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(launchPi)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Stop Capture", stopPi).build())
            .build()
    }

    override fun onDestroy() {
        captureJob?.cancel()
        serviceScope?.cancel()
        runCatching { mediaProjection?.stop() }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "uao_system_capture"
        const val NOTIF_ID = 4403
        const val ACTION_START = "com.example.uao.action.START_SYSTEM_CAPTURE"
        const val ACTION_STOP = "com.example.uao.action.STOP_SYSTEM_CAPTURE"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_OUTPUT_PATH = "output_path"
        const val EXTRA_MONITOR = "monitor"

        private val _status = MutableStateFlow(SystemCaptureStatus())
        val status: StateFlow<SystemCaptureStatus> = _status.asStateFlow()

        @Volatile
        var onCaptureFinishedCallback: ((String?) -> Unit)? = null

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    nm.createNotificationChannel(
                        NotificationChannel(CHANNEL_ID, "UAO System LIVE Capture", NotificationManager.IMPORTANCE_LOW).apply {
                            description = "AudioPlaybackCapture projection session status"
                        }
                    )
                }
            }
        }

        fun start(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            outputWavFile: File?,
            monitorOutput: Boolean = false
        ) {
            val intent = Intent(context, UaoSystemCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
                putExtra(EXTRA_OUTPUT_PATH, outputWavFile?.absolutePath ?: "")
                putExtra(EXTRA_MONITOR, monitorOutput)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(Intent(context, UaoSystemCaptureService::class.java).setAction(ACTION_STOP))
            }
        }
    }
}
