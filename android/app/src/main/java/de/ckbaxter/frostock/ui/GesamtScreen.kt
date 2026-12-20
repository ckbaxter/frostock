package de.ckbaxter.frostock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.ckbaxter.frostock.data.Article
import de.ckbaxter.frostock.data.State
import kotlinx.coroutines.launch

/** Ein Block der Gesamtansicht: Überschrift, Farbe (nur bei Kategorien) und die Artikel darin. */
private data class Group(val key: String, val title: String, val color: String?, val articles: List<Article>)

/** Gesamt: alle Gefrierschränke auf einen Blick, gruppiert nach Gefrierschrank (Fächer) oder nach Kategorie. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun GesamtScreen(state: State, notify: (String) -> Unit) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(StatusFilter.ALL) }
    var byCategory by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Article?>(null) }
    var editing by remember { mutableStateOf<Article?>(null) }
    var showForm by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    val dense = c.prefs.density == "dicht"

    if (state.freezers.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text("Noch kein Gefrierschrank angelegt. Das geht unter „Mehr“.", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }

    val q = query.trim().lowercase()
    val searched = state.articles.filter {
        q.isEmpty() || it.name.lowercase().contains(q) || (it.note ?: "").lowercase().contains(q)
    }
    val visible = searched.filter { filter.status == null || it.status == filter.status }
    val compartmentById = state.compartments.associateBy { it.id }
    val freezerById = state.freezers.associateBy { it.id }
    fun placeOf(a: Article): String {
        val comp = compartmentById[a.compartmentId] ?: return ""
        return "${freezerById[comp.freezerId]?.name ?: "?"} · Fach ${comp.number}"
    }

    val groups: List<Group> = if (byCategory) {
        val placed = mutableSetOf<String>()
        val mains = state.categories.filter { it.parentId == null }.sortedWith(compareBy({ it.sortOrder }, { it.name }))
        val result = mutableListOf<Group>()
        mains.forEach { m ->
            val list = visible.filter { a ->
                a.categoryIds.any { id -> id == m.id || state.categories.firstOrNull { it.id == id }?.parentId == m.id }
            }.sortedBy { it.name.lowercase() }
            list.forEach { placed += it.id }
            if (list.isNotEmpty()) result += Group(m.id, m.name, m.color, list)
        }
        val rest = visible.filter { it.id !in placed }.sortedBy { it.name.lowercase() }
        if (rest.isNotEmpty()) result += Group("none", "Ohne Kategorie", null, rest)
        result
    } else {
        val result = mutableListOf<Group>()
        state.freezers.forEach { f ->
            state.compartments.filter { it.freezerId == f.id }.sortedBy { it.number }.forEach { comp ->
                val list = visible.filter { it.compartmentId == comp.id }.sortedWith(compareBy<Article>({ it.bestBefore }, { it.name }))
                if (list.isNotEmpty() || (filter == StatusFilter.ALL && q.isEmpty())) {
                    result += Group(comp.id, "${f.name} · Fach ${comp.number}", null, list)
                }
            }
        }
        result
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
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
                FilterChip(selected = !byCategory, onClick = { byCategory = false }, label = { Text("Nach Gefrierschrank") })
                FilterChip(selected = byCategory, onClick = { byCategory = true }, label = { Text("Nach Kategorie") })
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusFilter.entries.forEach { f ->
                    FilterChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = { Text("${f.label} ${searched.count { f.status == null || it.status == f.status }}") },
                    )
                }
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
                    contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(groups, key = { it.key }) { g ->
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
                                    modifier = Modifier.padding(start = if (g.color == null) 6.dp else 0.dp).weight(1f),
                                )
                                Text(
                                    "${g.articles.size}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f), RoundedCornerShape(50))
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                            if (g.articles.isEmpty()) {
                                Text(
                                    "Leer",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 6.dp),
                                )
                            } else {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    g.articles.forEach { a ->
                                        ArticlePill(
                                            a,
                                            dense = dense,
                                            onClick = { selected = a },
                                            place = if (byCategory) placeOf(a) else null,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(8.dp)) }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = { showForm = true },
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text("Artikel") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }

    selected?.let { a ->
        ArticleSheet(
            article = a,
            state = state,
            notify = notify,
            onDismiss = { selected = null },
            onEdit = { selected = null; editing = a; showForm = true },
        )
    }

    if (showForm) {
        ArticleForm(
            state = state,
            initial = editing,
            defaultCompartmentId = state.compartments.firstOrNull()?.id,
            notify = notify,
            onDismiss = { showForm = false; editing = null },
        )
    }
}
