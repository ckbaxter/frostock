package de.ckbaxter.frostock.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Fragt nach dem Entnehmen oder Löschen, auf welche Einkaufsliste der Artikel soll. */
@Composable
fun ShoppingHost() {
    val context = LocalContext.current
    val shopping = LocalContainer.current.shopping
    val question by shopping.question.collectAsState()
    val message by shopping.message.collectAsState()

    LaunchedEffect(message) {
        message?.let {
            // Toast statt Meldung am unteren Rand: Die läge hinter dem offenen Detailblatt
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            shopping.messageShown()
        }
    }

    question?.let { q ->
        AlertDialog(
            onDismissRequest = { shopping.answer(null) },
            title = { Text("Auf die Einkaufsliste?") },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("Auf welche Liste soll „${q.article}“?")
                    q.lists.forEach { list ->
                        val choose = { shopping.answer(list) }
                        if (list.id == q.last) {
                            Button(choose, Modifier.fillMaxWidth()) { Text(list.name) }
                        } else {
                            OutlinedButton(choose, Modifier.fillMaxWidth()) { Text(list.name) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { shopping.answer(null) }) { Text("Auf keine") } },
        )
    }
}
