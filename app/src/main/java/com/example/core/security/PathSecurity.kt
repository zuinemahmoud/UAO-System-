package com.example.core.security

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Security utilities enforcing UAO System file integrity rules:
 * - Path traversal prevention
 * - Symlink escape checks (including dangling symlinks and parent directories)
 * - Filename sanitization
 * - Strictly separated non-overwriting creation vs controlled atomic replacement & checkpoints
 * - Backup-and-restore rollback on move/copy failure
 * - Streaming SHA-256 hashing (low RAM)
 */
object PathSecurity {

    enum class CommitMode {
        CREATE_WITHOUT_OVERWRITE,
        REPLACE_CONTROLLED_FILE
    }

    internal fun interface AtomicMover {
        fun tryMove(src: File, dst: File, replaceExisting: Boolean): Boolean
    }

    private val defaultMover = AtomicMover { src, dst, replaceExisting ->
        val options = if (replaceExisting) {
            arrayOf(StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } else {
            arrayOf(StandardCopyOption.ATOMIC_MOVE)
        }
        try {
            Files.move(src.toPath(), dst.toPath(), *options)
            true
        } catch (_: AtomicMoveNotSupportedException) {
            false
        }
    }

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
        if (base.isEmpty()) return fallback
        if (base.length <= 120) return base
        val dot = base.lastIndexOf('.')
        if (dot in 1 until base.length - 1) {
            val ext = base.substring(dot).take(16)
            val stemMax = (120 - ext.length).coerceAtLeast(8)
            val stem = base.substring(0, dot).take(stemMax).trimEnd('_', '.', ' ')
            if (stem.isNotEmpty()) return "$stem$ext"
        }
        return base.take(120)
    }

    fun sanitizeBaseName(raw: String, fallback: String = "audio"): String {
        val safe = sanitizeFileName(raw, fallback)
        val dot = safe.lastIndexOf('.')
        val stem = if (dot > 0) safe.substring(0, dot) else safe
        return stem.ifBlank { fallback }.take(80)
    }

    /**
     * Ensures [candidate] resolves strictly within [rootDir] and rejects symlink escapes
     * on [candidate] or any intermediate directory component beneath [rootDir].
     */
    @Throws(SecurityException::class)
    fun requireInsideRoot(rootDir: File, candidate: File): File {
        if (Files.isSymbolicLink(rootDir.toPath())) {
            throw SecurityException("Symbolic link root directory rejected: ${rootDir.name}")
        }
        if (isSymbolicLink(candidate)) {
            throw SecurityException("Symbolic link target rejected: ${candidate.name}")
        }
        val canonicalRoot = rootDir.canonicalFile
        val canonicalTarget = candidate.canonicalFile
        val rootPath = canonicalRoot.path.trimEnd(File.separatorChar) + File.separatorChar
        if (canonicalTarget.path != canonicalRoot.path && !canonicalTarget.path.startsWith(rootPath)) {
            throw SecurityException("Path traversal blocked: ${candidate.name}")
        }
        // Check intermediate components between rootDir and candidate for symlinks
        var cur: File? = candidate.parentFile
        while (cur != null && cur.canonicalFile != canonicalRoot) {
            if (Files.isSymbolicLink(cur.toPath())) {
                throw SecurityException("Symbolic link ancestor rejected: ${cur.name}")
            }
            cur = cur.parentFile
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
            if (Files.isSymbolicLink(file.toPath())) return true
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
     * Generates a unique sibling filename if [desiredName] already exists.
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
     * Strictly creates a new file without ever overwriting an existing target.
     * Validates canonical paths, rejects symlinks and self-commits, and never leaves a half-written target.
     */
    fun atomicCreateNew(
        tempFile: File,
        finalTarget: File,
        rootGuard: File,
        validator: ((File) -> Unit)? = null
    ) {
        commitInternal(
            tempFile = tempFile,
            finalTarget = finalTarget,
            rootGuard = rootGuard,
            mode = CommitMode.CREATE_WITHOUT_OVERWRITE,
            validator = validator,
            mover = defaultMover
        )
    }

    /**
     * Controlled atomic replacement for temporary outputs or checkpoint files.
     * Never deletes [finalTarget] before [tempFile] is validated and staged on the destination filesystem.
     */
    fun atomicReplaceControlled(
        tempFile: File,
        finalTarget: File,
        rootGuard: File,
        validator: ((File) -> Unit)? = null
    ) {
        commitInternal(
            tempFile = tempFile,
            finalTarget = finalTarget,
            rootGuard = rootGuard,
            mode = CommitMode.REPLACE_CONTROLLED_FILE,
            validator = validator,
            mover = defaultMover
        )
    }

    /**
     * Safe checkpoint persistence helper preserving the prior valid checkpoint on any I/O failure.
     */
    fun commitCheckpoint(
        tempFile: File,
        checkpointTarget: File,
        tempRoot: File,
        validator: ((File) -> Unit)? = null
    ) {
        requireInsideRoot(tempRoot, tempFile)
        atomicReplaceControlled(
            tempFile = tempFile,
            finalTarget = checkpointTarget,
            rootGuard = tempRoot,
            validator = validator
        )
    }

    /**
     * Backwards-compatible safe atomic commit (defaults to controlled replacement).
     * Never pre-deletes [finalTarget] before validation, atomic rename, or verified backup-and-swap.
     */
    fun atomicCommit(tempFile: File, finalTarget: File, rootGuard: File) {
        atomicReplaceControlled(tempFile, finalTarget, rootGuard)
    }

    internal fun atomicCommitForTest(
        tempFile: File,
        finalTarget: File,
        rootGuard: File,
        mode: CommitMode,
        validator: ((File) -> Unit)? = null,
        mover: AtomicMover = defaultMover
    ) {
        commitInternal(tempFile, finalTarget, rootGuard, mode, validator, mover)
    }

    private fun commitInternal(
        tempFile: File,
        finalTarget: File,
        rootGuard: File,
        mode: CommitMode,
        validator: ((File) -> Unit)?,
        mover: AtomicMover
    ) {
        if (isSymbolicLink(tempFile)) {
            throw SecurityException("Symbolic link temp file rejected: ${tempFile.name}")
        }
        val canonicalTarget = requireInsideRoot(rootGuard, finalTarget)
        val canonicalTemp = tempFile.canonicalFile
        if (canonicalTemp.path == canonicalTarget.path) {
            throw SecurityException("Refusing atomicCommit where tempFile resolves to finalTarget: ${finalTarget.name}")
        }
        if (!tempFile.exists() || !tempFile.isFile || tempFile.length() <= 0L) {
            throw IOException("Refusing commit: temp file is missing or empty (${tempFile.name})")
        }
        if (mode == CommitMode.CREATE_WITHOUT_OVERWRITE &&
            (finalTarget.exists() || Files.isSymbolicLink(finalTarget.toPath()))
        ) {
            throw IOException("Refusing to overwrite existing target file: ${finalTarget.name}")
        }

        // Run caller-supplied integrity validator BEFORE touching any existing target file
        validator?.invoke(tempFile)

        val expectedSize = tempFile.length()
        val expectedSha = sha256(tempFile)

        finalTarget.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs()) {
                throw IOException("Unable to create target directory: ${parent.absolutePath}")
            }
            if (isSymbolicLink(parent)) {
                throw SecurityException("Symbolic link parent directory rejected: ${parent.name}")
            }
        }

        val targetExists = finalTarget.exists()
        val replaceExisting = mode == CommitMode.REPLACE_CONTROLLED_FILE && targetExists

        // Fast-path: OS-level atomic move on the same filesystem (all-or-nothing, never deletes target beforehand)
        val atomicMoved = try {
            mover.tryMove(tempFile, finalTarget, replaceExisting)
        } catch (_: AtomicMoveNotSupportedException) {
            false
        }
        if (atomicMoved) {
            if (!finalTarget.exists() || finalTarget.length() != expectedSize) {
                throw IOException("Atomic move verification failed for ${finalTarget.name}")
            }
            return
        }

        // Safe fallback: stage copy in target's directory -> fsync -> verify SHA -> backup original -> promote -> delete backup
        val parentDir = finalTarget.parentFile
            ?: throw IOException("Target has no parent directory: ${finalTarget.name}")
        val nonce = System.nanoTime()
        val stagingFile = File(parentDir, ".${finalTarget.name}.uao_staging.$nonce")
        val backupFile = File(parentDir, ".${finalTarget.name}.uao_bak.$nonce")
        var backupCreated = false

        try {
            copyVerifiedWithSync(tempFile, stagingFile, expectedSize, expectedSha)

            if (finalTarget.exists()) {
                if (mode == CommitMode.CREATE_WITHOUT_OVERWRITE) {
                    throw IOException("Refusing to overwrite existing target file: ${finalTarget.name}")
                }
                val movedToBak = mover.tryMove(finalTarget, backupFile, false)
                if (!movedToBak && !finalTarget.renameTo(backupFile)) {
                    throw IOException("Unable to preserve backup of existing target: ${finalTarget.name}")
                }
                backupCreated = true
            }

            val promoted = mover.tryMove(stagingFile, finalTarget, false)
            if (!promoted && !stagingFile.renameTo(finalTarget)) {
                throw IOException("Failed to promote verified staging file into ${finalTarget.name}")
            }
            if (!finalTarget.exists() || finalTarget.length() != expectedSize || sha256(finalTarget) != expectedSha) {
                throw IOException("Post-commit verification failed for ${finalTarget.name}")
            }

            if (backupCreated && backupFile.exists()) {
                backupFile.delete()
            }
            if (tempFile.exists() && !tempFile.delete()) {
                tempFile.deleteOnExit()
            }
        } catch (e: Exception) {
            if (stagingFile.exists()) {
                stagingFile.delete()
            }
            if (backupCreated && backupFile.exists()) {
                if (finalTarget.exists()) {
                    finalTarget.delete()
                }
                val restored = try {
                    mover.tryMove(backupFile, finalTarget, false)
                } catch (_: Exception) {
                    false
                } || backupFile.renameTo(finalTarget)
                if (!restored && backupFile.exists()) {
                    try {
                        copyVerifiedWithSync(
                            backupFile,
                            finalTarget,
                            backupFile.length(),
                            sha256(backupFile)
                        )
                        backupFile.delete()
                    } catch (_: Exception) {
                    }
                }
            } else if (!targetExists && finalTarget.exists()) {
                // Only clean a half-written new file if nothing existed before
                finalTarget.delete()
            }
            throw e
        }
    }

    private fun copyVerifiedWithSync(
        src: File,
        dst: File,
        expectedSize: Long,
        expectedSha: String
    ) {
        FileInputStream(src).use { input ->
            FileOutputStream(dst).use { fos ->
                val buffer = ByteArray(HASH_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    fos.write(buffer, 0, read)
                }
                fos.flush()
                try {
                    fos.fd.sync()
                } catch (_: Exception) {
                }
            }
        }
        if (!dst.exists() || dst.length() != expectedSize || sha256(dst) != expectedSha) {
            dst.delete()
            throw IOException("Staging verification failed before replacing ${dst.name}")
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
