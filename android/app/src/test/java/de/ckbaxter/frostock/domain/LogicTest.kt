package de.ckbaxter.frostock.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LogicTest {

    private val today = LocalDate.of(2026, 12, 20)

    @Test
    fun restTageNegativBeiAbgelaufen() {
        assertEquals(-1, daysLeft(LocalDate.of(2026, 12, 19), today))
        assertEquals(0, daysLeft(today, today))
    }

    @Test
    fun statusGrenzen() {
        assertEquals(Status.EXPIRED, statusFor(-1, 30))
        assertEquals(Status.SOON, statusFor(0, 30))
        assertEquals(Status.SOON, statusFor(30, 30))
        assertEquals(Status.OK, statusFor(31, 30))
    }

    @Test
    fun standardHaltbarkeitMitMonatsende() {
        assertEquals(LocalDate.of(2027, 2, 28), defaultBestBefore(LocalDate.of(2026, 8, 31)))
        assertEquals(LocalDate.of(2027, 6, 20), defaultBestBefore(LocalDate.of(2026, 12, 20)))
    }

    @Test
    fun textfarbeNachKontrast() {
        assertEquals("#FFFFFF", textColorFor("#0E4F8B"))
        assertEquals("#000000", textColorFor("#F9A95A"))
        assertEquals("#000000", textColorFor("#FFFFFF"))
    }

    @Test
    fun textfarbeAufGrauIstWeiss() {
        assertEquals("#FFFFFF", textColorFor("#888888"))
        assertEquals("#FFFFFF", textColorFor("#6B7280"))
        assertEquals("#000000", textColorFor("#CCCCCC"))
        assertEquals("#FFFFFF", textColorFor("#3D8B40"))
        assertEquals("#000000", textColorFor("#2196F3"))
    }

    @Test
    fun ungueltigeFarbeWirftFehler() {
        var thrown = false
        try { textColorFor("rot") } catch (e: IllegalArgumentException) { thrown = true }
        assertTrue(thrown)
    }

    @Test
    fun kategorieFilterMitUnterkategorien() {
        val parents = mapOf("fleisch" to null, "rind" to "fleisch", "gemuese" to null)
        assertTrue(matchesCategoryFilter(listOf("rind"), setOf("fleisch"), parents))
        assertTrue(matchesCategoryFilter(listOf("rind"), setOf("rind"), parents))
        assertFalse(matchesCategoryFilter(listOf("gemuese"), setOf("fleisch"), parents))
        assertTrue(matchesCategoryFilter(listOf("gemuese"), emptySet(), parents))
        assertTrue(matchesCategoryFilter(listOf("gemuese"), setOf("fleisch", "gemuese"), parents))
    }

    @Test
    fun datumDeutsch() {
        assertEquals("20.06.2027", germanDate("2027-06-20"))
        assertEquals("05.01.2026", germanDate(LocalDate.of(2026, 1, 5)))
        assertEquals("kaputt", germanDate("kaputt"))
    }

    @Test
    fun zeitstempelInOrtszeit() {
        assertEquals("20.12.2026 22:39", germanDateTime("2026-12-20T21:39:05Z", java.time.ZoneId.of("Europe/Berlin")))
    }

    @Test
    fun kalenderMillisHinUndZurueck() {
        val d = LocalDate.of(2027, 3, 31)
        assertEquals(d, fromPickerMillis(toPickerMillis(d)))
    }

    @Test
    fun aktualisiertAnzeige() {
        val zone = java.time.ZoneId.of("Europe/Berlin")
        // 21.12.2026 15:30 Ortszeit (14:30 UTC)
        val now = java.time.Instant.parse("2026-12-21T14:30:00Z").toEpochMilli()
        val min = 60_000L
        assertEquals("gerade eben", syncedLabel(now - 30_000, now, zone))
        assertEquals("gerade eben", syncedLabel(now + 5_000, now, zone))
        assertEquals("vor 1 Min.", syncedLabel(now - min, now, zone))
        assertEquals("vor 59 Min.", syncedLabel(now - 59 * min, now, zone))
        assertEquals("heute 14:30", syncedLabel(now - 60 * min, now, zone))
        assertEquals("20.12.2026 23:50", syncedLabel(now - (15 * 60 + 40) * min, now, zone))
    }

    @Test
    fun aeltesteExemplareGleichenNamensInMehrerenFaechern() {
        val copies = listOf(
            Copy("a", "Hackfleisch", "fach2", "2026-09-27"),
            Copy("b", "Hackfleisch", "fach1", "2026-10-14"),
            Copy("c", "Hackfleisch", "fach1", "2026-12-02"),
        )
        assertEquals(setOf("a"), oldestCopyIds(copies))
    }

    @Test
    fun gleicherNameInEinemFachMarkiertNichts() {
        val copies = listOf(
            Copy("a", "Hackfleisch", "fach1", "2026-09-27"),
            Copy("b", "Hackfleisch", "fach1", "2026-10-14"),
        )
        assertTrue(oldestCopyIds(copies).isEmpty())
    }

    @Test
    fun namensvergleichOhneGrossUndLeerzeichen() {
        val copies = listOf(
            Copy("a", " hackfleisch ", "fach2", "2026-09-27"),
            Copy("b", "Hackfleisch", "fach1", "2026-10-14"),
        )
        assertEquals(setOf("a"), oldestCopyIds(copies))
    }

    @Test
    fun gleichesDatumMarkiertAlleDerAeltesten() {
        val copies = listOf(
            Copy("a", "Erbsen", "fach1", "2026-09-27"),
            Copy("b", "Erbsen", "fach2", "2026-09-27"),
            Copy("c", "Erbsen", "fach3", "2026-12-01"),
        )
        assertEquals(setOf("a", "b"), oldestCopyIds(copies))
    }

    @Test
    fun alleGleichAltMarkiertNichts() {
        val copies = listOf(Copy("a", "Erbsen", "fach1", "2026-09-27"), Copy("b", "Erbsen", "fach2", "2026-09-27"))
        assertTrue(oldestCopyIds(copies).isEmpty())
    }

    @Test
    fun leereArtikelZaehlenNicht() {
        val copies = listOf(
            Copy("leer", "Gulasch", "fach1", "2026-08-01", packs = 0),
            Copy("a", "Gulasch", "fach2", "2026-10-01", packs = 2),
            Copy("b", "Gulasch", "fach3", "2026-11-01", packs = 2),
        )
        assertEquals(setOf("a"), oldestCopyIds(copies))
        assertTrue(oldestCopyIds(copies.take(2)).isEmpty())
    }

    @Test
    fun altersZeileMitTagen() {
        assertEquals("seit heute", copyAgeLine("2026-12-23", LocalDate.of(2026, 12, 23)))
        assertEquals("", copyAgeLine("2026-12-24", LocalDate.of(2026, 12, 23)))
        assertEquals("seit 27.09. · 87 Tage", copyAgeLine("2026-09-27", LocalDate.of(2026, 12, 23)))
        assertEquals("seit 22.12. · 1 Tag", copyAgeLine("2026-12-22", LocalDate.of(2026, 12, 23)))
        assertEquals("", copyAgeLine("kaputt", LocalDate.of(2026, 12, 23)))
    }

    @Test
    fun mengeInEinzelschritten() {
        assertEquals("2", stepAmount("1", 1, optional = false))
        assertEquals("0", stepAmount("1", -1, optional = false))
        assertEquals("0", stepAmount("0", -1, optional = false))
        assertEquals("1", stepAmount("", 1, optional = false))
        assertEquals("9999", stepAmount("9999", 1, optional = false))
    }

    @Test
    fun optionaleMengeBeginntUndEndetLeer() {
        assertEquals("1", stepAmount("", 1, optional = true))
        assertEquals("", stepAmount("1", -1, optional = true))
        assertEquals("", stepAmount("", -1, optional = true))
        assertEquals("3", stepAmount("4", -1, optional = true))
    }

    @Test
    fun anzahlErstAbZweiPackungen() {
        assertEquals(null, packCount(0))
        assertEquals(null, packCount(1))
        assertEquals("2×", packCount(2))
    }

    @Test
    fun zweiteZeileDerPille() {
        assertEquals("", detailLine(1, null, null))
        assertEquals("450 g · 3 Port.", detailLine(3, 450, 3))
        assertEquals("leer · 450 g", detailLine(0, 450, null))
        assertEquals("450 g", detailLine(1, 450, 0))
        assertEquals("", detailLine(1, 0, 0))
    }

    @Test
    fun etikettBeiDerSuche() {
        assertEquals(null, searchMark(opened = false, oldest = false))
        assertEquals("OFFEN", searchMark(opened = true, oldest = false))
        assertEquals("ÄLTESTE", searchMark(opened = false, oldest = true))
        assertEquals("OFFEN · ÄLTESTE", searchMark(opened = true, oldest = true))
    }

    @Test
    fun kennzeichenFuerAngebrochene() {
        assertEquals("offen", openLabel(1, true))
        assertEquals("1 offen", openLabel(3, true))
        assertEquals(null, openLabel(0, true))
        assertEquals(null, openLabel(2, false))
        assertEquals(null, openLabel(2, null))
        assertEquals("1 von 3 Packungen ist offen", openHint(3, true))
        assertEquals("Keine Packung mehr da", openHint(0, false))
    }
}
