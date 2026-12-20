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
    }
}
