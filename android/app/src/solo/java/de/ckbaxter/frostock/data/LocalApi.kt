package de.ckbaxter.frostock.data

import de.ckbaxter.frostock.domain.defaultBestBefore
import de.ckbaxter.frostock.domain.normName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.UUID

private const val MAX_COUNT = 9_999
private const val MAX_GRAMS = 100_000
private const val MAX_REMEMBERED = 500
private val COLOR = Regex("#[0-9A-Fa-f]{6}")

private fun wrong() = invalid("Eingabe ungültig.")

/** Felder einer Anfrage, geprüft wie in app/frostock/schemas.py. */
private class Fields(body: JsonElement?) {
    private val body = body as? JsonObject ?: JsonObject(emptyMap())

    fun has(key: String): Boolean = key in body
    private fun isNull(key: String): Boolean = body[key] is JsonNull

    private fun raw(key: String): JsonPrimitive? = when (val value = body[key]) {
        null -> null
        is JsonPrimitive -> value
        else -> throw wrong()
    }

    private fun string(key: String, max: Int): String? = raw(key)?.let {
        if (!it.isString || it.content.codePointCount(0, it.content.length) > max) throw wrong()
        it.content
    }

    /** Name ohne Leerzeichen am Rand, nie leer. Null, wenn das Feld fehlt. */
    fun name(max: Int): String? = string("name", Int.MAX_VALUE)?.trim()?.also {
        if (it.isEmpty() || it.codePointCount(0, it.length) > max) throw wrong()
    }

    /** Text, der fehlen oder null sein darf. */
    fun text(key: String, max: Int): String? = if (isNull(key)) null else string(key, max)

    fun int(key: String, range: IntRange): Int? =
        raw(key)?.let { p -> p.takeUnless(JsonPrimitive::isString)?.intOrNull?.takeIf { it in range } ?: throw wrong() }

    /** Zahl, die auch null sein darf (keine Angabe). */
    fun optionalInt(key: String, range: IntRange): Int? = if (isNull(key)) null else int(key, range)

    fun bool(key: String): Boolean? =
        raw(key)?.let { p -> p.takeUnless(JsonPrimitive::isString)?.booleanOrNull ?: throw wrong() }

    fun version(): Int = need(int("version", 1..Int.MAX_VALUE))
    fun color(): String? = string("color", 7)?.also { if (!COLOR.matches(it)) throw wrong() }

    /** Datum im Format JJJJ-MM-TT. */
    fun day(key: String): String? = string(key, 10)?.also {
        val year = try {
            LocalDate.parse(it).year
        } catch (_: DateTimeParseException) {
            throw wrong()
        }
        if (year !in 1900..2999) throw wrong()
    }

    fun ids(key: String): List<String>? = body[key]?.let { list ->
        (list as? JsonArray ?: throw wrong()).map { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content ?: throw wrong() }
    }

    fun <T> need(value: T?): T = value ?: throw wrong()
}

/**
 * Beantwortet die Anfragen der App auf dem Handy selbst, mit denselben Regeln wie der Server ([LocalRules]). Dadurch
 * bleiben Oberfläche und Abgleich für beide Apps gleich. Eine Änderung ist erst bestätigt, wenn sie gespeichert ist.
 */
class LocalApi(
    dir: File,
    private val defaultCategories: () -> String,
    private val today: () -> LocalDate = { LocalDate.now() },
    private val now: () -> String = { Instant.now().truncatedTo(ChronoUnit.SECONDS).toString() },
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : Api {
    override val json: Json = LocalJson

    private val store = LocalStore(dir)
    private val lock = Mutex()
    private var book: Book? = null

    /** Tag, für den Status und Resttage zuletzt abgerufen wurden. */
    private var statusDay: LocalDate? = null

    // ---------- Speicher ----------

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                block()
            } catch (_: DamagedException) {
                throw ApiException(500, "damaged", "Der gespeicherte Bestand ist beschädigt und lässt sich nicht lesen. Es wurde nichts gelöscht.")
            } catch (_: IOException) {
                throw ApiException(500, "storage", "Der Bestand ließ sich nicht speichern oder lesen. Ist der Speicher des Handys voll?")
            }
        }
    }

    private fun current(): Book = book ?: open().also { book = it }

    private fun open(): Book {
        val saved = store.load()
            ?: return LocalRules(Book(newId(), 0), now, newId).apply { seedCategories(defaultCategories()) }.book
        // Löschmarkierungen braucht nur die laufende Oberfläche, und die beginnt nach dem Start der App von vorn.
        // Ausnahme: gelöschte Artikel mit Kategorie, damit beim nächsten Anlegen dieselbe Kategorie vorausgewählt ist
        fun <T : StoredRecord> Map<String, T>.live() = filterValues { it.deletedAt == null }
        return saved.copy(
            freezers = saved.freezers.live(), compartments = saved.compartments.live(),
            categories = saved.categories.live(), articles = saved.articles.live() + rememberedArticles(saved),
        )
    }

    /** Je Name den zuletzt gelöschten Artikel mit Kategorie, höchstens [MAX_REMEMBERED], damit die Datei klein bleibt. */
    private fun rememberedArticles(saved: Book): Map<String, Article> = saved.articles.values
        .filter { it.deletedAt != null && it.categoryIds.isNotEmpty() }
        .sortedByDescending { it.seq }
        .distinctBy { normName(it.name) }
        .take(MAX_REMEMBERED)
        .associateBy { it.id }

    private suspend fun <T> read(block: LocalRules.() -> T): T = locked { LocalRules(current(), now, newId).block() }

    /** Ändern und speichern. Erst danach gilt der neue Stand. */
    private suspend fun <T> change(block: LocalRules.() -> T): T = locked {
        val before = current()
        val rules = LocalRules(before, now, newId)
        val result = rules.block()
        if (rules.book !== before) {
            store.save(rules.book)
            book = rules.book
        }
        result
    }

    private suspend fun sync(since: Long): SyncResponse = locked {
        val day = today()
        val rules = LocalRules(current(), now, newId)
        if (statusDay != day) {
            // Nicht speichern: Das ergibt sich nach jedem Start neu, und Lesen soll auch bei vollem Speicher gehen
            rules.touchAll()
            book = rules.book
            statusDay = day
        }
        rules.sync(since, day)
    }

    // ---------- Anfragen ----------

    private class Path(path: String, query: List<Pair<String, String>> = emptyList()) {
        private val parts = path.trim('/').split('/')
        private val query = query.toMap()
        val id get() = parts[1]

        /** Der Pfad mit einem Stern anstelle der ID. */
        val route = parts.mapIndexed { i, part -> if (i == 1) "*" else part }.joinToString("/")
        val version get() = query["version"]?.toIntOrNull() ?: throw wrong()
        operator fun get(key: String): String? = query[key]
    }

    private fun unknown() = ApiException(404, "not_found", "Diese Adresse gibt es nicht.")

    private fun <T> text(serializer: KSerializer<T>, value: T): String = json.encodeToString(serializer, value)
    private fun LocalRules.text(a: Article): String = text(Article.serializer(), derived(a, today()))

    override suspend fun get(path: String, query: List<Pair<String, String>>): String {
        val p = Path(path, query)
        return when (p.route) {
            "sync" -> text(SyncResponse.serializer(), sync(p["since"]?.toLongOrNull() ?: 0))
            "movements" -> read {
                text(ListSerializer(Movement.serializer()), movements(p["articleId"], p["limit"]?.toIntOrNull() ?: 50))
            }
            else -> throw unknown()
        }
    }

    override suspend fun post(path: String, body: JsonElement?, authorized: Boolean): String {
        val p = Path(path)
        val f = Fields(body)
        return when (p.route) {
            "freezers" -> change { text(Freezer.serializer(), createFreezer(f.need(f.name(40)))) }
            "compartments" -> change {
                text(
                    Compartment.serializer(),
                    createCompartment(f.need(f.text("freezerId", 64)), f.need(f.int("number", 1..999)), f.text("label", 40)),
                )
            }
            "categories" -> change {
                text(Category.serializer(), createCategory(f.need(f.name(40)), f.need(f.color()), f.text("parentId", 64)))
            }
            "articles" -> change {
                val frozenOn = f.need(f.day("frozenOn"))
                text(
                    createArticle(
                        Article(
                            id = "",
                            name = f.need(f.name(80)),
                            packs = f.int("packs", 0..MAX_COUNT) ?: 1,
                            grams = f.optionalInt("grams", 0..MAX_GRAMS),
                            portions = f.optionalInt("portions", 0..MAX_COUNT),
                            frozenOn = frozenOn,
                            bestBefore = f.day("bestBefore") ?: defaultBestBefore(LocalDate.parse(frozenOn)).toString(),
                            note = f.text("note", 500),
                            compartmentId = f.need(f.text("compartmentId", 64)),
                            categoryIds = f.ids("categoryIds") ?: emptyList(),
                        ),
                    ),
                )
            }
            "articles/*/adjust" -> change {
                val field = f.need(f.text("field", 8)?.takeIf { it in setOf("packs", "grams", "portions") })
                val max = if (field == "grams") MAX_GRAMS else MAX_COUNT
                text(adjustArticle(p.id, f.version(), field, f.need(f.int("delta", -MAX_COUNT..MAX_COUNT)), max))
            }
            "articles/*/move" -> change { text(moveArticle(p.id, f.version(), f.need(f.text("compartmentId", 64)))) }
            else -> throw unknown()
        }
    }

    override suspend fun patch(path: String, body: JsonElement): String {
        val p = Path(path)
        val f = Fields(body)
        return when (p.route) {
            "freezers/*" -> change { text(Freezer.serializer(), updateFreezer(p.id, f.version(), f.name(40))) }
            "categories/*" -> change { text(Category.serializer(), updateCategory(p.id, f.version(), f.name(40), f.color())) }
            "articles/*" -> change {
                text(
                    updateArticle(p.id, f.version(), f.bool("opened")) {
                        it.copy(
                            name = f.name(80) ?: it.name,
                            packs = f.int("packs", 0..MAX_COUNT) ?: it.packs,
                            grams = if (f.has("grams")) f.optionalInt("grams", 0..MAX_GRAMS) else it.grams,
                            portions = if (f.has("portions")) f.optionalInt("portions", 0..MAX_COUNT) else it.portions,
                            frozenOn = f.day("frozenOn") ?: it.frozenOn,
                            bestBefore = f.day("bestBefore") ?: it.bestBefore,
                            note = if (f.has("note")) f.text("note", 500) else it.note,
                            categoryIds = f.ids("categoryIds") ?: it.categoryIds,
                        )
                    },
                )
            }
            "settings" -> change {
                f.int("soonDays", 1..365)?.let(::setSoonDays)
                text(Settings.serializer(), Settings(this.book.soonDays))
            }
            else -> throw unknown()
        }
    }

    override suspend fun delete(path: String, query: List<Pair<String, String>>): String {
        val p = Path(path, query)
        when (p.route) {
            "freezers/*" -> change { deleteFreezer(p.id, p.version) }
            "compartments/*" -> change { deleteCompartment(p.id, p.version) }
            "categories/*" -> change { deleteCategory(p.id, p.version) }
            "articles/*" -> change { deleteArticle(p.id, p.version) }
            else -> throw unknown()
        }
        return ""
    }

    // ---------- Gibt es ohne Server nicht ----------

    override fun baseUrl(): String? = null
    override suspend fun revoke(base: String, token: String): Boolean = true

    /** Niemand sonst ändert den Bestand. Wartet, bis die App in den Hintergrund geht. */
    override suspend fun listen(onChanged: suspend () -> Unit) = awaitCancellation()
}
