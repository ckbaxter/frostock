package de.ckbaxter.frostock.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Anzeige-Stand. Der Server ist die Quelle der Wahrheit, dieser Stand ist nur ein Cache. */
data class State(
    val freezers: List<Freezer> = emptyList(),
    val compartments: List<Compartment> = emptyList(),
    val categories: List<Category> = emptyList(),
    val articles: List<Article> = emptyList(),
    /** Gelöschte Artikel, nur für die Kategorie beim Anlegen. */
    val removed: List<Article> = emptyList(),
    val soonDays: Int = 30,
    val loaded: Boolean = false,
)

data class ArticleDraft(
    val name: String,
    val packs: Int,
    val grams: Int?,
    val portions: Int?,
    val frozenOn: String,
    val bestBefore: String,
    val note: String?,
    val compartmentId: String,
    val categoryIds: List<String>,
)

/**
 * Stand der Verbindung zum Server.
 * [lastSuccessAt]: Zeitpunkt des letzten erfolgreichen Abrufs (Epoch-Millisekunden), null = noch nie.
 * [lastError]: Fehler des letzten Abrufs, null wenn er geklappt hat.
 */
data class SyncStatus(
    val lastSuccessAt: Long? = null,
    val lastError: Throwable? = null,
)

class Store(private val api: Api) {

    private val mutex = Mutex()
    private var cursor = 0L
    private var epoch: String? = null

    private val freezers = linkedMapOf<String, Freezer>()
    private val compartments = linkedMapOf<String, Compartment>()
    private val categories = linkedMapOf<String, Category>()
    private val articles = linkedMapOf<String, Article>()
    private val removed = linkedMapOf<String, Article>()
    private var soonDays = 30

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val _syncStatus = MutableStateFlow(SyncStatus())
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    /**
     * Holt alle Änderungen seit dem letzten Stand. Bei geänderter Epoch (z. B. nach Import) alles neu.
     * Erfolg und Fehler landen in [syncStatus]; Fehler werden zusätzlich weitergeworfen.
     */
    suspend fun sync() = mutex.withLock {
        try {
            var response = fetch(cursor)
            if (epoch != null && response.epoch != epoch) {
                clearAll()
                response = fetch(0)
            }
            apply(response)
            _syncStatus.value = SyncStatus(lastSuccessAt = System.currentTimeMillis(), lastError = null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _syncStatus.value = _syncStatus.value.copy(lastError = e)
            throw e
        }
    }

    private suspend fun fetch(since: Long): SyncResponse {
        val text = api.get("/sync", listOf("since" to since.toString()))
        return api.json.decodeFromString(SyncResponse.serializer(), text)
    }

    private fun apply(r: SyncResponse) {
        r.freezers.merge(freezers)
        r.compartments.merge(compartments)
        r.categories.merge(categories)
        r.articles.merge(articles)
        r.articles.forEach { if (it.deletedAt != null) removed[it.id] = it else removed.remove(it.id) }
        soonDays = r.settings.soonDays
        cursor = r.cursor
        epoch = r.epoch
        publish()
    }

    private fun <T : StoredRecord> List<T>.merge(target: MutableMap<String, T>) {
        forEach { if (it.deletedAt != null) target.remove(it.id) else target[it.id] = it }
    }

    private fun clearAll() {
        freezers.clear(); compartments.clear(); categories.clear(); articles.clear(); removed.clear()
        cursor = 0; epoch = null
    }

    private fun publish() {
        _state.value = State(
            freezers = freezers.values.sortedBy { it.sortOrder },
            compartments = compartments.values.sortedWith(compareBy<Compartment>({ it.freezerId }, { it.number })),
            categories = categories.values.sortedWith(compareBy<Category>({ it.parentId != null }, { it.sortOrder }, { it.name })),
            articles = articles.values.toList(),
            removed = removed.values.toList(),
            soonDays = soonDays,
            loaded = true,
        )
    }

    /** Führt einen Schreibvorgang aus und holt danach den Stand, auch bei Fehlern (z. B. version_conflict). */
    private suspend fun <T> write(block: suspend () -> T): T = try {
        block()
    } finally {
        runCatching { sync() }
    }

    // --- Bestand ---

    suspend fun createArticle(d: ArticleDraft) = write {
        api.post("/articles", buildJsonObject {
            put("name", d.name)
            put("packs", d.packs)
            d.grams?.let { put("grams", it) }
            d.portions?.let { put("portions", it) }
            put("frozenOn", d.frozenOn)
            put("bestBefore", d.bestBefore)
            d.note?.takeIf { it.isNotBlank() }?.let { put("note", it) }
            put("compartmentId", d.compartmentId)
            putJsonArray("categoryIds") { d.categoryIds.forEach { add(JsonPrimitive(it)) } }
        })
    }

    /** Stammdaten und Mengen ändern. Gramm oder Portionen null entfernt die Angabe. */
    suspend fun updateArticle(a: Article, d: ArticleDraft) = write {
        api.patch("/articles/${a.id}", buildJsonObject {
            put("version", a.version)
            put("name", d.name)
            put("note", d.note?.takeIf { it.isNotBlank() } ?: "")
            put("frozenOn", d.frozenOn)
            put("bestBefore", d.bestBefore)
            put("packs", d.packs)
            put("grams", d.grams?.let { JsonPrimitive(it) } ?: JsonNull)
            put("portions", d.portions?.let { JsonPrimitive(it) } ?: JsonNull)
            putJsonArray("categoryIds") { d.categoryIds.forEach { add(JsonPrimitive(it)) } }
        })
    }

    /** Gewicht von Hand setzen (Detailblatt). null entfernt die Angabe. */
    suspend fun setGrams(a: Article, grams: Int?) = setAmount(a, "grams", grams)

    /** Menge direkt setzen: "packs", "grams" oder "portions". null entfernt Gramm bzw. Portionen. */
    suspend fun setAmount(a: Article, field: String, value: Int?) = write {
        api.patch("/articles/${a.id}", buildJsonObject {
            put("version", a.version)
            put(field, value?.let { JsonPrimitive(it) } ?: JsonNull)
        })
    }

    /** Als angebrochen markieren oder die Markierung aufheben. Beim Entnehmen einer Packung entfällt sie von selbst. */
    suspend fun setOpened(a: Article, opened: Boolean) = write {
        api.patch("/articles/${a.id}", buildJsonObject {
            put("version", a.version)
            put("opened", opened)
        })
    }

    suspend fun adjust(a: Article, field: String, delta: Int) = write {
        api.post("/articles/${a.id}/adjust", buildJsonObject {
            put("field", field)
            put("delta", delta)
            put("version", a.version)
        })
    }

    suspend fun move(a: Article, compartmentId: String) = write {
        api.post("/articles/${a.id}/move", buildJsonObject {
            put("compartmentId", compartmentId)
            put("version", a.version)
        })
    }

    suspend fun deleteArticle(a: Article) = write {
        api.delete("/articles/${a.id}", listOf("version" to a.version.toString()))
    }

    suspend fun history(articleId: String): List<Movement> {
        val text = api.get("/movements", listOf("articleId" to articleId, "limit" to "50"))
        return api.json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Movement.serializer()), text)
    }

    /** Version des Servers aus GET /health (braucht keine Anmeldung). */
    suspend fun serverVersion(): String {
        val text = api.get("/health")
        return api.json.decodeFromString(HealthResponse.serializer(), text).version
    }

    /** Erzeugt am Server einen Kopplungscode für ein weiteres Gerät. Ein früherer Code wird damit ungültig. */
    suspend fun newPairingCode(): String {
        val text = api.post("/devices/codes")
        return api.json.decodeFromString(PairingCode.serializer(), text).code
    }

    // --- Gefrierschränke und Fächer ---

    suspend fun createFreezer(name: String) = write {
        api.post("/freezers", buildJsonObject { put("name", name) })
    }

    /** Gefrierschrank samt Fächern 1 bis [compartments] anlegen. Läuft zu Ende, auch wenn die Oberfläche inzwischen wechselt. */
    suspend fun createFreezer(name: String, compartments: Int) = withContext(NonCancellable) {
        write {
            val text = api.post("/freezers", buildJsonObject { put("name", name) })
            val id = api.json.decodeFromString(Freezer.serializer(), text).id
            for (number in 1..compartments) {
                api.post("/compartments", buildJsonObject { put("freezerId", id); put("number", number) })
            }
        }
    }

    suspend fun renameFreezer(f: Freezer, name: String) = write {
        api.patch("/freezers/${f.id}", buildJsonObject { put("version", f.version); put("name", name) })
    }

    suspend fun deleteFreezer(f: Freezer) = write {
        api.delete("/freezers/${f.id}", listOf("version" to f.version.toString()))
    }

    suspend fun createCompartment(freezerId: String, number: Int, label: String?) = write {
        api.post("/compartments", buildJsonObject {
            put("freezerId", freezerId)
            put("number", number)
            label?.takeIf { it.isNotBlank() }?.let { put("label", it) }
        })
    }

    suspend fun deleteCompartment(c: Compartment) = write {
        api.delete("/compartments/${c.id}", listOf("version" to c.version.toString()))
    }

    // --- Kategorien ---

    suspend fun createCategory(name: String, color: String, parentId: String?) = write {
        api.post("/categories", buildJsonObject {
            put("name", name)
            put("color", color)
            parentId?.let { put("parentId", it) }
        })
    }

    suspend fun updateCategory(c: Category, name: String, color: String) = write {
        api.patch("/categories/${c.id}", buildJsonObject {
            put("version", c.version)
            put("name", name)
            put("color", color)
        })
    }

    suspend fun deleteCategory(c: Category) = write {
        api.delete("/categories/${c.id}", listOf("version" to c.version.toString()))
    }

    // --- Einstellungen ---

    suspend fun setSoonDays(days: Int) = write {
        api.patch("/settings", buildJsonObject { put("soonDays", days) })
    }
}
