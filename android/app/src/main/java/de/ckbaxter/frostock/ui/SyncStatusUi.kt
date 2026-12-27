package de.ckbaxter.frostock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.ckbaxter.frostock.Variant
import de.ckbaxter.frostock.data.SyncStatus
import de.ckbaxter.frostock.domain.syncedLabel
import kotlinx.coroutines.delay

/** Aktueller Sync-Stand; die Uhr läuft alle 20 Sekunden weiter, damit „vor 3 Min.“ stimmt. */
@Composable
fun rememberSyncStatus(): Pair<SyncStatus, Long> {
    val c = LocalContainer.current
    val status by c.store.syncStatus.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(status) {
        while (true) {
            now = System.currentTimeMillis()
            delay(20_000)
        }
    }
    return status to now
}

/** „Aktualisiert: vor 2 Min.“ bzw. „Noch nicht aktualisiert“. */
fun SyncStatus.successText(now: Long): String =
    lastSuccessAt?.let { "Aktualisiert: ${syncedLabel(it, now)}" } ?: "Noch nicht aktualisiert"

/** Hinweis über der Liste, solange der letzte Abruf fehlgeschlagen ist. Sonst nichts. */
@Composable
fun SyncErrorBanner(modifier: Modifier = Modifier) {
    val (status, now) = rememberSyncStatus()
    val error = status.lastError ?: return
    val stand = status.lastSuccessAt?.takeUnless { Variant.SOLO }?.let { " · Stand: ${syncedLabel(it, now)}" } ?: ""
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            error.userMessage() + stand,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

/** Dezente Zeile am Ende einer Liste: wann zuletzt erfolgreich aktualisiert wurde. */
@Composable
fun SyncFooter(modifier: Modifier = Modifier) {
    if (Variant.SOLO) return // Ohne Server gibt es nichts abzugleichen
    val (status, now) = rememberSyncStatus()
    Text(
        status.successText(now) + " · Zum Aktualisieren nach unten ziehen",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}
