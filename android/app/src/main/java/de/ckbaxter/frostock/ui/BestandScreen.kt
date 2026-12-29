package de.ckbaxter.frostock.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.InputChip
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab as FreezerTab
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.ckbaxter.frostock.Variant
import de.ckbaxter.frostock.data.Article
import de.ckbaxter.frostock.data.Compartment
import de.ckbaxter.frostock.data.State
import de.ckbaxter.frostock.domain.Copy
import de.ckbaxter.frostock.domain.copyAgeLine
import de.ckbaxter.frostock.domain.matchesCategoryFilter
import de.ckbaxter.frostock.domain.oldestCopyIds
import java.time.LocalDate
import kotlinx.coroutines.launch

internal enum class StatusFilter(val label: String, val status: String?) {
    ALL("Alle", null),
    SOON("Bald fällig", "soon"),
    EXPIRED("Abgelaufen", "expired"),
    OPENED("Angebrochen", "opened"),
}

private const val ALL_FREEZERS = "all"

/** Filter-Symbol (drei kürzer werdende Linien), da es im Kern-Iconsatz fehlt. */
private val FilterIcon: ImageVector = materialIcon(name = "Filled.FilterList") {
    materialPath {
        moveTo(10f, 18f); horizontalLineToRelative(4f); verticalLineToRelative(-2f); horizontalLineToRelative(-4f); close()
        moveTo(3f, 6f); verticalLineToRelative(2f); horizontalLineToRelative(18f); verticalLineTo(6f); close()
        moveTo(6f, 13f); horizontalLineToRelative(12f); verticalLineToRelative(-2f); horizontalLineTo(6f); close()
    }
}

/** Ein Block der Liste: ein Fach (mit Plus) oder, in der Gesamtansicht nach Kategorie, eine Kategorie. */
private data class Group(val key: String, val title: String, val color: String?, val articles: List<Article>, val compartmentId: String?)

/** Abschnitt der Liste. In der Gesamtansicht nach Gefrierschrank je Gefrierschrank einer mit eigenem Kopf, sonst ein einziger ohne Kopf. */
private data class Section(val key: String, val title: String?, val total: Int, val position: Int, val of: Int, val groups: List<Group>)

/** Bestand: Tab „Gesamt“ (alle Gefrierschränke) und je ein Tab pro Gefrierschrank, nach Fächern gegliedert, mit Filtern und Suche. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BestandScreen(state: State, notify: (String) -> Unit) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()

    var freezerId by rememberSaveable { mutableStateOf<String?>(ALL_FREEZERS) }
    var byCategory by rememberSaveable { mutableStateOf(false) }
    var filter by remember { mutableStateOf(StatusFilter.ALL) }
    var query by remember { mutableStateOf("") }
    var catFilter by remember { mutableStateOf(setOf<String>()) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    var showCatDialog by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Article?>(null) }
    var showForm by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var formCompartmentId by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Article?>(null) }

    val dense = c.prefs.density == "dicht"
    val freezers = c.prefs.orderFreezers(state.freezers) { it.id }
    val freezer = freezers.firstOrNull { it.id == freezerId }
    val all = freezer == null

    if (Variant.SOLO && state.freezers.isEmpty()) {
        // Lässt sich die Datei nicht lesen, steht hier der Grund. Ein leerer Bestand sähe wie Datenverlust aus.
        if (state.loaded) FirstFreezer(notify) else SyncErrorBanner(Modifier.padding(top = 48.dp))
        return
    }
    if (state.freezers.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text("Noch kein Gefrierschrank angelegt. Das geht in den Einstellungen (Zahnrad unten).", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }

    val compartments: List<Compartment> = state.compartments.filter { freezer == null || it.freezerId == freezer.id }
    val compartmentIds = compartments.map { it.id }.toSet()
    val inFreezer = state.articles.filter { it.compartmentId in compartmentIds }
    val parentOf = state.categories.associate { it.id to it.parentId }
    val q = query.trim().lowercase()

    fun matches(a: Article, status: String?): Boolean {
        if (status == StatusFilter.OPENED.status) {
            if (a.opened != true) return false
        } else if (status != null && a.status != status) {
            return false
        }
        if (q.isNotEmpty() && !a.name.lowercase().contains(q) && !(a.note ?: "").lowercase().contains(q)) return false
        return matchesCategoryFilter(a.categoryIds, catFilter, parentOf)
    }

    val visible = inFreezer.filter { matches(it, filter.status) }
    // Bei der Suche: das älteste Exemplar eines Artikels, der in mehreren Fächern liegt, wird markiert und das Alter gezeigt.
    // Verglichen wird der ganze Bestand, unabhängig von Reiter und Filter.
    val searching = q.isNotEmpty()
    val oldestIds = if (searching) oldestCopyIds(state.articles.map { Copy(it.id, it.name, it.compartmentId, it.frozenOn, it.packs) }) else emptySet()
    val today = LocalDate.now()
    val count: (String?) -> Int = { s -> inFreezer.count { matches(it, s) } }

    val freezerName = state.freezers.associate { it.id to it.name }
    val freezerOrder = freezers.withIndex().associate { it.value.id to it.index }
    val compartmentById = state.compartments.associateBy { it.id }
    fun placeOf(a: Article): String {
        val comp = compartmentById[a.compartmentId] ?: return ""
        return "${freezerName[comp.freezerId] ?: "?"} · Fach ${comp.number}"
    }
    val filterActive = filter != StatusFilter.ALL || q.isNotEmpty() || catFilter.isNotEmpty()
    val activeFilters = (if (filter != StatusFilter.ALL) 1 else 0) + (if (catFilter.isNotEmpty()) 1 else 0)

    val groups: List<Group> = if (all && byCategory) {
        val placed = mutableSetOf<String>()
        val result = mutableListOf<Group>()
        state.categories.filter { it.parentId == null }.sortedWith(compareBy({ it.sortOrder }, { it.name })).forEach { m ->
            val list = visible.filter { a ->
                a.categoryIds.any { id -> id == m.id || parentOf[id] == m.id }
            }.sortedBy { it.name.lowercase() }
            list.forEach { placed += it.id }
            if (list.isNotEmpty()) result += Group(m.id, m.name, m.color, list, null)
        }
        val rest = visible.filter { it.id !in placed }.sortedBy { it.name.lowercase() }
        if (rest.isNotEmpty()) result += Group("none", "Ohne Kategorie", null, rest, null)
        result
    } else {
        compartments.sortedWith(compareBy({ freezerOrder[it.freezerId] ?: 0 }, { it.number })).mapNotNull { comp ->
            val list = visible.filter { it.compartmentId == comp.id }.sortedWith(compareBy<Article>({ it.frozenOn }, { it.name }))
            if (list.isEmpty() && filterActive) return@mapNotNull null
            Group(comp.id, "Fach ${comp.number}" + (comp.label?.let { " · $it" } ?: ""), null, list, comp.id)
        }
    }

    val sections: List<Section> = if (all && !byCategory) {
        freezers.mapIndexedNotNull { i, f ->
            val own = groups.filter { g -> compartmentById[g.compartmentId]?.freezerId == f.id }
            if (own.isEmpty()) return@mapIndexedNotNull null
            val total = visible.count { a -> compartmentById[a.compartmentId]?.freezerId == f.id }
            Section(f.id, f.name, total, i + 1, freezers.size, own)
        }
    } else {
        listOf(Section("single", null, 0, 0, 0, groups))
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // Kopfzeile: Tabs, rechts daneben Suche und Filter. Beides klappt nur bei Bedarf auf, damit die Liste Platz hat.
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScrollableTabRow(
                    selectedTabIndex = if (freezer == null) 0 else freezers.indexOf(freezer) + 1,
                    edgePadding = 12.dp,
                    modifier = Modifier.weight(1f),
                ) {
                    FreezerTab(selected = all, onClick = { freezerId = ALL_FREEZERS }, text = { Text("Gesamt") })
                    freezers.forEach { f ->
                        FreezerTab(
                            selected = f.id == freezer?.id,
                            onClick = { freezerId = f.id },
                            text = { Text(f.name) },
                        )
                    }
                }
                IconButton(onClick = {
                    if (searchOpen) { query = ""; searchOpen = false } else searchOpen = true
                }) {
                    Icon(
                        if (searchOpen) Icons.Filled.Close else Icons.Filled.Search,
                        contentDescription = if (searchOpen) "Suche schließen" else "Suchen",
                        tint = if (q.isNotEmpty()) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                }
                IconButton(onClick = { filtersOpen = !filtersOpen }, modifier = Modifier.padding(end = 4.dp)) {
                    BadgedBox(badge = { if (activeFilters > 0) Badge { Text("$activeFilters") } }) {
                        Icon(
                            FilterIcon,
                            contentDescription = if (filtersOpen) "Filter einklappen" else "Filter anzeigen",
                            tint = if (filtersOpen || activeFilters > 0) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                        )
                    }
                }
            }

            if (searchOpen) {
                val focus = remember { FocusRequester() }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Suchen") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = "Suchtext löschen") }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).focusRequester(focus),
                )
                LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
            }

            if (filtersOpen) {
                // Umbrechen statt seitlich scrollen, damit alle Filter sichtbar sind
                FlowRow(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Kennt der Server die Markierung noch nicht, hätte der Filter nie einen Treffer
                    val entries = StatusFilter.entries.filter { f -> f != StatusFilter.OPENED || state.articles.any { it.opened != null } }
                    entries.forEach { f ->
                        FilterChip(
                            selected = filter == f,
                            onClick = { filter = f },
                            label = { Text("${f.label} ${count(f.status)}") },
                        )
                    }
                    AssistChip(
                        onClick = { showCatDialog = true },
                        label = { Text(if (catFilter.isEmpty()) "Kategorie" else "Kategorie (${catFilter.size})") },
                    )
                }
                if (all) {
                    FlowRow(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(selected = !byCategory, onClick = { byCategory = false }, label = { Text("Nach Gefrierschrank") })
                        FilterChip(selected = byCategory, onClick = { byCategory = true }, label = { Text("Nach Kategorie") })
                    }
                }
            } else if (activeFilters > 0) {
                // Eingeklappt: aktive Filter bleiben sichtbar und lassen sich mit ✕ einzeln aufheben
                FlowRow(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (filter != StatusFilter.ALL) {
                        InputChip(
                            selected = true,
                            onClick = { filter = StatusFilter.ALL },
                            label = { Text("${filter.label} ${count(filter.status)}") },
                            trailingIcon = { Icon(Icons.Filled.Close, contentDescription = "Filter aufheben", modifier = Modifier.size(18.dp)) },
                        )
                    }
                    if (catFilter.isNotEmpty()) {
                        InputChip(
                            selected = true,
                            onClick = { catFilter = emptySet() },
                            label = { Text(if (catFilter.size == 1) "1 Kategorie" else "${catFilter.size} Kategorien") },
                            trailingIcon = { Icon(Icons.Filled.Close, contentDescription = "Kategorie-Filter aufheben", modifier = Modifier.size(18.dp)) },
                        )
                    }
                }
            }

            SyncErrorBanner()

            Refreshable(
                isRefreshing = refreshing,
                onRefresh = {
                    scope.launch {
                        refreshing = true
                        try {
                            c.store.sync()
                            notify("Aktualisiert ✓")
                        } catch (e: Exception) {
                            notify("Aktualisieren fehlgeschlagen: ${e.userMessage()}")
                        } finally {
                            refreshing = false
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp, 8.dp, 12.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                sections.forEachIndexed { si, sec ->
                    if (sec.title != null) {
                        if (si > 0) item(key = "gap-${sec.key}") { Spacer(Modifier.height(10.dp)) }
                        stickyHeader(key = "fz-${sec.key}") { FreezerHeader(sec) }
                    }
                    items(sec.groups, key = { it.key }) { g ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                g.color?.let { Box(Modifier.padding(start = 6.dp, end = 8.dp).dot(colorOf(it))) }
                                Text(
                                    g.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = if (g.color == null) 6.dp else 0.dp),
                                )
                                Text(
                                    "${g.articles.size}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .padding(start = 8.dp)
                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f), RoundedCornerShape(50))
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                                Spacer(Modifier.weight(1f))
                                g.compartmentId?.let { compId ->
                                    IconButton(onClick = { formCompartmentId = compId; showForm = true }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Filled.Add, contentDescription = "Artikel in ${g.title} hinzufügen")
                                    }
                                }
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                // Die markierte Pille ist durch die Eckmarke höher, unten ausgerichtet bleibt die Zeile ruhig.
                                itemVerticalAlignment = if (g.articles.any { it.id in oldestIds || (searching && it.opened == true) }) Alignment.Bottom else Alignment.Top,
                            ) {
                                g.articles.forEach { a ->
                                    ArticlePill(
                                        a,
                                        dense = dense,
                                        onClick = { selected = a },
                                        place = if (all && byCategory) placeOf(a) else null,
                                        oldest = a.id in oldestIds,
                                        highlightOpen = searching,
                                        ageLine = if (searching) copyAgeLine(a.frozenOn, today).ifEmpty { null } else null,
                                    )
                                }
                            }
                            if (g.articles.isEmpty()) {
                                Text(
                                    "Leer",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
                item(key = "sync-footer") { SyncFooter(Modifier.padding(top = 4.dp)) }
            }
            }
        }

        ExtendedFloatingActionButton(
            onClick = { formCompartmentId = null; showForm = true },
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text("Artikel") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }

    if (showCatDialog) {
        CategoryFilterDialog(
            state = state,
            selected = catFilter,
            onChange = { catFilter = it },
            onDismiss = { showCatDialog = false },
        )
    }

    // Nach der Einkaufsliste wird erst gefragt, wenn Blatt und Formular zu sind
    val editingArticle = selected != null || showForm
    LaunchedEffect(editingArticle) { c.shopping.editing(editingArticle) }

    selected?.let { a ->
        ArticleSheet(
            article = a,
            state = state,
            notify = notify,
            onDismiss = { selected = null },
            onEdit = { selected = null; showForm = true; editing = a },
        )
    }

    if (showForm) {
        ArticleForm(
            state = state,
            initial = editing,
            defaultCompartmentId = formCompartmentId ?: compartments.firstOrNull()?.id,
            onDismiss = { showForm = false; editing = null; formCompartmentId = null },
        )
    }
}

/** Herunterziehen zum Aktualisieren. Ohne Server gibt es nichts abzurufen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Refreshable(isRefreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    if (Variant.SOLO) Box(modifier) { content() } else PullToRefreshBox(isRefreshing, onRefresh, modifier) { content() }
}

/** Kopf eines Gefrierschranks in der Gesamtansicht. Bleibt beim Scrollen oben stehen, damit klar ist, in welchem Gefrierschrank man gerade ist. */
@Composable
private fun FreezerHeader(sec: Section) {
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    Box(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .semantics { heading() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "❄ ${sec.title}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = onPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${sec.total} Artikel",
                style = MaterialTheme.typography.labelLarge,
                color = onPrimary.copy(alpha = 0.85f),
            )
            if (sec.of > 1) {
                Text(
                    "${sec.position} / ${sec.of}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = onPrimary,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .background(onPrimary.copy(alpha = 0.2f), RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}
