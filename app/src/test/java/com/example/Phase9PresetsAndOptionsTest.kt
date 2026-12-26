package com.example

import com.example.core.ai.AiGlobalConfig
import com.example.core.models.ExportFormat
import com.example.core.models.ModuleType
import com.example.core.models.UaoMasterStyle
import com.example.core.models.UaoPresetCatalog
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase9PresetsAndOptionsTest {

    @Test
    fun curatedCatalogHas10TemplatesAcrossModulesAndPreserves8MasterStyles() {
        assertEquals(8, UaoMasterStyle.entries.size)
        val templates = UaoPresetCatalog.curatedTemplates
        assertEquals(10, templates.size)
        val modulesCovered = templates.map { it.module }.toSet()
        assertTrue(ModuleType.MASTER in modulesCovered)
        assertTrue(ModuleType.CLEANING in modulesCovered)
        assertTrue(ModuleType.ENHANCE in modulesCovered)
        assertTrue(ModuleType.EXPORT in modulesCovered)

        templates.forEach { tpl ->
            assertTrue(tpl.name.isNotBlank())
            assertTrue(tpl.description.isNotBlank())
            val obj = JSONObject(tpl.parametersJson)
            assertTrue("Template ${tpl.id} must define parameters", obj.length() > 0)
        }

        val broadcast = templates.first { it.id == "tpl_broadcast_r128" }
        assertEquals(-23.0, JSONObject(broadcast.parametersJson).getDouble("targetLufs"), 0.01)

        val wav32f = templates.first { it.id == "tpl_export_wav32f_96k" }
        val wavObj = JSONObject(wav32f.parametersJson)
        assertEquals(ExportFormat.WAV_32F.name, wavObj.getString("format"))
        assertEquals(96000, wavObj.getInt("sampleRate"))
    }

    @Test
    fun parseImportJsonHandlesWrappedArraysAndFiltersMalformedOrInvalidModules() {
        val wrappedJson = """
            {
              "presets": [
                {
                  "name": "Master Doux",
                  "module_id": "master",
                  "description": "Warm master",
                  "parameters_json": {"targetLufs": -14.5, "ceilingDbtp": -1.2}
                },
                {
                  "name": "Clean Voix",
                  "moduleId": "cleaning",
                  "description": "Voice pass",
                  "parametersJson": "{\"highPassHz\":60}"
                },
                {
                  "name": "Invalid Module",
                  "module_id": "evil_exec",
                  "parameters_json": {"x": 1}
                },
                {
                  "name": "Bad Params",
                  "module_id": "enhance",
                  "parameters_json": "not-json"
                },
                {
                  "name": "",
                  "module_id": "export",
                  "parameters_json": {"sampleRate": 48000}
                }
              ]
            }
        """.trimIndent()

        val parsed = UaoPresetCatalog.parseImportJson(wrappedJson)
        assertEquals(2, parsed.size)
        assertEquals("Master Doux", parsed[0].name)
        assertEquals(ModuleType.MASTER.id, parsed[0].moduleId)
        assertEquals(-14.5, JSONObject(parsed[0].parametersJson).getDouble("targetLufs"), 0.01)
        assertEquals("Clean Voix", parsed[1].name)
        assertEquals(ModuleType.CLEANING.id, parsed[1].moduleId)

        val rawArrayJson = """
            [
              {
                "name": "Export FLAC 48k",
                "module_id": "export",
                "parameters_json": {"format": "FLAC", "sampleRate": 48000}
              }
            ]
        """.trimIndent()
        val parsedArray = UaoPresetCatalog.parseImportJson(rawArrayJson)
        assertEquals(1, parsedArray.size)
        assertEquals(ModuleType.EXPORT.id, parsedArray[0].moduleId)

        assertTrue(UaoPresetCatalog.parseImportJson("   ").isEmpty())
    }

    @Test
    fun globalAiConfigKeepsLanOptInFalseByDefault() {
        val cfg = AiGlobalConfig()
        assertFalse(cfg.allowLanEndpoints)
        assertFalse(cfg.strictOfflineMode)
        assertTrue(cfg.useLoadedLocalGgufFirst)
    }
}
