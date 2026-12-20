package de.ckbaxter.frostock.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import de.ckbaxter.frostock.domain.fromPickerMillis
import de.ckbaxter.frostock.domain.germanDate
import de.ckbaxter.frostock.domain.toPickerMillis
import java.time.LocalDate

/** Datumsfeld in deutscher Schreibweise. Ein Tipp öffnet den Kalender, Tippen von Hand ist nicht nötig. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(
    label: String,
    value: LocalDate,
    onChange: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = germanDate(value),
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { Icon(Icons.Filled.DateRange, contentDescription = "Kalender öffnen") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        // Fläche über dem Feld, damit ein Tipp überall den Kalender öffnet (das Feld selbst ist nur zur Anzeige)
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable { open = true },
        )
    }

    if (open) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = toPickerMillis(value))
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { onChange(fromPickerMillis(it)) }
                    open = false
                }) { Text("Übernehmen") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Abbrechen") } },
        ) {
            DatePicker(state = pickerState)
        }
    }
}
