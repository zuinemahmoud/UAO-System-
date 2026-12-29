package com.example

import com.example.core.library.QuickActionsCenter
import com.example.core.models.ModuleType
import com.example.ui.screens.MfthCreatorIdentity
import com.example.ui.screens.UAO_WIKI_ENTRIES
import com.example.ui.screens.buildWikiAssistantPrompt
import com.example.ui.screens.findMatchingWikiEntries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UaoPhase6AboutWikiTest {

    @Test
    fun `mfth creator identity preserves exact attribution and non-empty philosophy`() {
        assertEquals("Mahmoud Zuine", MfthCreatorIdentity.FOUNDER_NAME)
        assertTrue(MfthCreatorIdentity.STUDIO_NAME.contains("MFTH Studio"))
        assertTrue(MfthCreatorIdentity.ORIGIN.contains("Morocco"))
        assertTrue(MfthCreatorIdentity.COPYRIGHT.contains("2010–2026"))
        assertEquals("https://github.com/zuinemahmoud/UAO-System-", MfthCreatorIdentity.REPOSITORY_URL)
        assertTrue(MfthCreatorIdentity.MISSION_STATEMENT.isNotBlank())
        assertTrue(MfthCreatorIdentity.PHILOSOPHY_PILLARS.size >= 4)
        MfthCreatorIdentity.PHILOSOPHY_PILLARS.forEach { pillar ->
            assertTrue(pillar.isNotBlank())
        }
    }

    @Test
    fun `wiki search matches relevant modules and builds grounded prompt`() {
        val masteringMatches = findMatchingWikiEntries("Comment régler mastering LUFS ?", maxResults = 3)
        assertTrue(masteringMatches.isNotEmpty())
        assertTrue(masteringMatches.any { it.module == ModuleType.MASTER })

        val prompt = buildWikiAssistantPrompt("Comment protéger avec un watermark ?", findMatchingWikiEntries("watermark"))
        assertTrue(prompt.contains("MFTH Studio"))
        assertTrue(prompt.contains("Watermark"))
        assertFalse(prompt.contains("Firebase", ignoreCase = true))
    }

    @Test
    fun `all 26 modules are reachable from quick actions and documented cleanly`() {
        val quickCovered = QuickActionsCenter.allActions.map { it.targetModule }.toSet()
        assertEquals(ModuleType.entries.toSet(), quickCovered)

        val wikiCovered = UAO_WIKI_ENTRIES.mapNotNull { it.module }.toSet()
        val expectedWiki = ModuleType.entries.filter { it != ModuleType.HELP_ABOUT }.toSet()
        assertEquals(expectedWiki, wikiCovered)
    }
}
