package de.ckbaxter.frostock.domain

import de.ckbaxter.frostock.data.Article
import de.ckbaxter.frostock.data.Category
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class CategorySuggestionTest {

    private val suggestion = CategorySuggestion(File("src/main/assets/category_keywords.json").readText())
    private val categories = listOf("Fische", "Beilagen", "Desserts").map { Category(id = it.lowercase(), name = it, color = "#000000") }

    private fun article(name: String, updatedAt: String, vararg categoryIds: String) = Article(
        id = "$name$updatedAt", name = name, packs = 1, frozenOn = "2026-12-01", bestBefore = "2027-06-01",
        compartmentId = "f", categoryIds = categoryIds.toList(), updatedAt = updatedAt,
    )

    private fun preset(name: String, articles: List<Article> = emptyList(), removed: List<Article> = emptyList()) =
        suggestion.presetFor(name, categories, articles, removed)

    /** Dieselben Fälle prüft tests_web für die Web-App. */
    @Test
    fun stichwoerter() {
        val cases = Json.decodeFromString<Map<String, String?>>(File("../../tests/category_cases.json").readText())
        assertEquals(cases, cases.mapValues { suggestion.keywordCategory(it.key) })
    }

    @Test
    fun ausDerListeIstEinVorschlag() {
        assertEquals(CategoryPreset(listOf("fische"), suggested = true), preset("Lachsfilet"))
        assertEquals(CategoryPreset(), preset("Blätterteig"))
        assertEquals(CategoryPreset(), preset("  "))
        assertEquals("Umbenannte oder gelöschte Kategorien zählen nicht", CategoryPreset(), preset("Erbsen"))
    }

    @Test
    fun bekannterArtikelGehtVor() {
        val old = article("Lachs", "2026-12-01T10:00:00Z", "desserts")
        val new = article("lachs", "2026-12-02T10:00:00Z", "beilagen", "fische")
        assertEquals(CategoryPreset(listOf("beilagen", "fische")), preset(" LACHS ", listOf(new, old)))
        assertEquals("Vorhandene vor gelöschten", CategoryPreset(listOf("desserts")), preset("Lachs", listOf(old), listOf(new)))
        assertEquals(CategoryPreset(listOf("beilagen", "fische")), preset("Lachs", removed = listOf(new)))
    }

    @Test
    fun ohneGueltigeKategorieGiltDieListe() {
        val none = article("Lachs", "2026-12-01T10:00:00Z")
        val gone = article("Lachs", "2026-12-02T10:00:00Z", "gibt-es-nicht")
        assertEquals(CategoryPreset(listOf("fische"), suggested = true), preset("Lachs", listOf(none, gone)))
    }
}
