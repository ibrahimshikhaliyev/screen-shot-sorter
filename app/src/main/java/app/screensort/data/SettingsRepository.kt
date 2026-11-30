package app.screensort.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.screensort.detection.FolderNames
import app.screensort.detection.SortRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class Settings(
    /** The user wants the background service running. */
    val enabled: Boolean = false,
    /** When sorting was last switched on (epoch seconds). Live sorting never touches older screenshots. */
    val enabledSinceSec: Long = 0,
    /** Setup finished at least once (the "Start sorting" toggle was used). */
    val onboarded: Boolean = false,
    val baseFolder: String = FolderNames.DEFAULT_BASE,
    /** Album folder name with "[app]" as the placeholder. */
    val folderPattern: String = FolderNames.DEFAULT_PATTERN,
    val renames: Map<String, String> = emptyMap(),
    val excluded: Set<String> = emptySet(),
    /**
     * Show the album picker over the current app after each new screenshot. On by default; without
     * "Display over other apps" screenshots are sorted by app as before.
     */
    val askForAlbum: Boolean = true,
) {
    val rules: SortRules get() = SortRules(baseFolder, folderPattern, renames, excluded)
}

class SettingsRepository(private val context: Context) {

    private object Keys {
        val ENABLED = booleanPreferencesKey("enabled")
        val ENABLED_SINCE = longPreferencesKey("enabled_since_sec")
        val ONBOARDED = booleanPreferencesKey("onboarded")
        val BASE_FOLDER = stringPreferencesKey("base_folder")
        val FOLDER_PATTERN = stringPreferencesKey("folder_pattern")
        val RENAMES = stringSetPreferencesKey("renames")
        val EXCLUDED = stringSetPreferencesKey("excluded")
        val ASK_FOR_ALBUM = booleanPreferencesKey("ask_for_album")
    }

    val settings: Flow<Settings> = context.dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { p ->
            Settings(
                enabled = p[Keys.ENABLED] ?: false,
                enabledSinceSec = p[Keys.ENABLED_SINCE] ?: 0,
                onboarded = p[Keys.ONBOARDED] ?: false,
                baseFolder = p[Keys.BASE_FOLDER] ?: FolderNames.DEFAULT_BASE,
                folderPattern = p[Keys.FOLDER_PATTERN] ?: FolderNames.DEFAULT_PATTERN,
                renames = RenameCodec.decode(p[Keys.RENAMES].orEmpty()),
                excluded = p[Keys.EXCLUDED].orEmpty().toSortedSet(String.CASE_INSENSITIVE_ORDER),
                askForAlbum = p[Keys.ASK_FOR_ALBUM] ?: true,
            )
        }

    suspend fun current(): Settings = settings.first()

    suspend fun setEnabled(on: Boolean) = edit { p ->
        if (on && p[Keys.ENABLED] != true) p[Keys.ENABLED_SINCE] = System.currentTimeMillis() / 1000
        p[Keys.ENABLED] = on
        if (on) p[Keys.ONBOARDED] = true
    }

    suspend fun setAskForAlbum(on: Boolean) = edit { it[Keys.ASK_FOR_ALBUM] = on }

    suspend fun setBaseFolder(path: String) = edit { it[Keys.BASE_FOLDER] = FolderNames.normalizeBase(path) }

    suspend fun setFolderPattern(pattern: String) = edit { it[Keys.FOLDER_PATTERN] = RenameCodec.clean(pattern) }

    suspend fun putRename(key: String, folder: String) = edit { p ->
        val map = RenameCodec.decode(p[Keys.RENAMES].orEmpty()).toMutableMap()
        map.keys.filter { it.equals(key.trim(), ignoreCase = true) }.forEach { map.remove(it) }
        map[key] = folder
        p[Keys.RENAMES] = RenameCodec.encode(map)
    }

    suspend fun removeRename(key: String) = edit { p ->
        val map = RenameCodec.decode(p[Keys.RENAMES].orEmpty()).filterKeys { it != key }
        p[Keys.RENAMES] = RenameCodec.encode(map)
    }

    suspend fun addExcluded(key: String) = edit { p ->
        val clean = RenameCodec.clean(key)
        val current = p[Keys.EXCLUDED].orEmpty()
        if (clean.isNotEmpty() && current.none { it.equals(clean, ignoreCase = true) }) p[Keys.EXCLUDED] = current + clean
    }

    suspend fun removeExcluded(key: String) = edit { p -> p[Keys.EXCLUDED] = p[Keys.EXCLUDED].orEmpty() - key }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        context.dataStore.edit { block(it) }
    }
}
