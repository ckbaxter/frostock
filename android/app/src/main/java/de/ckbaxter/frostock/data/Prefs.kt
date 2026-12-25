package de.ckbaxter.frostock.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Lokale Einstellungen des Geräts: Server, Token und Ansichtsdichte. Nichts davon liegt im Repo. */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("frostock", Context.MODE_PRIVATE)

    var serverUrl: String?
        get() = sp.getString(KEY_SERVER, null)
        set(value) = sp.edit().putString(KEY_SERVER, value).apply()

    var token: String?
        get() = sp.getString(KEY_TOKEN, null)
        set(value) = sp.edit().putString(KEY_TOKEN, value).apply()

    var deviceName: String
        get() = sp.getString(KEY_DEVICE, null) ?: "Android"
        set(value) = sp.edit().putString(KEY_DEVICE, value).apply()

    /** "dicht" oder "grosszuegig". */
    var density: String
        get() = sp.getString(KEY_DENSITY, "dicht") ?: "dicht"
        set(value) = sp.edit().putString(KEY_DENSITY, value).apply()

    /** "system", "hell" oder "dunkel". Beobachtbar, damit die Oberfläche sofort umschaltet. */
    var theme: String
        get() = themeState
        set(value) {
            themeState = value
            sp.edit().putString(KEY_THEME, value).apply()
        }
    private var themeState by mutableStateOf(sp.getString(KEY_THEME, "system") ?: "system")

    /** Reihenfolge der Gefrierschränke auf diesem Gerät (IDs). Beobachtbar, neue Gefrierschränke stehen hinten. */
    var freezerOrder: List<String>
        get() = orderState
        set(value) {
            orderState = value
            sp.edit().putString(KEY_ORDER, value.joinToString(",")).apply()
        }
    private var orderState by mutableStateOf(sp.getString(KEY_ORDER, "")!!.split(",").filter { it.isNotBlank() })

    fun <T> orderFreezers(freezers: List<T>, id: (T) -> String): List<T> {
        val rank = orderState.withIndex().associate { it.value to it.index }
        return freezers.sortedBy { rank[id(it)] ?: Int.MAX_VALUE }
    }

    /** Beim Öffnen einmal am Tag auf GitHub nach einer neuen App-Version suchen. */
    var autoUpdateCheck: Boolean
        get() = sp.getBoolean(KEY_UPDATE_AUTO, true)
        set(value) = sp.edit().putBoolean(KEY_UPDATE_AUTO, value).apply()

    /** Zeitpunkt der letzten erfolgreichen Update-Prüfung (Millisekunden). */
    var lastUpdateCheck: Long
        get() = sp.getLong(KEY_UPDATE_CHECKED, 0L)
        set(value) = sp.edit().putLong(KEY_UPDATE_CHECKED, value).apply()

    /** Bei der letzten Prüfung gefundene neuere Version (null = keine). */
    var lastFoundVersion: String?
        get() = sp.getString(KEY_UPDATE_FOUND, null)
        set(value) = sp.edit().putString(KEY_UPDATE_FOUND, value).apply()

    /** Version, für die „Überspringen“ gewählt wurde. */
    var skippedUpdateVersion: String?
        get() = sp.getString(KEY_UPDATE_SKIPPED, null)
        set(value) = sp.edit().putString(KEY_UPDATE_SKIPPED, value).apply()

    /** Wann der Update-Hinweis zuletzt mit „Später“ weggeklickt wurde. */
    var lastUpdatePrompt: Long
        get() = sp.getLong(KEY_UPDATE_PROMPT, 0L)
        set(value) = sp.edit().putLong(KEY_UPDATE_PROMPT, value).apply()

    /** Version, deren Neuerungen zuletzt gezeigt wurden (null = noch nie festgehalten). */
    var seenVersion: String?
        get() = sp.getString(KEY_SEEN_VERSION, null)
        set(value) = sp.edit().putString(KEY_SEEN_VERSION, value).apply()

    /** Zuletzt gewählte Einkaufsliste, in der Abfrage hervorgehoben. */
    var lastShoppingList: String?
        get() = sp.getString(KEY_SHOPPING_LIST, null)
        set(value) = sp.edit().putString(KEY_SHOPPING_LIST, value).apply()

    fun forget() {
        sp.edit().remove(KEY_TOKEN).apply()
    }

    private companion object {
        const val KEY_SERVER = "server"
        const val KEY_TOKEN = "token"
        const val KEY_DEVICE = "device"
        const val KEY_DENSITY = "density"
        const val KEY_THEME = "theme"
        const val KEY_ORDER = "freezer_order"
        const val KEY_SHOPPING_LIST = "shopping_list"
        const val KEY_UPDATE_AUTO = "update_auto"
        const val KEY_UPDATE_CHECKED = "update_checked"
        const val KEY_UPDATE_FOUND = "update_found"
        const val KEY_UPDATE_SKIPPED = "update_skipped"
        const val KEY_UPDATE_PROMPT = "update_prompt"
        const val KEY_SEEN_VERSION = "seen_version"
    }
}
