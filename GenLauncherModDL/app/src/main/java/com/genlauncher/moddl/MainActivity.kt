package com.genlauncher.moddl

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.genlauncher.moddl.data.model.CatalogMod
import com.genlauncher.moddl.ui.AboutDialog
import com.genlauncher.moddl.ui.CatalogViewModel
import com.genlauncher.moddl.ui.DownloadManagerScreen
import com.genlauncher.moddl.ui.ModDetailScreen
import com.genlauncher.moddl.ui.ModListScreen
import com.genlauncher.moddl.ui.theme.AppBackground
import com.genlauncher.moddl.ui.theme.GenLauncherTheme
import com.genlauncher.moddl.ui.theme.ThemePickerDialog
import com.genlauncher.moddl.ui.theme.ThemePreferences

private enum class BottomTab { MODS, DOWNLOADS }

/**
 * Single-activity app: browse the live GenLauncher mod catalog, then download a mod/patch/addon
 * into a user-chosen folder. No game-install integration.
 *
 * UI redesign (faction themes, bottom nav for Mods/Downloads, About dialog, real app icon) added
 * on top of the working catalog/download code below -- none of that logic was touched here.
 */
class MainActivity : ComponentActivity() {

    private val viewModel: CatalogViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val themePrefs = remember { ThemePreferences(applicationContext) }

            GenLauncherTheme(faction = themePrefs.faction) {
                AppBackground(faction = themePrefs.faction) {
                    var tab by remember { mutableStateOf(BottomTab.MODS) }
                    var selectedMod by remember { mutableStateOf<CatalogMod?>(null) }
                    var showAbout by remember { mutableStateOf(false) }
                    var showThemePicker by remember { mutableStateOf(false) }

                    val currentMod = selectedMod
                    if (currentMod != null) {
                        // Detail screen takes over the whole content area; the bottom nav isn't
                        // relevant while the user is mid-way through picking what to download.
                        ModDetailScreen(
                            mod = currentMod,
                            viewModel = viewModel,
                            onBack = { selectedMod = null },
                        )
                    } else {
                        Scaffold(
                            containerColor = Color.Transparent,
                            bottomBar = {
                                NavigationBar(containerColor = Color.Black.copy(alpha = 0.55f)) {
                                    NavigationBarItem(
                                        selected = tab == BottomTab.MODS,
                                        onClick = { tab = BottomTab.MODS },
                                        icon = { Icon(Icons.Default.Extension, contentDescription = null) },
                                        label = { Text("Mods") },
                                        colors = NavigationBarItemDefaults.colors(unselectedTextColor = Color.White, unselectedIconColor = Color.White),
                                    )
                                    NavigationBarItem(
                                        selected = tab == BottomTab.DOWNLOADS,
                                        onClick = { tab = BottomTab.DOWNLOADS },
                                        icon = { Icon(Icons.Default.CloudDownload, contentDescription = null) },
                                        label = { Text("Downloads") },
                                        colors = NavigationBarItemDefaults.colors(unselectedTextColor = Color.White, unselectedIconColor = Color.White),
                                    )
                                }
                            },
                        ) { padding ->
                            Box(Modifier.padding(padding)) {
                                when (tab) {
                                    BottomTab.MODS -> ModListScreen(
                                        viewModel = viewModel,
                                        onModSelected = { selectedMod = it },
                                        onShowAbout = { showAbout = true },
                                        onShowThemePicker = { showThemePicker = true },
                                    )
                                    BottomTab.DOWNLOADS -> DownloadManagerScreen(viewModel = viewModel)
                                }
                            }
                        }
                    }

                    if (showAbout) {
                        AboutDialog(onDismiss = { showAbout = false })
                    }
                    if (showThemePicker) {
                        ThemePickerDialog(
                            current = themePrefs.faction,
                            onSelect = { themePrefs.setFaction(it) },
                            onDismiss = { showThemePicker = false },
                        )
                    }
                }
            }
        }
    }
}
