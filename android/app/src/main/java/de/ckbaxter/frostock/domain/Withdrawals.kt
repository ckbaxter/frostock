package de.ckbaxter.frostock.domain

/** Entnahme eines Artikels, für die nach der Einkaufsliste gefragt wird. */
data class Withdrawal(val article: String, val packs: Int, val deleted: Boolean = false) {
    val summary: String
        get() = when {
            deleted -> "gelöscht"
            packs == 1 -> "1 Packung entnommen"
            else -> "$packs Packungen entnommen"
        }

    operator fun plus(other: Withdrawal) = Withdrawal(article, packs + other.packs, deleted || other.deleted)
}

/** Sammelt die Entnahmen, solange ein Artikel geöffnet ist. Zurückgebuchte Packungen heben sie wieder auf. */
class Withdrawals {
    private val items = LinkedHashMap<String, Withdrawal>()

    /** [delta] ist die Änderung der Packungen, beim Entnehmen also negativ. */
    fun changed(article: String, delta: Int) {
        val old = items[article] ?: Withdrawal(article, 0)
        val packs = (old.packs - delta).coerceAtLeast(0)
        if (packs == 0 && !old.deleted) items.remove(article) else items[article] = old.copy(packs = packs)
    }

    fun deleted(article: String) {
        items[article] = (items[article] ?: Withdrawal(article, 0)).copy(deleted = true)
    }

    /** Liefert das Gesammelte und beginnt von vorn. */
    fun drain(): List<Withdrawal> = items.values.toList().also { items.clear() }
}
