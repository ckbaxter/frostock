package de.ckbaxter.frostock.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** Spiegelt den Server: Status und Resttage werden dort berechnet, hier nur für Tests und Anzeige nachgebaut. */
enum class Status { OK, SOON, EXPIRED }

fun daysLeft(bestBefore: LocalDate, today: LocalDate): Int =
    ChronoUnit.DAYS.between(today, bestBefore).toInt()

fun statusFor(daysLeft: Int, soonDays: Int): Status = when {
    daysLeft < 0 -> Status.EXPIRED
    daysLeft <= soonDays -> Status.SOON
    else -> Status.OK
}

/** Standard-Haltbarkeit: Einfrierdatum plus 6 Monate, Monatsende wird von java.time korrekt behandelt. */
fun defaultBestBefore(frozenOn: LocalDate): LocalDate = frozenOn.plusMonths(6)

/** Höchstwert für Packungen und Portionen, wie am Server. */
const val MAX_AMOUNT = 9999

/**
 * Menge in einem Eingabefeld um [delta] ändern, begrenzt auf 0 bis [MAX_AMOUNT]. Leer zählt als 0.
 * Bei optionalen Mengen wird aus 0 wieder ein leeres Feld (keine Angabe).
 */
fun stepAmount(text: String, delta: Int, optional: Boolean): String {
    val next = ((text.toIntOrNull() ?: 0) + delta).coerceIn(0, MAX_AMOUNT)
    return if (optional && next == 0) "" else next.toString()
}

private val GERMAN_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")

/** Datum in deutscher Schreibweise (TT.MM.JJJJ). */
fun germanDate(date: LocalDate): String = date.format(GERMAN_DATE)

/** ISO-Datum vom Server (JJJJ-MM-TT) in deutscher Schreibweise; Unlesbares bleibt unverändert. */
fun germanDate(iso: String): String = runCatching { germanDate(LocalDate.parse(iso)) }.getOrDefault(iso)

private val GERMAN_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")

/** Zeitstempel vom Server (UTC, ISO 8601) in Ortszeit und deutscher Schreibweise. */
fun germanDateTime(iso: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
    runCatching { Instant.parse(iso).atZone(zone).format(GERMAN_DATE_TIME) }
        .getOrDefault(iso.take(16).replace('T', ' '))

private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * Wann zuletzt erfolgreich aktualisiert wurde, kurz und lesbar:
 * „gerade eben“ (unter 1 Minute), „vor 5 Min.“ (unter 1 Stunde), „heute 14:05“, sonst „20.12.2026 14:05“.
 */
fun syncedLabel(atMillis: Long, nowMillis: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
    val minutes = (nowMillis - atMillis).coerceAtLeast(0) / 60_000
    val at = Instant.ofEpochMilli(atMillis).atZone(zone)
    val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
    return when {
        minutes < 1 -> "gerade eben"
        minutes < 60 -> "vor $minutes Min."
        at.toLocalDate() == now.toLocalDate() -> "heute ${at.format(CLOCK)}"
        else -> at.format(GERMAN_DATE_TIME)
    }
}

/** Der Material-Kalender rechnet in UTC-Millisekunden um Mitternacht. */
fun toPickerMillis(date: LocalDate): Long = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

fun fromPickerMillis(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

/** Schwarz oder Weiß, je nachdem welche Schrift auf der Hintergrundfarbe besser lesbar ist (WCAG). */
fun textColorFor(hex: String): String {
    val rgb = parseHex(hex)
    val lum = relativeLuminance(rgb)
    // Graue Töne bis mittlerer Helligkeit: immer weiße Schrift, wie auf dem Server.
    val spread = maxOf(rgb.first, rgb.second, rgb.third) - minOf(rgb.first, rgb.second, rgb.third)
    if (spread <= 32 && lum <= 0.35) return "#FFFFFF"
    val contrastWhite = 1.05 / (lum + 0.05)
    // Kräftige mittlere Farben (z. B. Gemüse-Grün): Weiß, sobald es mindestens 4:1 Kontrast hat.
    if (contrastWhite >= 4.0) return "#FFFFFF"
    val contrastBlack = (lum + 0.05) / 0.05
    return if (contrastBlack >= contrastWhite) "#000000" else "#FFFFFF"
}

fun parseHex(hex: String): Triple<Int, Int, Int> {
    require(Regex("^#[0-9A-Fa-f]{6}$").matches(hex)) { "Ungültige Farbe: $hex" }
    return Triple(
        hex.substring(1, 3).toInt(16),
        hex.substring(3, 5).toInt(16),
        hex.substring(5, 7).toInt(16),
    )
}

private fun relativeLuminance(rgb: Triple<Int, Int, Int>): Double {
    fun channel(v: Int): Double {
        val c = v / 255.0
        return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * channel(rgb.first) + 0.7152 * channel(rgb.second) + 0.0722 * channel(rgb.third)
}

/**
 * Kategorie-Filter: Ein Artikel passt, wenn eine seiner Kategorien ausgewählt ist
 * oder ihre Hauptkategorie. Mehrere Auswahlen wirken als ODER.
 */
fun matchesCategoryFilter(
    articleCategoryIds: Collection<String>,
    selected: Set<String>,
    parentOf: Map<String, String?>,
): Boolean {
    if (selected.isEmpty()) return true
    return articleCategoryIds.any { id ->
        id in selected || parentOf[id]?.let { it in selected } == true
    }
}

/** Ein Artikel für den Vergleich gleicher Namen in der Suche. [frozenOn] ist das Einfrierdatum im ISO-Format (JJJJ-MM-TT). */
data class Copy(val id: String, val name: String, val compartmentId: String, val frozenOn: String, val packs: Int = 1)

/**
 * Artikel gleichen Namens (ohne Groß- und Kleinschreibung, Leerzeichen am Rand egal), die in mindestens zwei Fächern liegen.
 * Liefert je Name die IDs der ältesten Exemplare; teilen sich mehrere das älteste Datum, alle davon.
 * Leere Artikel (0 Packungen) zählen nicht mit. Sind alle Exemplare gleich alt, wird keines markiert.
 * [copies] muss den ganzen Bestand enthalten, nicht nur die angezeigten Artikel, sonst stimmt „älteste“ nicht.
 */
fun oldestCopyIds(copies: List<Copy>): Set<String> {
    val ids = mutableSetOf<String>()
    copies.filter { it.packs > 0 }.groupBy { it.name.trim().lowercase() }.values.forEach { group ->
        if (group.map { it.compartmentId }.distinct().size < 2) return@forEach
        val oldest = group.minOf { it.frozenOn }
        if (group.all { it.frozenOn == oldest }) return@forEach
        group.filter { it.frozenOn == oldest }.forEach { ids += it.id }
    }
    return ids
}

private val GERMAN_DAY_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.")

/** Zeile je Treffer bei der Suche, z. B. „seit 27.09. · 87 Tage“. Leer, wenn das Datum unlesbar ist oder in der Zukunft liegt. */
fun copyAgeLine(frozenOn: String, today: LocalDate): String {
    val frozen = runCatching { LocalDate.parse(frozenOn) }.getOrNull() ?: return ""
    val days = ChronoUnit.DAYS.between(frozen, today).toInt()
    if (days < 0) return ""
    if (days == 0) return "seit heute"
    return "seit ${frozen.format(GERMAN_DAY_MONTH)} · $days ${if (days == 1) "Tag" else "Tage"}"
}

/** Anzahl der Packungen für die Pille im Bestand, z. B. „3×“. Erst ab 2, bei einer Packung steht keine Zahl. */
fun packCount(packs: Int): String? = if (packs > 1) "$packs×" else null

/** Rest der zweiten Zeile, z. B. „450 g · 3 Port.“. Ohne Packungen beginnt sie mit „leer“, 0 g und 0 Port. entfallen. */
fun detailLine(packs: Int, grams: Int?, portions: Int?): String =
    listOfNotNull(
        if (packs == 0) "leer" else null,
        grams?.takeIf { it > 0 }?.let { "$it g" },
        portions?.takeIf { it > 0 }?.let { "$it Port." },
    ).joinToString(" · ")

/** Kennzeichen für angebrochene Artikel. Bei mehreren Packungen ist immer nur eine davon offen. */
fun openLabel(packs: Int, opened: Boolean?): String? = when {
    opened != true || packs == 0 -> null
    packs > 1 -> "1 offen"
    else -> "offen"
}

/** Zeile unter dem Schalter „Angebrochen“. */
fun openHint(packs: Int, opened: Boolean): String = when {
    packs == 0 -> "Keine Packung mehr da"
    !opened -> "Alles noch verschlossen"
    packs > 1 -> "1 von $packs Packungen ist offen"
    else -> "Die Packung ist offen"
}

/** Etikett über einem Treffer der Suche: Angebrochenes und das älteste Exemplar sollen zuerst verbraucht werden. */
fun searchMark(opened: Boolean, oldest: Boolean): String? =
    listOfNotNull("OFFEN".takeIf { opened }, "ÄLTESTE".takeIf { oldest }).joinToString(" · ").ifEmpty { null }
