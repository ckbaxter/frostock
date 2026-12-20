package de.ckbaxter.frostock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.ckbaxter.frostock.data.Article
import de.ckbaxter.frostock.data.Movement
import de.ckbaxter.frostock.data.State
import kotlinx.coroutines.launch

/** Detailblatt eines Artikels: Mengen ändern, umbuchen, Verlauf, bearbeiten, löschen. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ArticleSheet(
    article: Article,
    state: State,
    notify: (String) -> Unit,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    // Immer den aktuellen Stand aus dem Store nehmen, damit die Version beim Ändern stimmt.
    val a = state.articles.firstOrNull { it.id == article.id } ?: article

    var addToShopping by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<Movement>>(emptyList()) }

    LaunchedEffect(a.id, a.version) {
        runCatching { history = c.store.history(a.id) }
    }

    fun act(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                notify(e.userMessage())
            }
        }
    }

    val compartment = state.compartments.firstOrNull { it.id == a.compartmentId }
    val freezer = compartment?.let { cmp -> state.freezers.firstOrNull { it.id == cmp.freezerId } }
    val categoryNames = a.categoryIds.mapNotNull { id -> state.categories.firstOrNull { it.id == id }?.name }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(a.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(
                listOfNotNull(freezer?.name, compartment?.let { "Fach ${it.number}" + (it.label?.let { l -> " · $l" } ?: "") })
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text("Eingefroren ${a.frozenOn} · Haltbar bis ${a.bestBefore}", style = MaterialTheme.typography.bodyMedium)
            Text(
                statusLabel(a.status) + if (a.status == "soon") " (noch ${a.daysLeft} Tage)" else "",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (categoryNames.isNotEmpty()) {
                Text(categoryNames.joinToString(", "), style = MaterialTheme.typography.bodySmall)
            }

            Stepper("Packungen", a.packs, listOf(-10, -1, 1, 10)) { d ->
                act { c.store.adjust(a, "packs", d, addToShopping && d < 0) }
            }
            a.grams?.let { g ->
                Stepper("Gramm", g, listOf(-100, -10, 10, 100)) { d ->
                    act { c.store.adjust(a, "grams", d, false) }
                }
            }
            a.portions?.let { p ->
                Stepper("Portionen", p, listOf(-10, -1, 1, 10)) { d ->
                    act { c.store.adjust(a, "portions", d, false) }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = addToShopping, onCheckedChange = { addToShopping = it })
                Text("Beim Entnehmen auf die Einkaufsliste setzen")
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { moving = !moving }) { Text("Umbuchen") }
                OutlinedButton(onClick = onEdit) { Text("Bearbeiten") }
                OutlinedButton(onClick = { confirmDelete = true }) { Text("Löschen") }
            }

            if (moving) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.compartments.filter { it.id != a.compartmentId }.forEach { target ->
                        val fz = state.freezers.firstOrNull { it.id == target.freezerId }?.name
                        AssistChip(
                            onClick = {
                                moving = false
                                act { c.store.move(a, target.id) }
                            },
                            label = { Text("${fz ?: ""} · Fach ${target.number}".trim()) },
                        )
                    }
                }
            }

            Text("Verlauf", style = MaterialTheme.typography.titleSmall)
            if (history.isEmpty()) Text("Noch keine Einträge.", style = MaterialTheme.typography.bodySmall)
            history.forEach { m ->
                Text(
                    "${m.at.take(16).replace('T', ' ')} · ${describe(m)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = "Artikel löschen?",
            text = "„${a.name}“ wird aus dem Bestand entfernt. Der Verlauf bleibt erhalten.",
            confirmLabel = "Löschen",
            onConfirm = {
                confirmDelete = false
                act {
                    c.store.deleteArticle(a)
                    onDismiss()
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun Stepper(label: String, value: Int, deltas: List<Int>, onDelta: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, modifier = Modifier.padding(end = 8.dp), style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            deltas.filter { it < 0 }.forEach { d ->
                OutlinedButton(onClick = { onDelta(d) }) { Text("$d") }
            }
            Text("$value", modifier = Modifier.padding(horizontal = 8.dp), fontWeight = FontWeight.Bold)
            deltas.filter { it > 0 }.forEach { d ->
                Button(onClick = { onDelta(d) }) { Text("+$d") }
            }
        }
    }
}

private fun describe(m: Movement): String = when (m.kind) {
    "create" -> "Eingelagert"
    "adjust" -> {
        val name = when (m.field) {
            "packs" -> "Packungen"
            "grams" -> "Gramm"
            "portions" -> "Portionen"
            else -> m.field ?: "Menge"
        }
        val d = m.delta ?: 0
        "$name ${if (d > 0) "+$d" else "$d"}"
    }
    "move" -> "Umgebucht"
    "delete" -> "Gelöscht"
    else -> m.kind
}
