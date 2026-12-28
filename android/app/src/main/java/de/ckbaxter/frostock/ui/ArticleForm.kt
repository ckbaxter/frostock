package de.ckbaxter.frostock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.ckbaxter.frostock.data.ApiException
import de.ckbaxter.frostock.data.Article
import de.ckbaxter.frostock.data.ArticleDraft
import de.ckbaxter.frostock.data.State
import de.ckbaxter.frostock.domain.CategoryPreset
import de.ckbaxter.frostock.domain.MAX_AMOUNT
import de.ckbaxter.frostock.domain.defaultBestBefore
import de.ckbaxter.frostock.domain.stepAmount
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Artikel anlegen oder bearbeiten. Packungen, Gramm und Portionen lassen sich in beiden Fällen eingeben,
 * also auch nachträglich ergänzen oder (Gramm, Portionen) leeren. Packungen und Portionen
 * gehen auch mit −1/+1. Daten werden über den Kalender gewählt.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArticleForm(
    state: State,
    initial: Article?,
    defaultCompartmentId: String?,
    onDismiss: () -> Unit,
) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    val today = LocalDate.now()

    fun parseIso(s: String?): LocalDate? = s?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    val startFrozen = parseIso(initial?.frozenOn) ?: today
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var packs by remember { mutableStateOf((initial?.packs ?: 1).toString()) }
    var grams by remember { mutableStateOf(initial?.grams?.toString() ?: "") }
    var portions by remember { mutableStateOf(initial?.portions?.toString() ?: "") }
    var frozenOn by remember { mutableStateOf(startFrozen) }
    var bestBefore by remember { mutableStateOf(parseIso(initial?.bestBefore) ?: defaultBestBefore(startFrozen)) }
    var bestTouched by remember { mutableStateOf(initial != null) }
    var note by remember { mutableStateOf(initial?.note ?: "") }
    var compartmentId by remember { mutableStateOf(initial?.compartmentId ?: defaultCompartmentId) }
    var categoryIds by remember { mutableStateOf(initial?.categoryIds ?: emptyList()) }
    // Vorauswahl passend zum Namen, nur beim Anlegen und nur, bis der Nutzer selbst eine Kategorie antippt
    var preset by remember { mutableStateOf(CategoryPreset()) }
    var ownCategories by remember { mutableStateOf(initial != null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // Stand, auf dem die Änderung aufsetzt. Nach einem Versionskonflikt der neu geladene, sonst schlüge jeder weitere Versuch fehl.
    var base by remember { mutableStateOf(initial) }

    fun save() {
        val pk = packs.toIntOrNull()
        val gr = grams.takeIf { it.isNotBlank() }?.toIntOrNull()
        val po = portions.takeIf { it.isNotBlank() }?.toIntOrNull()
        val cmp = compartmentId
        error = when {
            name.isBlank() -> "Bitte einen Namen eingeben."
            name.length > 80 -> "Der Name ist zu lang (max. 80 Zeichen)."
            pk == null || pk > 9999 -> "Packungen als Zahl von 0 bis 9999 eingeben."
            grams.isNotBlank() && (gr == null || gr > 100000) -> "Gramm als Zahl von 0 bis 100000 eingeben."
            portions.isNotBlank() && (po == null || po > 9999) -> "Portionen als Zahl von 0 bis 9999 eingeben."
            bestBefore.isBefore(frozenOn) -> "„Haltbar bis“ liegt vor dem Einfrierdatum."
            cmp == null -> "Bitte ein Fach auswählen."
            else -> null
        }
        if (error != null) return

        val draft = ArticleDraft(
            name = name.trim(),
            packs = pk!!,
            grams = gr,
            portions = po,
            frozenOn = frozenOn.toString(),
            bestBefore = bestBefore.toString(),
            note = note.trim().ifBlank { null },
            compartmentId = cmp!!,
            categoryIds = categoryIds,
        )
        busy = true
        scope.launch {
            try {
                val current = base
                if (current == null) {
                    c.store.createArticle(draft)
                } else {
                    c.store.updateArticle(current, draft)
                    // Nach dem Speichern hat der Artikel eine neue Version, darum den frischen Stand nehmen.
                    val fresh = c.store.state.value.articles.firstOrNull { it.id == current.id } ?: current
                    base = fresh
                    if (cmp != fresh.compartmentId) c.store.move(fresh, cmp)
                }
                onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = if (e is ApiException && e.code == "version_conflict") {
                    base = c.store.state.value.articles.firstOrNull { it.id == base?.id } ?: base
                    "Der Artikel wurde inzwischen geändert. Nochmal „Speichern“ übernimmt deine Angaben."
                } else {
                    e.userMessage()
                }
            } finally {
                busy = false
            }
        }
    }

    val number = KeyboardOptions(keyboardType = KeyboardType.Number)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Neuer Artikel" else "Artikel bearbeiten") },
        text = {
            // Der Fehler steht außerhalb des scrollbaren Teils, damit er immer zu sehen ist
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it.take(80)
                            if (!ownCategories) {
                                preset = c.categorySuggestion.presetFor(name, state.categories, state.articles, state.removed)
                                categoryIds = preset.ids
                            }
                        },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    CategoryChips(
                        categories = state.categories,
                        selected = categoryIds,
                        first = preset.ids,
                        suggested = preset.suggested && !ownCategories,
                    ) {
                        categoryIds = it
                        ownCategories = true
                    }
                    AmountStepper(label = "Packungen", unit = "Packung", text = packs, optional = false) { packs = it }
                    AmountStepper(label = "Portionen", unit = "Portion", text = portions, optional = true) { portions = it }
                    OutlinedTextField(
                        value = grams,
                        onValueChange = { grams = it.filter(Char::isDigit).take(6) },
                        label = { Text("Gramm gesamt") },
                        placeholder = { Text("optional") },
                        singleLine = true,
                        keyboardOptions = number,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DateField(
                        label = "Eingefroren am",
                        value = frozenOn,
                        onChange = {
                            frozenOn = it
                            if (!bestTouched) bestBefore = defaultBestBefore(it)
                        },
                    )
                    DateField(
                        label = "Haltbar bis",
                        value = bestBefore,
                        onChange = { bestBefore = it; bestTouched = true },
                    )
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it.take(500) },
                        label = { Text("Notiz (optional)") },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text("Fach", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.compartments.forEach { cmp ->
                            val fz = state.freezers.firstOrNull { it.id == cmp.freezerId }?.name ?: ""
                            FilterChip(
                                selected = compartmentId == cmp.id,
                                onClick = { compartmentId = cmp.id },
                                label = { Text("$fz · ${cmp.number}") },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { save() }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (busy) "Speichert …" else if (initial == null) "In Fach einlagern" else "Speichern")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

/**
 * Menge im Formular mit −1/+1 und direkt eingebbarer Zahl. Gespeichert wird erst mit dem Formular.
 * Optionale Mengen dürfen leer bleiben: +1 beginnt dann bei 1, −1 führt von 1 zurück auf leer.
 */
@Composable
private fun AmountStepper(
    label: String,
    unit: String,
    text: String,
    optional: Boolean,
    onChange: (String) -> Unit,
) {
    val amount = text.toIntOrNull() ?: 0
    val button = Modifier.width(52.dp).heightIn(min = 48.dp)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        OutlinedButton(
            onClick = { onChange(stepAmount(text, -1, optional)) },
            enabled = amount > 0,
            contentPadding = PaddingValues(0.dp),
            modifier = button.semantics { contentDescription = "Eine $unit weniger" },
        ) { Text("−1") }
        OutlinedTextField(
            value = text,
            onValueChange = { onChange(it.filter(Char::isDigit).take(4)) },
            placeholder = {
                Text(if (optional) "–" else "0", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            ),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.width(72.dp).semantics { contentDescription = label },
        )
        Button(
            onClick = { onChange(stepAmount(text, 1, optional)) },
            enabled = amount < MAX_AMOUNT,
            contentPadding = PaddingValues(0.dp),
            modifier = button.semantics { contentDescription = "Eine $unit mehr" },
        ) { Text("+1") }
    }
}
