package com.example.core.autopilot

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DinExportFiles(
    val jsonFile: File,
    val summaryTextFile: File,
    val technicalTextFile: File,
    val pdfFile: File
)

/**
 * Generates multi-format outputs from a [DinReport]:
 * 1. Simple User Summary (readable non-jargon verdict)
 * 2. Detailed Technical Dossier (all DSP params, SHA-256, metrics, skipped steps)
 * 3. Canonical JSON record
 * 4. Multi-page PDF via built-in Android [PdfDocument] (zero third-party dependency)
 */
object DinReportGenerator {

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun buildUserSummary(din: DinReport): String {
        val sb = StringBuilder()
        sb.appendLine("UAO SYSTEM V5.0 — DOSSIER INTELLIGENT DE PRODUCTION (RÉSUMÉ)")
        sb.appendLine("ID: ${din.dinId} | Date: ${dateFormat.format(Date(din.createdAt))}")
        sb.appendLine("Source: ${din.sourceFileName} | Status: ${din.finalStatus}")
        sb.appendLine()
        sb.appendLine("DIAGNOSTIC INITIAL:")
        sb.appendLine("- Profil: ${din.initialDiagnosis.signalProfile} (confiance ${din.initialDiagnosis.confidencePercent}%)")
        if (din.detectedDefects.isEmpty()) {
            sb.appendLine("- Aucun défaut technique critique détecté.")
        } else {
            din.detectedDefects.forEach { sb.appendLine("- Défaut: $it") }
        }
        sb.appendLine()
        sb.appendLine("ÉTAPES EXÉCUTÉES (${din.executedSteps.size}):")
        din.executedSteps.forEach {
            sb.appendLine("- [${it.status.name}] ${it.stepName}: ${it.reason}")
        }
        sb.appendLine()
        sb.appendLine("ÉTAPES IGNORÉES VOLONTAIREMENT (${din.skippedSteps.size}):")
        if (din.skippedSteps.isEmpty()) {
            sb.appendLine("- Aucune.")
        } else {
            din.skippedSteps.forEach { sb.appendLine("- ${it.stepName}: ${it.reason}") }
        }
        sb.appendLine()
        val b = din.beforeMetrics
        val a = din.afterMetrics
        sb.appendLine("MESURES AVANT -> APRÈS:")
        if (a != null) {
            sb.appendLine("- Loudness: ${"%.1f".format(b.lufsIntegrated)} LUFS -> ${"%.1f".format(a.lufsIntegrated)} LUFS")
            sb.appendLine("- True Peak 4x: ${"%.2f".format(b.truePeakDbtp)} dBTP -> ${"%.2f".format(a.truePeakDbtp)} dBTP")
            sb.appendLine("- Clipping: ${b.clippingSamples} -> ${a.clippingSamples} samples")
        } else {
            sb.appendLine("- Loudness: ${"%.1f".format(b.lufsIntegrated)} LUFS | True Peak: ${"%.2f".format(b.truePeakDbtp)} dBTP (fichier source intact)")
        }
        sb.appendLine("- Intégrité source SHA-256: ${if (din.sourceIntegrityOk) "VÉRIFIÉE (intacte)" else "ALERTE"}")
        sb.appendLine("- Destination: ${din.destinationPath.ifBlank { din.sourceFilePath }}")
        if (din.warnings.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("AVERTISSEMENTS:")
            din.warnings.forEach { sb.appendLine("! $it") }
        }
        if (din.errors.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("ERREURS:")
            din.errors.forEach { sb.appendLine("X $it") }
        }
        return sb.toString()
    }

    fun buildTechnicalDossierText(din: DinReport): String {
        val sb = StringBuilder()
        sb.appendLine("========================================================================")
        sb.appendLine("UAO SYSTEM V5.0 — DOSSIER INTELLIGENT DE PRODUCTION (TECHNIQUE COMPLET)")
        sb.appendLine("========================================================================")
        sb.appendLine("DIN ID           : ${din.dinId}")
        sb.appendLine("Timestamp        : ${dateFormat.format(Date(din.createdAt))}")
        sb.appendLine("Automation Level : ${din.automationLevel.label}")
        sb.appendLine("Goal             : ${din.goal.label} (${din.goal.id})")
        sb.appendLine("Final Status     : ${din.finalStatus}")
        sb.appendLine("Duration         : ${din.totalDurationMs} ms")
        sb.appendLine()
        sb.appendLine("[1] SOURCE & INTEGRITY")
        sb.appendLine("File             : ${din.sourceFileName}")
        sb.appendLine("Path             : ${din.sourceFilePath}")
        sb.appendLine("SHA-256 Before   : ${din.sourceSha256Before}")
        sb.appendLine("SHA-256 After    : ${din.sourceSha256After}")
        sb.appendLine("Integrity Check  : ${if (din.sourceIntegrityOk) "VERIFIED_BYTE_IDENTICAL" else "FAILED"}")
        sb.appendLine()
        sb.appendLine("[2] INITIAL DIAGNOSIS")
        sb.appendLine("Profile          : ${din.initialDiagnosis.signalProfile} (${din.initialDiagnosis.confidencePercent}%)")
        sb.appendLine("Clean/Balanced   : ${din.initialDiagnosis.isCleanBalanced}")
        sb.appendLine("Already Mastered : ${din.initialDiagnosis.isAlreadyMastered}")
        sb.appendLine("Tonal Summary    : ${din.initialDiagnosis.tonalSummary}")
        if (din.detectedDefects.isEmpty()) {
            sb.appendLine("Defects          : None")
        } else {
            din.detectedDefects.forEachIndexed { i, d -> sb.appendLine("Defect #${i + 1}        : $d") }
        }
        sb.appendLine()
        sb.appendLine("[3] EXECUTED STEPS & EXACT PARAMETERS")
        din.executedSteps.forEachIndexed { idx, s ->
            sb.appendLine("${idx + 1}. ${s.stepName} [${s.status.name}] (${s.engineId} v${s.engineVersion}, ${s.durationMs} ms)")
            sb.appendLine("   Reason : ${s.reason}")
            if (s.parameters.isNotEmpty()) {
                sb.appendLine("   Params : ${s.parameters.entries.joinToString(", ") { "${it.key}=${it.value}" }}")
            }
            if (s.verdictNote.isNotBlank()) {
                sb.appendLine("   Verdict: ${s.verdictNote}")
            }
        }
        sb.appendLine()
        sb.appendLine("[4] SKIPPED STEPS (MANDATORY TRANSPARENCY LOG)")
        if (din.skippedSteps.isEmpty()) {
            sb.appendLine("None")
        } else {
            din.skippedSteps.forEach { s ->
                sb.appendLine("- ${s.stepName}: ${s.reason}")
            }
        }
        sb.appendLine()
        sb.appendLine("[5] SOURCE / PRE-DSP / POST-DSP / POST-EXPORT TELEMETRY")
        val b = din.beforeMetrics
        val a = din.afterMetrics
        val exp = din.afterExportMetrics
        val srcBits = if (b.bitDepth > 0) "${b.bitDepth}b" else "Non disponible"
        val srcCh = if (b.channels > 0) "${b.channels}ch" else "Non disponible"
        sb.appendLine("Source Container : ${b.format}/${b.codec} | ${b.sampleRate}Hz/$srcBits/$srcCh | Size=${b.sizeBytes}B | LossyDecoded=${b.isLossyDecoded}")
        sb.appendLine("Before DSP       : LUFS=${"%.2f".format(b.lufsIntegrated)}, TP=${"%.2f".format(b.truePeakDbtp)} dBTP, Peak=${"%.2f".format(b.samplePeakDbfs)} dBFS, RMS=${"%.2f".format(b.rmsDbfs)}, Crest=${"%.2f".format(b.crestFactorDb)} dB, LRA=${"%.2f".format(b.loudnessRangeLu)}, Clip=${b.clippingSamples}, Corr=${"%.2f".format(b.stereoCorrelation)}")
        if (a != null) {
            sb.appendLine("After DSP (PCM)  : LUFS=${"%.2f".format(a.lufsIntegrated)}, TP=${"%.2f".format(a.truePeakDbtp)} dBTP, Peak=${"%.2f".format(a.samplePeakDbfs)} dBFS, RMS=${"%.2f".format(a.rmsDbfs)}, Crest=${"%.2f".format(a.crestFactorDb)} dB, LRA=${"%.2f".format(a.loudnessRangeLu)}, Clip=${a.clippingSamples}, Corr=${"%.2f".format(a.stereoCorrelation)}")
        } else {
            sb.appendLine("After DSP (PCM)  : No DSP modification rendered (source preserved)")
        }
        if (exp != null) {
            val expBits = if (exp.bitDepth > 0) "${exp.bitDepth}b" else "Non disponible"
            val expBr = if (exp.bitrateKbps > 0) "${exp.bitrateKbps}kbps" else "Non disponible"
            sb.appendLine("After Export Dec : QA=${if (exp.passed) "PASS" else "FAIL"} | LUFS=${"%.2f".format(exp.lufsIntegrated)}, TP=${"%.2f".format(exp.truePeakDbtp)} dBTP, RMS=${"%.2f".format(exp.rmsDbfs)}, Clip=${exp.clippingSamples}, Corr=${"%.2f".format(exp.stereoCorrelation)} | ${exp.format}/${exp.codec} ${exp.sampleRate}Hz/$expBits $expBr")
        }
        sb.appendLine()
        sb.appendLine("[6] VALIDATIONS, METADATA, COVER, FINGERPRINT & WATERMARK")
        din.validations.forEach { sb.appendLine("- Validation: $it") }
        sb.appendLine("- Metadata Confirmed : title='${din.metadataReport.confirmedTags.title}', artist='${din.metadataReport.confirmedTags.artist}', album='${din.metadataReport.confirmedTags.album}'")
        sb.appendLine("- Metadata Proposed  : title='${din.metadataReport.proposedTags.title}', artist='${din.metadataReport.proposedTags.artist}', album='${din.metadataReport.proposedTags.album}' (${din.metadataReport.statusNote})")
        sb.appendLine("- Cover Status       : ${din.coverStatus.name}${din.coverPath?.let { " ($it)" } ?: ""}")
        sb.appendLine("- Acoustic Print     : executed=${din.fingerprintReport.executed}, code=${din.fingerprintReport.compactCode}, sha256=${din.fingerprintReport.sha256Digest.take(16)}…, dupes=${din.fingerprintReport.duplicateFiles.size} (${din.fingerprintReport.acoustIdNote})")
        sb.appendLine("- Watermark          : requested=${din.watermarkReport.requested}, embedded=${din.watermarkReport.embedded}, verified=${din.watermarkReport.verified}, conf=${"%.2f".format(din.watermarkReport.confidence)} (${din.watermarkReport.layerNote})")
        sb.appendLine()
        sb.appendLine("[7] EXPORT & DESTINATION")
        sb.appendLine("- Performed          : ${din.exportSummary.performed}")
        val sumBits = if (din.exportSummary.bitDepth > 0) "${din.exportSummary.bitDepth}b" else "Non disponible"
        val sumBr = if (din.exportSummary.bitrateKbps > 0) "${din.exportSummary.bitrateKbps} kbps" else "Non disponible"
        sb.appendLine("- Format / Params    : ${din.exportSummary.format} | ${din.exportSummary.sampleRate} Hz | $sumBits | $sumBr | PostDecodeQA=${din.exportSummary.postDecodeVerified}")
        sb.appendLine("- Destination Path   : ${din.destinationPath}")
        sb.appendLine("- Output SHA-256     : ${din.outputSha256}")
        sb.appendLine()
        sb.appendLine("[8] WARNINGS, ERRORS & REAL LIMITATIONS")
        if (din.warnings.isEmpty()) sb.appendLine("Warnings: None") else din.warnings.forEach { sb.appendLine("Warning: $it") }
        if (din.errors.isEmpty()) sb.appendLine("Errors  : None") else din.errors.forEach { sb.appendLine("Error  : $it") }
        din.realLimitations.forEach { sb.appendLine("Limit  : $it") }
        return sb.toString()
    }

    fun writePdfReport(din: DinReport, outFile: File, tempDir: File, dataRoot: File): File {
        val rawLines = buildTechnicalDossierText(din).lines()
        val wrapped = mutableListOf<String>()
        rawLines.forEach { line ->
            if (line.length <= 86) {
                wrapped.add(line)
            } else {
                var idx = 0
                while (idx < line.length) {
                    val end = (idx + 86).coerceAtMost(line.length)
                    wrapped.add(line.substring(idx, end))
                    idx = end
                }
            }
        }

        val tmp = PathSecurity.uniqueNonOverwritingFile(tempDir, "din_pdf_${System.nanoTime()}.pdf")
        try {
            var usedNative = false
            var doc: PdfDocument? = null
            if (!Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
                try {
                    doc = PdfDocument()
                val pageWidth = 595
                val pageHeight = 842
                val margin = 36f
                val lineHeight = 14f
                val titlePaint = Paint().apply {
                    color = Color.BLACK
                    textSize = 13f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    isAntiAlias = true
                }
                val bodyPaint = Paint().apply {
                    color = Color.DKGRAY
                    textSize = 9.5f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                    isAntiAlias = true
                }
                var pageNum = 1
                var page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                var canvas: Canvas = page.canvas
                canvas.drawText("UAO SYSTEM V5.0 · DIN REPORT", margin, margin, titlePaint)
                var y = margin + 22f
                wrapped.forEach { text ->
                    if (y > pageHeight - margin) {
                        doc.finishPage(page)
                        pageNum++
                        page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                        canvas = page.canvas
                        y = margin
                    }
                    canvas.drawText(text, margin, y, bodyPaint)
                    y += lineHeight
                }
                doc.finishPage(page)
                FileOutputStream(tmp).use { fos ->
                    doc.writeTo(fos)
                    fos.flush()
                }
                usedNative = true
                } catch (_: Throwable) {
                    // Fallback to standard PDF 1.4 writer if native Skia PDF runtime is unavailable.
                } finally {
                    try {
                        doc?.close()
                    } catch (_: Throwable) {
                    }
                }
            }

            if (!usedNative || !tmp.exists() || tmp.length() < 64L) {
                writeStandardPdf14(wrapped, tmp)
            }

            PathSecurity.atomicCommit(tmp, outFile, dataRoot)
            outFile.setReadable(false, false)
            outFile.setReadable(true, true)
            outFile.setWritable(false, false)
            outFile.setWritable(true, true)
            return outFile
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun writeStandardPdf14(lines: List<String>, target: File) {
        val pagesLines = lines.chunked(52).ifEmpty { listOf(listOf("UAO SYSTEM V5.0 DIN")) }
        val offsets = mutableListOf<Int>()
        val sb = StringBuilder()
        sb.append("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n")

        fun addObj(body: String): Int {
            val id = offsets.size + 1
            offsets.add(sb.toString().toByteArray(Charsets.ISO_8859_1).size)
            sb.append("$id 0 obj\n$body\nendobj\n")
            return id
        }

        val fontId = addObj("<< /Type /Font /Subtype /Type1 /BaseFont /Courier >>")
        val pageIds = mutableListOf<Int>()
        val firstPageObj = offsets.size + 2 // reserve slot: content then page pairs, or reserve Pages after
        // Emit content streams first, then pages, then Pages catalog
        val contentIds = pagesLines.map { pageText ->
            val streamBody = buildString {
                append("BT\n/F1 9 Tf\n36 800 Td\n13 TL\n")
                pageText.forEach { ln ->
                    val safe = ln.map { ch -> if (ch.code in 32..126) ch else ' ' }
                        .joinToString("")
                        .replace("\\", "\\\\")
                        .replace("(", "\\(")
                        .replace(")", "\\)")
                    append("($safe) Tj T*\n")
                }
                append("ET\n")
            }
            addObj("<< /Length ${streamBody.toByteArray(Charsets.ISO_8859_1).size} >>\nstream\n$streamBody\nendstream")
        }
        val pagesId = offsets.size + 1 + pagesLines.size
        contentIds.forEach { cid ->
            val pid = addObj(
                "<< /Type /Page /Parent $pagesId 0 R /MediaBox [0 0 595 842] " +
                    "/Resources << /Font << /F1 $fontId 0 R >> >> /Contents $cid 0 R >>"
            )
            pageIds.add(pid)
        }
        val kids = pageIds.joinToString(" ") { "$it 0 R" }
        val actualPagesId = addObj("<< /Type /Pages /Kids [ $kids ] /Count ${pageIds.size} >>")
        val catalogId = addObj("<< /Type /Catalog /Pages $actualPagesId 0 R >>")
        val xrefPos = sb.toString().toByteArray(Charsets.ISO_8859_1).size
        sb.append("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { off ->
            sb.append(String.format(Locale.US, "%010d 00000 n \n", off))
        }
        sb.append("trailer\n<< /Size ${offsets.size + 1} /Root $catalogId 0 R >>\nstartxref\n$xrefPos\n%%EOF\n")
        target.writeBytes(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }

    fun persistDinBundle(din: DinReport, storage: UaoStorageManager): DinExportFiles {
        val base = PathSecurity.sanitizeBaseName(din.sourceFileName)
        val jsonFile = storage.writeJsonReportFile("din_${base}", din.toJsonObject().toString(2))
        val summaryFile = storage.writeTextReportFile("din_summary_${base}", buildUserSummary(din))
        val techFile = storage.writeTextReportFile("din_technical_${base}", buildTechnicalDossierText(din))
        val pdfTarget = PathSecurity.uniqueNonOverwritingFile(
            storage.reportsDir,
            PathSecurity.sanitizeFileName("din_${base}_${System.currentTimeMillis()}.pdf")
        )
        val pdfFile = writePdfReport(din, pdfTarget, storage.tempDir, storage.dataRoot)
        return DinExportFiles(
            jsonFile = jsonFile,
            summaryTextFile = summaryFile,
            technicalTextFile = techFile,
            pdfFile = pdfFile
        )
    }
}
