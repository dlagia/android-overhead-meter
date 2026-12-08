package io.github.dlagia.aom

import io.github.dlagia.aom.model.GlossaryCategory
import io.github.dlagia.aom.model.MetricCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlossaryCatalogTest {

    @Test
    fun glossaryEntriesHaveUniqueIdsNonBlankFieldsAndCoverAllCategories() {
        val items = MetricCatalog.glossary
        assertTrue(items.isNotEmpty())

        val ids = items.map { it.id }
        assertEquals("Duplicate glossary IDs would crash Compose LazyColumn keys", ids.size, ids.toSet().size)

        items.forEach { item ->
            assertTrue("Blank id", item.id.isNotBlank())
            assertTrue("Blank term for ${item.id}", item.term.isNotBlank())
            assertTrue("Blank plainMeaning for ${item.id}", item.plainMeaning.isNotBlank())
            assertTrue("Blank impact for ${item.id}", item.impact.isNotBlank())
        }

        GlossaryCategory.entries.forEach { cat ->
            assertTrue(
                "Category ${cat.name} must have at least one glossary item",
                items.any { it.category == cat }
            )
        }
    }

    @Test
    fun filterGlossaryMatchesTermsAliasesMultiTokensCategoriesAndSpecialCharsSafely() {
        assertEquals(MetricCatalog.glossary.size, MetricCatalog.filterGlossary("   ").size)

        val pssMatches = MetricCatalog.filterGlossary("smaps_rollup")
        assertTrue(pssMatches.any { it.id == "pss" })

        val multiToken = MetricCatalog.filterGlossary("  SuSFS   mount ")
        assertTrue(multiToken.any { it.id == "susfs" })

        val statsOnly = MetricCatalog.filterGlossary("PSS", GlossaryCategory.STATS)
        assertTrue(statsOnly.isEmpty())

        val memOnly = MetricCatalog.filterGlossary("PSS", GlossaryCategory.MEMORY_CPU)
        assertTrue(memOnly.any { it.id == "pss" })

        // Regex metacharacters in user input must never throw PatternSyntaxException
        val regexChars = MetricCatalog.filterGlossary("[a-z]+(.*\\")
        assertTrue(regexChars.isEmpty())

        assertTrue(MetricCatalog.filterGlossary("nonexistent_xyz_term_999").isEmpty())
    }

    @Test
    fun unitGuideSeparatesCswAndVmasAndIncludesPercentilesAndQuickReadSteps() {
        val symbols = MetricCatalog.unitGuide.map { it.symbol }
        assertTrue(symbols.contains("csw"))
        assertTrue(symbols.contains("VMAs"))
        assertTrue(symbols.contains("P25 / P75 / P99 / MAD"))
        assertFalse(symbols.contains("csw / VMAs"))

        val vmaEntry = MetricCatalog.unitGuide.first { it.symbol == "VMAs" }
        assertTrue(vmaEntry.meaning.contains("libraries") || vmaEntry.meaning.contains("mapped"))

        assertEquals(3, MetricCatalog.quickReadSteps.size)
        MetricCatalog.quickReadSteps.forEach { (title, body) ->
            assertTrue(title.isNotBlank())
            assertTrue(body.isNotBlank())
        }
    }
}
