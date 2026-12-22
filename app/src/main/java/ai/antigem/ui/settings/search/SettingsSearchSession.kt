package ai.antigem.ui.settings.search

import ai.antigem.i18n.LanguageManager
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.navigation.SettingsAvailability
import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray

@Stable
internal class SettingsSearchState(
    private val scope: CoroutineScope,
    queryState: MutableState<TextFieldValue>,
    val list: LazyListState,
    selected: MutableState<String?>
) {
    var query by queryState
    var lastOpenedId by selected
    var recents by mutableStateOf<Pair<List<String>, List<String>>?>(null)

    fun record(context: Context, id: String) {
        val text = query.text
        scope.launch(Dispatchers.IO) {
            if (text.isNotBlank()) SettingsSearchRecents.addQuery(context, text)
            SettingsSearchRecents.addOpened(context, id)
        }
    }

    fun reset() {
        query = TextFieldValue()
        lastOpenedId = null
        recents = null
        list.requestScrollToItem(0)
    }
}

@Composable
internal fun rememberSettingsSearchState(): SettingsSearchState {
    val query = rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val selected = rememberSaveable { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    return remember(query, list, selected) { SettingsSearchState(scope, query, list, selected) }
}

private data class IndexInputs(
    val locale: String,
    val version: Int,
    val languages: List<LanguageManager.Info>,
    val access: SettingsAvailability,
    val servers: List<String>,
    val chroot: Boolean,
    val termux: Boolean,
    val packs: List<ai.antigem.ui.components.pet.pack.PackInfo>
)

internal data class IndexLoad(val index: SettingsSearchIndex? = null, val failed: Boolean = false)

/** No subscriptions to the dynamic collections before a real, settled search. The
 * producer is disposed when covered, so an old result can't replace a newer snapshot. */
@Composable
internal fun rememberSettingsIndex(
    access: SettingsAvailability,
    requested: Boolean,
    names: @Composable () -> List<String>,
    retry: Int
): IndexLoad {
    // One immutable index per window visit. Retain it across a result detour,
    // but re-evaluate runtime and entity availability before exposing it again.
    var cache by remember { mutableStateOf<Pair<IndexInputs, SettingsSearchIndex>?>(null) }
    if (!requested) return IndexLoad()
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val language = LanguageManager.currentId
    val version = LanguageManager.version
    val languages = LanguageManager.languages
    val servers = if (access.allows(SettingsSection.MCP)) names() else emptyList()
    val packs by ai.antigem.ui.components.pet.pack.PetPacks.packs.collectAsState()
    val path by ai.antigem.data.local.chroot.ChrootManager.activePath.collectAsState()
    // Keep one published index for this open search. Input changes restart only the
    // producer so typing can still use the last successful index during a refresh.
    return produceState(IndexLoad(), language, version, languages, access, servers, path, packs, retry) {
        if (value.failed) value = IndexLoad()
        try {
            val input = withContext(Dispatchers.IO) {
                val installed = languages.ifEmpty { LanguageManager.refreshList() }
                val chroot = !access.remote && ai.antigem.data.local.chroot.ChrootManager.isActiveNow()
                IndexInputs(language, version, installed, access, servers, chroot,
                    ai.antigem.data.local.LocalEnvironmentManager.isTermuxInstalled(app), packs)
            }
            val index = cache?.takeIf { it.first == input }?.second ?: withContext(Dispatchers.Default) {
                val data = SettingsSearchData.dynamic(servers, input.languages, input.packs)
                SettingsSearchData.build({ section ->
                    access.allows(section) && when (section) {
                        SettingsSection.APP_RESET -> input.termux
                        SettingsSection.BACKUPS -> input.termux || input.chroot
                        else -> true
                    }
                }, data, input.chroot, access.pcActive,
                    localTermux = input.termux && !input.chroot && !access.remote && !access.pcActive)
            }
            cache = input to index
            value = IndexLoad(index)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (value.index == null) value = IndexLoad(failed = true)
        }
    }.value
}

/** Recent searches and recently opened results, kept on the phone. */
internal object SettingsSearchRecents {
    private const val MAX = 6
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("settings_search", Context.MODE_PRIVATE)

    private fun read(context: Context, key: String): List<String> = runCatching {
        val a = JSONArray(prefs(context).getString(key, "[]"))
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    private fun write(context: Context, key: String, list: List<String>) {
        prefs(context).edit().putString(key, JSONArray(list).toString()).apply()
    }

    fun queries(context: Context) = read(context, "queries")
    fun opened(context: Context) = read(context, "opened")

    @Synchronized fun addQuery(context: Context, q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        write(context, "queries", (listOf(t) + queries(context).filterNot { it.equals(t, ignoreCase = true) }).take(MAX))
    }

    @Synchronized fun removeQuery(context: Context, q: String) = write(context, "queries", queries(context) - q)
    @Synchronized fun clearQueries(context: Context) = write(context, "queries", emptyList())

    @Synchronized fun addOpened(context: Context, id: String) = write(context, "opened", (listOf(id) + opened(context).filter { it != id }).take(MAX))
}

