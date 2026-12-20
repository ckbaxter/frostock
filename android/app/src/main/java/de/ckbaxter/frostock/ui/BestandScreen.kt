package de.ckbaxter.frostock.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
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
import de.ckbaxter.frostock.data.Article
import de.ckbaxter.frostock.data.Compartment
import de.ckbaxter.frostock.data.State
import de.ckbaxter.frostock.domain.matchesCategoryFilter
import kotlinx.coroutines.launch

internal enum class StatusFilter(val label: String, val status: String?) {
    ALL("Alle", null),
    SOON("Bald fällig", "soon"),
    EXPIRED("Abgelaufen", "expired"),
}

/** Bestand: ein Gefrierschrank, nach Fächern gegliedert, mit Filtern und Suche. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun BestandScreen(state: State, notify: (String) -> Unit) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()

    var freezerId by rememberSaveable { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(StatusFilter.ALL) }
    var query by remember { mutableStateOf("") }
    var catFilter by remember { mutableStateOf(setOf<String>()) }
    var showCatDialog by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Article?>(null) }
    var showForm by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var formCompartmentId by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Article?>(null) }

    val dense = c.prefs.density == "dicht"
    val freezer = state.freezers.firstOrNull { it.id == freezerId } ?: state.freezers.firstOrNull()

    if (freezer == null) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text("Noch kein Gefrierschrank angelegt. Das geht unter „Mehr“.", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }

    val compartments: List<Compartment> = state.compartments.filter { it.freezerId == freezer.id }
    val compartmentIds = compartments.map { it.id }.toSet()
    val inFreezer = state.articles.filter { it.compartmentId in compartmentIds }
    val parentOf = state.categories.associate { it.id to it.parentId }
    val q = query.trim().lowercase()

    fun matches(a: Article, status: String?): Boolean {
        if (status != null && a.status != status) return false
        if (q.isNotEmpty() && !a.name.lowercase().contains(q) && !(a.note ?: "").lowercase().contains(q)) return false
        return matchesCategoryFilter(a.categoryIds, catFilter, parentOf)
    }

    val visible = inFreezer.filter { matches(it, filter.status) }
    val count: (String?) -> Int = { s -> inFreezer.count { matches(it, s) } }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            ScrollableTabRow(
                selectedTabIndex = state.freezers.indexOf(freezer).coerceAtLeast(0),
                edgePadding = 12.dp,
            ) {
                state.freezers.forEach { f ->
                    FreezerTab(
                        selected = f.id == freezer.id,
                        onClick = { freezerId = f.id },
                        text = { Text(f.name) },
                    )
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Suchen") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            )

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusFilter.entries.forEach { f ->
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

            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    scope.launch {
                        refreshing = true
                        try { c.store.sync() } catch (e: Exception) { notify(e.userMessage()) } finally { refreshing = false }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp, 8.dp, 12.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(compartments, key = { it.id }) { comp ->
                    val list = visible.filter { it.compartmentId == comp.id }.sortedWith(compareBy<Article>({ it.frozenOn }, { it.name }))
                    if (list.isEmpty() && (filter != StatusFilter.ALL || q.isNotEmpty() || catFilter.isNotEmpty())) return@items
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Fach ${comp.number}" + (comp.label?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                            Text(
                                "${list.size}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f), RoundedCornerShape(50))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { formCompartmentId = comp.id; showForm = true }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Filled.Add, contentDescription = "Artikel in Fach ${comp.number} hinzufügen")
                            }
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            list.forEach { a ->
                                ArticlePill(a, dense = dense, onClick = { selected = a })
                            }
                        }
                        if (list.isEmpty()) {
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
                item { Spacer(Modifier.height(8.dp)) }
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
            notify = notify,
            onDismiss = { showForm = false; editing = null; formCompartmentId = null },
        )
    }
}

