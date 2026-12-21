package de.ckbaxter.frostock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import de.ckbaxter.frostock.data.Compartment
import de.ckbaxter.frostock.data.Freezer
import de.ckbaxter.frostock.data.State
import kotlinx.coroutines.launch

/** Mehr: Ansicht, Warnfrist, Gefrierschränke und Fächer, Gerät (Verbindung, Aktualisieren, Abmelden), Version, Updates. */
@Composable
fun MehrScreen(state: State, notify: (String) -> Unit, onLogout: () -> Unit) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    var dense by remember { mutableStateOf(c.prefs.density == "dicht") }
    var soonText by remember(state.soonDays) { mutableStateOf(state.soonDays.toString()) }
    /** Rückmeldung direkt am Feld: Die Tastatur verdeckt sonst die Meldung unten. */
    val soonSaved = soonText == state.soonDays.toString()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var newFreezer by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<Freezer?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deletingFreezer by remember { mutableStateOf<Freezer?>(null) }
    var deletingCompartment by remember { mutableStateOf<Compartment?>(null) }
    var confirmLogout by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val appVersion = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull() ?: "unbekannt"
    }
    /** null = wird noch abgefragt. */
    var serverVersion by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        serverVersion = try {
            c.store.serverVersion().ifBlank { "unbekannt" }
        } catch (e: Exception) {
            "nicht erreichbar"
        }
    }

    fun act(done: String? = null, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
                done?.let(notify)
            } catch (e: Exception) {
                notify(e.userMessage())
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionTitle("Ansicht")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Darstellung", modifier = Modifier.weight(1f))
            listOf("system" to "Automatisch", "hell" to "Hell", "dunkel" to "Dunkel").forEach { (key, label) ->
                FilterChip(
                    selected = c.prefs.theme == key,
                    onClick = { c.prefs.theme = key },
                    label = { Text(label) },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Dichte Ansicht (mehr Artikel pro Bildschirm)", modifier = Modifier.weight(1f))
            Switch(
                checked = dense,
                onCheckedChange = {
                    dense = it
                    c.prefs.density = if (it) "dicht" else "grosszuegig"
                },
            )
        }

        SectionTitle("Warnung")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = soonText,
                onValueChange = { soonText = it.filter(Char::isDigit).take(3) },
                label = { Text("„Bald fällig“ ab Tagen vor Ablauf") },
                singleLine = true,
                isError = soonText.isNotEmpty() && soonText.toIntOrNull() !in 1..365,
                supportingText = {
                    when {
                        soonSaved -> Text("Gespeichert ✓", color = MaterialTheme.colorScheme.primary)
                        else -> Text("1 bis 365 Tage")
                    }
                },
                modifier = Modifier.weight(1f),
            )
            Button(
                enabled = soonText.toIntOrNull() in 1..365 && !soonSaved,
                onClick = {
                    val days = soonText.toInt()
                    focusManager.clearFocus()
                    keyboard?.hide()
                    act("Gespeichert: „Bald fällig“ ab $days Tagen vor Ablauf.") { c.store.setSoonDays(days) }
                },
            ) { Text(if (soonSaved) "Gespeichert" else "Speichern") }
        }

        SectionTitle("Gefrierschränke")
        val freezers = c.prefs.orderFreezers(state.freezers) { it.id }
        freezers.forEachIndexed { index, f ->
            val compartments = state.compartments.filter { it.freezerId == f.id }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(f.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        fun move(delta: Int) {
                            val ids = freezers.map { it.id }.toMutableList()
                            val target = index + delta
                            if (target !in ids.indices) return
                            ids[index] = ids[target].also { ids[target] = ids[index] }
                            c.prefs.freezerOrder = ids
                        }
                        IconButton(enabled = index > 0, onClick = { move(-1) }) {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "${f.name} nach oben")
                        }
                        IconButton(enabled = index < freezers.size - 1, onClick = { move(1) }) {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "${f.name} nach unten")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { renaming = f; renameText = f.name }) { Text("Umbenennen") }
                        OutlinedButton(onClick = { deletingFreezer = f }) { Text("Löschen") }
                    }
                    compartments.forEach { comp ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Fach ${comp.number}" + (comp.label?.let { " · $it" } ?: ""), modifier = Modifier.weight(1f))
                            OutlinedButton(onClick = { deletingCompartment = comp }) { Text("Entfernen") }
                        }
                    }
                    OutlinedButton(onClick = {
                        val next = (compartments.maxOfOrNull { it.number } ?: 0) + 1
                        act { c.store.createCompartment(f.id, next, null) }
                    }) { Text("Fach hinzufügen") }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = newFreezer,
                onValueChange = { newFreezer = it.take(40) },
                label = { Text("Neuer Gefrierschrank") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                enabled = newFreezer.isNotBlank(),
                onClick = {
                    val name = newFreezer.trim()
                    newFreezer = ""
                    act { c.store.createFreezer(name) }
                },
            ) { Text("Anlegen") }
        }

        SectionTitle("Gerät")
        Text(
            "Dieses Gerät ist mit dem Server gekoppelt" + (c.prefs.serverUrl?.let { " ($it)" } ?: "") + ".",
            style = MaterialTheme.typography.bodySmall,
        )
        val (syncStatus, now) = rememberSyncStatus()
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(syncStatus.successText(now), style = MaterialTheme.typography.bodyMedium)
            syncStatus.lastError?.let {
                Text(
                    "Letzter Versuch fehlgeschlagen: ${it.userMessage()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                "Die App aktualisiert sich beim Öffnen sofort, danach bei jeder Änderung auf dem Server " +
                    "und spätestens jede Minute. Im Hintergrund wird nicht aktualisiert.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        var syncing by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = !syncing,
                onClick = {
                    scope.launch {
                        syncing = true
                        try {
                            c.store.sync()
                            notify("Aktualisiert ✓")
                        } catch (e: Exception) {
                            notify("Aktualisieren fehlgeschlagen: ${e.userMessage()}")
                        } finally {
                            syncing = false
                        }
                    }
                },
            ) { Text(if (syncing) "Aktualisiere …" else "Jetzt aktualisieren") }
            OutlinedButton(onClick = { confirmLogout = true }) { Text("Abmelden") }
        }

        SectionTitle("Version")
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            VersionRow("App", appVersion)
            VersionRow("Server", serverVersion ?: "wird abgefragt …")
        }

        SectionTitle("Updates")
        UpdateSection()
    }

    renaming?.let { f ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Umbenennen") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it.take(40) },
                    singleLine = true,
                    label = { Text("Name") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = renameText.trim()
                    renaming = null
                    if (name.isNotEmpty()) act { c.store.renameFreezer(f, name) }
                }) { Text("Speichern") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Abbrechen") } },
        )
    }

    deletingFreezer?.let { f ->
        ConfirmDialog(
            title = "Gefrierschrank löschen?",
            text = "„${f.name}“ wird entfernt. Das geht nur, wenn keine Artikel mehr darin liegen.",
            confirmLabel = "Löschen",
            onConfirm = { deletingFreezer = null; act { c.store.deleteFreezer(f) } },
            onDismiss = { deletingFreezer = null },
        )
    }

    deletingCompartment?.let { comp ->
        ConfirmDialog(
            title = "Fach entfernen?",
            text = "Fach ${comp.number} wird entfernt. Das geht nur, wenn es leer ist.",
            confirmLabel = "Entfernen",
            onConfirm = { deletingCompartment = null; act { c.store.deleteCompartment(comp) } },
            onDismiss = { deletingCompartment = null },
        )
    }

    if (confirmLogout) {
        ConfirmDialog(
            title = "Abmelden?",
            text = "Dieses Gerät muss danach mit einem neuen Kopplungscode wieder verbunden werden.",
            confirmLabel = "Abmelden",
            onConfirm = { confirmLogout = false; onLogout() },
            onDismiss = { confirmLogout = false },
        )
    }
}

@Composable
private fun VersionRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
