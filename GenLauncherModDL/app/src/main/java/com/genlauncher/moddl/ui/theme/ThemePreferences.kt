package com.genlauncher.moddl.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

private const val PREFS_NAME = "appearance"
private const val KEY_FACTION = "faction"

/**
 * Persists the chosen faction theme across app restarts. Plain [android.content.SharedPreferences]
 * rather than a new dependency (e.g. DataStore) -- one small enum value, no need for more.
 */
class ThemePreferences(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var faction: AppFaction by mutableStateOf(readStored())
        private set

    private fun readStored(): AppFaction {
        val name = prefs.getString(KEY_FACTION, null) ?: return AppFaction.USA
        return runCatching { AppFaction.valueOf(name) }.getOrDefault(AppFaction.USA)
    }

    fun setFaction(faction: AppFaction) {
        this.faction = faction
        prefs.edit { putString(KEY_FACTION, faction.name) }
    }
}
