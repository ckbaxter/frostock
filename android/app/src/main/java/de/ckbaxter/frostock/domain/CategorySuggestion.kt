package de.ckbaxter.frostock.domain

import de.ckbaxter.frostock.data.Article
import de.ckbaxter.frostock.data.Category
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.Normalizer
import java.util.Locale

/** Vorauswahl für einen neuen Artikel. [suggested]: aus der Stichwortliste geraten, nicht von einem gleichnamigen Artikel. */
data class CategoryPreset(val ids: List<String> = emptyList(), val suggested: Boolean = false)

private const val DISH = "Einzelne Gerichte"
private val SPACES = Regex("\\s+")
private val NO_LETTERS = Regex("[^\\p{L}]+")

fun normName(name: String): String =
    Normalizer.normalize(name, Normalizer.Form.NFC).lowercase(Locale.ROOT).replace("ß", "ss").trim().replace(SPACES, " ")

/**
 * Kategorie beim Anlegen eines Artikels. Dieselben Regeln wie in web/app.js, dieselbe Liste ([keywordsJson]) und
 * dieselben Testfälle (tests/category_cases.json).
 */
class CategorySuggestion(keywordsJson: String) {
    /** [category] null: Das Wort ist bekannt, passt aber in keine Kategorie (Kräuterbutter ist kein Kraut). */
    @Serializable
    private data class Entry(val category: String?, val words: List<String>, val weak: List<String>)

    private data class Hit(val category: String?, val weak: Boolean)

    private val entries = Json.decodeFromString<List<Entry>>(keywordsJson)

    fun presetFor(name: String, categories: List<Category>, articles: List<Article>, removed: List<Article>): CategoryPreset {
        val key = normName(name)
        if (key.isEmpty()) return CategoryPreset()
        val live = categories.map { it.id }.toSet()
        fun known(list: List<Article>) = list.filter { a -> normName(a.name) == key && a.categoryIds.any { it in live } }
            .maxWithOrNull(compareBy<Article>({ it.updatedAt }, { it.seq }))
        (known(articles) ?: known(removed))?.let { a -> return CategoryPreset(a.categoryIds.filter { it in live }) }
        val wanted = keywordCategory(name)?.let(::normName) ?: return CategoryPreset()
        val category = categories.firstOrNull { normName(it.name) == wanted } ?: return CategoryPreset()
        return CategoryPreset(listOf(category.id), suggested = true)
    }

    /** Name der Kategorie laut Liste oder null. Was hinter „mit“ oder „in“ steht, zählt nur, wenn davor nichts passt. */
    fun keywordCategory(name: String): String? {
        val words = normName(name).split(NO_LETTERS).filter { it.isNotEmpty() }
        val cut = words.withIndex().firstOrNull { (i, w) -> i > 0 && (w == "mit" || w == "in") }?.index
        val parts = if (cut == null) listOf(words) else listOf(words.take(cut), words.drop(cut + 1))
        for (part in parts) {
            val hits = part.mapNotNull(::matchWord).filter { it.category != null }
            val hit = hits.firstOrNull { it.category == DISH } ?: hits.firstOrNull { !it.weak } ?: hits.firstOrNull()
            if (hit != null) return hit.category
        }
        return null
    }

    /**
     * Bester Treffer für ein einzelnes Wort: erst ganze Wörter und Wortenden (Hähnchencurry ist ein Curry), dann
     * Wortanfänge (Lachsfilet), zuletzt allgemeine Begriffe wie „Schnitzel“. Innerhalb davon das längste Stichwort.
     */
    private fun matchWord(word: String): Hit? {
        fun longest(weak: Boolean, fits: (String) -> Boolean): Hit? = entries
            .flatMap { e -> (if (weak) e.weak else e.words).filter(fits).map { it.length to e.category } }
            .maxByOrNull { it.first }
            ?.let { Hit(it.second, weak) }

        fun starts(k: String) = k.length >= 4 && word.startsWith(k)
        return longest(false) { word.endsWith(it) }
            ?: longest(false, ::starts)
            ?: longest(true) { word.endsWith(it) || starts(it) }
    }
}
