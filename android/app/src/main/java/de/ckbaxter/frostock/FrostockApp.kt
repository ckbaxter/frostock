package de.ckbaxter.frostock

import android.app.Application
import de.ckbaxter.frostock.data.Api
import de.ckbaxter.frostock.data.Prefs
import de.ckbaxter.frostock.data.Store
import de.ckbaxter.frostock.data.SyncEngine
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

    /** Eigener Client für den Ereignisstrom: ohne Lese-Timeout, sonst bricht die Verbindung ab. */
    val streamClient: OkHttpClient = client.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()

    val api = Api(prefs, client)
    val store = Store(api)
    val sync = SyncEngine(api, store, streamClient)
}
