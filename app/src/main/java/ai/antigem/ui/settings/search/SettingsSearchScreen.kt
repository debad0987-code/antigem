package ai.antigem.ui.settings.search

import ai.antigem.i18n.L
import ai.antigem.ui.settings.components.SettingsCardRow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val FIELD_MARK = "settings-search-field"
internal fun resultMark(id: String) = "settings-search-result:$id"

/**
 * Settings search: a field with the keyboard up, recent searches and recently opened results while it is empty,
 * results grouped by page while typing (every keystroke, no waiting). [onOpen] opens a result's page. The field and the
 * scroll live in [state], so Back from a result shows them as they were.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsSearchScreen(
    state: SettingsSearchState,
    index: SettingsSearchIndex?,
    navigation: SettingsSearchNav,
    ready: Boolean,
    failed: Boolean,
    retry: () -> Unit,
    onOpen: (SettingsIndexEntry) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val onSurface = MaterialTheme.colorScheme.onSurface
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val query = state.query.text
    val listScope = rememberCoroutineScope()
    val returning = remember { state.lastOpenedId != null }
    var restore by remember { mutableStateOf(if (returning) state.lastOpenedId else null) }
    val setQuery: (TextFieldValue) -> Unit = { v ->
        if (v.text != state.query.text) state.list.requestScrollToItem(0)
        state.query = v
        restore = null
        state.lastOpenedId = null
        navigation.backToResults = false
    }
    var recentTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(ready, recentTick) {
        if (ready && (state.recents == null || recentTick != 0)) state.recents = withContext(Dispatchers.IO) {
            SettingsSearchRecents.queries(context) to SettingsSearchRecents.opened(context)
        }
    }
    val recentQueries = state.recents?.first.orEmpty()
    val recentOpened = remember(state.recents, index) {
        state.recents?.second.orEmpty().mapNotNull { index?.byId(it) }.distinctBy { it.id }
    }
    var submit by remember(query) { mutableStateOf(false) }
    // A new query invalidates its matches. A refreshed index can replace them in place.
    var hits by remember(query) { mutableStateOf<List<SettingsHit>?>(if (query.isBlank()) emptyList() else null) }
    LaunchedEffect(query, index) {
        if (index != null && query.isNotBlank()) hits = withContext(Dispatchers.Default) { index.search(query) }
    }
    val results = hits.orEmpty()
    val groups = remember(results) { results.groupBy { SettingsSearchData.top(it.entry.section) } }
    val positions = remember(groups, recentOpened, recentQueries, query) {
        buildMap<String, Int> {
            if (query.isBlank()) {
                val start = if (recentQueries.isEmpty()) 1 else 2
                recentOpened.forEachIndexed { i, e -> put(e.id, start + i) }
            } else {
                var cursor = 1
                groups.values.forEach { group ->
                    cursor++
                    group.forEach { put(it.entry.id, cursor++) }
                }
            }
        }
    }
    val open: (SettingsIndexEntry) -> Unit = { e ->
        keyboard?.hide()
        onOpen(e)
    }

    val talkBackOn = ai.antigem.ui.components.rememberTalkBackOn()
    val view = LocalView.current
    val waiting = index == null || hits == null || (query.isBlank() && state.recents == null)
    LaunchedEffect(submit, waiting) {
        if (submit && !waiting) {
            submit = false
            results.firstOrNull()?.let { open(it.entry) }
        }
    }
    val returnFocus = remember { FocusRequester() }
    var placed by remember(query) { mutableStateOf<String?>(null) }
    var listPlaced by remember(query) { mutableStateOf(false) }
    val talkBackToField: () -> Unit = {
        listScope.launch {
            withFrameNanos { }
            focus.requestFocus()
            if (talkBackOn) ai.antigem.ui.components.moveTalkBackFocus(view, FIELD_MARK)
        }
    }
    LaunchedEffect(Unit) {
        if (!returning) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    LaunchedEffect(restore, waiting, listPlaced, positions, placed, failed) {
        val id = restore ?: return@LaunchedEffect
        if (!failed && (waiting || !listPlaced)) return@LaunchedEffect
        val position = positions[id]
        if (position == null) {
            focus.requestFocus()
            keyboard?.hide()
            if (talkBackOn) ai.antigem.ui.components.moveTalkBackFocus(view, FIELD_MARK)
        } else {
            if (placed != id) {
                if (state.list.layoutInfo.visibleItemsInfo.none { it.index == position }) state.list.scrollToItem(position)
                return@LaunchedEffect
            }
            withFrameNanos { }
            if (restore != id || state.list.layoutInfo.visibleItemsInfo.none { it.index == position }) {
                restore = null
                navigation.backToResults = false
                return@LaunchedEffect
            }
            returnFocus.requestFocus()
            if (talkBackOn) ai.antigem.ui.components.moveTalkBackFocus(view, resultMark(id))
        }
        restore = null
        navigation.backToResults = false
    }
    val resultFocus: (String) -> Modifier = { id ->
        if (restore != id) Modifier else Modifier.focusRequester(returnFocus).onGloballyPositioned { placed = id }
    }

    // TalkBack only: the results' count (or "nothing found") is said once typing pauses, since the list changes silently;
    // not again when Back from a result shows the same results
    val skipCountOnce = remember { booleanArrayOf(returning) }
    if (talkBackOn) {
        LaunchedEffect(query, results.size, waiting) {
            if (waiting) return@LaunchedEffect
            if (skipCountOnce[0]) {
                skipCountOnce[0] = false
                return@LaunchedEffect
            }
            if (query.isBlank() || index == null) return@LaunchedEffect
            // Debounce spoken counts only. Target placement never depends on a timer.
            kotlinx.coroutines.delay(700)
            @Suppress("DEPRECATION")
            view.announceForAccessibility(
                if (results.isEmpty()) L.settings.search.nothingFoundForQuery(query.trim()) else L.settings.search.countResults(results.size)
            )
        }
    }

    Column(Modifier.widthIn(max = 840.dp).fillMaxSize()) {
        SettingsSearchField(state.query, setQuery, focus, !returning,
            onSubmit = { submit = query.isNotBlank() },
            onClear = { setQuery(TextFieldValue()); talkBackToField() }, onClose = onClose)

        // Do not bind the saved list to a one-row loading model. That would clamp its scroll anchor.
        if (failed) {
            Column(Modifier.padding(16.dp)) {
                Text(L.settings.shell.searchFailed)
                androidx.compose.material3.TextButton(onClick = retry) { Text(L.common.tryAgain) }
            }
        } else if (waiting) {
            Text(L.common.loading, Modifier.padding(16.dp))
        } else LazyColumn(
            Modifier.fillMaxSize().onGloballyPositioned { listPlaced = true },
            state = state.list,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.Top
        ) {
            if (query.isBlank()) {
                if (recentQueries.isNotEmpty()) {
                    item(key = "rq") {
                        Column {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                SectionTitle(L.settings.search.recentSearches, Modifier.weight(1f))
                                // TalkBack: "Clear recent searches, Button", 48dp tall (the word stays centred in it)
                                Box(
                                    Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                                        .clickable(role = Role.Button) {
                                            listScope.launch {
                                                withContext(Dispatchers.IO) { SettingsSearchRecents.clearQueries(context) }
                                                recentTick++
                                                talkBackToField()
                                            }
                                        }
                                        .semantics { contentDescription = L.settings.search.clearRecentSearches },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        L.common.clear, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.clearAndSetSemantics { }.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                recentQueries.forEach { q ->
                                    Row(
                                        Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(MaterialTheme.colorScheme.surfaceContainer)
                                            // the cursor after the last letter, ready to type on (TalkBack: "double tap to search")
                                            .clickable(onClickLabel = L.common.search) {
                                                setQuery(TextFieldValue(q, TextRange(q.length))); talkBackToField()
                                            }
                                            .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(q, fontSize = 13.sp, color = onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 180.dp))
                                        Box(
                                            Modifier.size(48.dp).clip(CircleShape)
                                                .clickable {
                                                    listScope.launch {
                                                        withContext(Dispatchers.IO) { SettingsSearchRecents.removeQuery(context, q) }
                                                        recentTick++
                                                        talkBackToField()
                                                    }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Outlined.Close, L.settings.search.removeQuery(q), tint = onSurface.copy(alpha = 0.5f), modifier = Modifier.size(14.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (recentOpened.isNotEmpty()) {
                    item(key = "ro") {
                        Column {
                            Spacer(Modifier.height(6.dp))
                            SectionTitle(L.settings.search.recentlyOpened, Modifier.padding(horizontal = 4.dp))
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                    itemsIndexed(recentOpened, key = { _, entry -> "recent:${entry.id}" },
                        contentType = { _, _ -> "result" }) { i, entry ->
                        SettingsCardRow(i, recentOpened.size) {
                            ResultRow(SettingsHit(entry, 0, emptyList()), resultFocus(entry.id), open)
                        }
                    }
                }
                if (recentQueries.isEmpty() && recentOpened.isEmpty()) {
                    item(key = "hint") {
                        Text(
                            L.settings.search.searchEverySettingByItsName, fontSize = 13.sp, color = onSurface.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 28.dp)
                        )
                    }
                }
            } else if (results.isEmpty()) {
                item(key = "none") {
                    Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(L.settings.search.nothingFoundForQuery(query.trim()), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = onSurface)
                        Spacer(Modifier.height(4.dp))
                        Text(L.settings.search.tryOtherWordsLikeKeyboardOr, fontSize = 13.sp, color = onSurface.copy(alpha = 0.55f))
                    }
                }
            } else {
                item(key = "count") {
                    Text(L.settings.search.countResults(results.size), fontSize = 11.5.sp, color = onSurface.copy(alpha = 0.5f),
                        modifier = Modifier.padding(horizontal = 6.dp))
                }
                // one card per top page, in the order of each page's best result
                for ((top, list) in groups) {
                    item(key = "group:${top.name}", contentType = "heading") {
                        ai.antigem.ui.settings.components.SettingsGroupLabel(top.title)
                    }
                    itemsIndexed(list, key = { _, hit -> "result:${hit.entry.id}" },
                        contentType = { _, _ -> "result" }) { i, hit ->
                        SettingsCardRow(i, list.size) { ResultRow(hit, resultFocus(hit.entry.id), open) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = modifier.semantics { heading() })
}

