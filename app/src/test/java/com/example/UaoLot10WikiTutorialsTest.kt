package com.example

import com.example.core.models.ModuleType
import com.example.ui.screens.UAO_BEGINNER_TUTORIALS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UaoLot10WikiTutorialsTest {

    @Test
    fun `verify exactly ten beginner tutorials exist with multilingual support`() {
        assertEquals(10, UAO_BEGINNER_TUTORIALS.size)
        UAO_BEGINNER_TUTORIALS.forEach { tutorial ->
            assertTrue("Tutorial ${tutorial.id} titleEn should not be blank", tutorial.titleEn.isNotBlank())
            assertTrue("Tutorial ${tutorial.id} titleFr should not be blank", tutorial.titleFr.isNotBlank())
            assertTrue("Tutorial ${tutorial.id} titleAr should not be blank", tutorial.titleAr.isNotBlank())
            assertTrue("Tutorial ${tutorial.id} bodyEn should not be blank", tutorial.bodyEn.isNotBlank())
            assertTrue("Tutorial ${tutorial.id} bodyFr should not be blank", tutorial.bodyFr.isNotBlank())
            assertTrue("Tutorial ${tutorial.id} bodyAr should not be blank", tutorial.bodyAr.isNotBlank())
        }
    }

    @Test
    fun `verify tutorial modules map to valid UAO modules`() {
        UAO_BEGINNER_TUTORIALS.forEach { tutorial ->
            assertTrue("Tutorial ${tutorial.id} must have a valid module reference", tutorial.module != null)
            assertTrue("Tutorial ${tutorial.id} module must be a valid ModuleType", ModuleType.entries.contains(tutorial.module))
        }
    }
}
