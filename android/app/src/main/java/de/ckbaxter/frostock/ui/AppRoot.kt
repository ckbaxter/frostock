package de.ckbaxter.frostock.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import de.ckbaxter.frostock.Variant
import de.ckbaxter.frostock.data.UpdateState

/** Die Leiste unten zeigt nur Symbole, [label] ist der Name für Vorlesehilfen (TalkBack). */
private enum class Tab(val label: String, val icon: ImageVector) {
    BESTAND("Bestand", Icons.Filled.Home),
    KATEGORIEN("Kategorien", Icons.Filled.List),
    MEHR("Einstellungen", Icons.Filled.Settings),
}

/** Wurzel der Oberfläche: Kopplung oder Hauptansicht. Ohne Server gibt es nichts zu koppeln. */
@Composable
fun AppRoot() {
    val c = LocalContainer.current
    var paired by remember { mutableStateOf(Variant.SOLO || (c.prefs.token != null && c.prefs.serverUrl != null)) }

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
    // Toast statt Snackbar: Eine Snackbar läge hinter offenen Detailblättern und Dialogen und bliebe dort unbemerkt.
    val notify: (String) -> Unit = { msg -> Toast.makeText(appContext, msg, Toast.LENGTH_LONG).show() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val updateState by c.updater.state.collectAsState()
    val updateReady = updateState is UpdateState.Available

    UpdateHost()
    ShoppingHost()

    Scaffold(
        bottomBar = {
            // Ohne Beschriftung reichen 56 statt 80 dp. Der Platz für die Systemleiste kommt dazu.
            val systemBar = NavigationBarDefaults.windowInsets.asPaddingValues().calculateBottomPadding()
            NavigationBar(modifier = Modifier.height(56.dp + systemBar)) {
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
                    )
                }
            }
        },
    ) { pad ->
        Box(modifier = Modifier.padding(pad)) {
            when (Tab.entries[tab]) {
                Tab.BESTAND -> BestandScreen(state, notify)
                Tab.KATEGORIEN -> KategorienScreen(state, notify)
                Tab.MEHR -> MehrScreen(state, notify, onLogout = {
                    c.logout(onServerFailed = {
                        Toast.makeText(
                            appContext,
                            "Der Server hat die Abmeldung nicht bestätigt. Bitte das Gerät in der Web-App unter Einstellungen, Geräte abmelden.",
                            Toast.LENGTH_LONG,
                        ).show()
                    })
                    paired = false
                })
            }
        }
    }
}
