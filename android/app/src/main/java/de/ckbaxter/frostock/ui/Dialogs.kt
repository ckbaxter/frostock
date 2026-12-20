package de.ckbaxter.frostock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.ckbaxter.frostock.data.Category
import de.ckbaxter.frostock.data.State
import de.ckbaxter.frostock.domain.textColorFor

/** Bestätigung vor Löschen. */
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

/** Mehrfachauswahl der Kategorien. Eine Hauptkategorie schließt ihre Unterkategorien mit ein. */
@Composable
fun CategoryFilterDialog(
    state: State,
    selected: Set<String>,
    onChange: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nach Kategorie filtern") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Mehrere Kategorien sind erlaubt. Eine Hauptkategorie schließt ihre Unterkategorien mit ein.",
                    style = MaterialTheme.typography.bodySmall,
                )
                state.categories.filter { it.parentId == null }.forEach { main ->
                    CheckRow(main.name, main.id, selected, onChange, bold = true)
                    state.categories.filter { it.parentId == main.id }.forEach { sub ->
                        Row(Modifier.padding(start = 24.dp)) {
                            CheckRow(sub.name, sub.id, selected, onChange, bold = false)
                        }
                    }
                }
                if (state.categories.isEmpty()) Text("Noch keine Kategorien.")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fertig") } },
        dismissButton = { TextButton(onClick = { onChange(emptySet()) }) { Text("Zurücksetzen") } },
    )
}

@Composable
private fun CheckRow(label: String, id: String, selected: Set<String>, onChange: (Set<String>) -> Unit, bold: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = id in selected,
            onCheckedChange = { on -> onChange(if (on) selected + id else selected - id) },
        )
        Text(label, fontWeight = if (bold) androidx.compose.ui.text.font.FontWeight.SemiBold else null)
    }
}

/** Auswahl von Kategorien in Formularen (Mehrfachwahl als Chips). */
@Composable
fun CategoryChips(categories: List<Category>, selected: List<String>, onChange: (List<String>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Kategorien", style = MaterialTheme.typography.labelLarge)
        categories.forEach { c ->
            val tint = colorOf(c.color)
            val onTint = colorOf(runCatching { textColorFor(c.color) }.getOrDefault("#FFFFFF"))
            FilterChip(
                selected = c.id in selected,
                onClick = { onChange(if (c.id in selected) selected - c.id else selected + c.id) },
                label = { Text(if (c.parentId != null) "  ${c.name}" else c.name) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = tint.copy(alpha = 0.25f),
                    selectedContainerColor = tint,
                    selectedLabelColor = onTint,
                    selectedLeadingIconColor = onTint,
                ),
            )
        }
    }
}
