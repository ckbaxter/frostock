package de.ckbaxter.frostock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val MAX_COMPARTMENTS = 30

/** Erster Start von „Frostock Solo“: gleich den ersten Gefrierschrank mit seinen Fächern anlegen. */
@Composable
fun FirstFreezer(notify: (String) -> Unit) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    var compartments by rememberSaveable { mutableStateOf("4") }
    var busy by remember { mutableStateOf(false) }
    val count = compartments.toIntOrNull()?.takeIf { it in 1..MAX_COMPARTMENTS }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Dein erster Gefrierschrank", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Danach kannst du Artikel eintragen. Weitere Gefrierschränke und Fächer legst du in den Einstellungen an " +
                "(Zahnrad unten).",
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(40) },
            label = { Text("Name, z. B. Küche") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = compartments,
            onValueChange = { compartments = it.filter(Char::isDigit).take(2) },
            label = { Text("Anzahl der Fächer") },
            supportingText = { Text("1 bis $MAX_COMPARTMENTS") },
            isError = compartments.isNotEmpty() && count == null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            enabled = !busy && name.isNotBlank() && count != null,
            onClick = {
                val wanted = count ?: return@Button
                busy = true
                scope.launch {
                    try {
                        c.store.createFreezer(name.trim(), wanted)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        notify(e.userMessage())
                    } finally {
                        busy = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Gefrierschrank anlegen") }
    }
}
