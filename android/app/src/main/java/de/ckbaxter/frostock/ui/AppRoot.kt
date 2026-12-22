package de.ckbaxter.frostock.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import de.ckbaxter.frostock.data.UpdateState
import kotlinx.coroutines.launch

private enum class Tab(val label: String, val icon: ImageVector) {
    BESTAND("Bestand", Icons.Filled.Home),
    EINKAUF("Einkauf", Icons.Filled.ShoppingCart),
    KATEGORIEN("Kategorien", Icons.Filled.List),
    MEHR("Mehr", Icons.Filled.Settings),
}

/** Wurzel der Oberfläche: Kopplung oder Hauptansicht. */
@Composable
fun AppRoot() {
    val c = LocalContainer.current
    var paired by remember { mutableStateOf(c.prefs.token != null && c.prefs.serverUrl != null) }

    if (!paired) {
        SetupScreen(onPaired = { paired = true })
        return
    }

    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    // Aktualisieren nur im Vordergrund: Beim Zurückkehren in die App wird sofort abgerufen,
    // im Hintergrund bleibt keine Verbindung offen.
    LifecycleStartEffect(Unit) {
        c.sync.start(scope)
        onStopOrDispose { c.sync.stop() }
    }

    val state by c.store.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val notify: (String) -> Unit = { msg -> scope.launch { snackbar.showSnackbar(msg) } }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val updateState by c.updater.state.collectAsState()
    val updateReady = updateState is UpdateState.Available

    UpdateHost()

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = {
                            if (t == Tab.MEHR && updateReady) {
                                BadgedBox(badge = { Badge() }) { Icon(t.icon, contentDescription = "${t.label}, Update verfügbar") }
                            } else {
                                Icon(t.icon, contentDescription = t.label)
                            }
                        },
                        label = { Text(t.label) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        Box(modifier = Modifier.padding(pad)) {
            when (Tab.entries[tab]) {
                Tab.BESTAND -> BestandScreen(state, notify)
                Tab.EINKAUF -> EinkaufScreen(state, notify)
                Tab.KATEGORIEN -> KategorienScreen(state, notify)
                Tab.MEHR -> MehrScreen(state, notify, onLogout = {
                    c.logout(onServerFailed = {
                        Toast.makeText(
                            appContext,
                            "Der Server hat die Abmeldung nicht bestätigt. Bitte das Gerät in der Web-App unter Mehr, Geräte abmelden.",
                            Toast.LENGTH_LONG,
                        ).show()
                    })
                    paired = false
                })
            }
        }
    }
}
