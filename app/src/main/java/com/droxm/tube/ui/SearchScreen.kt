package com.droxm.tube.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droxm.tube.TubeViewModel
import com.droxm.tube.data.SearchFilter

@Composable
fun SearchScreen(vm: TubeViewModel) {
    val query by vm.query.collectAsStateWithLifecycle()
    val feed by vm.searchFeed.collectAsStateWithLifecycle()
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val history by vm.library.searches.collectAsStateWithLifecycle()
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val current = feed
    val suggesting = focused || current == null

    fun submit(text: String = query) {
        focus.clearFocus()
        vm.submitSearch(text)
    }

    Column(Modifier.fillMaxSize()) {
        TextField(
            value = query,
            onValueChange = vm::onQuery,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                .onFocusChanged { focused = it.isFocused },
            placeholder = { Text("Buscar videos y canales") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton({ vm.onQuery("") }) { Icon(Icons.Rounded.Close, "Borrar") }
                }
            },
            singleLine = true,
            shape = MaterialTheme.shapes.extraLarge,
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
        )
        if (suggesting) {
            Suggestions(
                query = query,
                suggestions = suggestions,
                history = history,
                onPick = { vm.onQuery(it); submit(it) },
                onFill = vm::onQuery,
                onRemove = vm.library::removeSearch,
                onClear = vm.library::clearSearches,
            )
        } else if (current != null) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(SearchFilter.values().toList()) { option ->
                    FilterChip(selected = option == filter, onClick = { vm.setFilter(option) }, label = { Text(option.label) })
                }
            }
            key(current) {
                FeedList(
                    current, vm, cards = false,
                    modifier = Modifier.fillMaxSize().padding(top = 6.dp),
                    empty = "No encontramos resultados",
                )
            }
        }
    }
}

@Composable
private fun Suggestions(
    query: String,
    suggestions: List<String>,
    history: List<String>,
    onPick: (String) -> Unit,
    onFill: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
) {
    if (query.isBlank() && history.isEmpty()) {
        EmptyState(
            Icons.Rounded.Search, "Buscá algo para ver",
            "Videos, canales, música, tutoriales…", Modifier.fillMaxSize(),
        )
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        if (query.isBlank()) {
            item {
                SectionTitle("Búsquedas recientes") { TextButton(onClear) { Text("Borrar todo") } }
            }
            items(history, key = { "h-$it" }) { text ->
                SuggestionRow(text, Icons.Rounded.History, { onPick(text) }, { onFill(text) }, { onRemove(text) })
            }
        } else {
            items(suggestions, key = { "s-$it" }) { text ->
                SuggestionRow(text, Icons.Rounded.Search, { onPick(text) }, { onFill(text) }, null)
            }
        }
    }
}

@Composable
private fun SuggestionRow(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    onFill: () -> Unit,
    onRemove: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 14.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (onRemove != null) IconButton(onRemove) { Icon(Icons.Rounded.Close, "Quitar", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        IconButton(onFill) { Icon(Icons.Rounded.NorthWest, "Usar en el buscador", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
