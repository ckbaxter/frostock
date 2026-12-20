package de.ckbaxter.frostock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.ckbaxter.frostock.data.Article
import de.ckbaxter.frostock.data.ArticleDraft
import de.ckbaxter.frostock.data.State
import de.ckbaxter.frostock.domain.defaultBestBefore
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Artikel anlegen (mit Mengen) oder bearbeiten (Name, Notiz, Haltbarkeit, Kategorien, Fach).
 * Mengen werden beim Bearbeiten über die Schrittleiste im Detailblatt geändert.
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

    var name by remember { mutableStateOf(initial?.name ?: "") }
    var packs by remember { mutableStateOf("1") }
    var grams by remember { mutableStateOf("") }
    var portions by remember { mutableStateOf("") }
    var frozenOn by remember { mutableStateOf(initial?.frozenOn ?: today.toString()) }
    var bestBefore by remember { mutableStateOf(initial?.bestBefore ?: defaultBestBefore(today).toString()) }
    var bestTouched by remember { mutableStateOf(initial != null) }
    var note by remember { mutableStateOf(initial?.note ?: "") }
    var compartmentId by remember { mutableStateOf(initial?.compartmentId ?: defaultCompartmentId) }
    var categoryIds by remember { mutableStateOf(initial?.categoryIds ?: emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun parseDate(s: String): LocalDate? = runCatching { LocalDate.parse(s.trim()) }.getOrNull()

    fun save() {
        val frozen = parseDate(frozenOn)
        val best = parseDate(bestBefore)
        val pk = packs.toIntOrNull()
        val gr = grams.takeIf { it.isNotBlank() }?.toIntOrNull()
        val po = portions.takeIf { it.isNotBlank() }?.toIntOrNull()
        val cmp = compartmentId
        error = when {
            name.isBlank() -> "Bitte einen Namen eingeben."
            name.length > 80 -> "Der Name ist zu lang (max. 80 Zeichen)."
            initial == null && (pk == null || pk < 0) -> "Packungen als Zahl ab 0 eingeben."
            initial == null && grams.isNotBlank() && (gr == null || gr < 0) -> "Gramm als Zahl ab 0 eingeben."
            initial == null && portions.isNotBlank() && (po == null || po < 0) -> "Portionen als Zahl ab 0 eingeben."
            frozen == null -> "Einfrierdatum im Format JJJJ-MM-TT eingeben."
            best == null -> "Haltbar-bis-Datum im Format JJJJ-MM-TT eingeben."
            cmp == null -> "Bitte ein Fach auswählen."
            else -> null
        }
        if (error != null) return

        busy = true
        scope.launch {
            try {
                if (initial == null) {
                    c.store.createArticle(
                        ArticleDraft(
                            name = name.trim(),
                            packs = pk!!,
                            grams = gr,
                            portions = po,
                            frozenOn = frozen.toString(),
                            bestBefore = best.toString(),
                            note = note.trim().ifBlank { null },
                            compartmentId = cmp!!,
                            categoryIds = categoryIds,
                        ),
                    )
                } else {
                    c.store.updateArticle(initial, name.trim(), note.trim(), best.toString(), categoryIds)
                    if (cmp != initial.compartmentId) c.store.move(initial, cmp!!)
                }
                onDismiss()
            } catch (e: Exception) {
                notify(e.userMessage())
            } finally {
                busy = false
            }
        }
    }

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
                if (initial == null) {
                    OutlinedTextField(
                        value = packs,
                        onValueChange = { packs = it.filter(Char::isDigit).take(4) },
                        label = { Text("Packungen") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = grams,
                        onValueChange = { grams = it.filter(Char::isDigit).take(6) },
                        label = { Text("Gramm (optional, gesamt)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = portions,
                        onValueChange = { portions = it.filter(Char::isDigit).take(4) },
                        label = { Text("Portionen (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = frozenOn,
                        onValueChange = {
                            frozenOn = it
                            if (!bestTouched) parseDate(it)?.let { d -> bestBefore = defaultBestBefore(d).toString() }
                        },
                        label = { Text("Eingefroren (JJJJ-MM-TT)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = bestBefore,
                    onValueChange = { bestBefore = it; bestTouched = true },
                    label = { Text("Haltbar bis (JJJJ-MM-TT)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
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
