package de.ckbaxter.frostock.data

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

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Kurz warten, damit mehrmaliges Entnehmen hintereinander nur eine Frage auslöst. */
    fun taken(article: String, waitMillis: Long = 1_200) {
        waiting += article
        timer?.cancel()
        timer = scope.launch {
            delay(waitMillis)
            scope.launch { next() } // eigene Coroutine: Weiteres Entnehmen bricht nur das Warten ab, nicht die Abfrage
        }
    }

    private suspend fun next() {
        if (loading || _question.value != null) return
        val article = waiting.firstOrNull() ?: return
        waiting -= article
        loading = true
        attempt(article) {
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
                attempt(article) {
                    api.post("/shopping-lists/${list.id}/items", buildJsonObject { put("name", article) })
                    _message.value = "„$article“ steht jetzt auf der Liste ${list.name}."
                }
            }
            next()
        }
    }

    fun messageShown() {
        _message.value = null
    }

    private suspend fun attempt(article: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 404: Der Server ist älter als diese App und kennt die Anbindung noch nicht
            if (e is ApiException && e.status == 404) return
            val reason = if (e is ApiException) e.message else "Keine Verbindung zum Server."
            _message.value = "„$article“ steht nicht auf der Einkaufsliste. $reason"
        }
    }
}
