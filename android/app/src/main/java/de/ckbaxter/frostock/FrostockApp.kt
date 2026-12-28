package de.ckbaxter.frostock

import android.app.Application
import de.ckbaxter.frostock.data.Prefs
import de.ckbaxter.frostock.data.Shopping
import de.ckbaxter.frostock.data.Store
import de.ckbaxter.frostock.data.SyncEngine
import de.ckbaxter.frostock.data.Updater
import de.ckbaxter.frostock.domain.CategorySuggestion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Hält die gemeinsamen Objekte der App. Eine Instanz pro Prozess. */
class FrostockApp : Application() {

    lateinit var container: Container
        private set

    override fun onCreate() {
        super.onCreate()
        container = Container(this)
    }
}

class Container(app: Application) {
    val prefs = Prefs(app)

    /** Normaler Client für Anfragen. */
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /**
     * Eigener Client für den Ereignisstrom. Der Server schickt etwa alle 25 Sekunden einen Ping.
     * Kommt 75 Sekunden lang gar nichts, ist die Verbindung tot (z. B. nach WLAN-Wechsel) und wird neu aufgebaut.
     */
    private val streamClient: OkHttpClient = client.newBuilder().readTimeout(75, TimeUnit.SECONDS).build()

    val api = Variant.api(app, prefs, client, streamClient)
    val store = Store(api)
    val sync = SyncEngine(api, store)

    /** Kategorie beim Anlegen. Die Stichwortliste ist dieselbe wie in der Web-App. */
    val categorySuggestion by lazy {
        CategorySuggestion(app.assets.open("category_keywords.json").bufferedReader().use { it.readText() })
    }

    /** Update-Prüfung über die GitHub-Releases (unabhängig vom eigenen Server). */
    val updater = Updater(app, prefs, client)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Abfrage nach dem Entnehmen: Auf welche Einkaufsliste soll der Artikel? */
    val shopping = Shopping(api, prefs, scope)

    /**
     * Gerät abmelden: lokal sofort, am Server im Hintergrund (läuft weiter, wenn die Hauptansicht schon zu ist).
     * [onServerFailed] wird aufgerufen, wenn der Server die Abmeldung nicht bestätigt hat.
     */
    fun logout(onServerFailed: () -> Unit) {
        val base = api.baseUrl()
        val token = prefs.token
        sync.stop()
        prefs.forget()
        if (base == null || token == null) return
        scope.launch { if (!api.revoke(base, token)) onServerFailed() }
    }
}
