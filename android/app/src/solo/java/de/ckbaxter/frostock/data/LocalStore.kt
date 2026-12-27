package de.ckbaxter.frostock.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Format der Datei. Nennt jedes Feld, damit ein geänderter Standardwert alte Dateien nicht umdeutet. */
val LocalJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/** Alle Daten von „Frostock Solo“, aufgebaut wie die Datenbank des Servers. Gelöschtes bleibt vorerst als Markierung. */
@Serializable
data class Book(
    val epoch: String, // ohne Vorgabe: Eine Datei ohne diese Angabe gilt als beschädigt und nicht als leer
    val seq: Long,
    val soonDays: Int = 30,
    val freezers: Map<String, Freezer> = emptyMap(),
    val compartments: Map<String, Compartment> = emptyMap(),
    val categories: Map<String, Category> = emptyMap(),
    val articles: Map<String, Article> = emptyMap(),
    /** Verlauf, der älteste Eintrag zuerst. */
    val movements: List<Movement> = emptyList(),
)

class DamagedException(cause: Throwable) : Exception(cause)

/**
 * Speichert die Daten in einer Datei und behält den Stand davor als Kopie. Ohne Server gibt es keinen zweiten Ort,
 * von dem sie wiederkommen könnten. Deshalb: erst vollständig schreiben, dann austauschen, und eine unlesbare Datei
 * ist ein Fehler und nie ein leerer Bestand.
 */
class LocalStore(private val dir: File) {
    private val current = dir.resolve("daten.json")
    private val before = dir.resolve("daten.vorher.json")
    private val fresh = dir.resolve("daten.neu.json")

    /** Nur ein lesbarer Stand darf die Kopie ersetzen. */
    private var currentIsGood = false

    /**
     * Fehlt der letzte Stand oder ist er unlesbar, gilt der davor. Null beim allerersten Start.
     * Wirft [DamagedException], wenn es Daten gibt, aber keine davon lesbar sind.
     */
    fun load(): Book? {
        currentIsGood = false
        var damage: DamagedException? = null
        if (current.exists()) {
            try {
                return read(current).also { currentIsGood = true }
            } catch (e: DamagedException) {
                damage = e
            }
        }
        if (before.exists()) return read(before)
        if (damage != null) throw damage
        return null
    }

    private fun read(file: File): Book {
        val text = file.readText()
        return try {
            LocalJson.decodeFromString(Book.serializer(), text)
        } catch (e: IllegalArgumentException) {
            throw DamagedException(e)
        }
    }

    fun save(book: Book) {
        Files.createDirectories(dir.toPath())
        FileOutputStream(fresh).use { out ->
            out.write(LocalJson.encodeToString(Book.serializer(), book).toByteArray())
            out.fd.sync()
        }
        if (currentIsGood && current.exists()) replace(current, before)
        replace(fresh, current)
        currentIsGood = true
    }

    private fun replace(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }
}
