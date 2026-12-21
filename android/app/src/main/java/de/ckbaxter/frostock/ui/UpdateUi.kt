package de.ckbaxter.frostock.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import de.ckbaxter.frostock.data.UpdateState
import de.ckbaxter.frostock.domain.UPDATE_REPO
import de.ckbaxter.frostock.domain.UpdateInfo
import de.ckbaxter.frostock.domain.syncedLabel

/**
 * Dialoge rund um das App-Update: Hinweis beim Start, fehlende Erlaubnis, Fortschritt, Fehler.
 * Öffnet außerdem die Bestätigung von Android, wenn der PackageInstaller sie verlangt.
 */
@Composable
fun UpdateHost() {
    val u = LocalContainer.current.updater
    val state by u.state.collectAsState()
    val prompt by u.prompt.collectAsState()
    val context = LocalContext.current
    var progressHidden by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { u.checkOnStart() }

    // Zurück aus den Einstellungen („Unbekannte Apps installieren“): weitermachen, wenn erlaubt.
    LifecycleResumeEffect(state) {
        if (state is UpdateState.NeedsPermission) u.resumeAfterPermission()
        onPauseOrDispose {}
    }

    LaunchedEffect(state) {
        val s = state
        if (s is UpdateState.AwaitingConfirmation) {
            u.confirmationOpened()
            runCatching { context.startActivity(s.intent) }
        }
        if (s !is UpdateState.Downloading && s !is UpdateState.Installing) progressHidden = false
    }

    prompt?.let { info ->
        AlertDialog(
            onDismissRequest = { u.snooze() },
            title = { Text("Neue Version ${info.version}") },
            text = { UpdateNotes(info, intro = "Installiert ist ${u.installedVersion}.") },
            confirmButton = { TextButton(onClick = { u.install(info) }) { Text("Installieren") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { u.skip(info) }) { Text("Überspringen") }
                    TextButton(onClick = { u.snooze() }) { Text("Später") }
                }
            },
        )
    }

    when (val s = state) {
        is UpdateState.NeedsPermission -> AlertDialog(
            onDismissRequest = { u.dismissError() },
            title = { Text("Erlaubnis nötig") },
            text = {
                Text(
                    "Damit Frostock sich selbst aktualisieren kann, muss in den Einstellungen " +
                        "„Unbekannte Apps installieren“ für Frostock erlaubt sein. Das ist nur einmal nötig.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
                        )
                    }
                }) { Text("Einstellungen öffnen") }
            },
            dismissButton = { TextButton(onClick = { u.dismissError() }) { Text("Abbrechen") } },
        )
        is UpdateState.Downloading, is UpdateState.Installing -> if (!progressHidden) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Update auf ${if (s is UpdateState.Downloading) s.info.version else (s as UpdateState.Installing).info.version}") },
                text = { UpdateProgress(s) },
                confirmButton = { TextButton(onClick = { progressHidden = true }) { Text("Ausblenden") } },
            )
        }
        is UpdateState.InstallFailed -> AlertDialog(
            onDismissRequest = { u.dismissError() },
            title = { Text("Update nicht installiert") },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = { u.dismissError(); u.install(s.info) }) { Text("Erneut versuchen") } },
            dismissButton = { TextButton(onClick = { u.dismissError() }) { Text("Schließen") } },
        )
        else -> Unit
    }
}

@Composable
private fun UpdateNotes(info: UpdateInfo, intro: String) {
    Column(
        modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(intro, style = MaterialTheme.typography.bodyMedium)
        if (info.notes.isNotBlank()) Text(info.notes, style = MaterialTheme.typography.bodySmall)
        if (info.apkSize > 0) {
            Text(
                "Download: %.1f MB".format(info.apkSize / 1_000_000.0).replace('.', ','),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun UpdateProgress(s: UpdateState) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (s) {
            is UpdateState.Downloading -> {
                val p = s.progress
                if (p != null) {
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    Text("Wird geladen … ${(p * 100).toInt()} %", style = MaterialTheme.typography.bodySmall)
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Wird geladen …", style = MaterialTheme.typography.bodySmall)
                }
            }
            else -> {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    "Wird installiert. Die App schließt sich danach und muss neu geöffnet werden.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** Abschnitt „Updates“ unter Mehr: Status, Prüfen von Hand, Installieren, automatische Prüfung. */
@Composable
fun UpdateSection() {
    val c = LocalContainer.current
    val u = c.updater
    val state by u.state.collectAsState()
    var auto by remember { mutableStateOf(c.prefs.autoUpdateCheck) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val status: String = when (val s = state) {
            is UpdateState.Idle -> c.prefs.lastUpdateCheck.takeIf { it > 0 }
                ?.let { "Zuletzt geprüft: " + syncedLabel(it, System.currentTimeMillis()) }
                ?: "Noch nicht geprüft."
            is UpdateState.Checking -> "Suche nach Updates …"
            is UpdateState.UpToDate -> "Die App ist aktuell (${s.version})."
            is UpdateState.CheckFailed -> "Prüfung fehlgeschlagen: ${s.message}"
            is UpdateState.Available -> "Neue Version ${s.info.version} verfügbar."
            is UpdateState.Downloading -> "Update ${s.info.version} wird geladen …"
            is UpdateState.NeedsPermission -> "Erlaubnis zum Installieren fehlt."
            is UpdateState.AwaitingConfirmation, is UpdateState.Installing -> "Update wird installiert …"
            is UpdateState.InstallFailed -> "Update nicht installiert: ${s.message}"
        }
        val isError = state is UpdateState.CheckFailed || state is UpdateState.InstallFailed
        Text(
            status,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        (state as? UpdateState.Downloading)?.let { UpdateProgress(it) }
        (state as? UpdateState.Available)?.info?.notes?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val available = state as? UpdateState.Available
            if (available != null) {
                Button(onClick = { u.install(available.info) }) { Text("Installieren") }
            }
            OutlinedButton(enabled = !u.busy, onClick = { u.checkNow() }) {
                Text(if (state is UpdateState.Checking) "Suche …" else "Nach Updates suchen")
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Einmal am Tag beim Start nach Updates suchen", modifier = Modifier.weight(1f))
            Switch(
                checked = auto,
                onCheckedChange = {
                    auto = it
                    c.prefs.autoUpdateCheck = it
                },
            )
        }
        Text(
            "Updates kommen aus den GitHub-Releases von $UPDATE_REPO und werden vor der Installation " +
                "per Prüfsumme und Signatur geprüft. Beim ersten Update fragt Android, ob Frostock Apps installieren darf.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
