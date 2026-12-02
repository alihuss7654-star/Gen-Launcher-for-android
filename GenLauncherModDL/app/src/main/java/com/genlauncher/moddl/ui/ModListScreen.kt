package com.genlauncher.moddl.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.genlauncher.moddl.data.model.CatalogMod
import com.genlauncher.moddl.data.model.GameEdition

private enum class LayoutMode { LIST, GRID }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModListScreen(
    viewModel: CatalogViewModel,
    onModSelected: (CatalogMod) -> Unit,
    onShowAbout: () -> Unit,
    onShowThemePicker: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    var layoutMode by remember { mutableStateOf(LayoutMode.GRID) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("GenLauncher Mods (unofficial)") },
                actions = {
                    IconButton(onClick = {
                        layoutMode = if (layoutMode == LayoutMode.GRID) LayoutMode.LIST else LayoutMode.GRID
                    }) {
                        Icon(
                            if (layoutMode == LayoutMode.GRID) Icons.Default.ViewList else Icons.Default.GridView,
                            contentDescription = "Toggle list/grid",
                        )
                    }
                    IconButton(onClick = onShowThemePicker) {
                        Icon(Icons.Default.Palette, contentDescription = "Appearance")
                    }
                    IconButton(onClick = onShowAbout) {
                        Icon(Icons.Default.Info, contentDescription = "What is this?")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                ),
            )
        },
        containerColor = Color.Transparent,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(12.dp)) {
                SegmentedButton(
                    selected = state.edition == GameEdition.ZERO_HOUR,
                    onClick = { viewModel.load(GameEdition.ZERO_HOUR) },
                    shape = MaterialTheme.shapes.small,
                ) { Text("Zero Hour") }
                SegmentedButton(
                    selected = state.edition == GameEdition.GENERALS,
                    onClick = { viewModel.load(GameEdition.GENERALS) },
                    shape = MaterialTheme.shapes.small,
                ) { Text("Generals") }
            }

            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                label = { Text("Search mods") },
                singleLine = true,
            )

            when {
                state.isLoading -> Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Column(Modifier.padding(32.dp)) {
                        CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                        Text("Fetching catalog from GenLauncherModsData...", Modifier.padding(top = 8.dp))
                    }
                }

                state.error != null -> Text(
                    "Could not load catalog: ${state.error}",
                    Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.error,
                )

                layoutMode == LayoutMode.GRID -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 160.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp),
                ) {
                    items(state.filtered, key = { it.index.modName }) { mod ->
                        ModGridCard(mod, onClick = { onModSelected(mod) })
                    }
                }

                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
                    items(state.filtered, key = { it.index.modName }) { mod ->
                        ModListCard(mod, onClick = { onModSelected(mod) })
                    }
                }
            }
        }
    }
}

private fun subtitleFor(mod: CatalogMod): String = buildString {
    mod.displayVersion?.let { append("v$it") }
    if (mod.isDeprecated) append("  • deprecated")
}

private fun countsFor(mod: CatalogMod): String? {
    val parts = buildList {
        if (mod.patches.isNotEmpty()) add("${mod.patches.size} Patch" + if (mod.patches.size > 1) "es" else "")
        if (mod.addons.isNotEmpty()) add("${mod.addons.size} Addon" + if (mod.addons.size > 1) "s" else "")
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" • ")
}

/** Large image up top, name/version/patch+addon counts below -- the layout the user sketched. */
@Composable
private fun ModGridCard(mod: CatalogMod, onClick: () -> Unit) {
    Card(
        Modifier
            .padding(6.dp)
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)),
    ) {
        Column {
            AsyncImage(
                model = mod.imageUrl,
                contentDescription = mod.displayName,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                contentScale = ContentScale.Crop,
            )
            Column(Modifier.padding(10.dp)) {
                Text(
                    mod.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                val subtitle = subtitleFor(mod)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall)
                }
                countsFor(mod)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

/** A wider row-style card for fast scanning of many mods; same data, image on the left but still large. */
@Composable
private fun ModListCard(mod: CatalogMod, onClick: () -> Unit) {
    Card(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)),
    ) {
        Row(Modifier.padding(8.dp)) {
            AsyncImage(
                model = mod.imageUrl,
                contentDescription = mod.displayName,
                modifier = Modifier
                    .fillMaxWidth(0.36f)
                    .aspectRatio(1f),
                contentScale = ContentScale.Crop,
            )
            Column(Modifier.padding(start = 12.dp).align(Alignment.CenterVertically)) {
                Text(mod.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val subtitle = subtitleFor(mod)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall)
                }
                countsFor(mod)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
