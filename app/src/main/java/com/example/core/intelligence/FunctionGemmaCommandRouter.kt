package com.example.core.intelligence

/**
 * Offline deterministic command router that extracts structured DSP intents and numeric targets
 * from user prompts without requiring any external API or cloud service.
 */
object FunctionGemmaCommandRouter {

    data class RouteResult(
        val intent: String,
        val explanation: String,
        val extractedParams: Map<String, Float>
    )

    fun routeCommand(prompt: String): RouteResult {
        val q = prompt.lowercase()
        val params = mutableMapOf<String, Float>()

        val lufsMatch = Regex("(-?\\d{1,2}(?:[.,]\\d)?)\\s*lufs").find(q)
        if (lufsMatch != null) {
            lufsMatch.groupValues[1].replace(',', '.').toFloatOrNull()?.let {
                params["targetLufs"] = it.coerceIn(-24f, -6f)
            }
        } else {
            when {
                "club" in q || "cd" in q -> params["targetLufs"] = -10.5f
                "podcast" in q || "voix" in q || "apple" in q -> params["targetLufs"] = -16.0f
                "broadcast" in q || "tv" in q -> params["targetLufs"] = -23.0f
                "spotify" in q || "stream" in q -> params["targetLufs"] = -14.0f
            }
        }

        val ceilingMatch = Regex("(-?\\d(?:[.,]\\d)?)\\s*dbtp").find(q)
        if (ceilingMatch != null) {
            ceilingMatch.groupValues[1].replace(',', '.').toFloatOrNull()?.let {
                params["ceilingDbtp"] = it.coerceIn(-3.0f, -0.1f)
            }
        }

        val hpfMatch = Regex("(\\d{2,3})\\s*hz").find(q)
        if (hpfMatch != null && ("hpf" in q || "passe" in q || "highpass" in q || "coupe" in q)) {
            hpfMatch.groupValues[1].toFloatOrNull()?.let {
                params["highPassHz"] = it.coerceIn(20f, 120f)
            }
        }

        if ("basses" in q || "bass" in q || "grave" in q) {
            params["lowShelfDb"] = if ("moins" in q || "coupe" in q || "redui" in q) -1.5f else 1.4f
        }
        if ("brill" in q || "air" in q || "aigu" in q) {
            params["airShelfDb"] = if ("moins" in q || "doux" in q) -0.8f else 1.5f
        }
        if ("voix" in q || "clart" in q || "presence" in q) {
            params["presenceDb"] = 1.4f
        }

        if ("prominen" in q || "résonan" in q || "resonan" in q || "pic" in q || "siffl" in q) {
            params["spectralProminenceStrength"] = 0.70f
        }

        val intent = when {
            "nettoi" in q || "bruit" in q || "noise" in q || "clip" in q ||
                "prominen" in q || "résonan" in q || "resonan" in q -> "CLEAN_RESTORE"
            "stéréo" in q || "stereo" in q || "large" in q -> "STEREO_ENHANCE"
            "export" in q || "mp3" in q || "flac" in q || "opus" in q -> "EXPORT_CONVERT"
            else -> "MASTER_BALANCE"
        }

        val explanation = "Routage natif hors ligne ($intent)"
        return RouteResult(intent = intent, explanation = explanation, extractedParams = params)
    }
}
