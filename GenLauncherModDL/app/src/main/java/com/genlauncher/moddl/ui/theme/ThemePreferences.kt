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

    /**
     * Named `select`, not `setFaction`: a public `var faction` with a private setter still makes
     * Kotlin generate a synthetic `setFaction(AppFaction)` JVM method for the property itself
     * (just a private one), and a same-named/same-signature function here collided with it --
     * "platform declaration clash", the error that sent us back to this file.
     */
    fun select(newFaction: AppFaction) {
        faction = newFaction
        prefs.edit { putString(KEY_FACTION, newFaction.name) }
    }
}
