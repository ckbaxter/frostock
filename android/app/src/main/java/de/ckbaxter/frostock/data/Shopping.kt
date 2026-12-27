package de.ckbaxter.frostock.data

import de.ckbaxter.frostock.Variant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Offene Frage an den Nutzer: Auf welche der [lists] soll [article]? */
data class ShoppingQuestion(val article: String, val lists: List<ShoppingList>, val last: String?)

/** Offene Frage an den Nutzer: [article] steht schon auf [list]. Menge von [quantity] auf [increased] erhöhen? */
data class IncreaseQuestion(val article: String, val list: ShoppingList, val quantity: String?, val increased: String)

/**
 * Anbindung an die App „Einkaufsliste“ über den Frostock-Server. Beim Aufruf ist der Artikel schon entnommen, ein
 * Fehler hier ändert daran nichts. Ist nichts eingerichtet, passiert nichts.
 */
class Shopping(private val api: Api, private val prefs: Prefs, private val scope: CoroutineScope) {
    private val waiting = LinkedHashSet<String>()
    private var timer: Job? = null
    private var loading = false

    private val _question = MutableStateFlow<ShoppingQuestion?>(null)
    val question: StateFlow<ShoppingQuestion?> = _question.asStateFlow()

    private val _increase = MutableStateFlow<IncreaseQuestion?>(null)
    val increase: StateFlow<IncreaseQuestion?> = _increase.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Kurz warten, damit mehrmaliges Entnehmen hintereinander nur eine Frage auslöst. */
    fun taken(article: String, waitMillis: Long = 1_200) {
        if (Variant.SOLO) return // Die Anbindung läuft über den Server
        waiting += article
        timer?.cancel()
        timer = scope.launch {
            delay(waitMillis)
            scope.launch { next() } // eigene Coroutine: Weiteres Entnehmen bricht nur das Warten ab, nicht die Abfrage
        }
    }

    private suspend fun next() {
        if (loading || _question.value != null || _increase.value != null) return
        val article = waiting.firstOrNull() ?: return
        waiting -= article
        loading = true
        attempt("„$article“ steht nicht auf der Einkaufsliste.") {
            val answer = api.json.decodeFromString(ShoppingLists.serializer(), api.get("/shopping-lists"))
            if (answer.enabled && answer.lists.isNotEmpty()) {
                _question.value = ShoppingQuestion(article, answer.lists, prefs.lastShoppingList)
            }
        }
        loading = false
        next()
    }

    /** Antwort auf die Frage. null = auf keine Liste. */
    fun answer(list: ShoppingList?) {
        val article = _question.value?.article ?: return
        _question.value = null
        scope.launch {
            if (list != null) {
                prefs.lastShoppingList = list.id
                loading = true // bis klar ist, ob nach der Menge gefragt wird, keine weitere Frage stellen
                attempt("„$article“ steht nicht auf der Einkaufsliste.") {
                    val added = add(list, article)
                    if (!added.alreadyOpen) {
                        _message.value = "„$article“ steht jetzt auf der Liste ${list.name}."
                    } else if (added.increasedQuantity == null) {
                        _message.value = "„$article“ steht schon auf der Liste ${list.name} (${added.quantity})."
                    } else {
                        _increase.value = IncreaseQuestion(article, list, added.quantity, added.increasedQuantity)
                    }
                }
                loading = false
            }
            next()
        }
    }

    /** Antwort auf die Frage nach der Menge. */
    fun answerIncrease(yes: Boolean) {
        val q = _increase.value ?: return
        _increase.value = null
        scope.launch {
            if (yes) {
                attempt("Die Menge von „${q.article}“ wurde nicht erhöht.") {
                    add(q.list, q.article, q.increased)
                    _message.value = "„${q.article}“ steht jetzt mit ${q.increased} auf der Liste ${q.list.name}."
                }
            }
            next()
        }
    }

    private suspend fun add(list: ShoppingList, article: String, quantity: String? = null): ShoppingAdded {
        val body = buildJsonObject {
            put("name", article)
            if (quantity != null) put("quantity", quantity)
        }
        val answer = api.post("/shopping-lists/${list.id}/items", body)
        // Server bis 1.3.1 antworten leer
        return if (answer.isBlank()) ShoppingAdded() else api.json.decodeFromString(ShoppingAdded.serializer(), answer)
    }

    fun messageShown() {
        _message.value = null
    }

    private suspend fun attempt(failure: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 404: Der Server ist älter als diese App und kennt die Anbindung noch nicht
            if (e is ApiException && e.status == 404) return
            val reason = if (e is ApiException) e.message else "Keine Verbindung zum Server."
            _message.value = "$failure $reason"
        }
    }
}
