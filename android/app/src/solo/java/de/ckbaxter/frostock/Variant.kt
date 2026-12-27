package de.ckbaxter.frostock

import android.app.Application
import de.ckbaxter.frostock.data.Api
import de.ckbaxter.frostock.data.LocalApi
import de.ckbaxter.frostock.data.Prefs
import de.ckbaxter.frostock.domain.SOLO_TAG_PREFIX
import okhttp3.OkHttpClient

/** Was die beiden Apps unterscheidet. Hier: „Frostock Solo“, die ohne Server läuft. Gegenstück in src/server. */
object Variant {
    const val SOLO = true

    /** Releases dieser App auf GitHub. */
    const val TAG_PREFIX = SOLO_TAG_PREFIX

    /** Erste Version dieser App. Ältere Einträge im gemeinsamen Changelog gehen sie nichts an. */
    const val FIRST_VERSION = "1.10.0"

    @Suppress("UNUSED_PARAMETER")
    fun api(app: Application, prefs: Prefs, client: OkHttpClient, streamClient: OkHttpClient): Api = LocalApi(
        app.filesDir.resolve("solo"),
        { app.assets.open("default_categories.json").bufferedReader().use { it.readText() } },
    )
}
