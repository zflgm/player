package com.zflgm.player.core.data.repository

import android.content.Context
import com.zflgm.player.core.model.PinnedNetworkFolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.koin.core.annotation.Single

/** Persists the NAS folders the user pinned to the home screen. */
@Single
class PinnedFolderRepository(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val state = MutableStateFlow(read())

    val folders: StateFlow<List<PinnedNetworkFolder>> = state.asStateFlow()

    fun isPinned(connectionId: Long, path: String): Boolean =
        state.value.any { it.connectionId == connectionId && it.path == path }

    /** Adds the folder if absent, removes it if already pinned. Returns true when now pinned. */
    fun toggle(folder: PinnedNetworkFolder): Boolean {
        synchronized(lock) {
            val current = state.value
            val existing = current.any { it.connectionId == folder.connectionId && it.path == folder.path }
            val updated = if (existing) {
                current.filterNot { it.connectionId == folder.connectionId && it.path == folder.path }
            } else {
                current + folder
            }
            persist(updated)
            state.value = updated
            return !existing
        }
    }

    fun remove(folder: PinnedNetworkFolder) {
        synchronized(lock) {
            val updated = state.value.filterNot {
                it.connectionId == folder.connectionId && it.path == folder.path
            }
            if (updated.size != state.value.size) {
                persist(updated)
                state.value = updated
            }
        }
    }

    private fun read(): List<PinnedNetworkFolder> {
        val raw = preferences.getString(KEY_FOLDERS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    add(
                        PinnedNetworkFolder(
                            connectionId = item.optLong("connectionId"),
                            connectionName = item.optString("connectionName"),
                            path = item.optString("path"),
                            name = item.optString("name"),
                        ),
                    )
                }
            }
        }.getOrElse { emptyList() }
    }

    private fun persist(folders: List<PinnedNetworkFolder>) {
        val array = JSONArray()
        folders.forEach { folder ->
            array.put(
                JSONObject()
                    .put("connectionId", folder.connectionId)
                    .put("connectionName", folder.connectionName)
                    .put("path", folder.path)
                    .put("name", folder.name),
            )
        }
        preferences.edit().putString(KEY_FOLDERS, array.toString()).apply()
    }

    private companion object {
        const val PREFS_NAME = "pinned_network_folders"
        const val KEY_FOLDERS = "folders"
    }
}
