package de.ckbaxter.frostock.data

import de.ckbaxter.frostock.domain.Status
import de.ckbaxter.frostock.domain.daysLeft
import de.ckbaxter.frostock.domain.statusFor
import de.ckbaxter.frostock.domain.textColorFor
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** So viele Einträge behält der Verlauf, damit die Datei nicht endlos wächst. */
const val MAX_MOVEMENTS = 2000

private const val DEFAULT_COLOR = "#6B7280"

@Serializable
private data class DefaultCategory(val name: String, val color: String, val children: List<DefaultCategory> = emptyList())

/** Zugriff auf eine Art von Datensätzen, damit Anlegen, Ändern und Löschen nur einmal dastehen. */
class Table<T : StoredRecord>(
    val rows: (Book) -> Map<String, T>,
    val with: (Book, Map<String, T>) -> Book,
    /** Setzt Version, Änderungsnummer, Zeitpunkt der Änderung und der Löschung. */
    val stamp: (T, Int, Long, String, String?) -> T,
)

val FREEZERS = Table<Freezer>({ it.freezers }, { b, r -> b.copy(freezers = r) }) { x, v, seq, at, gone ->
    x.copy(version = v, seq = seq, updatedAt = at, deletedAt = gone)
}
val COMPARTMENTS = Table<Compartment>({ it.compartments }, { b, r -> b.copy(compartments = r) }) { x, v, seq, at, gone ->
    x.copy(version = v, seq = seq, updatedAt = at, deletedAt = gone)
}
val CATEGORIES = Table<Category>({ it.categories }, { b, r -> b.copy(categories = r) }) { x, v, seq, at, gone ->
    x.copy(version = v, seq = seq, updatedAt = at, deletedAt = gone)
}
val ARTICLES = Table<Article>({ it.articles }, { b, r -> b.copy(articles = r) }) { x, v, seq, at, gone ->
    x.copy(version = v, seq = seq, updatedAt = at, deletedAt = gone)
}

fun notFound() = ApiException(404, "not_found", "Der Datensatz wurde nicht gefunden.")
fun invalid(message: String) = ApiException(422, "validation_error", message)
private fun inUse(message: String) = ApiException(409, "in_use", message)

/**
 * Die Regeln aus app/frostock/service.py für den Betrieb ohne Server. Ändert sich dort etwas, gehört es auch hierher.
 * Alle Änderungen eines Aufrufs entstehen in [book] und gelten erst, wenn der Aufrufer es speichert.
 */
class LocalRules(book: Book, private val now: () -> String, private val newId: () -> String) {
    var book: Book = book
        private set

    // ---------- Datensätze ----------

    fun <T : StoredRecord> live(table: Table<T>): List<T> = table.rows(book).values.filter { it.deletedAt == null }

    private fun <T : StoredRecord> find(table: Table<T>, id: String): T =
        table.rows(book)[id]?.takeIf { it.deletedAt == null } ?: throw notFound()

    private fun <T : StoredRecord> checked(table: Table<T>, id: String, version: Int): T = find(table, id).also {
        if (it.version != version) throw ApiException(409, "version_conflict", "Der Datensatz wurde inzwischen geändert.")
    }

    private fun <T : StoredRecord> put(table: Table<T>, value: T, version: Int, at: String, deleted: Boolean = false): T {
        val row = table.stamp(value, version, book.seq + 1, at, at.takeIf { deleted })
        book = table.with(book.copy(seq = row.seq), table.rows(book) + (row.id to row))
        return row
    }

    private fun <T : StoredRecord> insert(table: Table<T>, value: T): T = put(table, value, 1, now())
    private fun <T : StoredRecord> write(table: Table<T>, value: T): T = put(table, value, value.version + 1, now())
    private fun <T : StoredRecord> remove(table: Table<T>, value: T) {
        put(table, value, value.version + 1, now(), deleted = true)
    }

    /** Nur die Änderungsnummer erhöhen, damit die Oberfläche neu berechnete Angaben bekommt. */
    private fun touch(articles: List<Article>) = articles.forEach { put(ARTICLES, it, it.version, it.updatedAt) }

    /** Status und Resttage hängen vom Datum ab, an einem neuen Tag gelten alle Artikel als geändert. */
    fun touchAll() = touch(live(ARTICLES))

    private fun log(
        a: Article, kind: String, field: String? = null, delta: Int? = null, from: String? = null, to: String? = null,
    ) {
        val entry = Movement(newId(), a.id, a.name, kind, field, delta, from, to, at = now())
        book = book.copy(movements = (book.movements + entry).takeLast(MAX_MOVEMENTS))
    }

    // ---------- Gefrierschränke und Fächer ----------

    fun createFreezer(name: String): Freezer = insert(FREEZERS, Freezer(newId(), name))

    fun updateFreezer(id: String, version: Int, name: String?): Freezer =
        checked(FREEZERS, id, version).let { write(FREEZERS, it.copy(name = name ?: it.name)) }

    fun deleteFreezer(id: String, version: Int) {
        val freezer = checked(FREEZERS, id, version)
        val own = live(COMPARTMENTS).filter { it.freezerId == id }
        if (own.any(::hasArticles)) throw inUse("Im Gefrierschrank liegen noch Artikel. Erst umbuchen oder entnehmen.")
        own.forEach { remove(COMPARTMENTS, it) }
        remove(FREEZERS, freezer)
    }

    fun createCompartment(freezerId: String, number: Int, label: String?): Compartment {
        find(FREEZERS, freezerId)
        if (live(COMPARTMENTS).any { it.freezerId == freezerId && it.number == number }) {
            throw invalid("Fach $number gibt es in diesem Gefrierschrank schon.")
        }
        return insert(COMPARTMENTS, Compartment(newId(), freezerId, number, label))
    }

    fun deleteCompartment(id: String, version: Int) {
        val compartment = checked(COMPARTMENTS, id, version)
        if (hasArticles(compartment)) throw inUse("Im Fach liegen noch Artikel. Erst umbuchen oder entnehmen.")
        remove(COMPARTMENTS, compartment)
    }

    private fun hasArticles(c: Compartment): Boolean = live(ARTICLES).any { it.compartmentId == c.id }

    // ---------- Kategorien ----------

    /** Standardkategorien, genau einmal beim ersten Start. */
    fun seedCategories(json: String) {
        var order = 0
        fun add(c: DefaultCategory, parent: String?): String =
            insert(CATEGORIES, Category(newId(), c.name, c.color, parent, order++)).id
        LocalJson.decodeFromString<List<DefaultCategory>>(json).forEach { main ->
            val parent = add(main, null)
            main.children.forEach { add(it, parent) }
        }
    }

    fun createCategory(name: String, color: String, parentId: String?): Category {
        if (parentId != null) {
            val parent = live(CATEGORIES).firstOrNull { it.id == parentId } ?: throw invalid("Die Hauptkategorie gibt es nicht.")
            if (parent.parentId != null) throw invalid("Es gibt nur zwei Ebenen: Unterkategorien unter Hauptkategorien.")
        }
        return insert(CATEGORIES, Category(newId(), name, color, parentId))
    }

    fun updateCategory(id: String, version: Int, name: String?, color: String?): Category {
        val old = checked(CATEGORIES, id, version)
        val updated = write(CATEGORIES, old.copy(name = name ?: old.name, color = color ?: old.color))
        touch(live(ARTICLES).filter { id in it.categoryIds }) // ihre Farbe kommt aus der Kategorie
        return updated
    }

    fun deleteCategory(id: String, version: Int) {
        val category = checked(CATEGORIES, id, version)
        if (live(CATEGORIES).any { it.parentId == id }) {
            throw inUse("Die Kategorie hat noch Unterkategorien. Erst diese löschen.")
        }
        touch(live(ARTICLES).filter { id in it.categoryIds }.map { it.copy(categoryIds = it.categoryIds - id) })
        remove(CATEGORIES, category)
    }

    // ---------- Artikel ----------

    private fun checkCompartment(id: String) {
        if (live(COMPARTMENTS).none { it.id == id }) throw invalid("Das Fach gibt es nicht.")
    }

    private fun checkCategories(ids: List<String>): List<String> {
        val known = live(CATEGORIES).map { it.id }.toSet()
        if (!known.containsAll(ids)) throw invalid("Eine Kategorie gibt es nicht.")
        return ids.distinct()
    }

    /** [draft]: neuer Artikel, die ID vergibt diese Funktion. */
    fun createArticle(draft: Article): Article {
        checkCompartment(draft.compartmentId)
        val a = insert(ARTICLES, draft.copy(id = newId(), categoryIds = checkCategories(draft.categoryIds)))
        log(a, "create", field = "packs", delta = a.packs, to = a.compartmentId)
        return a
    }

    /**
     * Stammdaten und Mengen. Geänderte Mengen landen im Verlauf. Werden es weniger Packungen, war die angebrochene
     * dabei: Die Markierung entfällt, wenn [opened] nichts anderes vorgibt.
     */
    fun updateArticle(id: String, version: Int, opened: Boolean? = null, change: (Article) -> Article): Article {
        val old = checked(ARTICLES, id, version)
        val changed = change(old)
        if (opened == true && changed.packs == 0) throw invalid("Ohne Packung lässt sich nichts als angebrochen markieren.")
        val wasOpened = old.opened == true
        val isOpened = opened ?: (wasOpened && changed.packs >= old.packs)
        val a = write(ARTICLES, changed.copy(categoryIds = checkCategories(changed.categoryIds), opened = isOpened))
        listOf(
            Triple("packs", old.packs, a.packs),
            Triple("grams", old.grams ?: 0, a.grams ?: 0),
            Triple("portions", old.portions ?: 0, a.portions ?: 0),
        ).forEach { (field, before, after) -> if (after != before) log(a, "adjust", field = field, delta = after - before) }
        // Fällt die Markierung mit einer entnommenen Packung weg, steht im Verlauf schon die Entnahme
        if (isOpened != wasOpened && a.packs >= old.packs) log(a, if (isOpened) "open" else "close")
        return a
    }

    fun deleteArticle(id: String, version: Int) {
        val a = checked(ARTICLES, id, version)
        log(a, "delete", field = "packs", delta = -a.packs)
        remove(ARTICLES, a)
    }

    /** Menge um [delta] ändern, nie unter 0 und nie über [max]. */
    fun adjustArticle(id: String, version: Int, field: String, delta: Int, max: Int): Article {
        val old = checked(ARTICLES, id, version)
        val current = when (field) {
            "packs" -> old.packs
            "grams" -> old.grams
            else -> old.portions
        } ?: 0
        val value = (current + delta).coerceIn(0, max)
        if (value == current) return old
        val a = write(
            ARTICLES,
            when (field) {
                // Die angebrochene Packung wird zuerst aufgebraucht
                "packs" -> old.copy(packs = value, opened = old.opened == true && value > current)
                "grams" -> old.copy(grams = value)
                else -> old.copy(portions = value)
            },
        )
        log(a, "adjust", field = field, delta = value - current)
        return a
    }

    fun moveArticle(id: String, version: Int, compartmentId: String): Article {
        val old = checked(ARTICLES, id, version)
        checkCompartment(compartmentId)
        if (compartmentId == old.compartmentId) return old
        val a = write(ARTICLES, old.copy(compartmentId = compartmentId))
        log(a, "move", from = old.compartmentId, to = compartmentId)
        return a
    }

    /** Die neuesten Einträge zuerst. */
    fun movements(articleId: String?, limit: Int): List<Movement> =
        book.movements.asReversed().filter { articleId == null || it.articleId == articleId }.take(limit)

    // ---------- Einstellungen und Abgleich ----------

    fun setSoonDays(days: Int) {
        if (days == book.soonDays) return
        book = book.copy(soonDays = days)
        touchAll() // Status hängt von der Schwelle ab
    }

    /** Artikel mit allem, was sich aus Datum und Kategorien ergibt. */
    fun derived(a: Article, today: LocalDate): Article {
        val categories = a.categoryIds.mapNotNull { book.categories[it] }.filter { it.deletedAt == null }
            .sortedWith(compareBy({ it.sortOrder }, { it.name }))
        val color = (categories.firstOrNull { it.parentId != null } ?: categories.firstOrNull())?.color ?: DEFAULT_COLOR
        val days = daysLeft(LocalDate.parse(a.bestBefore), today)
        return a.copy(
            categoryIds = categories.map { it.id },
            opened = a.opened == true,
            status = when (statusFor(days, book.soonDays)) {
                Status.EXPIRED -> "expired"
                Status.SOON -> "soon"
                Status.OK -> "ok"
            },
            daysLeft = days,
            color = color,
            textColor = textColorFor(color),
        )
    }

    fun sync(since: Long, today: LocalDate): SyncResponse {
        fun <T : StoredRecord> changed(table: Table<T>) = table.rows(book).values.filter { it.seq > since }.sortedBy { it.seq }
        return SyncResponse(
            cursor = book.seq,
            epoch = book.epoch,
            freezers = changed(FREEZERS),
            compartments = changed(COMPARTMENTS),
            categories = changed(CATEGORIES),
            articles = changed(ARTICLES).map { derived(it, today) },
            settings = Settings(book.soonDays),
        )
    }
}
