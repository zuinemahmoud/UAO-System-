package com.example.core.runtime

import android.content.Context
import android.os.Build
import com.example.core.ai.AIProviderManager
import com.example.core.ai.SecureKeyVault
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ErrorLogEntry(
    val timestampMs: Long,
    val formattedTime: String,
    val category: String,
    val message: String
)

/**
 * Thread-safe, bounded internal error & crash log store.
 * - Never writes unredacted API keys or Keystore secrets.
 * - Persists lightweight diagnostics under app filesDir so users can export them from Settings/About.
 */
object UaoErrorLogStore {

    private const val FILE_NAME = "uao_internal_error_log.txt"
    private const val MAX_ENTRIES = 80
    private val lock = Any()
    @Volatile
    private var crashHandlerInstalled = false

    fun installCrashHandler(context: Context) {
        if (crashHandlerInstalled) return
        val appCtx = context.applicationContext ?: context
        synchronized(lock) {
            if (crashHandlerInstalled) return
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    log(
                        context = appCtx,
                        category = "CRASH:${thread.name}",
                        message = throwable.message ?: throwable.javaClass.simpleName,
                        throwable = throwable
                    )
                }
                previous?.uncaughtException(thread, throwable)
            }
            crashHandlerInstalled = true
        }
    }

    fun log(
        context: Context?,
        category: String,
        message: String,
        throwable: Throwable? = null
    ) {
        val ctx = context?.applicationContext ?: return
        val ts = System.currentTimeMillis()
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val stackLine = throwable?.stackTraceToString()?.lineSequence()?.take(4)?.joinToString(" | ").orEmpty()
        val raw = buildString {
            append(message.trim().ifBlank { "Unknown error" })
            if (stackLine.isNotBlank()) append(" -> ").append(stackLine)
        }
        val redacted = redactAllSecrets(ctx, raw).replace('\n', ' ').take(480)
        val line = "$ts\t${sdf.format(Date(ts))}\t${category.trim().ifBlank { "RUNTIME" }}\t$redacted"

        synchronized(lock) {
            runCatching {
                val file = File(ctx.filesDir, FILE_NAME)
                val existing = if (file.exists()) file.readLines() else emptyList()
                val updated = (existing + line).takeLast(MAX_ENTRIES)
                file.writeText(updated.joinToString("\n") + "\n")
            }
        }
    }

    fun readEntries(context: Context): List<ErrorLogEntry> {
        val ctx = context.applicationContext ?: context
        synchronized(lock) {
            val file = File(ctx.filesDir, FILE_NAME)
            if (!file.exists()) return emptyList()
            return runCatching {
                file.readLines()
                    .filter { it.isNotBlank() }
                    .mapNotNull { line ->
                        val parts = line.split('\t', limit = 4)
                        if (parts.size < 4) null
                        else ErrorLogEntry(
                            timestampMs = parts[0].toLongOrNull() ?: 0L,
                            formattedTime = parts[1],
                            category = parts[2],
                            message = parts[3]
                        )
                    }
                    .asReversed()
            }.getOrDefault(emptyList())
        }
    }

    fun clear(context: Context) {
        val ctx = context.applicationContext ?: context
        synchronized(lock) {
            runCatching {
                val file = File(ctx.filesDir, FILE_NAME)
                if (file.exists()) file.delete()
            }
        }
    }

    fun exportReport(context: Context): String {
        val ctx = context.applicationContext ?: context
        val entries = readEntries(ctx)
        return buildString {
            appendLine("UAO SYSTEM — JOURNAL INTERNE D'ERREURS")
            appendLine("Appareil : ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT})")
            appendLine("Entrées (${entries.size}) :")
            if (entries.isEmpty()) {
                appendLine("(Aucune erreur enregistrée)")
            } else {
                entries.forEach { e ->
                    appendLine("[${e.formattedTime}] [${e.category}] ${e.message}")
                }
            }
        }
    }

    private fun redactAllSecrets(context: Context, input: String): String {
        val secrets = runCatching {
            val providerSecrets = AIProviderManager.listProviders(context).mapNotNull {
                SecureKeyVault.readSecret(context, AIProviderManager.secretSlotId(it.id))
            }
            val extra = listOf(
                SecureKeyVault.readSecret(context, AIProviderManager.ACOUSTID_SECRET_SLOT),
                SecureKeyVault.readSecret(context, AIProviderManager.WATERMARK_SECRET_SLOT)
            )
            providerSecrets + extra
        }.getOrDefault(emptyList())
        return SecureKeyVault.redactSecrets(input, secrets)
    }
}
