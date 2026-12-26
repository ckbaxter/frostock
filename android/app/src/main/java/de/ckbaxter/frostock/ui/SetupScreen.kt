package de.ckbaxter.frostock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.ckbaxter.frostock.data.PairResponse
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Erstmalige Kopplung: Server-Adresse, Kopplungscode vom Server und Gerätename. */
@Composable
fun SetupScreen(onPaired: () -> Unit) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(c.prefs.serverUrl ?: "https://") }
    var code by remember { mutableStateOf("") }
    var device by remember { mutableStateOf(c.prefs.deviceName) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Frostock einrichten", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Den Kopplungscode zeigt ein schon gekoppeltes Gerät unter Einstellungen, „Weiteres Gerät koppeln“. " +
                    "Beim ersten Gerät steht er im Log des Servers, oder du erzeugst ihn dort mit „make new-code“. " +
                    "Er ist 5 Minuten gültig.",
                style = MaterialTheme.typography.bodyMedium,
            )

            OutlinedTextField(
                value = server,
                onValueChange = { server = it.trim() },
                label = { Text("Server-Adresse") },
                supportingText = { Text("Mit https:// am Anfang") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter(Char::isDigit).take(6) },
                label = { Text("Kopplungscode (6 Ziffern)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = device,
                onValueChange = { device = it.take(40) },
                label = { Text("Gerätename") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            Button(
                enabled = !busy && server.startsWith("https://") && server.length > "https://".length && code.length == 6,
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            c.prefs.serverUrl = server.trimEnd('/')
                            c.prefs.deviceName = device.ifBlank { "Android" }
                            val body = buildJsonObject {
                                put("code", code)
                                put("name", c.prefs.deviceName)
                            }
                            val text = c.api.post("/devices/pair", body, authorized = false)
                            val pair = c.api.json.decodeFromString(PairResponse.serializer(), text)
                            c.prefs.token = pair.token
                            onPaired()
                        } catch (e: Exception) {
                            error = e.userMessage()
                        } finally {
                            busy = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (busy) CircularProgressIndicator(modifier = Modifier.padding(2.dp)) else Text("Koppeln")
            }
        }
    }
}
