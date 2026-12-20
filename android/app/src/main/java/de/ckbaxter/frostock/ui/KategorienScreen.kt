package de.ckbaxter.frostock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.ckbaxter.frostock.data.Category
import de.ckbaxter.frostock.data.State
import kotlinx.coroutines.launch

private val Palette = listOf("#B91C1C", "#F9A95A", "#3D8B40", "#008080", "#0E4F8B", "#7C3AED", "#A16207", "#6B7280")

/** Kategorien: Hauptkategorien mit ihren Unterkategorien. Jede Kategorie hat eine eigene Farbe. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KategorienScreen(state: State, notify: (String) -> Unit) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    // Dialog-Zustand: bestehende Kategorie (ändern) oder neue mit optionalem Elternteil.
    var editing by remember { mutableStateOf<Category?>(null) }
    var creating by remember { mutableStateOf(false) }
    var newParent by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp, 8.dp, 12.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    "Jede Kategorie hat eine eigene Farbe. Unterkategorien gehören zu einer Hauptkategorie.",
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                )
            }
            val mains = state.categories.filter { it.parentId == null }
            items(mains, key = { it.id }) { main ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(18.dp).background(colorOf(main.color), RoundedCornerShape(4.dp)))
                            Text(main.name, modifier = Modifier.weight(1f), style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                            OutlinedButton(onClick = { editing = main }) { Text("Ändern") }
                            OutlinedButton(onClick = { newParent = main.id; creating = true }) { Text("+ Unter") }
                        }
                        state.categories.filter { it.parentId == main.id }.forEach { sub ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 26.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(Modifier.size(14.dp).background(colorOf(sub.color), RoundedCornerShape(4.dp)))
                                Text(sub.name, modifier = Modifier.weight(1f))
                                OutlinedButton(onClick = { editing = sub }) { Text("Ändern") }
                            }
                        }
                    }
                }
            }
            if (mains.isEmpty()) {
                item { Text("Noch keine Kategorien. Lege die erste mit „+ Kategorie“ an.") }
            }
        }

        ExtendedFloatingActionButton(
            onClick = { newParent = null; creating = true },
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text("Kategorie") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }

    if (creating) {
        CategoryEditDialog(
            state = state,
            existing = null,
            parentId = newParent,
            onDismiss = { creating = false },
            onSave = { name, color ->
                creating = false
                scope.launch {
                    try { c.store.createCategory(name, color, newParent) } catch (e: Exception) { notify(e.userMessage()) }
                }
            },
            onDelete = null,
        )
    }

    editing?.let { cat ->
        CategoryEditDialog(
            state = state,
            existing = cat,
            parentId = cat.parentId,
            onDismiss = { editing = null },
            onSave = { name, color ->
                editing = null
                scope.launch {
                    try { c.store.updateCategory(cat, name, color) } catch (e: Exception) { notify(e.userMessage()) }
                }
            },
            onDelete = {
                editing = null
                scope.launch {
                    try { c.store.deleteCategory(cat) } catch (e: Exception) { notify(e.userMessage()) }
                }
            },
        )
    }
}

@Composable
private fun CategoryEditDialog(
    state: State,
    existing: Category?,
    parentId: String?,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var color by remember { mutableStateOf(existing?.color ?: Palette.first()) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val parentName = parentId?.let { id -> state.categories.firstOrNull { it.id == id }?.name }
    val title = when {
        existing == null && parentName != null -> "Unterkategorie zu $parentName"
        existing == null -> "Neue Kategorie"
        else -> "Kategorie bearbeiten"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Farbe", style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Palette.forEach { hex ->
                        Box(
                            Modifier
                                .size(32.dp)
                                .background(colorOf(hex), RoundedCornerShape(8.dp))
                                .clickable { color = hex }
                        ) {
                            if (hex == color) Text("✓", color = Color.White, modifier = Modifier.padding(6.dp))
                        }
                    }
                }
                error?.let { Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.error) }
                if (onDelete != null) {
                    Spacer(Modifier.size(4.dp))
                    OutlinedButton(onClick = { confirmDelete = true }) { Text("Löschen") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                error = when {
                    name.isBlank() -> "Bitte einen Namen eingeben."
                    else -> null
                }
                if (error == null) onSave(name.trim(), color)
            }) { Text("Speichern") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )

    if (confirmDelete && onDelete != null) {
        ConfirmDialog(
            title = "Kategorie löschen?",
            text = "Artikel verlieren nur ihre Zuordnung. Kategorien mit Unterkategorien lassen sich nicht löschen.",
            confirmLabel = "Löschen",
            onConfirm = { confirmDelete = false; onDelete() },
            onDismiss = { confirmDelete = false },
        )
    }
}
