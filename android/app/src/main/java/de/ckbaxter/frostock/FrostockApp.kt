package de.ckbaxter.frostock

import android.app.Application
import de.ckbaxter.frostock.data.Api
import de.ckbaxter.frostock.data.Prefs
import de.ckbaxter.frostock.data.Store
import de.ckbaxter.frostock.data.SyncEngine
import de.ckbaxter.frostock.data.Updater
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
    val streamClient: OkHttpClient = client.newBuilder().readTimeout(75, TimeUnit.SECONDS).build()

    val api = Api(prefs, client)
    val store = Store(api)
    val sync = SyncEngine(api, store, streamClient)

    /** Update-Prüfung über die GitHub-Releases (unabhängig vom eigenen Server). */
    val updater = Updater(app, prefs, client)
}
