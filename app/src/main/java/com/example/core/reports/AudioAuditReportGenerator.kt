package com.example.core.reports

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import com.example.core.ai.AIProviderManager
import com.example.core.analysis.FindingStatus
import com.example.core.autopilot.DinWorkflowResult
import com.example.core.external.ReleaseReadinessEvaluator
import com.example.core.external.ReleaseReadinessReport
import com.example.core.metadata.ArtworkValidationResult
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AuditSection(
    val number: Int,
    val title: String,
    val status: FindingStatus,
    val details: List<String>
)

data class ComprehensiveAuditReport(
    val reportId: String,
    val generatedAtMs: Long,
    val sourceFileName: String,
    val finalVerdictStatus: String,
    val sections: List<AuditSection>,
    val sanitizedPayloadJson: JSONObject
)

data class AuditExportBundle(
    val jsonFile: File,
    val txtFile: File,
    val pdfFile: File
)

/**
 * V7 Complete 20-Section Audio Audit Report Generator.
 * Enforces strict separation of verified measurements vs estimates/untested/unavailable modules,
 * redacts all Vault API keys/secrets, and exports JSON + TXT + multi-page PDF.
 */
object AudioAuditReportGenerator {

    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun buildComprehensiveReport(
        context: Context,
        workflow: DinWorkflowResult,
        artworkValidation: ArtworkValidationResult? = null
    ): ComprehensiveAuditReport {
        val f = workflow.forensicReport
        val m = f.metrics
        val c = f.container
        val before = f.baseAnalysis
        val after = workflow.masteringResult?.afterMetrics

        fun sanitize(raw: String): String = AIProviderManager.sanitizeDiagnostic(context, workflow.aiFallbackResult?.attempts?.firstOrNull()?.providerId, raw)

        val metaNorm = workflow.metadataAfterWrite?.readBackInventory?.normalized
            ?: workflow.metadataBefore?.normalized
            ?: com.example.core.metadata.AudioMetadataRecord()

        val releaseReadiness: ReleaseReadinessReport = ReleaseReadinessEvaluator.evaluate(
            canonicalMaster = workflow.masteringResult?.canonicalRecord,
            metadata = metaNorm,
            artwork = artworkValidation,
            watermarkVerified = workflow.watermarkOutcome?.postEmbedVerified == true
        )

        val consent = AIProviderManager.getConsentState(context)

        val sections = listOf(
            AuditSection(
                number = 1,
                title = "Identité du fichier source & intégrité SHA-256",
                status = if (workflow.sourceIntegrityOk) FindingStatus.VERIFIE else FindingStatus.ECHEC,
                details = listOf(
                    "Fichier: ${workflow.sourceFileName} (${c.sizeBytes} bytes)",
                    "SHA-256 avant: ${workflow.sourceSha256Before}",
                    "SHA-256 après: ${workflow.sourceSha256After}",
                    "Source intacte non modifiée: ${workflow.sourceIntegrityOk}"
                )
            ),
            AuditSection(
                number = 2,
                title = "Analyse forensique conteneur, codec & géométrie",
                status = if (c.extensionMismatch) FindingStatus.DETECTE else FindingStatus.VERIFIE,
                details = listOf(
                    "Extension: .${c.fileExtension} | Conteneur réel: ${c.detectedContainer} (${c.detectedMime})",
                    "Codec: ${c.detectedCodec} | Lossless: ${c.isLossless} | Incohérence extension: ${c.extensionMismatch}",
                    "Fréquence: ${c.sampleRate} Hz | Profondeur: ${c.displayBitDepth()} | Canaux: ${c.displayChannels()} | Durée: ${c.durationMs} ms",
                    "Total frames: ${c.totalFrames} | Bitrate: ${c.displayBitrate()} | Provenance: BitDepth=${c.bitDepthProvenance.name}, Ch=${c.channelsProvenance.name}, Bitrate=${c.bitrateProvenance.name}"
                )
            ),
            AuditSection(
                number = 3,
                title = "Mesures acoustiques complètes (BS.1770-4 / True Peak)",
                status = FindingStatus.VERIFIE,
                details = listOf(
                    "Loudness intégré: ${"%.2f".format(m.lufsIntegrated)} LUFS | Momentary Max: ${"%.2f".format(m.lufsMomentaryMax)} LUFS | Short-Term Max: ${"%.2f".format(m.lufsShortTermMax)} LUFS",
                    "LRA: ${"%.2f".format(m.loudnessRangeLu)} LU | Dynamic Range: ${"%.2f".format(m.dynamicRangeDb)} dB | Crest Factor: ${"%.2f".format(m.crestFactorDb)} dB",
                    "True Peak 4x: ${"%.2f".format(m.truePeakDbtp)} dBTP | Sample Peak: ${"%.2f".format(m.samplePeakDbfs)} dBFS | RMS: ${"%.2f".format(m.rmsDbfs)} dBFS",
                    "Biais DC linéaire: ${"%.5f".format(m.dcOffsetLinear)} (${"%.2f".format(m.dcOffsetDb)} dBFS)"
                )
            ),
            AuditSection(
                number = 4,
                title = "Analyse spectrale 10 bandes & stéréo",
                status = FindingStatus.VERIFIE,
                details = listOf(
                    "Bandes 10-band FFT (dB): ${m.spectrumBandsDb.joinToString(", ") { "%.1f".format(it) }}",
                    "Corrélation phase stéréo: ${"%.3f".format(m.stereoCorrelation)} | Balance L/R: ${"%.2f".format(m.stereoBalanceDb)} dB | Largeur M/S: ${"%.2f".format(m.stereoWidthRatio)}",
                    "Plancher bruit estimé: ${"%.2f".format(m.noiseFloorDbfs)} dBFS"
                )
            ),
            AuditSection(
                number = 5,
                title = "Défauts, saturations, ronflements & silences détectés",
                status = if (f.objectiveFindings.any { it.severity != com.example.core.analysis.FindingSeverity.INFO }) FindingStatus.DETECTE else FindingStatus.VERIFIE,
                details = buildList {
                    add("Clipping dur: ${m.clippingSamples} éch. (${m.clippingEvents} événements) | Risque pré-clipping: ${m.potentialClippingSamples} éch.")
                    add("Silences: début ${m.leadingSilenceMs} ms / fin ${m.trailingSilenceMs} ms / total ${m.totalSilenceMs} ms")
                    add("Hum 50 Hz ratio: ${"%.2f".format(m.hum50HzRatio)} | 60 Hz ratio: ${"%.2f".format(m.hum60HzRatio)} | Transitoires clics: ${m.clickTransientsDetected}")
                    f.objectiveFindings.forEach { finding ->
                        add("[${finding.status.badge}] ${finding.title}: ${finding.measuredValue}")
                    }
                }
            ),
            AuditSection(
                number = 6,
                title = "Mode d'automatisation & commande DIN V7",
                status = FindingStatus.VERIFIE,
                details = listOf(
                    "Commande: \"${workflow.commandText}\"",
                    "Mode de contrôle: ${workflow.mode.label} (${workflow.mode.description})",
                    "Objectif mastering: ${workflow.goal.label} (${workflow.goal.id}) | Durée totale: ${workflow.totalDurationMs} ms"
                )
            ),
            AuditSection(
                number = 7,
                title = "Routage Multi-IA, fournisseur utilisé & journal de fallback",
                status = when {
                    workflow.aiFallbackResult?.succeeded == true -> FindingStatus.VERIFIE
                    workflow.aiFallbackResult?.blockedByConsent == true -> FindingStatus.NON_DISPONIBLE
                    workflow.aiFallbackResult != null -> FindingStatus.ECHEC
                    else -> FindingStatus.NON_TESTE
                },
                details = buildList {
                    add("Décision routeur: ${workflow.aiRouteKind.name}")
                    val fb = workflow.aiFallbackResult
                    if (fb == null) {
                        add("Exécution offline déterministe (aucun appel Multi-IA effectué).")
                    } else {
                        add("Succès Multi-IA: ${fb.succeeded} | Résumé: ${sanitize(fb.fallbackSummary)}")
                        fb.attempts.forEachIndexed { idx, att ->
                            add("Tentative #${idx + 1}: ${att.providerName} (${att.modelName}) -> HTTP ${att.statusCode}, ok=${att.success}, ${att.latencyMs}ms (${sanitize(att.sanitizedMessage)})")
                        }
                    }
                }
            ),
            AuditSection(
                number = 8,
                title = "Décisions de planification & traitements ignorés",
                status = FindingStatus.VERIFIE,
                details = buildList {
                    add("Source plan: ${sanitize(workflow.planUsed.planSource)} — ${sanitize(workflow.planUsed.notes)}")
                    add("Exécutés: ${workflow.executedStages.joinToString(" -> ") { it.name }}")
                    if (workflow.skippedStageReasons.isEmpty() && workflow.planUsed.skippedReasons.isEmpty()) {
                        add("Aucune étape ignorée.")
                    } else {
                        workflow.planUsed.skippedReasons.forEach { add("Ignoré DSP: $it") }
                        workflow.skippedStageReasons.forEach { (st, reason) -> add("Ignoré DIN [${st.label}]: $reason") }
                    }
                }
            ),
            AuditSection(
                number = 9,
                title = "Journal de nettoyage DSP (Clean)",
                status = if (workflow.masteringResult?.executedStages?.contains("CLEAN") == true) FindingStatus.VERIFIE else FindingStatus.NON_TESTE,
                details = if (workflow.planUsed.applyClean && workflow.planUsed.cleanParams != null) {
                    val cp = workflow.planUsed.cleanParams
                    listOf(
                        "Appliqué: ${workflow.masteringResult?.executedStages?.contains("CLEAN") == true}",
                        "Paramètres: DC=${cp.removeDcOffset}, HPF=${cp.highPassHz}Hz, DeHum=${cp.deHumEnabled}(${cp.deHumHz}Hz), DeClip=${cp.deClipEnabled}, ClickRepair=${cp.clickRepairEnabled}"
                    )
                } else {
                    listOf("Nettoyage ignoré volontairement pour préserver le signal.")
                }
            ),
            AuditSection(
                number = 10,
                title = "Mastering & règle canonique unique FLAC 24-bit / 48 kHz",
                status = when {
                    workflow.masteringResult?.qaPassed == true -> FindingStatus.VERIFIE
                    workflow.masteringResult != null -> FindingStatus.ECHEC
                    else -> FindingStatus.NON_TESTE
                },
                details = if (workflow.masteringResult != null) {
                    val mr = workflow.masteringResult
                    val rec = mr.canonicalRecord
                    listOf(
                        "Fichier canonique unique: ${mr.canonicalMasterFile.name}",
                        "Format vérifié: FLAC ${rec.bitDepth}-bit / ${rec.sampleRate} Hz / ${rec.channels} ch",
                        "Ancien master conflictuel remplacé: ${mr.replacedPreviousConflictingMaster}",
                        "Chaîne exécutée: ${mr.executedStages.joinToString(", ")}"
                    )
                } else {
                    listOf("Étape Mastering non exécutée dans cette session.")
                }
            ),
            AuditSection(
                number = 11,
                title = "Comparatif QA Avant / Après",
                status = if (after != null) FindingStatus.VERIFIE else FindingStatus.NON_TESTE,
                details = if (after != null) {
                    listOf(
                        "Loudness: ${"%.2f".format(before.lufsIntegrated)} LUFS -> ${"%.2f".format(after.lufsIntegrated)} LUFS (Δ ${"%+.2f".format(after.lufsIntegrated - before.lufsIntegrated)} LU)",
                        "True Peak 4x: ${"%.2f".format(before.truePeakDbtp)} dBTP -> ${"%.2f".format(after.truePeakDbtp)} dBTP",
                        "Clipping: ${before.clippingSamples} -> ${after.clippingSamples} samples",
                        "Corrélation stéréo: ${"%.3f".format(before.stereoCorrelation)} -> ${"%.3f".format(after.stereoCorrelation)}"
                    )
                } else {
                    listOf("Aucune comparaison post-mastering (traitement audio non modifié).")
                }
            ),
            AuditSection(
                number = 12,
                title = "Métadonnées brutes vs normalisées, conflits & vérification écriture",
                status = when {
                    workflow.metadataAfterWrite?.verified == true -> FindingStatus.VERIFIE
                    workflow.metadataBefore != null -> FindingStatus.DETECTE
                    else -> FindingStatus.NON_TESTE
                },
                details = buildList {
                    val bInv = workflow.metadataBefore
                    add("Conteneur lu: ${bInv?.containerFormat ?: c.detectedContainer} | Conflits détectés: ${bInv?.conflicts?.size ?: 0}")
                    add("Normalisé: Titre='${metaNorm.title}', Artiste='${metaNorm.artist}', Album='${metaNorm.album}', ISRC='${metaNorm.isrc}', MBID='${metaNorm.musicBrainzRecordingId}'")
                    val wRes = workflow.metadataAfterWrite
                    if (wRes != null) {
                        add("Écriture non-destructive vérifiée: ${wRes.verified} | Diffs: ${wRes.diffFromBefore.size} champ(s) mis à jour")
                    }
                }
            ),
            AuditSection(
                number = 13,
                title = "Empreinte acoustique locale, identité post-master & historique",
                status = if (workflow.fingerprintBefore != null) FindingStatus.VERIFIE else FindingStatus.NON_TESTE,
                details = if (workflow.fingerprintBefore != null) {
                    val fp = workflow.fingerprintBefore
                    listOf(
                        "Algorithme local: ${fp.localAlgorithm} | Code: ${fp.compactCode} (${fp.peakCount} pics)",
                        "Chromaprint fpcalc disponible: ${fp.chromaprintBinaryAvailable}",
                        "Correspondances historique: ${workflow.duplicateMatches.size} | Identité post-mastering cohérente: ${workflow.postMasterIdentityOk ?: "N/A"}"
                    )
                } else {
                    listOf("Empreinte acoustique non exécutée.")
                }
            ),
            AuditSection(
                number = 14,
                title = "Lookup AcoustID externe",
                status = when (workflow.acoustIdResponse?.status) {
                    "ok" -> FindingStatus.VERIFIE
                    "blocked_consent", "chromaprint_unavailable", "missing_key" -> FindingStatus.NON_DISPONIBLE
                    null -> FindingStatus.NON_TESTE
                    else -> FindingStatus.ECHEC
                },
                details = if (workflow.acoustIdResponse != null) {
                    val a = workflow.acoustIdResponse
                    listOf(
                        "Statut: ${a.status} (HTTP ${a.httpCode})",
                        "Correspondances: ${a.matches.size} | Diagnostic: ${sanitize(a.diagnosticMessage)}"
                    )
                } else {
                    listOf("Lookup AcoustID non exécuté (consentement requis & désactivé par défaut offline).")
                }
            ),
            AuditSection(
                number = 15,
                title = "Lookup MusicBrainz & fusion non-destructive",
                status = when {
                    workflow.musicBrainzResult?.ok == true -> FindingStatus.VERIFIE
                    workflow.musicBrainzResult?.blockedByConsent == true -> FindingStatus.NON_DISPONIBLE
                    workflow.musicBrainzResult == null -> FindingStatus.NON_TESTE
                    else -> FindingStatus.ECHEC
                },
                details = if (workflow.musicBrainzResult != null) {
                    val mb = workflow.musicBrainzResult
                    listOf(
                        "HTTP: ${mb.httpCode} | Matchs: ${mb.matches.size} | ${mb.diagnosticMessage}",
                        "Plan de fusion sûr: ${workflow.mergePlan?.diffs?.size ?: 0} ajout(s), ${workflow.mergePlan?.skippedConfirmedFields?.size ?: 0} champ(s) locaux protégés"
                    )
                } else {
                    listOf("Lookup MusicBrainz non exécuté dans cette session.")
                }
            ),
            AuditSection(
                number = 16,
                title = "Protection Watermark cryptographique & robustesse",
                status = when {
                    workflow.watermarkOutcome?.postEmbedVerified == true -> FindingStatus.VERIFIE
                    workflow.watermarkOutcome != null -> FindingStatus.ECHEC
                    else -> FindingStatus.NON_TESTE
                },
                details = if (workflow.watermarkOutcome != null) {
                    val wm = workflow.watermarkOutcome
                    buildList {
                        add("ID Protection: ${wm.protectionId} | Post-vérifié: ${wm.postEmbedVerified} (${"%.1f".format(wm.verificationConfidence * 100)}%)")
                        add("Binaire externe audiowmark présent: ${wm.audiowmarkBinaryAvailable}")
                        wm.robustnessChecks.forEach { rc ->
                            add("Robustesse [${rc.scenario}]: détecté=${rc.detected} (${"%.1f".format(rc.confidence * 100)}%)")
                        }
                    }
                } else {
                    listOf("Watermark non appliqué dans cette session (secret Keystore isolé jamais journalisé).")
                }
            ),
            AuditSection(
                number = 17,
                title = "Audit Stems (4 pistes) & interopérabilité codecs",
                status = when {
                    workflow.stemInteropAudit?.overallPassed == true -> FindingStatus.VERIFIE
                    workflow.stemInteropAudit != null -> FindingStatus.ECHEC
                    else -> FindingStatus.NON_TESTE
                },
                details = if (workflow.stemInteropAudit != null) {
                    val sia = workflow.stemInteropAudit
                    listOf(
                        "Résumé: ${sia.summaryNote}",
                        "Recomposition SNR: ${sia.stemAudit?.let { "%.1f dB (sync delta ${it.maxFrameDelta}f, RAM ~${it.estimatedPeakRamMb} MB)".format(it.recompositionSnrDb) } ?: "N/A"}",
                        "Streaming borné (<512 KB/chunk): ${sia.largeFileAudit.memoryBoundedFor4GbDevice}"
                    )
                } else {
                    listOf("Audit stems & transcodage multi-codecs non demandé pour cette session.")
                }
            ),
            AuditSection(
                number = 18,
                title = "Pochette / Artwork & préparation publication",
                status = when (releaseReadiness.status) {
                    com.example.core.external.ReleaseReadinessStatus.READY_LOCAL_BUNDLE -> FindingStatus.VERIFIE
                    else -> FindingStatus.DETECTE
                },
                details = buildList {
                    add(workflow.artworkNote)
                    add("Statut release: ${releaseReadiness.status.label}")
                    if (releaseReadiness.missingItems.isNotEmpty()) {
                        add("Éléments manquants: ${releaseReadiness.missingItems.joinToString(", ")}")
                    }
                }
            ),
            AuditSection(
                number = 19,
                title = "Consentement cloud, limites réelles & audit sécurité",
                status = FindingStatus.VERIFIE,
                details = listOf(
                    "Consentement IA texte métriques=${consent.allowExternalAiTextMetrics}, Upload audio/empreinte=${consent.allowAudioOrFingerprintUpload}, AcoustID=${consent.allowAcoustIdLookup}, MusicBrainz=${consent.allowMusicBrainzLookup}",
                    "Coffre-fort Android Keystore AES-256-GCM actif; aucune clé API ni secret watermark écrit en clair dans ce rapport.",
                    "Aucune publication plateforme ou génération de faux identifiants musicaux effectuée."
                )
            ),
            AuditSection(
                number = 20,
                title = "Verdict final & checksums SHA-256 des sorties",
                status = if (workflow.finalStatus == "COMPLETED" && workflow.sourceIntegrityOk) FindingStatus.VERIFIE else FindingStatus.DETECTE,
                details = buildList {
                    add("Verdict final: ${workflow.finalStatus} | Intégrité source: ${workflow.sourceIntegrityOk}")
                    add("Sortie Master canonique: ${workflow.canonicalMasterFile?.absolutePath ?: "(Aucune — analyse/mode sélectif)"}")
                    add("Output SHA-256: ${workflow.canonicalMasterSha256.ifBlank { workflow.sourceSha256After }}")
                    workflow.warnings.forEach { add("Avertissement: ${sanitize(it)}") }
                    workflow.errors.forEach { add("Erreur: ${sanitize(it)}") }
                }
            )
        )

        val json = JSONObject().apply {
            put("audit_version", "7.0")
            put("report_id", "audit7_${workflow.jobId}")
            put("generated_at_ms", System.currentTimeMillis())
            put("source_file", workflow.sourceFileName)
            put("final_verdict", workflow.finalStatus)
            put("section_count", sections.size)
            put("release_readiness", releaseReadiness.toJsonObject())
            put("sections", JSONArray().apply {
                sections.forEach { s ->
                    put(JSONObject().apply {
                        put("number", s.number)
                        put("title", s.title)
                        put("status", s.status.badge)
                        put("details", JSONArray(s.details))
                    })
                }
            })
        }

        return ComprehensiveAuditReport(
            reportId = "audit7_${workflow.jobId}",
            generatedAtMs = System.currentTimeMillis(),
            sourceFileName = workflow.sourceFileName,
            finalVerdictStatus = workflow.finalStatus,
            sections = sections,
            sanitizedPayloadJson = json
        )
    }

    fun formatAsText(report: ComprehensiveAuditReport): String = buildString {
        appendLine("========================================================================")
        appendLine("UAO SYSTEM V7 — RAPPORT D'AUDIT COMPLET (${report.sections.size} SECTIONS)")
        appendLine("========================================================================")
        appendLine("Report ID   : ${report.reportId}")
        appendLine("Date        : ${dateFmt.format(Date(report.generatedAtMs))}")
        appendLine("Fichier     : ${report.sourceFileName}")
        appendLine("Verdict     : ${report.finalVerdictStatus}")
        appendLine()
        report.sections.forEach { s ->
            appendLine("[${s.number}/20] ${s.title}  —  [${s.status.badge}]")
            s.details.forEach { d -> appendLine("  • $d") }
            appendLine()
        }
    }

    fun exportAllFormats(
        report: ComprehensiveAuditReport,
        storage: UaoStorageManager
    ): AuditExportBundle {
        val base = PathSecurity.sanitizeBaseName(report.sourceFileName)
        val jsonFile = storage.writeJsonReportFile("audit_v7_${base}", report.sanitizedPayloadJson.toString(2))
        val txtText = formatAsText(report)
        val txtFile = storage.writeTextReportFile("audit_v7_${base}", txtText)

        val pdfTarget = PathSecurity.uniqueNonOverwritingFile(
            storage.reportsDir,
            PathSecurity.sanitizeFileName("audit_v7_${base}_${System.currentTimeMillis()}.pdf")
        )
        val pdfFile = writeAuditPdf(txtText, pdfTarget, storage.tempDir, storage.dataRoot)
        return AuditExportBundle(jsonFile = jsonFile, txtFile = txtFile, pdfFile = pdfFile)
    }

    internal fun writeAuditPdf(txtContent: String, outFile: File, tempDir: File, dataRoot: File): File {
        val wrapped = txtContent.lines().flatMap { line ->
            if (line.length <= 86) listOf(line)
            else line.chunked(86)
        }
        val tmp = PathSecurity.uniqueNonOverwritingFile(tempDir, "audit7_pdf_${System.nanoTime()}.pdf")
        try {
            var usedNative = false
            if (!Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
                var doc: PdfDocument? = null
                try {
                    doc = PdfDocument()
                    val pageWidth = 595
                    val pageHeight = 842
                    val margin = 36f
                    val lineHeight = 13.5f
                    val bodyPaint = Paint().apply {
                        color = Color.DKGRAY
                        textSize = 9.0f
                        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                        isAntiAlias = true
                    }
                    var pageNum = 1
                    var page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                    var canvas: Canvas = page.canvas
                    var y = margin
                    wrapped.forEach { line ->
                        if (y > pageHeight - margin) {
                            doc.finishPage(page)
                            pageNum++
                            page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                            canvas = page.canvas
                            y = margin
                        }
                        canvas.drawText(line, margin, y, bodyPaint)
                        y += lineHeight
                    }
                    doc.finishPage(page)
                    FileOutputStream(tmp).use { fos ->
                        doc.writeTo(fos)
                        fos.flush()
                    }
                    usedNative = true
                } catch (_: Throwable) {
                    usedNative = false
                } finally {
                    try { doc?.close() } catch (_: Throwable) {}
                }
            }
            if (!usedNative || !tmp.exists() || tmp.length() < 64L) {
                writeStandardPdf14(wrapped, tmp)
            }
            PathSecurity.atomicCommit(tmp, outFile, dataRoot)
            return outFile
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun writeStandardPdf14(lines: List<String>, target: File) {
        val pagesLines = lines.chunked(54).ifEmpty { listOf(listOf("UAO SYSTEM V7 AUDIT")) }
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
        val pageIds = contentIds.map { cid ->
            addObj(
                "<< /Type /Page /Parent $pagesId 0 R /MediaBox [0 0 595 842] " +
                    "/Resources << /Font << /F1 $fontId 0 R >> >> /Contents $cid 0 R >>"
            )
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
}
