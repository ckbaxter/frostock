package de.ckbaxter.frostock.data

import android.content.Context
import android.content.SharedPreferences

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

    fun forget() {
        sp.edit().remove(KEY_TOKEN).apply()
    }

    private companion object {
        const val KEY_SERVER = "server"
        const val KEY_TOKEN = "token"
        const val KEY_DEVICE = "device"
        const val KEY_DENSITY = "density"
    }
}
