package de.ckbaxter.frostock.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

/** Dieselben Regeln wie am Server, siehe tests/test_api.py. Dazu alles rund um die Datei auf dem Handy. */
class LocalApiTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dir get() = folder.root.resolve("solo")
    private val current get() = dir.resolve("daten.json")
    private val before get() = dir.resolve("daten.vorher.json")
    private var today: LocalDate = LocalDate.of(2026, 12, 26)
    private lateinit var api: LocalApi

    /** Auch als Neustart der App. */
    private fun open() = LocalApi(dir, { File("src/solo/assets/default_categories.json").readText() }, { today })

    @Before
    fun start() {
        api = open()
    }

    private fun body(vararg fields: Pair<String, Any?>) = buildJsonObject {
        fields.forEach { (key, value) ->
            when (value) {
                null -> put(key, JsonNull)
                is Int -> put(key, value)
                is Boolean -> put(key, value)
                is List<*> -> putJsonArray(key) { value.forEach { add(JsonPrimitive(it as String)) } }
                else -> put(key, value as String)
            }
        }
    }

    private fun post(path: String, vararg fields: Pair<String, Any?>) = runBlocking { api.post(path, body(*fields)) }
    private fun patch(path: String, vararg fields: Pair<String, Any?>) = runBlocking { api.patch(path, body(*fields)) }
    private fun delete(path: String, version: Int) = runBlocking { api.delete(path, listOf("version" to "$version")) }
    private fun article(text: String): Article = LocalJson.decodeFromString(Article.serializer(), text)

    private fun sync(since: Long = 0): SyncResponse = LocalJson.decodeFromString(
        SyncResponse.serializer(), runBlocking { api.get("/sync", listOf("since" to "$since")) },
    )

    private fun history(id: String): List<Movement> = LocalJson.decodeFromString(
        ListSerializer(Movement.serializer()), runBlocking { api.get("/movements", listOf("articleId" to id, "limit" to "50")) },
    )

    private fun freezer(name: String = "Truhe"): Freezer =
        LocalJson.decodeFromString(Freezer.serializer(), post("/freezers", "name" to name))

    private fun compartment(f: Freezer, number: Int = 1): Compartment =
        LocalJson.decodeFromString(Compartment.serializer(), post("/compartments", "freezerId" to f.id, "number" to number))

    private fun category(name: String): Category = sync().categories.first { it.name == name && it.deletedAt == null }

    private fun add(c: Compartment, name: String, vararg more: Pair<String, Any?>, frozenOn: String = "2026-12-20") =
        article(post("/articles", "name" to name, "compartmentId" to c.id, "frozenOn" to frozenOn, *more))

    private fun live(name: String): Article = sync().articles.first { it.name == name && it.deletedAt == null }

    private fun fails(status: Int, code: String, block: () -> Unit) {
        try {
            block()
        } catch (e: ApiException) {
            assertEquals("${e.message}", status to code, e.status to e.code)
            return
        }
        fail("Fehler $status erwartet")
    }

    private fun invalid(block: () -> Unit) = fails(422, "validation_error", block)

    // ---------- Gefrierschränke, Fächer, Kategorien ----------

    @Test
    fun ersterStartBringtDieKategorienMit() {
        val first = sync()
        assertEquals(14, first.categories.size)
        assertEquals(8, first.categories.count { it.parentId == null })
        assertEquals(category("Fleisch").id, category("Rindfleisch").parentId)
        assertTrue(first.freezers.isEmpty() && first.articles.isEmpty())
        assertEquals(30, first.settings.soonDays)
    }

    @Test
    fun fachnummerIstJeGefrierschrankEindeutig() {
        val f = freezer()
        compartment(f, 1)
        invalid { compartment(f, 1) }
        compartment(freezer("Küche"), 1)
        invalid { compartment(f, 0) }
        fails(404, "not_found") { compartment(f.copy(id = "fehlt"), 1) }
    }

    @Test
    fun nurLeeresLaesstSichLoeschen() {
        val f = freezer()
        val c = compartment(f)
        val a = add(c, "Lasagne")
        fails(409, "in_use") { delete("/freezers/${f.id}", 1) }
        fails(409, "in_use") { delete("/compartments/${c.id}", 1) }
        delete("/articles/${a.id}", 1)
        delete("/freezers/${f.id}", 1)
        assertTrue(sync().freezers.all { it.deletedAt != null })
        assertTrue(sync().compartments.all { it.deletedAt != null })
    }

    @Test
    fun gefrierschrankUmbenennen() {
        val f = freezer()
        patch("/freezers/${f.id}", "version" to 1, "name" to "  Keller ")
        assertEquals("Keller", sync().freezers.single().name)
        fails(409, "version_conflict") { patch("/freezers/${f.id}", "version" to 1, "name" to "Alt") }
        invalid { freezer("  ") }
        invalid { freezer("x".repeat(41)) }
    }

    @Test
    fun kategorienHoechstensZweiEbenen() {
        invalid { post("/categories", "name" to "Unter-Unter", "color" to "#111111", "parentId" to category("Rindfleisch").id) }
        invalid { post("/categories", "name" to "X", "color" to "#111111", "parentId" to "fehlt") }
        invalid { post("/categories", "name" to "X", "color" to "rot") }
        fails(409, "in_use") { delete("/categories/${category("Fleisch").id}", 1) }
    }

    @Test
    fun kategorieLoeschenEntferntNurDieZuordnung() {
        val vegetables = category("Gemüse")
        val herbs = category("Kräuter")
        val a = add(compartment(freezer()), "Erbsen", "categoryIds" to listOf(vegetables.id, herbs.id))
        val cursor = sync().cursor
        delete("/categories/${herbs.id}", 1)
        val changed = sync(cursor).articles.single()
        assertEquals(listOf(vegetables.id), changed.categoryIds)
        assertEquals(vegetables.color, changed.color)
        assertEquals(a.version, changed.version)
    }

    // ---------- Artikel, Haltbarkeit, Farben ----------

    @Test
    fun haltbarkeitStandardSechsMonate() {
        val c = compartment(freezer())
        assertEquals("2027-06-20", add(c, "Lasagne").bestBefore)
        assertEquals("2027-02-28", add(c, "Brot", frozenOn = "2026-08-31").bestBefore)
    }

    @Test
    fun farbeFolgtDerUnterkategorie() {
        val c = compartment(freezer())
        val beef = category("Rindfleisch")
        val a = add(c, "Hack", "categoryIds" to listOf(category("Fleisch").id, beef.id))
        assertEquals("#F9A95A" to "#000000", a.color to a.textColor)
        assertEquals("#6B7280" to "#FFFFFF", add(c, "Ohne").let { it.color to it.textColor })

        val cursor = sync().cursor
        patch("/categories/${beef.id}", "version" to 1, "color" to "#B91C1C")
        assertEquals("#B91C1C", sync(cursor).articles.single().color)
    }

    @Test
    fun statusFolgtDatumUndSchwelle() {
        val c = compartment(freezer())
        add(c, "Alt", "bestBefore" to "2026-12-25")
        add(c, "Heute", "bestBefore" to "2026-12-26")
        add(c, "Bald", "bestBefore" to "2027-01-25")
        add(c, "Gut", "bestBefore" to "2027-01-26")
        assertEquals("expired" to -1, live("Alt").let { it.status to it.daysLeft })
        assertEquals("soon" to 0, live("Heute").let { it.status to it.daysLeft })
        assertEquals("soon" to 30, live("Bald").let { it.status to it.daysLeft })
        assertEquals("ok" to 31, live("Gut").let { it.status to it.daysLeft })

        val cursor = sync().cursor
        assertTrue(sync(cursor).articles.isEmpty())
        patch("/settings", "soonDays" to 3)
        val changed = sync(cursor)
        assertEquals(3, changed.settings.soonDays)
        assertEquals("ok", changed.articles.first { it.name == "Bald" }.status)
        invalid { patch("/settings", "soonDays" to 0) }
    }

    @Test
    fun amNaechstenTagKommenAlleArtikelNeu() {
        val c = compartment(freezer())
        val a = add(c, "Heute", "bestBefore" to "2026-12-26")
        val cursor = sync().cursor
        assertTrue(sync(cursor).articles.isEmpty())
        today = today.plusDays(1)
        val changed = sync(cursor).articles.single()
        assertEquals("expired", changed.status)
        assertEquals(a.version, changed.version)
        assertTrue(sync(sync(cursor).cursor).articles.isEmpty())
    }

    @Test
    fun mengeNieUnterNull() {
        val a = add(compartment(freezer()), "Lasagne", "packs" to 2)
        val empty = article(post("/articles/${a.id}/adjust", "version" to 1, "field" to "packs", "delta" to -10))
        assertEquals(0 to 2, empty.packs to empty.version)
        assertEquals(-2, history(a.id).first().delta)
        val same = article(post("/articles/${a.id}/adjust", "version" to 2, "field" to "packs", "delta" to -1))
        assertEquals(2, same.version)
        assertEquals(2, history(a.id).size)
        assertEquals(1, article(post("/articles/${a.id}/adjust", "version" to 2, "field" to "portions", "delta" to 1)).portions)
        invalid { post("/articles/${a.id}/adjust", "version" to 3, "field" to "name", "delta" to 1) }
    }

    @Test
    fun entnahmeHebtAngebrochenAuf() {
        val a = add(compartment(freezer()), "Lasagne", "packs" to 2, "portions" to 4)
        val url = "/articles/${a.id}"
        assertEquals(false, a.opened)
        assertEquals(true, article(patch(url, "version" to 1, "opened" to true)).opened)
        assertEquals(true, article(post("$url/adjust", "version" to 2, "field" to "packs", "delta" to 1)).opened)
        assertEquals(true, article(post("$url/adjust", "version" to 3, "field" to "portions", "delta" to -1)).opened)
        api = open() // bleibt nach einem Neustart erhalten
        assertEquals(true, live("Lasagne").opened)
        assertEquals(false, article(post("$url/adjust", "version" to 4, "field" to "packs", "delta" to -1)).opened)
        patch(url, "version" to 5, "opened" to true)
        assertEquals(false, article(patch(url, "version" to 6, "packs" to 1)).opened)
        patch(url, "version" to 7, "opened" to true)
        assertEquals(false, article(patch(url, "version" to 8, "opened" to false)).opened)
        assertEquals(listOf("close", "open", "open", "open"), history(a.id).map { it.kind }.filter { it == "open" || it == "close" })
        assertEquals(false, article(patch(url, "version" to 9, "packs" to 0)).opened)
        invalid { patch(url, "version" to 10, "opened" to true) }
        invalid { patch(url, "version" to 10, "opened" to "true") }
    }

    @Test
    fun umbuchenUndLoeschenStehenImVerlauf() {
        val f = freezer()
        val (one, two) = compartment(f, 1) to compartment(f, 2)
        val a = add(one, "Lasagne", "packs" to 2)
        val moved = article(post("/articles/${a.id}/move", "version" to 1, "compartmentId" to two.id))
        assertEquals(two.id, moved.compartmentId)
        assertEquals(2, article(post("/articles/${a.id}/move", "version" to 2, "compartmentId" to two.id)).version)
        invalid { post("/articles/${a.id}/move", "version" to 2, "compartmentId" to "fehlt") }
        delete("/articles/${a.id}", 2)
        val entries = history(a.id)
        assertEquals(listOf("delete", "move", "create"), entries.map { it.kind })
        assertEquals(one.id to two.id, entries[1].fromCompartmentId to entries[1].toCompartmentId)
    }

    @Test
    fun bearbeitenProtokolliertGeaenderteMengen() {
        val a = add(compartment(freezer()), "Lasagne", "packs" to 2, "grams" to 500, "note" to "Mit Käse")
        val b = article(patch("/articles/${a.id}", "version" to 1, "packs" to 3, "grams" to null, "name" to "Lasagne neu", "note" to ""))
        assertEquals(listOf<Any?>("Lasagne neu", 3, null, "", 2), listOf(b.name, b.packs, b.grams, b.note, b.version))
        assertEquals(a.frozenOn to a.bestBefore, b.frozenOn to b.bestBefore)
        assertEquals(mapOf("packs" to 1, "grams" to -500), history(a.id).filter { it.kind == "adjust" }.associate { it.field to it.delta })
    }

    @Test
    fun ungueltigeEingabenAendernNichts() {
        val c = compartment(freezer())
        val a = add(c, "Lasagne")
        val saved = current.readText()
        invalid { patch("/articles/${a.id}", "version" to 1, "packs" to null) }
        invalid { patch("/articles/${a.id}", "version" to 1, "bestBefore" to null) }
        invalid { patch("/articles/${a.id}", "version" to 1, "packs" to 10_000) }
        invalid { patch("/articles/${a.id}", "version" to 1, "note" to "x".repeat(501)) }
        invalid { patch("/articles/${a.id}", "version" to 1, "categoryIds" to listOf("fehlt")) }
        invalid { add(c, "Datum", frozenOn = "31.12.2026") }
        invalid { add(c, "Datum", frozenOn = "9999-12-31") }
        invalid { add(c.copy(id = "fehlt"), "Fach") }
        fails(409, "version_conflict") { patch("/articles/${a.id}", "version" to 7, "name" to "X") }
        fails(404, "not_found") { delete("/articles/fehlt", 1) }
        assertEquals(saved, current.readText())
    }

    @Test
    fun syncLiefertAenderungenUndLoeschungen() {
        val a = add(compartment(freezer()), "Erbsen")
        val first = sync()
        delete("/articles/${a.id}", 1)
        val second = sync(first.cursor)
        assertNotNull(second.articles.single().deletedAt)
        assertTrue(second.cursor > first.cursor && second.categories.isEmpty())
    }

    /** Die gemeinsame Oberfläche spricht nur über [Store] mit der Schnittstelle: Jede Anfrage von dort muss es geben. */
    @Test
    fun alleAufrufeDerOberflaecheFunktionieren() = runBlocking {
        val store = Store(api)
        store.createFreezer("Truhe", 2)
        val freezer = store.state.value.freezers.single()
        val (one, two) = store.state.value.compartments
        store.createArticle(ArticleDraft("Lasagne", 2, null, 4, "2026-12-20", "2027-06-20", null, one.id, listOf(category("Rindfleisch").id)))
        fun a() = store.state.value.articles.single()
        store.updateArticle(a(), ArticleDraft("Lasagne", 3, 400, null, "2026-12-20", "2027-06-20", "Notiz", one.id, emptyList()))
        assertEquals(listOf<Any?>(3, 400, null, "Notiz"), listOf(a().packs, a().grams, a().portions, a().note))
        store.setGrams(a(), null)
        store.adjust(a(), "packs", -1)
        store.move(a(), two.id)
        assertEquals(listOf<Any?>(2, null, two.id), listOf(a().packs, a().grams, a().compartmentId))
        assertEquals("move", store.history(a().id).first().kind)
        store.createCategory("Eis", "#112233", null)
        val ice = store.state.value.categories.first { it.name == "Eis" }
        store.updateCategory(ice, "Eiscreme", "#445566")
        store.deleteCategory(store.state.value.categories.first { it.id == ice.id })
        store.setSoonDays(10)
        assertEquals(10, store.state.value.soonDays)
        store.deleteArticle(a())
        store.createCompartment(freezer.id, 3, null)
        store.deleteCompartment(store.state.value.compartments.first { it.number == 3 })
        store.renameFreezer(freezer, "Keller")
        store.deleteFreezer(store.state.value.freezers.single())
        assertTrue(store.state.value.run { freezers.isEmpty() && compartments.isEmpty() && articles.isEmpty() })
        assertNull(store.syncStatus.value.lastError)
    }

    // ---------- Datei ----------

    @Test
    fun neustartBehaeltAllesUndRaeumtGeloeschtesAuf() {
        val c = compartment(freezer())
        val a = add(c, "Lasagne")
        val gone = add(c, "Erbsen")
        delete("/articles/${gone.id}", 1)
        patch("/settings", "soonDays" to 7)
        api = open()
        val again = sync()
        assertEquals(listOf(a.id), again.articles.map { it.id })
        assertEquals(7, again.settings.soonDays)
        assertEquals(1, history(a.id).size)
        assertEquals(14, again.categories.size)
    }

    @Test
    fun geloeschterArtikelMitKategorieBleibtNachNeustartBekannt() {
        val c = compartment(freezer())
        for (name in listOf("Beilagen", "Desserts")) {
            val a = add(c, "Blätterteig", "categoryIds" to listOf(category(name).id))
            delete("/articles/${a.id}", 1)
        }
        repeat(2) {
            api = open()
            val known = sync().articles.single()
            assertNotNull(known.deletedAt)
            assertEquals(listOf(category("Desserts").id), known.categoryIds)
            patch("/settings", "soonDays" to 7 + it) // speichert den aufgeräumten Stand
        }
    }

    @Test
    fun geloeschteStandardkategorieKommtNichtZurueck() {
        delete("/categories/${category("Desserts").id}", 1)
        api = open()
        assertFalse(sync().categories.any { it.name == "Desserts" })
    }

    @Test
    fun beschaedigteDateiHoltDenStandDavor() {
        val c = compartment(freezer())
        add(c, "Lasagne")
        add(c, "Erbsen")
        for (text in listOf("kaputt", "", "{}", current.readText().dropLast(20))) {
            current.writeText(text)
            api = open()
            assertEquals(listOf("Lasagne"), sync().articles.map { it.name })
        }
        val good = before.readText()
        add(c, "Brot")
        assertEquals("Die beschädigte Datei darf die gute Kopie nicht ersetzen", good, before.readText())
        api = open()
        assertEquals(setOf("Lasagne", "Brot"), sync().articles.map { it.name }.toSet())
    }

    @Test
    fun ohneLesbareDateiNieEinLeererBestand() {
        val c = compartment(freezer())
        add(c, "Lasagne")
        current.writeText("kaputt")
        before.writeText("{}")
        api = open()
        fails(500, "damaged") { sync() }
        fails(500, "damaged") { freezer("Neu") }
        assertEquals("kaputt" to "{}", current.readText() to before.readText())
    }

    @Test
    fun ohneGespeichertenStandGiltDieAenderungNicht() {
        val c = compartment(freezer())
        val a = add(c, "Lasagne")
        // An der Stelle der neuen Datei liegt ein Ordner, Schreiben scheitert also
        val block = dir.resolve("daten.neu.json").also { it.mkdirs() }
        fails(500, "storage") { patch("/articles/${a.id}", "version" to 1, "name" to "Neu") }
        assertEquals("Lasagne", sync().articles.single().name)
        today = today.plusDays(1)
        assertEquals("Lesen geht auch ohne freien Speicher", "Lasagne", sync().articles.single().name)
        block.delete()
        patch("/articles/${a.id}", "version" to 1, "name" to "Neu")
        api = open()
        assertEquals("Neu", sync().articles.single().name)
    }

    @Test
    fun verlaufIstBegrenzt() {
        val a = Article("a", "Lasagne", 0, frozenOn = "2026-12-20", bestBefore = "2027-06-20", compartmentId = "c")
        val old = List(MAX_MOVEMENTS) { Movement("$it", "a", "Lasagne", "adjust", "packs", 1, at = "2026-12-26T10:00:00Z") }
        val rules = LocalRules(Book("e", 1, articles = mapOf("a" to a), movements = old), { "2026-12-26T11:00:00Z" }, { "neu" })
        rules.adjustArticle("a", 1, "packs", 5, 9999)
        assertEquals(MAX_MOVEMENTS, rules.book.movements.size)
        assertEquals("1" to "neu", rules.book.movements.first().id to rules.book.movements.last().id)
    }
}
