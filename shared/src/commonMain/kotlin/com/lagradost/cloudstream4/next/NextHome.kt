package com.lagradost.cloudstream4.next

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream4.core.SourceResult
import com.lagradost.cloudstream4.core.SourceSearch
import com.lagradost.cloudstream4.core.registeredSources

@Composable
fun NextHome() {
    val engine = remember { SourceSearch(::registeredSources) }
    var page by remember { mutableStateOf("Discover") }
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<SourceResult>()) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(submitted) {
        results = emptyList()
        if (submitted.isBlank()) { loading = false; return@LaunchedEffect }
        loading = true
        try { results = engine.search(submitted) } finally { loading = false }
    }
    val pages = listOf("Discover", "Search", "Library", "Sources", "Settings")
    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF78DCC9), background = Color(0xFF101416), surface = Color(0xFF1B2226))) {
        Surface(modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                Row(Modifier.fillMaxSize()) {
                    if (wide) Column(Modifier.width(180.dp).fillMaxHeight().background(Color(0xFF12191C)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("CLOUDSTREAM", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text("NEXT", style = MaterialTheme.typography.headlineMedium)
                        pages.forEach { item -> TextButton(onClick = { page = item }, modifier = Modifier.fillMaxWidth()) { Text(item, color = if (page == item) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) } }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                            Text(page, style = MaterialTheme.typography.headlineMedium)
                            if (page == "Discover") {
                                Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF285A58), Color(0xFF18252D))), RoundedCornerShape(20.dp)).padding(28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Text("YOUR NEXT WATCH", color = Color(0xFF78DCC9), style = MaterialTheme.typography.labelLarge)
                                    Text("Everything worth watching.\nOne place.", style = MaterialTheme.typography.headlineLarge)
                                    Text("Find a title across your enabled sources.")
                                    Button(onClick = { page = "Search" }) { Text("Explore search") }
                                }
                                Text("Discovery catalog is not configured yet.")
                            } else if (page == "Search") {
                                OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Movie or series") })
                                Button(onClick = { submitted = query.trim() }, enabled = query.isNotBlank()) { Text("Search sources") }
                                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                                else if (submitted.isNotBlank() && results.isEmpty()) Text("No sources are registered on this device.")
                                results.forEach { result ->
                                    Text(result.source, style = MaterialTheme.typography.titleMedium)
                                    if (result.matches.isEmpty()) Text(result.error ?: "No matches")
                                    result.matches.forEach { match -> Text(match.title, modifier = Modifier.fillMaxWidth().padding(8.dp)) }
                                }
                            } else if (page == "Sources") {
                                val sources = registeredSources()
                                if (sources.isEmpty()) Text("No sources loaded. Desktop extension loading is not implemented yet.")
                                sources.forEach { Text(it.name) }
                            } else {
                                Text(if (page == "Library") "Local library is not implemented yet." else "Sync and provider configuration are not implemented yet.")
                            }
                        }
                        if (!wide) Row(Modifier.fillMaxWidth().horizontalPadding(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            pages.forEach { item -> TextButton(onClick = { page = item }, contentPadding = PaddingValues(4.dp)) { Text(item, color = if (page == item) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) } }
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.horizontalPadding() = padding(horizontal = 4.dp, vertical = 8.dp)
