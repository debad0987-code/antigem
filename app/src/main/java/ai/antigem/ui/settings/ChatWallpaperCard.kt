package ai.antigem.ui.settings

import ai.antigem.i18n.L
import ai.antigem.theme.AppTheme
import ai.antigem.theme.ChatWallpaper
import ai.antigem.theme.LocalChatScheme
import ai.antigem.theme.LocalUiSurfaceConfig
import ai.antigem.theme.chatWallpaper
import ai.antigem.theme.chatWallpaperMinimumFade
import ai.antigem.theme.themeCardWallpaper
import ai.antigem.ui.components.capturePage
import ai.antigem.ui.components.rememberFilePickerLauncher
import ai.antigem.ui.components.rememberPane
import ai.antigem.ui.components.uiGlassPanel
import ai.antigem.ui.settings.components.*
import ai.antigem.ui.settings.search.LocalSettingsSearchNav
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchableSetting
import ai.antigem.ui.settings.search.searchDependency
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun ChatWallpaperPage() {
    val context = LocalContext.current.applicationContext
    val pick = rememberFilePickerLauncher(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) ChatWallpaper.setPicture(uri) {
            Toast.makeText(context, L.settings.chatWallpaper.couldNotOpen, Toast.LENGTH_SHORT).show()
        }
    }
    val ready = LocalSettingsReady.current
    val dark = LocalChatScheme.current.theme.dark
    val state = rememberLazyListState()
    // The first catalog access also initializes the legacy palettes. Wait for the slide
    // and keep the loaded list mounted on the way out to preserve the scroll position.
    val catalog by produceState<List<AppTheme>?>(null, ready) {
        if (ready && value == null) value = withContext(Dispatchers.Default) { ChatWallpaper.scenes }
    }
    val scenes = catalog
    if (scenes == null) {
        Column(Modifier.fillMaxWidth().padding(settingsPadding(state, true))) {
            SettingsCardRow {
                Text(L.common.loading, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }

    val selection = ChatWallpaper.selection
    val picture = selection == ChatWallpaper.PICTURE
    val saving = ChatWallpaper.saving
    val nav = LocalSettingsSearchNav.current
    val target = nav?.target
    searchDependency(!picture, "settings.chatWallpaper.choosePicture",
        L.settings.chatWallpaper.choosePicture) { it == "settings.chatWallpaper.soften" }
    searchDependency(!ChatWallpaper.hasPicture, "settings.chatWallpaper.choosePicture",
        L.settings.chatWallpaper.choosePicture) { it == "settings.chatWallpaper.picture" }

    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = when {
            maxWidth < 320.dp || scale >= 1.6f -> 1
            maxWidth >= 600.dp && scale < 1.3f -> 3
            else -> 2
        }
        val rows = remember(scenes, dark, columns) { scenes.sortedBy { it.dark != dark }.chunked(columns) }
        if (ready && nav != null && target != null) LaunchedEffect(target, rows) {
            val index = when (target.row) {
                "settings.alpha.preview", "settings.chatWallpaper.fade", "settings.chatWallpaper.soften" -> 0
                else -> {
                    val row = rows.indexOfFirst { group -> group.any { target.matches(it.name, null) } }
                    if (row >= 0) row + 2 else 1
                }
            }
            state.scrollToItem(index)
        }
        SettingsList(Modifier.selectableGroup(), state) {
            item("preview") {
                WallpaperAdjustments(selection, dark)
                Spacer(Modifier.height(SettingsGap))
            }
            item("background") {
                SettingsCardRow(0, rows.size + 1) {
                    SearchableSetting(SettingsSection.CHAT_WALLPAPER, L.settings.chatWallpaper.background,
                        keywords = "wallpaper built-in scenes") {
                        SettingsGroupLabel(L.settings.chatWallpaper.background)
                    }
                    SearchableSetting(SettingsSection.CHAT_WALLPAPER, L.settings.chatWallpaper.none,
                        keywords = "remove wallpaper plain background") {
                        CheckedSetting(L.settings.chatWallpaper.none, selection == ChatWallpaper.NONE, enabled = !saving) {
                            ChatWallpaper.select(ChatWallpaper.NONE)
                        }
                    }
                    SettingsRule()
                    SearchableSetting(SettingsSection.CHAT_WALLPAPER, L.settings.chatWallpaper.automatic,
                        keywords = "wallpaper automatic") {
                        CheckedSetting(L.settings.chatWallpaper.automatic, selection == ChatWallpaper.AUTOMATIC,
                            enabled = !saving) { ChatWallpaper.select(ChatWallpaper.AUTOMATIC) }
                    }
                    if (ChatWallpaper.hasPicture) {
                        SettingsRule()
                        SearchableSetting(SettingsSection.CHAT_WALLPAPER, L.settings.chatWallpaper.picture,
                            keywords = "wallpaper saved photo") {
                            CheckedSetting(L.settings.chatWallpaper.picture, picture, enabled = !saving) {
                                ChatWallpaper.select(ChatWallpaper.PICTURE)
                            }
                        }
                    }
                    SettingsRule()
                    SearchableSetting(SettingsSection.CHAT_WALLPAPER, L.settings.chatWallpaper.choosePicture,
                        keywords = "wallpaper change image photo gallery") {
                        TextButton(
                            onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            enabled = !saving, modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (saving) L.common.loading else L.settings.chatWallpaper.choosePicture)
                        }
                    }
                }
            }
            itemsIndexed(rows, key = { _, row -> row.first().id }, contentType = { _, _ -> "scenes" }) { index, row ->
                SettingsCardRow(index + 1, rows.size + 1) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                        row.forEach { scene ->
                            WallpaperChoice(scene, selection == scene.id, !saving, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WallpaperAdjustments(selection: String, dark: Boolean) {
    val picture = selection == ChatWallpaper.PICTURE
    val name = when (selection) {
        ChatWallpaper.AUTOMATIC -> L.settings.chatWallpaper.automatic
        ChatWallpaper.PICTURE -> L.settings.chatWallpaper.picture
        else -> ChatWallpaper.scene(dark)?.name ?: L.settings.chatWallpaper.none
    }
    val saved = if (picture) ChatWallpaper.fade else ChatWallpaper.artFade
    var fade by remember(selection, saved) { mutableFloatStateOf(saved) }
    val minimum = chatWallpaperMinimumFade()
    SettingsCardRow {
        SearchableSetting(SettingsSection.CHAT_WALLPAPER, L.settings.alpha.preview, keywords = "wallpaper glass") {
            Column {
                SettingsGroupLabel(L.settings.alpha.preview)
                WallpaperPreview(name, fade)
            }
        }
        SearchableSetting(SettingsSection.CHAT_WALLPAPER, L.settings.chatWallpaper.fade,
            keywords = "wallpaper dim opacity brightness contrast") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                SettingsSlider(L.settings.chatWallpaper.fade, fade, 0f..0.95f, 18,
                    { L.settings.shell.percent((it * 100).roundToInt()) }, { fade = it },
                    onFinished = { ChatWallpaper.changeFade(fade) }, adjustment = .05f, numericButtons = true)
                if (minimum > fade + .001f) Text(
                    L.settings.chatWallpaper.atLeastValueHere((minimum * 100).roundToInt()),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (picture) {
            SettingsRule()
            SearchableSetting(SettingsSection.CHAT_WALLPAPER, L.settings.chatWallpaper.soften,
                hint = L.settings.chatWallpaper.softenHint, keywords = "wallpaper photo blur") {
                SettingsSwitch(L.settings.chatWallpaper.soften, ChatWallpaper.soften,
                    ChatWallpaper::changeSoften, enabled = !ChatWallpaper.saving)
            }
        }
    }
}

@Composable
private fun WallpaperChoice(scene: AppTheme, selected: Boolean, enabled: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(16.dp)
    val colors = MaterialTheme.colorScheme
    Column(modifier.wallpaperTarget(scene.id).clip(shape).settingsFocusRing()
        .selectable(selected, enabled = enabled, role = Role.RadioButton) { ChatWallpaper.select(scene.id) }
        .padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val outline = if (selected) Modifier.border(3.dp, colors.primary, shape) else Modifier
        Spacer(Modifier.fillMaxWidth().height(104.dp).then(outline).padding(4.dp)
            .clip(RoundedCornerShape(12.dp)).themeCardWallpaper(scene, LocalSettingsReady.current))
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (selected) Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = colors.primary)
            Text(scene.name, style = MaterialTheme.typography.labelLarge,
                color = if (selected) colors.primary else colors.onSurface)
        }
    }
}

@Composable
private fun Modifier.wallpaperTarget(id: String): Modifier = when (id) {
    "starry_night" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.starryNight)
    "nebula" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.nebula)
    "moonlit_lake" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.moonlitLake)
    "ocean_dusk" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.oceanDusk)
    "firefly_forest" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.fireflyForest)
    "dune_night" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.duneNight)
    "neon_skyline" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.neonSkyline)
    "deep_sea" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.deepSea)
    "ember_peaks" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.emberPeaks)
    "winter_night" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.winterNight)
    "twilight_peaks" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.twilightPeaks)
    "mountain_mist" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.mountainMist)
    "sunny_sky" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.sunnySky)
    "green_meadow" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.greenMeadow)
    "seaside" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.seaside)
    "desert_dawn" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.desertDawn)
    "lavender_fields" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.lavenderFields)
    "autumn_leaves" -> searchableSetting(SettingsSection.CHAT_WALLPAPER, L.theme.appTheme.autumnLeaves)
    else -> this
}

/** Sample only this bounded wallpaper layer, never the real conversation or the Settings list. */
@Composable
private fun WallpaperPreview(name: String, fade: Float) {
    val colors = LocalChatScheme.current.material
    val page = if (LocalSettingsReady.current && LocalUiSurfaceConfig.current.live)
        rememberPane(colors.surface) else null
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(136.dp)
        .clip(RoundedCornerShape(12.dp)).clearAndSetSemantics { contentDescription = name }) {
        Spacer(Modifier.matchParentSize().capturePage(page).chatWallpaper(previewFade = fade))
        Text(L.settings.eta.empty, Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
            style = MaterialTheme.typography.titleMedium, color = colors.onSurface, maxLines = 1)
        val shape = RoundedCornerShape(24.dp)
        val panel = if (page == null) Modifier.background(colors.surfaceContainerHigh, shape)
            else Modifier.uiGlassPanel(page, shape)
        Box(Modifier.align(Alignment.BottomCenter).padding(12.dp).fillMaxWidth().height(44.dp).then(panel),
            contentAlignment = Alignment.CenterStart) {
            Text(L.settings.glass.specimen, Modifier.padding(horizontal = 16.dp),
                color = colors.onSurface, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
    }
}
