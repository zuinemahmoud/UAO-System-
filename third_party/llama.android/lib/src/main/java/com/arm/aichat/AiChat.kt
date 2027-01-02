package com.arm.aichat

import android.content.Context
import android.os.Build
import com.arm.aichat.internal.InferenceEngineImpl
import java.io.File
import java.util.zip.ZipFile

/**
 * Diagnostic snapshot describing whether `libai-chat.so` (llama.cpp JNI) is actually
 * bundled in the APK or extracted on disk for the current device ABI.
 */
data class NativeLlmProbe(
    val libraryAvailable: Boolean,
    val presentOnDisk: Boolean,
    val presentInApkZip: Boolean,
    val matchedAbi: String?,
    val supportedAbis: List<String>,
    val nativeLibDir: String,
    val diagnosticMessage: String
)

/**
 * Main entry point for Arm's AI Chat library.
 */
object AiChat {
    private const val LIB_FILENAME = "libai-chat.so"

    /**
     * Get the inference engine single instance.
     */
    fun getInferenceEngine(context: Context) = InferenceEngineImpl.getInstance(context)

    /**
     * Resets the cached engine instance if its previous native library init ended in error.
     */
    fun resetIfFailedInit() = InferenceEngineImpl.resetIfUninitializedError()

    /**
     * Inspects nativeLibraryDir and the installed APK archive (handles extractNativeLibs=false)
     * without triggering System.loadLibrary crashes.
     */
    fun probeNativeLibrary(context: Context): NativeLlmProbe {
        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty().ifEmpty { listOf("unknown") }
        val libDir = context.applicationInfo?.nativeLibraryDir.orEmpty()
        val diskHit = libDir.isNotBlank() && File(libDir, LIB_FILENAME).let { it.exists() && it.isFile }

        var zipHit = false
        var matchedAbi: String? = null
        val sourceApk = context.applicationInfo?.sourceDir.orEmpty()
        if (sourceApk.isNotBlank()) {
            val apkFile = File(sourceApk)
            if (apkFile.exists() && apkFile.isFile) {
                runCatching {
                    ZipFile(apkFile).use { zip ->
                        for (abi in abis) {
                            if (zip.getEntry("lib/$abi/$LIB_FILENAME") != null) {
                                zipHit = true
                                matchedAbi = abi
                                break
                            }
                        }
                        if (!zipHit) {
                            val entries = zip.entries()
                            while (entries.hasMoreElements()) {
                                val name = entries.nextElement().name
                                if (name.startsWith("lib/") && name.endsWith("/$LIB_FILENAME")) {
                                    matchedAbi = name.removePrefix("lib/").substringBefore('/')
                                    break
                                }
                            }
                        }
                    }
                }
            }
        }

        val compatible = diskHit || zipHit
        val msg = when {
            diskHit -> "Moteur natif llama.cpp ($LIB_FILENAME) prêt sur disque."
            zipHit -> "Moteur natif llama.cpp ($LIB_FILENAME) embarqué dans l'APK pour $matchedAbi."
            matchedAbi != null -> "Incompatibilité ABI : $LIB_FILENAME compilé pour $matchedAbi mais l'appareil supporte ${abis.joinToString(", ")}."
            else -> "Moteur natif llama.cpp ($LIB_FILENAME) absent de cet APK (build sans NDK/CMake). Compilez via GitHub Actions ou NDK local pour charger des modèles GGUF dans UAO, ou utilisez PrivateLM."
        }

        return NativeLlmProbe(
            libraryAvailable = compatible,
            presentOnDisk = diskHit,
            presentInApkZip = zipHit,
            matchedAbi = matchedAbi,
            supportedAbis = abis,
            nativeLibDir = libDir,
            diagnosticMessage = msg
        )
    }
}
