package com.example.core.reports

import com.example.core.models.AnalysisResult
import com.example.core.models.MasteringPlatformTarget
import com.example.data.db.OperationReportEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Generates clean, human-readable plain-text reports (.txt) for audio analyses and operation history.
 */
object UaoTxtReportBuilder {

    private val BAND_LABELS = listOf(
        "31 Hz", "63 Hz", "125 Hz", "250 Hz", "500 Hz",
        "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz"
    )

    private fun utcTimestamp(ms: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(ms))
    }

    private fun fmtDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%d:%02d (%d ms)", totalSec / 60L, totalSec % 60L, ms)
    }

    private fun fmtDb(v: Double, unit: String): String =
        if (v <= -95.0) "-∞ $unit" else String.format(Locale.US, "%.2f %s", v, unit)

    fun formatAnalysisReport(a: AnalysisResult): String = buildString {
        appendLine("============================================================")
        appendLine("UAO SYSTEM — AUDIO ANALYSIS REPORT")
        appendLine("============================================================")
        appendLine("Generated     : ${utcTimestamp(a.analyzedAt)}")
        appendLine("File          : ${a.fileName}")
        appendLine("Format/Codec  : ${a.format} / ${a.codec}")
        appendLine("Container     : ${a.containerDetails}")
        appendLine("Duration      : ${fmtDuration(a.durationMs)}")
        appendLine("Sample Rate   : ${a.sampleRate} Hz")
        appendLine("Bit Depth     : ${if (a.bitDepth > 0) "${a.bitDepth}-bit" else "Non disponible"}")
        appendLine("Channels      : ${when { a.channels <= 0 -> "Non disponible"; a.channels == 1 -> "1 (Mono)"; a.channels == 2 -> "2 (Stereo)"; else -> "${a.channels} ch" }}")
        appendLine("Bitrate       : ${if (a.bitrateKbps > 0) "${a.bitrateKbps} kbps" else "Non disponible"}")
        appendLine("Size          : ${a.sizeBytes} bytes")
        appendLine("SHA-256       : ${a.sha256}")
        appendLine("Originals     : Preserved (read-only analysis)")
        appendLine("Data Status   : ${if (a.durationMs > 0L) "MEASURED" else "UNCONFIRMED"}")
        appendLine("Meas. Basis   : ${if (a.isLossyDecoded) "BS.1770-4 / EBU R128 / FIR-64x4 (MediaCodec lossy decode)" else "BS.1770-4 / EBU R128 / FIR-64x4 (Direct PCM)"}")
        appendLine()
        appendLine("--- LOUDNESS & DYNAMICS ---")
        appendLine("Integrated    : ${fmtDb(a.lufsIntegrated, "LUFS")}")
        appendLine("Short-Term Max: ${fmtDb(a.lufsShortTermMax, "LUFS")}")
        appendLine("Momentary Max : ${fmtDb(a.lufsMomentaryMax, "LUFS")}")
        appendLine("Loudness Range: ${String.format(Locale.US, "%.2f LU", a.loudnessRangeLu)}")
        appendLine("Sample Peak   : ${fmtDb(a.samplePeakDbfs, "dBFS")}")
        appendLine("True Peak 4x  : ${fmtDb(a.truePeakDbtp, "dBTP")}")
        appendLine("RMS Level     : ${fmtDb(a.rmsDbfs, "dBFS")}")
        appendLine("Crest Factor  : ${String.format(Locale.US, "%.2f dB", a.crestFactorDb)}")
        appendLine("DC Offset     : ${fmtDb(a.dcOffsetDb, "dBFS")} (linear ${String.format(Locale.US, "%.5f", a.dcOffsetLinear)})")
        appendLine("Stereo Phase  : ${String.format(Locale.US, "%.3f", a.stereoCorrelation)}")
        appendLine("Stereo Balance: ${String.format(Locale.US, "%+.2f dB (R vs L)", a.stereoBalanceDb)}")
        appendLine("Clipping      : ${a.clippingSamples} sample(s) / ${a.clippingEvents} event(s)")
        appendLine()
        appendLine("--- PLATFORM TARGET COMPLIANCE ---")
        listOf(
            MasteringPlatformTarget.SPOTIFY,
            MasteringPlatformTarget.APPLE_MUSIC,
            MasteringPlatformTarget.PODCAST,
            MasteringPlatformTarget.CLUB_CD
        ).forEach { target ->
            val deltaLufs = a.lufsIntegrated - target.targetLufs
            val tpOk = a.truePeakDbtp <= target.ceilingDbtp + 0.05
            val lufsOk = kotlin.math.abs(deltaLufs) <= 1.5
            val status = if (tpOk && lufsOk) "OK" else if (!tpOk) "TP HIGH" else "DELTA"
            appendLine(
                String.format(
                    Locale.US,
                    "%-12s  : target %.1f LUFS / %.1f dBTP -> delta %+.1f LU [%s]",
                    target.label, target.targetLufs, target.ceilingDbtp, deltaLufs, status
                )
            )
        }
        appendLine()
        appendLine("--- 10-BAND FFT SPECTRUM ---")
        a.spectrumBandsDb.forEachIndexed { idx, db ->
            val label = BAND_LABELS.getOrElse(idx) { "Band ${idx + 1}" }
            appendLine(String.format(Locale.US, "%-7s : %s", label, fmtDb(db, "dB")))
        }
        appendLine()
        appendLine("--- SILENCE REGIONS (${a.silenceRegions.size}) ---")
        if (a.silenceRegions.isEmpty()) {
            appendLine("None detected.")
        } else {
            a.silenceRegions.take(20).forEach { r ->
                appendLine("${r.startMs} ms -> ${r.endMs} ms (${r.durationMs} ms)")
            }
            if (a.silenceRegions.size > 20) {
                appendLine("... +${a.silenceRegions.size - 20} more region(s)")
            }
        }
        appendLine()
        appendLine("--- DIAGNOSTICS & ISSUES ---")
        if (a.issues.isEmpty()) {
            appendLine("No issues flagged.")
        } else {
            a.issues.forEach { appendLine("- $it") }
        }
    }

    fun formatOperationReport(report: OperationReportEntity): String = buildString {
        appendLine("============================================================")
        appendLine("UAO SYSTEM — OPERATION REPORT")
        appendLine("============================================================")
        appendLine("Date          : ${utcTimestamp(report.timestamp)}")
        appendLine("Module        : ${report.moduleTitle} (${report.moduleId})")
        appendLine("Status        : ${report.status}")
        appendLine("Input         : ${report.inputName}")
        if (report.outputName.isNotBlank()) {
            appendLine("Output        : ${report.outputName}")
        }
        appendLine("Summary       : ${report.summary}")
        if (report.errorMessage.isNotBlank()) {
            appendLine("Error         : ${report.errorMessage}")
        }
        appendLine("Parameters    : ${report.parametersJson}")
        if (report.metricsBeforeJson.isNotBlank()) {
            appendLine("Metrics Before: ${report.metricsBeforeJson}")
        }
        if (report.metricsAfterJson.isNotBlank()) {
            appendLine("Metrics After : ${report.metricsAfterJson}")
        }
    }
}
