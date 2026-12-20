package de.ckbaxter.frostock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import de.ckbaxter.frostock.data.ShoppingItem
import de.ckbaxter.frostock.data.State
import kotlinx.coroutines.launch

/** Einkaufsliste: abhaken, hinzufügen, löschen. Abgehakte Einträge stehen unten. */
@Composable
fun EinkaufScreen(state: State, notify: (String) -> Unit) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    var newName by remember { mutableStateOf("") }

    fun act(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                notify(e.userMessage())
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        SectionTitle("Einkauf", "${state.shopping.count { !it.done }} offen")
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it.take(80) },
                label = { Text("Neuer Eintrag") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                enabled = newName.isNotBlank(),
                onClick = {
                    val name = newName.trim()
                    newName = ""
                    act { c.store.addShopping(name) }
                },
            ) { Text("Hinzufügen") }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(state.shopping, key = { it.id }) { item: ShoppingItem ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = item.done,
                        onCheckedChange = { done -> act { c.store.setShoppingDone(item, done) } },
                    )
                    Text(
                        item.name,
                        modifier = Modifier.weight(1f),
                        textDecoration = if (item.done) TextDecoration.LineThrough else null,
                    )
                    IconButton(onClick = { act { c.store.deleteShopping(item) } }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Löschen")
                    }
                }
                HorizontalDivider()
            }
            if (state.shopping.isEmpty()) {
                item { Text("Die Einkaufsliste ist leer.", modifier = Modifier.padding(12.dp)) }
            }
        }
    }
}
