package de.ckbaxter.frostock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.ckbaxter.frostock.data.Article
import de.ckbaxter.frostock.data.ArticleDraft
import de.ckbaxter.frostock.data.State
import de.ckbaxter.frostock.domain.defaultBestBefore
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Artikel anlegen oder bearbeiten. Packungen, Gramm und Portionen lassen sich in beiden Fällen eingeben,
 * also auch nachträglich ergänzen oder (Gramm, Portionen) leeren. Daten werden über den Kalender gewählt.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArticleForm(
    state: State,
    initial: Article?,
    defaultCompartmentId: String?,
    notify: (String) -> Unit,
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
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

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
                if (initial == null) {
                    c.store.createArticle(draft)
                } else {
                    c.store.updateArticle(initial, draft)
                    if (cmp != initial.compartmentId) {
                        // Nach dem Speichern hat der Artikel eine neue Version, darum den frischen Stand nehmen.
                        val fresh = c.store.state.value.articles.firstOrNull { it.id == initial.id } ?: initial
                        c.store.move(fresh, cmp)
                    }
                }
                onDismiss()
            } catch (e: Exception) {
                notify(e.userMessage())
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
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = packs,
                        onValueChange = { packs = it.filter(Char::isDigit).take(4) },
                        label = { Text("Packungen") },
                        singleLine = true,
                        keyboardOptions = number,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = portions,
                        onValueChange = { portions = it.filter(Char::isDigit).take(4) },
                        label = { Text("Portionen") },
                        placeholder = { Text("optional") },
                        singleLine = true,
                        keyboardOptions = number,
                        modifier = Modifier.weight(1f),
                    )
                }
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

                CategoryChips(state.categories, categoryIds) { categoryIds = it }

                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = { if (!busy) save() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (initial == null) "In Fach einlagern" else "Speichern")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}
