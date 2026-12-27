package de.ckbaxter.frostock.data

import kotlinx.serialization.Serializable

// Felder entsprechen docs/api.md (camelCase). Unbekannte Felder ignoriert der Json-Parser.

/** Gemeinsame Felder jedes gespeicherten Datensatzes. */
interface StoredRecord {
    val id: String
    val version: Int
    val seq: Long
    val updatedAt: String
    val deletedAt: String?
}

@Serializable
data class Freezer(
    override val id: String,
    val name: String,
    val sortOrder: Int = 0,
    override val version: Int = 1,
    override val seq: Long = 0,
    override val updatedAt: String = "",
    override val deletedAt: String? = null,
) : StoredRecord

@Serializable
data class Compartment(
    override val id: String,
    val freezerId: String,
    val number: Int,
    val label: String? = null,
    override val version: Int = 1,
    override val seq: Long = 0,
    override val updatedAt: String = "",
    override val deletedAt: String? = null,
) : StoredRecord

@Serializable
data class Category(
    override val id: String,
    val name: String,
    val color: String,
    val parentId: String? = null,
    val sortOrder: Int = 0,
    override val version: Int = 1,
    override val seq: Long = 0,
    override val updatedAt: String = "",
    override val deletedAt: String? = null,
) : StoredRecord

@Serializable
data class Article(
    override val id: String,
    val name: String,
    val packs: Int,
    val grams: Int? = null,
    val portions: Int? = null,
    /** Eine Packung ist angebrochen. Null, wenn der Server das noch nicht kennt (bis Version 1.5). */
    val opened: Boolean? = null,
    val frozenOn: String,
    val bestBefore: String,
    val note: String? = null,
    val compartmentId: String,
    val categoryIds: List<String> = emptyList(),
    val status: String = "ok",
    val daysLeft: Int = 0,
    val color: String = "#6B7280",
    val textColor: String = "#000000",
    override val version: Int = 1,
    override val seq: Long = 0,
    override val updatedAt: String = "",
    override val deletedAt: String? = null,
) : StoredRecord

/** Liste in der App „Einkaufsliste“, auf die ein entnommener Artikel gesetzt werden kann. */
@Serializable
data class ShoppingList(val id: String, val name: String)

/** [enabled] ist false, wenn die Einkaufsliste am Server nicht eingerichtet ist. */
@Serializable
data class ShoppingLists(val enabled: Boolean = false, val lists: List<ShoppingList> = emptyList())

/** [alreadyOpen]: stand schon auf der Liste. [increasedQuantity] ist null, wenn sich [quantity] nicht zählen lässt. */
@Serializable
data class ShoppingAdded(
    val alreadyOpen: Boolean = false,
    val quantity: String? = null,
    val increasedQuantity: String? = null,
)

@Serializable
data class Movement(
    val id: String,
    val articleId: String? = null,
    val articleName: String,
    val kind: String,
    val field: String? = null,
    val delta: Int? = null,
    val fromCompartmentId: String? = null,
    val toCompartmentId: String? = null,
    val device: String? = null,
    val at: String,
)

@Serializable
data class Settings(val soonDays: Int = 30)

@Serializable
data class SyncResponse(
    val cursor: Long,
    val epoch: String,
    val freezers: List<Freezer> = emptyList(),
    val compartments: List<Compartment> = emptyList(),
    val categories: List<Category> = emptyList(),
    val articles: List<Article> = emptyList(),
    val settings: Settings = Settings(),
)

@Serializable
data class CodeResponse(val code: String, val expiresAt: String)

@Serializable
data class PairResponse(val token: String, val deviceId: String)

/** Code zum Koppeln eines weiteren Geräts, 5 Minuten gültig. */
@Serializable
data class PairingCode(val code: String)

@Serializable
data class HealthResponse(val status: String = "", val version: String = "")

@Serializable
data class ErrorBody(val error: String = "", val message: String = "")
