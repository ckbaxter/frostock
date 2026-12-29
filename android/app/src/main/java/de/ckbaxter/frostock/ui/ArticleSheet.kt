package de.ckbaxter.frostock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.ckbaxter.frostock.data.Article
import de.ckbaxter.frostock.data.Movement
import de.ckbaxter.frostock.data.State
import de.ckbaxter.frostock.domain.germanDate
import de.ckbaxter.frostock.domain.germanDateTime
import de.ckbaxter.frostock.domain.openHint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/**
 * Detailblatt eines Artikels: Kategorien als farbige Pillen, Status mit Symbol und Farbe,
 * Notiz (falls vorhanden), Schalter „Angebrochen“, Packungen und Portionen mit −1/+1, Gewicht von Hand,
 * umbuchen, Verlauf, bearbeiten, löschen.
 */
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

    var moving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<Movement>>(emptyList()) }
    // Gewichtsfeld folgt dem Server-Stand, solange nicht getippt wird (Schlüssel: Version)
    var gramsText by remember(a.id, a.version) { mutableStateOf(a.grams?.toString() ?: "") }
    val focus = LocalFocusManager.current

    LaunchedEffect(a.id, a.version) {
        runCatching { history = c.store.history(a.id) }
    }

    fun act(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e // Blatt geschlossen, kein Fehler
            } catch (e: Exception) {
                notify(e.userMessage())
            }
        }
    }

    val compartment = state.compartments.firstOrNull { it.id == a.compartmentId }
    val freezer = compartment?.let { cmp -> state.freezers.firstOrNull { it.id == cmp.freezerId } }
    // Hauptkategorien vor Unterkategorien, jeweils in der gewohnten Reihenfolge
    val categories = a.categoryIds
        .mapNotNull { id -> state.categories.firstOrNull { it.id == id && it.deletedAt == null } }
        .sortedWith(compareBy({ it.parentId != null }, { it.sortOrder }, { it.name }))

    // Unterhalb der Statusleiste bleiben: Sonst wächst ein fast bildschirmhohes Blatt beim Hochziehen um deren Höhe,
    // Compose hält die Bewegung dann für nie beendet, und das Blatt schluckt jedes Antippen.
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.statusBarsPadding()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(a.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            if (categories.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    categories.forEach { CategoryPill(it.name, it.color) }
                }
            }
            Text(
                listOfNotNull(freezer?.name, compartment?.let { "Fach ${it.number}" + (it.label?.let { l -> " · $l" } ?: "") })
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Eingefroren ${germanDate(a.frozenOn)} · Haltbar bis ${germanDate(a.bestBefore)}",
                style = MaterialTheme.typography.bodyMedium,
            )
            StatusLine(a)
            a.note?.trim()?.takeIf { it.isNotEmpty() }?.let { note ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Notiz", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        note,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            // Ein Server bis Version 1.5 kennt die Markierung nicht, dann fehlt der Schalter
            a.opened?.let { opened ->
                OpenedSwitch(opened, a.packs) { value -> act { c.store.setOpened(a, value) } }
            }

            Stepper(
                label = "Packungen",
                value = a.packs,
                version = a.version,
                onDelta = { d ->
                    act {
                        // Auch beim sofortigen Schließen des Blatts zu Ende führen, sonst fehlt die Frage
                        withContext(NonCancellable) {
                            c.store.adjust(a, "packs", d)
                            if (d > 0 || a.packs > 0) c.shopping.packsChanged(a.name, d)
                        }
                    }
                },
                onSet = { v ->
                    act {
                        withContext(NonCancellable) {
                            c.store.setAmount(a, "packs", v)
                            c.shopping.packsChanged(a.name, v - a.packs)
                        }
                    }
                },
                onInvalid = { notify("Packungen als Zahl von 0 bis 9999 eingeben.") },
            )
            // Portionen immer zeigen, damit sie sich auch bei bestehenden Artikeln ergänzen lassen
            Stepper(
                label = "Portionen",
                value = a.portions ?: 0,
                version = a.version,
                onDelta = { d -> act { c.store.adjust(a, "portions", d) } },
                onSet = { v -> act { c.store.setAmount(a, "portions", v) } },
                onInvalid = { notify("Portionen als Zahl von 0 bis 9999 eingeben.") },
            )

            fun applyGrams() {
                val value = gramsText.takeIf { it.isNotBlank() }?.toIntOrNull()
                if (gramsText.isNotBlank() && (value == null || value > 100000)) {
                    notify("Gramm als Zahl von 0 bis 100000 eingeben.")
                    return
                }
                focus.clearFocus()
                if (value != a.grams) act { c.store.setGrams(a, value) }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Gramm", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                OutlinedTextField(
                    value = gramsText,
                    onValueChange = { gramsText = it.filter(Char::isDigit).take(6) },
                    placeholder = { Text("–") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { applyGrams() }),
                    modifier = Modifier.width(120.dp),
                )
                Button(
                    onClick = { applyGrams() },
                    enabled = gramsText != (a.grams?.toString() ?: ""),
                ) { Text("Übernehmen") }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { moving = !moving }) { Text("Umbuchen") }
                OutlinedButton(onClick = onEdit) { Text("Bearbeiten") }
                OutlinedButton(onClick = { confirmDelete = true }, enabled = !deleting) {
                    Text(if (deleting) "Löscht …" else "Löschen")
                }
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
                    "${germanDateTime(m.at)} · ${describe(m)}",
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
                deleting = true
                act {
                    try {
                        withContext(NonCancellable) {
                            c.store.deleteArticle(a)
                            c.shopping.deleted(a.name)
                        }
                    } finally {
                        deleting = false
                    }
                    onDismiss()
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** Schalter „Angebrochen“, die ganze Zeile ist antippbar. Ohne Packung ist er gesperrt. */
@Composable
private fun OpenedSwitch(opened: Boolean, packs: Int, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (opened) colors.primaryContainer else colors.surfaceVariant)
            .toggleable(value = opened, enabled = packs > 0, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val text = if (opened) colors.onPrimaryContainer else colors.onSurfaceVariant
        Icon(OpenPackIcon, contentDescription = null, tint = text, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text("Angebrochen", color = text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(openHint(packs, opened), color = text, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = opened, onCheckedChange = null, enabled = packs > 0)
    }
}

/**
 * Menge mit −1/+1 und direkt eingebbarer Zahl. Die Eingabe wird mit „Fertig“ auf der Tastatur
 * oder beim Verlassen des Feldes übernommen.
 */
@Composable
private fun Stepper(
    label: String,
    value: Int,
    version: Int,
    onDelta: (Int) -> Unit,
    onSet: (Int) -> Unit,
    onInvalid: () -> Unit,
) {
    val focus = LocalFocusManager.current
    // Folgt dem Server-Stand (neue Version), solange nicht getippt wird
    var text by remember(value, version) { mutableStateOf(value.toString()) }
    var focused by remember { mutableStateOf(false) }

    fun commit() {
        val v = text.trim().ifEmpty { "0" }.toIntOrNull()
        when {
            v == null || v > 9999 -> { onInvalid(); text = value.toString() }
            v != value -> onSet(v)
        }
    }

    // Wurde gerade eine Zahl getippt, gilt diese (ein zusätzlicher Schritt gäbe einen Versionskonflikt).
    fun step(delta: Int) {
        val typed = focused && text != value.toString()
        focus.clearFocus()
        if (!typed) onDelta(delta)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, modifier = Modifier.padding(end = 8.dp), style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { step(-1) }, enabled = value > 0) { Text("−1") }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.filter(Char::isDigit).take(4) },
                singleLine = true,
                textStyle = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                ),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier
                    .width(84.dp)
                    .onFocusChanged { state ->
                        if (focused && !state.isFocused) commit()
                        focused = state.isFocused
                    },
            )
            Button(onClick = { step(1) }) { Text("+1") }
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
    "open" -> "Angebrochen"
    "close" -> "Nicht mehr angebrochen"
    "delete" -> "Gelöscht"
    else -> m.kind
}
