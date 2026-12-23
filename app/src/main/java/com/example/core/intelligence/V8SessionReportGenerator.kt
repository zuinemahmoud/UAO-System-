package com.example.core.intelligence

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import androidx.core.content.edit
import com.example.core.security.PathSecurity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class V8SessionReport(
    val sessionId: String = "v8_${UUID.randomUUID().toString().take(8)}",
    val createdAtMs: Long = System.currentTimeMillis(),
    val sourceFileName: String,
    val outputFileName: String,
    val sourceSha256: String,
    val outputSha256: String,
    val intelligenceBefore: AudioIntelligenceReport,
    val plan: AdaptiveProcessingPlan,
    val intelligenceAfter: AudioIntelligenceReport?,
    val qcVerdict: QualityControlVerdict?,
    val aiDecisionsNote: String,
    val fingerprintCode: String?,
    val identifiersSummary: String?,
    val warnings: List<String>,
    val errors: List<String>,
    val finalStatus: String
)

data class V8ReportFiles(
    val jsonFile: File,
    val txtFile: File,
    val pdfFile: File
)

/**
 * V8 Professional Session Report Generator (JSON, TXT, PDF) + secret-free history store.
 */
object V8SessionReportGenerator {

    private const val PREFS = "uao_v8_session_history"
    private const val KEY_HISTORY = "history_json"
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun toJson(r: V8SessionReport): JSONObject = JSONObject().apply {
        put("schemaVersion", 8)
        put("sessionId", r.sessionId)
        put("createdAtMs", r.createdAtMs)
        put("sourceFileName", r.sourceFileName)
        put("outputFileName", r.outputFileName)
        put("sourceSha256", r.sourceSha256)
        put("outputSha256", r.outputSha256)
        put("finalStatus", r.finalStatus)
        put("aiDecisionsNote", r.aiDecisionsNote)
        put("fingerprintCode", r.fingerprintCode ?: "")
        put("identifiersSummary", r.identifiersSummary ?: "")
        put("healthScoreBefore", r.intelligenceBefore.overallHealthScore)
        put("healthScoreAfter", r.intelligenceAfter?.overallHealthScore ?: JSONObject.NULL)
        put("anomalies", JSONArray().apply {
            r.intelligenceBefore.anomalies.forEach { a ->
                put(JSONObject()
                    .put("code", a.code)
                    .put("severity", a.severity.label)
                    .put("title", a.title)
                    .put("evidence", a.measuredEvidence))
            }
        })
        put("plannedActions", JSONArray().apply {
            r.plan.actions.forEach { act ->
                put(JSONObject()
                    .put("id", act.id)
                    .put("problem", act.problemIdentified)
                    .put("treatment", act.treatmentSelected)
                    .put("expectedResult", act.expectedResult)
                    .put("params", JSONObject(act.parameters)))
            }
        })
        put("qcSummary", r.qcVerdict?.summary ?: "UNAVAILABLE")
        put("qcChecks", JSONArray().apply {
            r.qcVerdict?.checks?.forEach { c ->
                put(JSONObject().put("id", c.id).put("title", c.title).put("status", c.status.label).put("detail", c.detail))
            }
        })
        put("warnings", JSONArray(r.warnings))
        put("errors", JSONArray(r.errors))
    }

    fun toText(r: V8SessionReport): String = buildString {
        appendLine("========================================================================")
        appendLine("UAO SYSTEM V8 — SESSION INTELLIGENCE & QUALITY CONTROL REPORT")
        appendLine("========================================================================")
        appendLine("Session ID : ${r.sessionId} | Date: ${dateFmt.format(Date(r.createdAtMs))}")
        appendLine("Status     : ${r.finalStatus}")
        appendLine("Source     : ${r.sourceFileName} (SHA-256: ${r.sourceSha256.take(16)}…)")
        appendLine("Output     : ${r.outputFileName.ifBlank { "None (source preserved)" }} ${if (r.outputSha256.isNotBlank()) "(SHA-256: ${r.outputSha256.take(16)}…)" else ""}")
        appendLine()
        val mb = r.intelligenceBefore.measurements
        appendLine("[INITIAL MEASUREMENTS]")
        appendLine("LUFS=${"%.1f".format(mb.lufsIntegrated)} | LRA=${"%.1f".format(mb.loudnessRangeLu)} LU | TP=${"%.2f".format(mb.truePeakDbtp)} dBTP | Crest=${"%.1f".format(mb.crestFactorDb)} dB | Clip=${mb.clippingSamples} | Corr=${"%.2f".format(mb.stereoCorrelation)}")
        appendLine("Health Score: ${r.intelligenceBefore.overallHealthScore}/100 (Confidence: ${r.intelligenceBefore.confidencePercent}%)")
        appendLine()
        appendLine("[DIAGNOSIS & ANOMALIES]")
        r.intelligenceBefore.anomalies.forEach { a ->
            appendLine("- [${a.severity.label}] ${a.title}: ${a.measuredEvidence}")
        }
        appendLine()
        appendLine("[AI DECISIONS]")
        appendLine(r.aiDecisionsNote.ifBlank { "Offline numeric mode only (no cloud AI call)." })
        appendLine()
        appendLine("[ADAPTIVE PLAN (${r.plan.automationMode.label})]")
        r.plan.actions.forEach { act ->
            appendLine("- ${act.treatmentSelected} [${act.parameters.entries.joinToString { "${it.key}=${it.value}" }}]")
        }
        r.plan.avoidedTreatments.forEach { appendLine("- AVOIDED: $it") }
        appendLine()
        r.intelligenceAfter?.measurements?.let { ma ->
            appendLine("[FINAL MEASUREMENTS]")
            appendLine("LUFS=${"%.1f".format(ma.lufsIntegrated)} | LRA=${"%.1f".format(ma.loudnessRangeLu)} LU | TP=${"%.2f".format(ma.truePeakDbtp)} dBTP | Crest=${"%.1f".format(ma.crestFactorDb)} dB | Clip=${ma.clippingSamples} | Corr=${"%.2f".format(ma.stereoCorrelation)}")
            appendLine("Health Score: ${r.intelligenceAfter.overallHealthScore}/100")
            appendLine()
        }
        appendLine("[QUALITY CONTROL]")
        if (r.qcVerdict == null) {
            appendLine("QC not executed.")
        } else {
            appendLine(r.qcVerdict.summary)
            r.qcVerdict.checks.forEach { c -> appendLine("- [${c.status.label}] ${c.title}: ${c.detail}") }
        }
        appendLine()
        appendLine("[IDENTITY & METADATA]")
        appendLine("Fingerprint: ${r.fingerprintCode ?: "Unavailable"}")
        appendLine("Identifiers: ${r.identifiersSummary ?: "None"}")
        if (r.warnings.isNotEmpty()) {
            appendLine()
            appendLine("[WARNINGS]")
            r.warnings.forEach { appendLine("! $it") }
        }
        if (r.errors.isNotEmpty()) {
            appendLine()
            appendLine("[ERRORS]")
            r.errors.forEach { appendLine("X $it") }
        }
    }

    fun exportAll(report: V8SessionReport, reportsDir: File): V8ReportFiles {
        reportsDir.mkdirs()
        val base = PathSecurity.sanitizeBaseName(report.sourceFileName)
        val ts = report.createdAtMs
        val jsonFile = File(reportsDir, "v8_${base}_${ts}.json")
        val txtFile = File(reportsDir, "v8_${base}_${ts}.txt")
        val pdfFile = File(reportsDir, "v8_${base}_${ts}.pdf")
        jsonFile.writeText(toJson(report).toString(2))
        val text = toText(report)
        txtFile.writeText(text)
        writePdf(text, pdfFile)
        return V8ReportFiles(jsonFile, txtFile, pdfFile)
    }

    private fun writePdf(content: String, target: File) {
        val lines = content.lines().flatMap { ln ->
            if (ln.length <= 86) listOf(ln) else ln.chunked(86)
        }
        var usedNative = false
        if (!Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            var doc: PdfDocument? = null
            try {
                doc = PdfDocument()
                val paint = Paint().apply {
                    color = Color.DKGRAY
                    textSize = 9.5f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                    isAntiAlias = true
                }
                var pageNum = 1
                var page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNum).create())
                var canvas: Canvas = page.canvas
                var y = 36f
                lines.forEach { ln ->
                    if (y > 806f) {
                        doc.finishPage(page)
                        pageNum++
                        page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNum).create())
                        canvas = page.canvas
                        y = 36f
                    }
                    canvas.drawText(ln, 36f, y, paint)
                    y += 13f
                }
                doc.finishPage(page)
                FileOutputStream(target).use { doc.writeTo(it) }
                usedNative = target.exists() && target.length() >= 64L
            } catch (_: Throwable) {
                usedNative = false
            } finally {
                runCatching { doc?.close() }
            }
        }
        if (!usedNative) {
            writeStandardPdf14(lines, target)
        }
    }

    private fun writeStandardPdf14(lines: List<String>, target: File) {
        val pages = lines.chunked(52).ifEmpty { listOf(listOf("UAO SYSTEM V8")) }
        val offsets = mutableListOf<Int>()
        val sb = StringBuilder("%PDF-1.4\n")
        fun addObj(body: String): Int {
            val id = offsets.size + 1
            offsets.add(sb.toString().toByteArray(Charsets.ISO_8859_1).size)
            sb.append("$id 0 obj\n$body\nendobj\n")
            return id
        }
        val fontId = addObj("<< /Type /Font /Subtype /Type1 /BaseFont /Courier >>")
        val contentIds = pages.map { pageLines ->
            val stream = buildString {
                append("BT\n/F1 9 Tf\n36 800 Td\n13 TL\n")
                pageLines.forEach { ln ->
                    val safe = ln.map { c -> if (c.code in 32..126) c else ' ' }
                        .joinToString("").replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
                    append("($safe) Tj T*\n")
                }
                append("ET\n")
            }
            addObj("<< /Length ${stream.toByteArray(Charsets.ISO_8859_1).size} >>\nstream\n$stream\nendstream")
        }
        val pagesId = offsets.size + 1 + pages.size
        val pageIds = contentIds.map { cid ->
            addObj("<< /Type /Page /Parent $pagesId 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 $fontId 0 R >> >> /Contents $cid 0 R >>")
        }
        val kids = pageIds.joinToString(" ") { "$it 0 R" }
        val actualPagesId = addObj("<< /Type /Pages /Kids [ $kids ] /Count ${pageIds.size} >>")
        val catalogId = addObj("<< /Type /Catalog /Pages $actualPagesId 0 R >>")
        val xrefPos = sb.toString().toByteArray(Charsets.ISO_8859_1).size
        sb.append("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { off -> sb.append(String.format(Locale.US, "%010d 00000 n \n", off)) }
        sb.append("trailer\n<< /Size ${offsets.size + 1} /Root $catalogId 0 R >>\nstartxref\n$xrefPos\n%%EOF\n")
        target.writeBytes(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }

    @Synchronized
    fun recordHistory(context: Context, report: V8SessionReport) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val arr = try { JSONArray(prefs.getString(KEY_HISTORY, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val entry = JSONObject()
            .put("sessionId", report.sessionId)
            .put("createdAtMs", report.createdAtMs)
            .put("sourceFileName", report.sourceFileName)
            .put("outputFileName", report.outputFileName)
            .put("finalStatus", report.finalStatus)
            .put("healthBefore", report.intelligenceBefore.overallHealthScore)
            .put("healthAfter", report.intelligenceAfter?.overallHealthScore ?: JSONObject.NULL)
            .put("qcStatus", report.qcVerdict?.overallStatus?.label ?: "UNAVAILABLE")
        val next = JSONArray().put(entry)
        for (i in 0 until minOf(arr.length(), 49)) next.put(arr.get(i))
        prefs.edit { putString(KEY_HISTORY, next.toString()) }
    }

    fun loadHistoryJson(context: Context): JSONArray = try {
        JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HISTORY, "[]") ?: "[]")
    } catch (_: Exception) {
        JSONArray()
    }
}
