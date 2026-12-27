package de.ckbaxter.frostock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.ckbaxter.frostock.Container
import de.ckbaxter.frostock.Variant
import de.ckbaxter.frostock.data.ApiException
import de.ckbaxter.frostock.data.Article
import de.ckbaxter.frostock.domain.Status
import de.ckbaxter.frostock.domain.detailLine
import de.ckbaxter.frostock.domain.openLabel
import de.ckbaxter.frostock.domain.packCount
import de.ckbaxter.frostock.domain.searchMark
import de.ckbaxter.frostock.domain.textColorFor

/** Zugriff auf Container (Api, Store, Einstellungen) aus jeder Composable. */
val LocalContainer = staticCompositionLocalOf<Container> { error("Container fehlt") }

fun colorOf(hex: String): Color = try {
    Color(android.graphics.Color.parseColor(hex))
} catch (e: IllegalArgumentException) {
    Color(0xFF6B7280)
}

fun textColorOf(hex: String): Color =
    if (hex.equals("#FFFFFF", ignoreCase = true)) Color.White else Color.Black

/** Kurze, verständliche Meldung für einen API-Fehler. */
fun ApiException.userMessage(): String {
    val text = message.orEmpty()
    return when (code) {
        "version_conflict" -> "Der Eintrag wurde inzwischen geändert und neu geladen. Bitte erneut versuchen."
        "in_use" -> text.ifBlank { "Das ist noch in Verwendung." }
        "unauthorized" -> "Die Kopplung ist abgelaufen. Bitte das Gerät neu koppeln."
        else -> text.ifBlank { "Fehler beim Speichern." }
    }
}

fun Throwable.userMessage(): String = when (this) {
    is ApiException -> userMessage()
    else -> if (Variant.SOLO) "Das hat nicht geklappt. Bitte noch einmal versuchen." else "Keine Verbindung zum Server."
}

/**
 * Artikel-Pille wie im Bestand: Hintergrund nach Kategorie, Status als Kennzeichen.
 * Bei der Suche: [ageLine] zeigt das Alter, [oldest] markiert das älteste Exemplar eines Artikels in mehreren Fächern,
 * [highlightOpen] hebt angebrochene Artikel blau hervor.
 */
@Composable
fun ArticlePill(
    article: Article,
    dense: Boolean,
    onClick: () -> Unit,
    place: String? = null,
    oldest: Boolean = false,
    highlightOpen: Boolean = false,
    ageLine: String? = null,
) {
    val bg = colorOf(article.color)
    val fg = textColorOf(article.textColor)
    val pad = if (dense) PaddingValues(horizontal = 8.dp, vertical = 4.dp) else PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    val shape = RoundedCornerShape(10.dp)
    // Ring mit Abstand um die Pille; oben und rechts Platz, damit die Eckmarke übersteht und den Namen nicht verdeckt.
    val openHit = highlightOpen && openLabel(article.packs, article.opened) != null
    val mark = searchMark(openHit, oldest)
    val markColor = if (openHit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    val ring = if (mark != null) {
        Modifier
            .padding(top = 8.dp, end = 6.dp)
            .border(2.dp, markColor, RoundedCornerShape(14.dp))
            .padding(4.dp)
    } else {
        Modifier
    }
    Box {
        Column(
            modifier = ring
                .background(bg, shape)
                .clickable(onClick = onClick)
                .padding(pad),
        ) {
            Text(article.name, color = fg, fontWeight = FontWeight.SemiBold, fontSize = if (dense) 14.sp else 15.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val count = packCount(article.packs)
                val details = detailLine(article.packs, article.grams, article.portions)
                val opened = openLabel(article.packs, article.opened)
                count?.let { CountTag(it, dense) }
                opened?.let { OpenTag(it) }
                // Gibt es sonst nichts zu zeigen, hält der leere Text die Zeile frei: Alle Pillen bleiben gleich hoch.
                if (details.isNotEmpty() || (count == null && opened == null && !hasStatusTag(article))) {
                    Text(details, color = fg, fontSize = if (dense) 11.sp else 13.sp)
                }
                StatusTag(article, fg)
            }
            ageLine?.let { Text(it, color = fg, fontWeight = FontWeight.Bold, fontSize = if (dense) 11.sp else 12.sp) }
            place?.let { Text(it, color = fg, fontSize = if (dense) 11.sp else 12.sp) }
        }
        if (mark != null) {
            Text(
                mark,
                color = markColor,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp))
                    .border(1.dp, markColor, RoundedCornerShape(6.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}

/** Anzahl der Packungen als Kennzeichen, z. B. „3×“. */
@Composable
private fun CountTag(label: String, dense: Boolean) {
    Text(
        label,
        color = Color(0xFF0F172A),
        fontSize = if (dense) 12.sp else 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .background(Color.White.copy(alpha = 0.9f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** Aufgerissene Tüte, das Zeichen für „angebrochen“. */
val OpenPackIcon: ImageVector = ImageVector.Builder("OpenPack", 24.dp, 24.dp, 24f, 24f).apply {
    path(stroke = SolidColor(Color.Black), strokeLineWidth = 2.6f, strokeLineJoin = StrokeJoin.Round) {
        moveTo(5f, 4f)
        lineTo(8.5f, 8f)
        lineTo(12f, 4f)
        lineTo(15.5f, 8f)
        lineTo(19f, 4f)
        verticalLineTo(21f)
        horizontalLineTo(5f)
        close()
    }
}.build()

/** Kennzeichen „offen“ für angebrochene Artikel. */
@Composable
private fun OpenTag(label: String) {
    val blue = Color(0xFF0E4F8B)
    Row(
        modifier = Modifier
            .background(Color.White.copy(alpha = 0.92f), RoundedCornerShape(6.dp))
            .padding(start = 4.dp, end = 6.dp, top = 1.dp, bottom = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(OpenPackIcon, contentDescription = null, tint = blue, modifier = Modifier.size(12.dp))
        Text(label, color = blue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

private fun hasStatusTag(a: Article) = a.status == "expired" || a.status == "soon"

@Composable
fun StatusTag(a: Article, fg: Color) {
    val (label, tint) = when (a.status) {
        "expired" -> "abgel." to Color(0xFFB91C1C)
        "soon" -> "${a.daysLeft} T" to Color(0xFF92400E)
        else -> return
    }
    Row(
        modifier = Modifier
            .background(Color.White.copy(alpha = 0.85f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

/** Kategorie als Pille in ihrer Farbe, Schrift schwarz oder weiß je nach Kontrast. */
@Composable
fun CategoryPill(name: String, hex: String) {
    val fg = textColorOf(runCatching { textColorFor(hex) }.getOrDefault("#FFFFFF"))
    Text(
        name,
        color = fg,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .background(colorOf(hex), RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

/** Status im Detailblatt: Symbol, Text und Farbe (grün, gelb, rot), im dunklen Design aufgehellt. */
@Composable
fun StatusLine(a: Article) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val (icon, color) = when (a.status) {
        "expired" -> Icons.Filled.Warning to if (dark) Color(0xFFF87171) else Color(0xFFB91C1C)
        "soon" -> Icons.Filled.Warning to if (dark) Color(0xFFFBBF24) else Color(0xFFB45309)
        else -> Icons.Filled.CheckCircle to if (dark) Color(0xFF81C784) else Color(0xFF2E7D32)
    }
    val detail = when (a.status) {
        "soon" -> if (a.daysLeft == 1) " (noch 1 Tag)" else " (noch ${a.daysLeft} Tage)"
        "expired" -> if (a.daysLeft == -1) " (seit 1 Tag)" else " (seit ${-a.daysLeft} Tagen)"
        else -> ""
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Text(statusLabel(a.status) + detail, color = color, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

fun statusLabel(s: String): String = when (s) {
    "expired" -> "Abgelaufen"
    "soon" -> "Bald fällig"
    else -> "In Ordnung"
}

fun statusOf(s: String): Status = when (s) {
    "expired" -> Status.EXPIRED
    "soon" -> Status.SOON
    else -> Status.OK
}

/** Überschrift eines Abschnitts in den Einstellungen. */
@Composable
fun SectionTitle(text: String) = Text(
    text,
    modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) =
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), content = content)

/** Auswahl aus wenigen Möglichkeiten nebeneinander. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Choice(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) =
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (key, label) ->
            SegmentedButton(
                selected = key == selected,
                onClick = { onSelect(key) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                icon = {},
            ) { Text(label, maxLines = 1) }
        }
    }

fun Modifier.dot(color: Color) = this.background(color, RoundedCornerShape(4.dp)).size(14.dp)
