package com.example.core.security

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest

/**
 * Security utilities enforcing UAO System file integrity rules:
 * - Path traversal prevention
 * - Symlink escape checks
 * - Filename sanitization
 * - Atomic temp-to-final writes
 * - Streaming SHA-256 hashing (low RAM)
 */
object PathSecurity {

    private val UNSAFE_NAME_CHARS = Regex("[^A-Za-z0-9._\\- ]")
    private val MULTI_DOT = Regex("\\.{2,}")
    private const val HASH_BUFFER_SIZE = 32 * 1024

    fun sanitizeFileName(raw: String, fallback: String = "audio_file"): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace("\u0000", "")
            .replace(MULTI_DOT, "_")
            .replace(UNSAFE_NAME_CHARS, "_")
            .trim()
            .trimStart('.')
        return if (base.isEmpty()) fallback else base.take(120)
    }

    fun sanitizeBaseName(raw: String, fallback: String = "audio"): String {
        val safe = sanitizeFileName(raw, fallback)
        val dot = safe.lastIndexOf('.')
        val stem = if (dot > 0) safe.substring(0, dot) else safe
        return stem.ifBlank { fallback }.take(80)
    }

    /**
     * Ensures [candidate] resolves strictly within [rootDir] and rejects symlink escapes.
     */
    @Throws(SecurityException::class)
    fun requireInsideRoot(rootDir: File, candidate: File): File {
        val canonicalRoot = rootDir.canonicalFile
        val canonicalTarget = candidate.canonicalFile
        val rootPath = canonicalRoot.path.trimEnd(File.separatorChar) + File.separatorChar
        if (canonicalTarget.path != canonicalRoot.path && !canonicalTarget.path.startsWith(rootPath)) {
            throw SecurityException("Path traversal blocked: ${candidate.name}")
        }
        return canonicalTarget
    }

    fun resolveSafeChild(rootDir: File, fileName: String): File {
        val safeName = sanitizeFileName(fileName)
        val candidate = File(rootDir, safeName)
        if (isSymbolicLink(candidate)) {
            throw SecurityException("Symbolic link target rejected: $safeName")
        }
        return requireInsideRoot(rootDir, candidate)
    }

    fun isSymbolicLink(file: File): Boolean {
        return try {
            val parent = file.parentFile ?: return false
            if (!file.exists()) return false
            val canonicalParent = parent.canonicalFile
            val canonicalFile = file.canonicalFile
            val expected = File(canonicalParent, file.name)
            canonicalFile.path != expected.path
        } catch (_: IOException) {
            true
        }
    }

    /**
     * Prevents ever overwriting the source file or any existing original.
     * Generates a unique sibling filename if [desired] already exists.
     */
    fun uniqueNonOverwritingFile(directory: File, desiredName: String): File {
        val safe = sanitizeFileName(desiredName)
        var target = resolveSafeChild(directory, safe)
        if (!target.exists()) return target
        val dot = safe.lastIndexOf('.')
        val stem = if (dot > 0) safe.substring(0, dot) else safe
        val ext = if (dot > 0) safe.substring(dot) else ""
        var counter = 1
        while (target.exists() && counter < 9999) {
            target = resolveSafeChild(directory, "${stem}_${counter}${ext}")
            counter++
        }
        return target
    }

    /**
     * Writes via a temp file inside [tempDir] and atomically moves/renames into [finalTarget].
     * Guarantees [finalTarget] is never left half-written if interrupted or canceled.
     */
    fun atomicCommit(tempFile: File, finalTarget: File, rootGuard: File) {
        requireInsideRoot(rootGuard, finalTarget)
        if (finalTarget.exists()) {
            throw IllegalStateException("Refusing to overwrite existing file: ${finalTarget.name}")
        }
        finalTarget.parentFile?.mkdirs()
        if (tempFile.renameTo(finalTarget)) return
        // Cross-directory fallback with clean rollback
        try {
            tempFile.inputStream().use { input ->
                finalTarget.outputStream().use { output ->
                    input.copyTo(output, bufferSize = HASH_BUFFER_SIZE)
                    output.flush()
                }
            }
            if (!tempFile.delete()) {
                tempFile.deleteOnExit()
            }
        } catch (e: Exception) {
            if (finalTarget.exists()) finalTarget.delete()
            throw e
        }
    }

    /**
     * Streaming SHA-256 hash to handle large audio files safely on low-RAM devices.
     */
    fun sha256(file: File): String {
        if (!file.exists() || !file.isFile) return ""
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(HASH_BUFFER_SIZE)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
