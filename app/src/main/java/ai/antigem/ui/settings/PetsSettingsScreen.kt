package ai.antigem.ui.settings

import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.i18n.L
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchableSetting
import ai.antigem.ui.components.PetPreview
import ai.antigem.ui.components.PetSession
import ai.antigem.ui.components.bouncyVerticalScroll
import ai.antigem.ui.components.mergedIntoRow
import ai.antigem.ui.components.pet.PetKind
import ai.antigem.ui.components.pet.PetLook
import ai.antigem.ui.components.pet.PetPower
import ai.antigem.ui.components.pet.PetSettings
import ai.antigem.ui.components.rememberFilePickerLauncher
import ai.antigem.ui.components.rememberPetPreviewController
import ai.antigem.ui.components.toggleRowSemantics
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import ai.antigem.ui.components.LocalTalkBackOn
import ai.antigem.ui.components.a11yMinTouchTarget

/** Reads and changes Settings → Pets (one JSON preference, edited atomically). */
private class PetPrefsState(val prefs: AuthPreferences, val enabled: Boolean, val settings: PetSettings?)

@Composable
private fun rememberPetPrefs(): Pair<PetPrefsState, ((PetSettings) -> PetSettings) -> Unit> {
    val context = LocalContext.current
    val prefs = remember(context) { AuthPreferences(context) }
    val enabled by prefs.isGemmyEnabled.collectAsState(initial = true)
    val json by prefs.petSettingsJson.collectAsState(initial = null)
    val settings = remember(json) { json?.let { PetSettings.fromJson(it) } }
    val scope = rememberCoroutineScope()
    val update: ((PetSettings) -> PetSettings) -> Unit = { f ->
        scope.launch { prefs.updatePetSettingsJson { old -> f(PetSettings.fromJson(old)).toJson() } }
    }
    return PetPrefsState(prefs, enabled, settings) to update
}

/**
 * Settings → Pets: on/off, the pet gallery (live previews: tap = it says its name, hold = its signature move, the gear
 * opens [onEditPet]), size and opacity, behaviour, outside AntiGem (over other apps), and battery / smoothness (presets
 * or each value by hand).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PetsSettingsScreen(
    onEditPet: (PetKind) -> Unit,
    onEditPack: (String) -> Unit = {},
    onCloseSettings: () -> Unit = {},
    onOpenStore: () -> Unit = {},
    /** Kept by the caller, so coming back from a pet's page or the store returns to the same place. */
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState()
) {
    val (state, update) = rememberPetPrefs()
    val s = state.settings ?: return
    val scope = rememberCoroutineScope()
    val hidden by PetSession.hidden.collectAsState()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val cardColor = ai.antigem.theme.AppColors.card
    val accent = MaterialTheme.colorScheme.primary

    // a lazy list: opening the page builds only what is on screen (the pet cards, previews and settings below are
    // built as they scroll in), so the page opens at once
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(16.dp)) {
        item(key = "top") { Column {
            // ----- on / off, with the current pet -----
            Surface(shape = RoundedCornerShape(18.dp), color = cardColor, modifier = Modifier.fillMaxWidth()) {
                val onTogglePet: (Boolean) -> Unit = { on ->
                    scope.launch {
                        state.prefs.setGemmyEnabled(on)
                        state.prefs.setHasSeenGemmyIntro(true) // decided here: no need for the intro dialog anymore
                    }
                    if (on) PetSession.hidden.value = false
                }
                Row(
                    Modifier.searchableSetting(SettingsSection.PETS, L.pets.settings.showPet, hint = L.pets.settings.showPetSub, keywords = "gemmy companion buddy animal")
                        .padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp).toggleRowSemantics(state.enabled, onTogglePet),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(96.dp)
                            .background(Brush.radialGradient(listOf(accent.copy(alpha = 0.18f), Color.Transparent)), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        PetPreview(
                            s.kind, s.look(), zoom = 0.95f, modifier = Modifier.alpha(if (state.enabled) 1f else 0.4f),
                            packId = s.packId.takeIf { s.usesPack }, packLook = s.packLook(), workAnim = s.workAnim
                        )
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        Text(L.pets.settings.showPet, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text(L.pets.settings.showPetSub, fontSize = 12.sp, lineHeight = 16.sp, color = muted)
                    }
                    Switch(
                        checked = state.enabled,
                        onCheckedChange = onTogglePet,
                        modifier = Modifier.mergedIntoRow()
                    )
                }
            }
            if (hidden && state.enabled) {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.1f)).padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(L.pets.settings.hiddenNow, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { PetSession.hidden.value = false }) { Text(L.pets.settings.showNow) }
                }
            }

        } }
        item(key = "gallery") { Column {
            // ----- the gallery -----
            SectionTitle(L.pets.settings.choose, L.pets.settings.chooseSub)
            StoreBanner(cardColor, onOpenStore)
            Spacer(Modifier.height(10.dp))
        } }
        itemsIndexed(PetKind.drawn.chunked(2), key = { i, _ -> "pets$i" }) { row, pair -> Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEachIndexed { col, k ->
                    PetCard(
                        startDelayMs = 350L + (row * 2 + col) * 70L,
                        kind = k,
                        look = s.look(k),
                        selected = k == s.kind,
                        cardColor = cardColor,
                        onUse = { update { it.copy(kind = k) } },
                        onEdit = { onEditPet(k) },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
        } }
        item(key = "packs") { Column {
            // ----- picture pets (pet packs) -----
            PicturePetsSection(s, cardColor, update, onEditPack, onCloseSettings)
        } }
        item(key = "settings") { Column {
            // ----- size & look -----
            SectionTitle(L.pets.settings.sizeLook)
            Surface(shape = RoundedCornerShape(16.dp), color = cardColor, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    SearchableSetting(SettingsSection.PETS, L.pets.settings.size, keywords = "pet bigger smaller scale") {
                        SliderRow(
                            title = L.pets.settings.size,
                            value = s.size,
                            range = PetSettings.SIZES,
                            steps = 9,
                            label = { "%.1f×".format(it) },
                            onDone = { v -> update { it.copy(size = (v * 10f).roundToInt() / 10f) } }
                        )
                    }
                    SearchableSetting(SettingsSection.PETS, L.pets.settings.opacity, keywords = "pet transparent fade") {
                        SliderRow(
                            title = L.pets.settings.opacity,
                            value = s.opacity,
                            range = PetSettings.OPACITIES,
                            steps = 12,
                            label = { "${(it * 100).roundToInt()}%" },
                            onDone = { v -> update { it.copy(opacity = v) } }
                        )
                    }
                }
            }

            // ----- behaviour -----
            SectionTitle(L.pets.settings.behaviour)
            Surface(shape = RoundedCornerShape(16.dp), color = cardColor, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    SearchableSetting(SettingsSection.PETS, L.pets.settings.activity, keywords = "pet activity idle animations") {
                        ChoiceRow(
                            title = L.pets.settings.activity,
                            options = listOf(L.common.off, L.pets.settings.activityRare, L.pets.settings.activityNormal, L.pets.settings.activityOften),
                            selected = s.activity,
                            onSelect = { i -> update { it.copy(activity = i) } }
                        )
                    }
                    RowDivider()
                    SearchableSetting(SettingsSection.PETS, L.pets.settings.wander, hint = L.pets.settings.wanderSub, keywords = "pet walk move roam") {
                        SwitchRow(L.pets.settings.wander, L.pets.settings.wanderSub, s.wander) { v -> update { it.copy(wander = v) } }
                    }
                    RowDivider()
                    SearchableSetting(SettingsSection.PETS, L.pets.settings.sleepAfter, keywords = "pet idle nap timeout") {
                        ChoiceRow(
                            title = L.pets.settings.sleepAfter,
                            options = PetSettings.SLEEP_AFTER.map { secondsLabel(it) },
                            selected = PetSettings.SLEEP_AFTER.indexOf(s.sleepAfterS),
                            onSelect = { i -> update { it.copy(sleepAfterS = PetSettings.SLEEP_AFTER[i]) } }
                        )
                    }
                    RowDivider()
                    SearchableSetting(SettingsSection.PETS, L.pets.settings.speech, keywords = "pet talk text lines") {
                        SwitchRow(L.pets.settings.speech, null, s.speech) { v -> update { it.copy(speech = v) } }
                    }
                    if (s.speech) {
                        Box(Modifier.searchableSetting(SettingsSection.PETS, L.pets.settings.bubbleTime, keywords = "pet speech duration seconds").padding(horizontal = 14.dp)) {
                            SliderRow(
                                title = L.pets.settings.bubbleTime,
                                value = s.bubbleTime,
                                range = 0.5f..2.5f,
                                steps = 7,
                                label = { "${(it * 4f).roundToInt() / 4f}×" },
                                onDone = { v -> update { it.copy(bubbleTime = (v * 4f).roundToInt() / 4f) } }
                            )
                        }
                    }
                    RowDivider()
                    SearchableSetting(SettingsSection.PETS, L.pets.settings.agentReact, hint = L.pets.settings.agentReactSub, keywords = "pet working celebrate") {
                        SwitchRow(L.pets.settings.agentReact, L.pets.settings.agentReactSub, s.agentReact) { v -> update { it.copy(agentReact = v) } }
                    }
                    RowDivider()
                    SearchableSetting(SettingsSection.PETS, L.pets.settings.effects, hint = L.pets.settings.effectsSub, keywords = "pet particles hearts sparkles") {
                        SwitchRow(L.pets.settings.effects, L.pets.settings.effectsSub, s.effects) { v -> update { it.copy(effects = v) } }
                    }
                    RowDivider()
                    SearchableSetting(SettingsSection.PETS, L.pets.settings.haptics, keywords = "pet buzz haptic") {
                        SwitchRow(L.pets.settings.haptics, null, s.haptics) { v -> update { it.copy(haptics = v) } }
                    }
                    RowDivider()
                    SearchableSetting(SettingsSection.PETS, L.pets.settings.hideKeyboard, hint = L.pets.settings.hideKeyboardSub, keywords = "pet keyboard input") {
                        SwitchRow(L.pets.settings.hideKeyboard, L.pets.settings.hideKeyboardSub, s.hideWithKeyboard) { v -> update { it.copy(hideWithKeyboard = v) } }
                    }
                }
            }

            // ----- outside AntiGem: over the home screen and other apps -----
            SectionTitle(L.pets.settings.outside)
            OutsideCard(s, cardColor, update)

            // ----- battery & smoothness -----
            SectionTitle(L.pets.settings.power, L.pets.settings.powerSub)
            Surface(
                shape = RoundedCornerShape(16.dp), color = cardColor,
                modifier = Modifier.searchableSetting(SettingsSection.PETS, L.pets.settings.power, hint = L.pets.settings.powerSub, keywords = "fps frame rate cpu saver").fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp)) {
                    val power = s.power
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PetPower.entries.forEach { p ->
                            FilterChip(selected = power == p, onClick = { update { it.withPower(p) } }, label = { Text(powerName(p)) })
                        }
                        if (power == null) FilterChip(selected = true, onClick = {}, label = { Text(L.pets.settings.custom) })
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when (power) {
                            PetPower.SAVER -> L.pets.settings.saverSub
                            PetPower.BALANCED -> L.pets.settings.balancedSub
                            PetPower.LIVELY -> L.pets.settings.livelySub
                            PetPower.ALWAYS -> L.pets.settings.alwaysSub
                            null -> L.pets.settings.customSub
                        },
                        fontSize = 12.sp, lineHeight = 16.sp, color = muted
                    )
                    if (s.restAfterS == 0) {
                        Spacer(Modifier.height(8.dp))
                        val warn = ai.antigem.theme.AppColors.warning
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(warn.copy(alpha = 0.12f)).padding(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(Icons.Outlined.Warning, null, tint = warn, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(L.pets.settings.alwaysWarning(s.idleFps), fontSize = 12.5.sp, lineHeight = 17.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    ChipsBlock(
                        title = L.pets.settings.goStill,
                        options = PetSettings.REST_AFTER.map { secondsLabel(it) },
                        selected = PetSettings.REST_AFTER.indexOf(s.restAfterS),
                        onSelect = { i -> update { it.copy(restAfterS = PetSettings.REST_AFTER[i]) } }
                    )
                    ChipsBlock(
                        title = L.pets.settings.idleFps,
                        options = PetSettings.IDLE_FPS.map { L.pets.settings.fps(it) },
                        selected = PetSettings.IDLE_FPS.indexOf(s.idleFps),
                        onSelect = { i -> update { it.copy(idleFps = PetSettings.IDLE_FPS[i]) } }
                    )
                    ChipsBlock(
                        title = L.pets.settings.moveFps,
                        options = PetSettings.MOVE_FPS.map { if (it == 0) L.pets.settings.screenRate else L.pets.settings.fps(it) },
                        selected = PetSettings.MOVE_FPS.indexOf(s.moveFps),
                        onSelect = { i -> update { it.copy(moveFps = PetSettings.MOVE_FPS[i]) } }
                    )
                    WorkAnimBlock(s, update)
                }
            }

            Spacer(Modifier.height(10.dp))
            TextButton(
                onClick = { update { PetSettings(kind = it.kind, looks = it.looks, packId = it.packId, packLooks = it.packLooks) } },
                modifier = Modifier.searchableSetting(SettingsSection.PETS, L.pets.settings.restoreDefaults, keywords = "reset pet settings").align(Alignment.CenterHorizontally)
            ) { Text(L.pets.settings.restoreDefaults) }
            Spacer(Modifier.height(24.dp))
        } }
    }
}

/**
 * Outside AntiGem: the pet also over the home screen and other apps (PetFloating), always or only while an agent works.
 * Needs "Display over other apps" (checked again whenever this page comes back from Android's settings).
 */
@Composable
private fun OutsideCard(s: PetSettings, cardColor: Color, update: ((PetSettings) -> PetSettings) -> Unit) {
    val context = LocalContext.current
    var canDraw by remember { mutableStateOf(android.provider.Settings.canDrawOverlays(context)) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) canDraw = android.provider.Settings.canDrawOverlays(context) }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val openOverlaySettings = {
        runCatching {
            context.startActivity(
                android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${context.packageName}"))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        Unit
    }
    Surface(shape = RoundedCornerShape(16.dp), color = cardColor, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 4.dp)) {
            SearchableSetting(SettingsSection.PETS, L.pets.settings.showOutside, hint = L.pets.settings.showOutsideSub, keywords = "pet overlay home screen") {
                SwitchRow(L.pets.settings.showOutside, L.pets.settings.showOutsideSub, s.outside) { v ->
                    update { it.copy(outside = v) }
                    if (v && !canDraw) openOverlaySettings()
                }
            }
            if (s.outside && !canDraw) {
                val warn = ai.antigem.theme.AppColors.warning
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(warn.copy(alpha = 0.12f))
                        .padding(start = 10.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Warning, null, tint = warn, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(L.pets.settings.needsOverlay, fontSize = 12.5.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = openOverlaySettings) { Text(L.common.allow) }
                }
            }
            if (s.outside) {
                RowDivider()
                ChoiceRow(
                    title = L.pets.settings.showOutsideWhen,
                    options = listOf(L.common.always, L.pets.settings.whileAgentWorks),
                    selected = s.outsideWhen,
                    onSelect = { i -> update { it.copy(outsideWhen = i) } }
                )
                Text(
                    if (s.outsideWhen == PetSettings.OUTSIDE_WORKING) L.pets.settings.whileAgentWorksSub else L.pets.settings.alwaysOutsideSub,
                    fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp)
                )
                RowDivider()
                SearchableSetting(SettingsSection.PETS, L.pets.settings.outsideDoubleTap, keywords = "pet outside action gesture") {
                    ChoiceRow(
                        title = L.pets.settings.outsideDoubleTap,
                        options = listOf(L.pets.settings.tapNothing, L.pets.settings.tapFloat, L.pets.settings.tapApp),
                        selected = s.outsideDoubleTap,
                        onSelect = { i -> update { it.copy(outsideDoubleTap = i) } }
                    )
                }
                Text(
                    if (s.outsideDoubleTap == PetSettings.TAP_NOTHING) L.pets.settings.tapNothingSub else L.pets.settings.tapChatSub,
                    fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp)
                )
            }
        }
    }
}

/** One pet in the gallery: live preview, name, what it is, Use / In use, and a gear for its own page. */
@Composable
private fun PetCard(
    startDelayMs: Long,
    kind: PetKind,
    look: PetLook,
    selected: Boolean,
    cardColor: Color,
    onUse: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(16.dp)
    // only the cards on screen move: one scrolled out of view holds its pose and costs nothing
    var visible by remember { mutableStateOf(false) }
    Column(
        modifier
            .clip(shape)
            .background(if (selected) accent.copy(alpha = 0.1f) else cardColor)
            .border(if (selected) BorderStroke(1.5.dp, accent) else BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)), shape)
            .onGloballyPositioned { c ->
                val b = c.boundsInWindow()
                val v = b.height > 1f && b.width > 1f
                if (v != visible) visible = v
            }
            .padding(bottom = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.fillMaxWidth().height(110.dp)) {
            PetPreview(kind, look, zoom = 1.05f, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 0.dp), live = visible, startDelayMs = startDelayMs)
            IconButton(onClick = onEdit, modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).align(Alignment.TopEnd).size(36.dp)) {
                Icon(Icons.Outlined.Settings, contentDescription = L.pets.settings.customize, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
            }
            if (selected) {
                Icon(
                    Icons.Filled.CheckCircle, contentDescription = L.pets.settings.inUse, tint = accent,
                    modifier = Modifier.align(Alignment.TopStart).padding(9.dp).size(18.dp)
                )
            }
        }
        Text(look.name(kind), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(kind.tag, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        if (selected) {
            Text(
                L.pets.settings.inUse, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = accent,
                modifier = Modifier.height(32.dp).padding(top = 7.dp)
            )
        } else {
            OutlinedButton(onClick = onUse, modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).height(32.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp)) {
                Text(L.pets.settings.use, fontSize = 12.5.sp)
            }
        }
    }
}

/**
 * One pet's own page: a big live preview with "Try it" buttons for every reaction, what it is, Use, its name, colors
 * (live mini previews) and its extra option (tails, axe, bell).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PetEditScreen(kind: PetKind) {
    val (state, update) = rememberPetPrefs()
    val s = state.settings ?: return
    val look = s.look(kind)
    val name = look.name(kind)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val cardColor = ai.antigem.theme.AppColors.card
    val accent = MaterialTheme.colorScheme.primary
    val controller = rememberPetPreviewController()
    var thinking by remember(kind) { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().bouncyVerticalScroll(rememberScrollState()).padding(16.dp)) {
        // ----- the stage -----
        Box(
            Modifier
                .fillMaxWidth()
                .height(250.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.16f), accent.copy(alpha = 0.03f)))),
            contentAlignment = Alignment.BottomCenter
        ) {
            PetPreview(kind, look, zoom = 2.2f, controller = controller, modifier = Modifier.padding(bottom = 4.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text(L.pets.settings.tryIt, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = muted)
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TryChip("👋", L.pets.settings.tryHi) { controller.wave() }
            TryChip("👆", L.pets.settings.tryTap) { controller.tap() }
            TryChip(kind.specialEmoji, kind.specialLabel(look)) { controller.special() }
            TryChip(kind.treatEmoji, L.pets.common.treat) { controller.treat() }
            TryChip("🤔", if (thinking) L.pets.settings.tryStopThinking else L.pets.settings.tryThink, selected = thinking) { thinking = controller.toggleThinking() }
            TryChip("🎉", L.common.done) { controller.celebrate() }
            TryChip("💃", L.components.floatingMascot.dance) { controller.dance() }
            TryChip("🌀", L.pets.settings.trySpin) { controller.spin() }
            TryChip("😴", L.components.floatingMascot.nap) { controller.nap() }
            TryChip("💫", L.pets.settings.tryDizzy) { controller.dizzy() }
            TryChip("😤", L.pets.settings.tryAngry) { controller.angry() }
        }

        Spacer(Modifier.height(16.dp))
        Text(kind.about, fontSize = 13.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(12.dp))
        if (s.kind == kind) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, null, tint = accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(L.pets.settings.isYourPet(name), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = accent)
            }
        } else {
            Button(onClick = { update { it.copy(kind = kind) } }, modifier = Modifier.fillMaxWidth()) { Text(L.pets.settings.useName(name)) }
        }

        // ----- name -----
        SectionTitle(L.common.name)
        var nick by remember(kind) { mutableStateOf(look.nickname) }
        LaunchedEffect(nick) {
            if (nick == look.nickname) return@LaunchedEffect
            delay(450)
            update { it.withLook(kind, it.look(kind).copy(nickname = nick.take(24))) }
        }
        OutlinedTextField(
            value = nick,
            onValueChange = { nick = it.take(24) },
            singleLine = true,
            placeholder = { Text(kind.displayName) },
            supportingText = { Text(L.pets.settings.nicknameHint(kind.displayName)) },
            modifier = Modifier.fillMaxWidth()
        )

        // ----- colors -----
        SectionTitle(L.pets.settings.colors)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            kind.lookNames.forEachIndexed { i, label ->
                val sel = look.palette == i
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (sel) accent.copy(alpha = 0.12f) else cardColor)
                        .border(if (sel) BorderStroke(1.5.dp, accent) else BorderStroke(1.dp, Color.Transparent), RoundedCornerShape(14.dp))
                        .clickable { update { it.withLook(kind, it.look(kind).copy(palette = i)) } }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    PetPreview(kind, look.copy(palette = i), zoom = 0.62f, interactive = false, showBubble = false, haptics = false)
                    Text(label, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }

        // ----- its extra option -----
        val optionLabel = kind.optionLabel
        if (optionLabel != null) {
            SectionTitle(optionLabel)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                kind.optionValues.forEachIndexed { i, v ->
                    FilterChip(
                        selected = look.option(kind) == i,
                        onClick = { update { it.withLook(kind, it.look(kind).copy(option = i)) } },
                        label = { Text(v) }
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        TextButton(
            onClick = {
                nick = ""
                update { it.copy(looks = it.looks - kind) }
            },
            modifier = Modifier.align(Alignment.CenterHorizontally)
        ) { Text(L.pets.settings.resetLook) }
        Spacer(Modifier.height(24.dp))
    }
}

// ---- small building blocks ----

@Composable
private fun SectionTitle(title: String, sub: String? = null) {
    Spacer(Modifier.height(20.dp))
    Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    if (sub != null) Text(sub, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun RowDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 14.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}

@Composable
private fun SwitchRow(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.semantics { role = Role.Switch; toggleableState = ToggleableState(checked) }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (sub != null) Text(sub, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.mergedIntoRow())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceRow(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEachIndexed { i, o -> FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(o, fontSize = 12.5.sp) }) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipsBlock(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEachIndexed { i, o -> FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(o, fontSize = 12.5.sp) }) }
    }
    Spacer(Modifier.height(8.dp))
}

/** A slider that shows its value while dragging and saves once, when let go. */
@Composable
private fun SliderRow(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    label: (Float) -> String,
    onDone: (Float) -> Unit
) {
    var draft by remember(value) { mutableFloatStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(label(draft), fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        }
        Slider(value = draft, onValueChange = { draft = it }, onValueChangeFinished = { onDone(draft) }, valueRange = range, steps = steps)
    }
}

@Composable
private fun TryChip(emoji: String, label: String, selected: Boolean = false, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text("$emoji  $label", fontSize = 12.5.sp) }
    )
}

private fun secondsLabel(s: Int): String = when {
    s <= 0 -> L.common.never
    s < 60 -> L.pets.settings.secondsShort(s)
    else -> L.pets.settings.minutesShort(s / 60)
}

private fun powerName(p: PetPower): String = when (p) {
    PetPower.SAVER -> L.pets.settings.saver
    PetPower.BALANCED -> L.pets.settings.balanced
    PetPower.LIVELY -> L.pets.settings.lively
    PetPower.ALWAYS -> L.pets.settings.always
}

// ================================================================================================ picture pets

/** Picture pets: the packs on this phone (cards), Import (a .zip: dsh-Go pack or Codex pet) and Make with AI. */
@Composable
private fun PicturePetsSection(
    s: PetSettings,
    cardColor: Color,
    update: ((PetSettings) -> PetSettings) -> Unit,
    onEditPack: (String) -> Unit,
    onCloseSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val packs by ai.antigem.ui.components.pet.pack.PetPacks.packs.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ai.antigem.ui.components.pet.pack.PetPacks.ImportResult?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var showAi by remember { mutableStateOf(false) }
    val picker = rememberFilePickerLauncher(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberFilePickerLauncher
        busy = true
        scope.launch {
            try {
                result = ai.antigem.ui.components.pet.pack.PetPacks.importUri(context, uri)
            } catch (e: ai.antigem.ui.components.pet.pack.PackError) {
                failure = e.message
            } catch (e: Throwable) {
                failure = e.message ?: e.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    SectionTitle(L.pets.packs.title, L.pets.packs.titleSub)
    packs.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            pair.forEach { p ->
                PackCard(
                    info = p,
                    name = s.packLook(p.id).nickname.trim().ifEmpty { p.name },
                    selected = s.kind == PetKind.PACK && s.packId == p.id,
                    cardColor = cardColor,
                    onUse = { update { it.withPack(p.id) } },
                    onEdit = { onEditPack(p.id) },
                    modifier = Modifier.weight(1f)
                )
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PackAction(
            emoji = "📦", title = L.pets.packs.importPack, sub = L.pets.packs.importSub, cardColor = cardColor, busy = busy,
            modifier = Modifier.searchableSetting(SettingsSection.PETS, L.pets.packs.importPack, hint = L.pets.packs.importSub, keywords = "zip picture codex").weight(1f)
        ) { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
        PackAction(
            emoji = "✨", title = L.pets.packs.makeWithAi, sub = L.pets.packs.makeWithAiSub, cardColor = cardColor, busy = false,
            modifier = Modifier.searchableSetting(SettingsSection.PETS, L.pets.packs.makeWithAi, hint = L.pets.packs.makeWithAiSub, keywords = "create draw agent picture").weight(1f)
        ) { showAi = true }
    }

    result?.let { r ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { result = null },
            title = { Text(L.pets.packs.imported(r.info.name)) },
            text = {
                Column {
                    Text(L.pets.packs.statsLine(r.info.animations, r.info.frames, "%.1f".format(r.info.bakedBytes / 1048576.0)), fontSize = 13.sp)
                    if (r.warnings.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(L.pets.packs.notes, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        r.warnings.take(8).forEach { Text("• $it", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (r.warnings.size > 8) Text("…", fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    update { it.withPack(r.info.id) }
                    result = null
                }) { Text(L.pets.settings.useName(r.info.name)) }
            },
            dismissButton = { TextButton(onClick = { result = null }) { Text(L.common.close) } }
        )
    }
    failure?.let { f ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { failure = null },
            title = { Text(L.pets.packs.importFailedTitle) },
            text = { Text(f, fontSize = 13.sp) },
            confirmButton = { TextButton(onClick = { failure = null }) { Text(L.common.close) } }
        )
    }
    if (showAi) MakePetWithAiDialog(onDismiss = { showAi = false }, onStarted = {
        showAi = false
        onCloseSettings()
    })
}

/** A pack's thumbnail (its first idle picture), decoded off the main thread. */
@Composable
private fun PackThumb(file: java.io.File?, pixelArt: Boolean, modifier: Modifier) {
    val img by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, file?.path, file?.lastModified()) {
        value = file?.let { f ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { android.graphics.BitmapFactory.decodeFile(f.path)?.asImageBitmapCompat() }.getOrNull() }
        }
    }
    val bmp = img
    if (bmp != null) {
        androidx.compose.foundation.Image(
            bitmap = bmp, contentDescription = null, modifier = modifier,
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            filterQuality = if (pixelArt) androidx.compose.ui.graphics.FilterQuality.None else androidx.compose.ui.graphics.FilterQuality.Low
        )
    } else {
        Box(modifier, contentAlignment = Alignment.Center) { Text("🐾", fontSize = 34.sp) }
    }
}

private fun android.graphics.Bitmap.asImageBitmapCompat(): androidx.compose.ui.graphics.ImageBitmap = asImageBitmap()

@Composable
private fun PackCard(
    info: ai.antigem.ui.components.pet.pack.PackInfo,
    name: String,
    selected: Boolean,
    cardColor: Color,
    onUse: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(if (selected) accent.copy(alpha = 0.1f) else cardColor)
            .border(if (selected) BorderStroke(1.5.dp, accent) else BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)), shape)
            .clickable(onClick = onEdit)
            .padding(bottom = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.fillMaxWidth().height(110.dp)) {
            PackThumb(info.thumb, info.pixelArt, Modifier.align(Alignment.Center).size(84.dp))
            IconButton(onClick = onEdit, modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).align(Alignment.TopEnd).size(36.dp)) {
                Icon(Icons.Outlined.Settings, contentDescription = L.pets.settings.customize, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
            }
            if (selected) {
                Icon(
                    Icons.Filled.CheckCircle, contentDescription = L.pets.settings.inUse, tint = accent,
                    modifier = Modifier.align(Alignment.TopStart).padding(9.dp).size(18.dp)
                )
            }
        }
        Text(name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp))
        Text(
            info.author.takeIf { it.isNotBlank() }?.let { L.pets.packs.by(it) } ?: L.pets.packs.kindTag,
            fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
        Spacer(Modifier.height(8.dp))
        if (selected) {
            Text(
                L.pets.settings.inUse, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = accent,
                modifier = Modifier.height(32.dp).padding(top = 7.dp)
            )
        } else {
            OutlinedButton(onClick = onUse, modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).height(32.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp)) {
                Text(L.pets.settings.use, fontSize = 12.5.sp)
            }
        }
    }
}

@Composable
private fun PackAction(emoji: String, title: String, sub: String, cardColor: Color, busy: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(cardColor)
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)), shape)
            .clickable(enabled = !busy, onClick = onClick)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (busy) androidx.compose.material3.CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
        else Text(emoji, fontSize = 24.sp)
        Spacer(Modifier.height(4.dp))
        Text(if (busy) L.pets.packs.importing else title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(sub, fontSize = 11.5.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** What picture pets do while an agent works (Full / Calm / Still), and why they are still now if they are. */
@Composable
private fun WorkAnimBlock(s: PetSettings, update: ((PetSettings) -> PetSettings) -> Unit) {
    ChipsBlock(
        title = L.pets.packs.workAnim,
        options = listOf(L.pets.packs.workFull, L.pets.packs.workCalm, L.pets.packs.workStill),
        selected = s.workAnim,
        onSelect = { i -> update { it.copy(workAnim = i) } }
    )
    Text(
        when (s.workAnim) {
            0 -> L.pets.packs.workFullSub
            2 -> L.pets.packs.workStillSub
            else -> L.pets.packs.workCalmSub
        },
        fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    val reason = remember { ai.antigem.ui.components.pet.pack.PackPower.reason() }
    if (reason != null) {
        Spacer(Modifier.height(4.dp))
        Text(
            L.pets.packs.stillNow(
                when (reason) {
                    "saver" -> L.pets.packs.reasonSaver
                    "animations" -> L.pets.packs.reasonAnimations
                    else -> L.pets.packs.reasonHot
                }
            ),
            fontSize = 12.sp, lineHeight = 16.sp, color = ai.antigem.theme.AppColors.warning
        )
    }
}

/** The prompt for an agent with pet_mcp: what the user wants, and how to make it well. Sent to the AI: English on purpose. */
private fun petPrompt(idea: String): String =
    "Make me a floating pet for AntiGem with the pet_mcp tools: ${idea.trim().ifEmpty { "a cute original little animal" }}.\n" +
        "Read pet_format first. Draw it yourself (pixel-art text grids or SVG are fine), with at least idle, thinking, working, " +
        "notification (waiting for me), attention (done), error, sleeping and tapLeft/tapRight/tickle animations, plus a few AntiGem " +
        "lines and moves. Use pet_create, look at the preview picture it returns, fix anything that looks wrong with pet_update, " +
        "then show me a few states with pet_play. Keep it original (no existing characters)."

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MakePetWithAiDialog(onDismiss: () -> Unit, onStarted: () -> Unit) {
    val context = LocalContext.current
    val vm = remember(context) { ai.antigem.ui.chat.ChatViewModelHolder.get(context.applicationContext as android.app.Application) }
    val enabled by vm.enabledAgents.collectAsState()
    val agents = remember(enabled) {
        listOf(ai.antigem.domain.model.AgentKind.CLAUDE, ai.antigem.domain.model.AgentKind.CODEX, ai.antigem.domain.model.AgentKind.OPENCODE, ai.antigem.domain.model.AgentKind.DSH, ai.antigem.domain.model.AgentKind.KIRO, ai.antigem.domain.model.AgentKind.AGY)
            .filter { it in enabled }
    }
    var agent by remember(agents) { mutableStateOf(agents.firstOrNull()) }
    var idea by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L.pets.packs.aiTitle) },
        text = {
            Column {
                OutlinedTextField(
                    value = idea,
                    onValueChange = { idea = it.take(400) },
                    label = { Text(L.pets.packs.aiIdea) },
                    placeholder = { Text(L.pets.packs.aiIdeaHint) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                if (agents.size > 1) {
                    Text(L.pets.packs.aiAgent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        agents.forEach { a ->
                            FilterChip(selected = agent == a, onClick = { agent = a }, label = { Text(ai.antigem.data.homescreen.HomeIcons.agentLabel(a), fontSize = 12.sp) })
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(L.pets.packs.aiNeedsMcp, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Button(enabled = agent != null, onClick = {
                val a = agent ?: return@Button
                vm.startNewChat(a)
                vm.currentConversation.value?.id?.let { id ->
                    vm.setDraft(id, androidx.compose.ui.text.input.TextFieldValue(petPrompt(idea)))
                }
                vm.requestViewMode("CHAT")
                onStarted()
            }) { Text(L.pets.packs.aiStart) }
        },
        dismissButton = {
            TextButton(onClick = {
                copied = ai.antigem.data.clipboard.SafeClipboard.copy(context, "AntiGem pet prompt", petPrompt(idea))
            }) { Text(if (copied) L.common.copied else L.pets.packs.aiCopy) }
        }
    )
}

/**
 * A picture pet's own page: the live pet with Try-it chips for every state and reaction, what it is (author, licence,
 * memory, notes), Use, its name, colours (the pack's looks plus a custom hue / saturation / brightness), motion (speed,
 * size, mirror), what each state shows, Export and Delete.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PackEditScreen(packId: String, onGone: () -> Unit = {}) {
    val (state, update) = rememberPetPrefs()
    val s = state.settings ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val packs by ai.antigem.ui.components.pet.pack.PetPacks.packs.collectAsState()
    val info = packs.firstOrNull { it.id == packId }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val cardColor = ai.antigem.theme.AppColors.card
    val accent = MaterialTheme.colorScheme.primary
    if (info == null) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { Text(L.pets.packs.missing, color = muted) }
        return
    }
    val look = s.packLook(packId)
    val name = look.nickname.trim().ifEmpty { info.name }
    val controller = rememberPetPreviewController()
    var thinking by remember(packId) { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var exported by remember { mutableStateOf<String?>(null) }
    val setLook: (ai.antigem.ui.components.pet.pack.PackLook) -> Unit = { l -> update { it.withPackLook(packId, l) } }
    val saver = rememberFilePickerLauncher(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberFilePickerLauncher
        scope.launch {
            exported = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { ai.antigem.ui.components.pet.pack.PetPacks.exportZip(packId, it) }
                L.pets.packs.exportDone
            }.getOrElse { it.message ?: it.javaClass.simpleName }
        }
    }

    Column(Modifier.fillMaxSize().bouncyVerticalScroll(rememberScrollState()).padding(16.dp)) {
        // ----- the stage -----
        Box(
            Modifier
                .fillMaxWidth()
                .height(250.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.16f), accent.copy(alpha = 0.03f)))),
            contentAlignment = Alignment.BottomCenter
        ) {
            PetPreview(PetKind.PACK, zoom = 2.2f, controller = controller, modifier = Modifier.padding(bottom = 4.dp), packId = packId, packLook = look, workAnim = s.workAnim)
        }
        Spacer(Modifier.height(10.dp))
        Text(L.pets.settings.tryIt, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = muted)
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TryChip("👋", L.pets.settings.tryHi) { controller.wave() }
            TryChip("👈", L.pets.packs.tapLeft) { controller.tapSide(-1) }
            TryChip("👉", L.pets.packs.tapRight) { controller.tapSide(1) }
            TryChip("🤭", L.pets.packs.tickle) { controller.spin() }
            TryChip(info.treat, L.pets.common.treat) { controller.treat() }
            TryChip("✨", info.specialName.ifEmpty { L.pets.packs.special }) { controller.special() }
            TryChip("🤔", if (thinking) L.pets.settings.tryStopThinking else L.pets.settings.tryThink, selected = thinking) { thinking = controller.toggleThinking() }
            TryChip("💃", L.components.floatingMascot.dance) { controller.dance() }
            TryChip("😴", L.components.floatingMascot.nap) { controller.nap() }
            TryChip("💫", L.pets.settings.tryDizzy) { controller.dizzy() }
            TryChip("😤", L.pets.settings.tryAngry) { controller.angry() }
        }
        Spacer(Modifier.height(8.dp))
        Text(L.pets.packs.tryStates, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = muted)
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ai.antigem.ui.components.pet.pack.PackStates.ALL.forEach { st ->
                FilterChip(
                    selected = false,
                    onClick = { controller.play(st, 6000L) },
                    label = { Text(stateName(st) + if (st in info.states) "" else " ↩", fontSize = 12.5.sp) }
                )
            }
        }

        // ----- what it is -----
        Spacer(Modifier.height(16.dp))
        Surface(shape = RoundedCornerShape(16.dp), color = cardColor, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text(info.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                val who = listOfNotNull(info.author.takeIf { it.isNotBlank() }?.let { L.pets.packs.by(it) }, info.license.takeIf { it.isNotBlank() }).joinToString(" · ")
                if (who.isNotEmpty()) Text(who, fontSize = 12.5.sp, color = muted)
                if (info.about.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(info.about, fontSize = 13.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.height(6.dp))
                Text(L.pets.packs.statsLine(info.animations, info.frames, "%.1f".format(info.bakedBytes / 1048576.0)), fontSize = 12.5.sp, color = muted)
                Text(L.pets.packs.statsLine2(info.cells, if (info.pixelArt) L.pets.packs.pixelArt else L.pets.packs.smoothArt), fontSize = 12.5.sp, color = muted)
                if (info.source.startsWith("https://")) {
                    TextButton(onClick = {
                        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(info.source)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(L.pets.packs.source, fontSize = 12.5.sp) }
                }
                if (info.warnings.isNotEmpty()) {
                    var open by remember { mutableStateOf(false) }
                    TextButton(onClick = { open = !open }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                        Text(L.pets.packs.notesCount(info.warnings.size), fontSize = 12.5.sp)
                    }
                    if (open) info.warnings.forEach { Text("• $it", fontSize = 12.sp, lineHeight = 16.sp, color = muted) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (s.kind == PetKind.PACK && s.packId == packId) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, null, tint = accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(L.pets.settings.isYourPet(name), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = accent)
            }
        } else {
            Button(onClick = { update { it.withPack(packId) } }, modifier = Modifier.fillMaxWidth()) { Text(L.pets.settings.useName(name)) }
        }

        // ----- name -----
        SectionTitle(L.common.name)
        var nick by remember(packId) { mutableStateOf(look.nickname) }
        LaunchedEffect(nick) {
            if (nick == look.nickname) return@LaunchedEffect
            delay(450)
            update { it.withPackLook(packId, it.packLook(packId).copy(nickname = nick.take(24))) }
        }
        OutlinedTextField(
            value = nick,
            onValueChange = { nick = it.take(24) },
            singleLine = true,
            placeholder = { Text(info.name) },
            supportingText = { Text(L.pets.settings.nicknameHint(info.name)) },
            modifier = Modifier.fillMaxWidth()
        )

        // ----- colours -----
        SectionTitle(L.pets.settings.colors)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = look.look == 0, onClick = { setLook(look.copy(look = 0)) }, label = { Text(L.pets.packs.original) })
            info.looks.forEachIndexed { i, n -> FilterChip(selected = look.look == i + 1, onClick = { setLook(look.copy(look = i + 1)) }, label = { Text(n) }) }
        }
        Surface(shape = RoundedCornerShape(16.dp), color = cardColor, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                SliderRow(L.pets.packs.hue, look.hue, -180f..180f, 23, { "${it.roundToInt()}°" }) { v -> setLook(look.copy(hue = (v / 15f).roundToInt() * 15f)) }
                SliderRow(L.pets.packs.saturation, look.sat, 0f..2f, 19, { "${(it * 100).roundToInt()}%" }) { v -> setLook(look.copy(sat = (v * 10f).roundToInt() / 10f)) }
                SliderRow(L.pets.packs.brightness, look.bright, -0.5f..0.5f, 9, { "${(it * 100).roundToInt()}" }) { v -> setLook(look.copy(bright = (v * 10f).roundToInt() / 10f)) }
                if (look.customColor) {
                    TextButton(onClick = { setLook(look.copy(hue = 0f, sat = 1f, bright = 0f)) }) { Text(L.pets.packs.resetColor) }
                }
            }
        }

        // ----- motion -----
        SectionTitle(L.pets.packs.motion)
        Surface(shape = RoundedCornerShape(16.dp), color = cardColor, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(vertical = 4.dp)) {
                Box(Modifier.padding(horizontal = 14.dp)) {
                    SliderRow(L.pets.packs.speed, look.speed, 0.25f..3f, 10, { "%.2f×".format(it) }) { v -> setLook(look.copy(speed = (v * 4f).roundToInt() / 4f)) }
                }
                Box(Modifier.padding(horizontal = 14.dp)) {
                    SliderRow(L.pets.settings.size, look.size, 0.5f..2f, 14, { "%.1f×".format(it) }) { v -> setLook(look.copy(size = (v * 10f).roundToInt() / 10f)) }
                }
                RowDivider()
                SwitchRow(L.pets.packs.mirror, null, look.mirror) { v -> setLook(look.copy(mirror = v)) }
            }
        }

        // ----- what each state shows -----
        SectionTitle(L.pets.packs.statesTitle, L.pets.packs.statesSub)
        Surface(shape = RoundedCornerShape(16.dp), color = cardColor, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                ai.antigem.ui.components.pet.pack.PackStates.ALL.forEach { st ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stateName(st), fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(
                            if (st in info.states) L.pets.packs.own else L.pets.packs.borrowed,
                            fontSize = 12.sp, color = if (st in info.states) accent else muted
                        )
                    }
                }
            }
        }

        // ----- share / remove -----
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { saver.launch("$packId.zip") }, modifier = Modifier.weight(1f)) { Text(L.pets.packs.export) }
            OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.weight(1f)) { Text(L.pets.packs.delete, color = ai.antigem.theme.AppColors.danger) }
        }
        exported?.let { Text(it, fontSize = 12.sp, color = muted, modifier = Modifier.padding(top = 6.dp)) }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmDelete) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(L.pets.packs.deleteConfirm(name)) },
            text = { Text(L.pets.packs.deleteSub, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        ai.antigem.ui.components.pet.pack.PetPacks.delete(packId)
                        update { if (it.kind == PetKind.PACK && it.packId == packId) it.copy(kind = PetKind.GEMMY) else it }
                        onGone()
                    }
                }) { Text(L.pets.packs.delete, color = ai.antigem.theme.AppColors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(L.common.cancel) } }
        )
    }
}

private fun stateName(st: String): String = when (st) {
    "idle" -> L.pets.packs.stIdle
    "thinking" -> L.pets.packs.stThinking
    "working" -> L.pets.packs.stWorking
    "juggling" -> L.pets.packs.stJuggling
    "sweeping" -> L.pets.packs.stSweeping
    "notification" -> L.pets.packs.stNotification
    "attention" -> L.pets.packs.stAttention
    "error" -> L.pets.packs.stError
    "carrying" -> L.pets.packs.stCarrying
    "sleeping" -> L.pets.packs.stSleeping
    "waking" -> L.pets.packs.stWaking
    else -> st
}

/** The Pet Store's door at the top of the gallery: more pets made by the community, how many updates wait. */
@Composable
private fun StoreBanner(cardColor: Color, onOpen: () -> Unit) {
    val packs by ai.antigem.ui.components.pet.pack.PetPacks.packs.collectAsState()
    val catalogs by ai.antigem.ui.components.pet.pack.PetStore.catalogs.collectAsState()
    val sources by ai.antigem.ui.components.pet.pack.PetStore.sources.collectAsState()
    val updates = ai.antigem.ui.components.pet.pack.PetStore.all(catalogs, sources)
        .count { ai.antigem.ui.components.pet.pack.PetStore.stateOf(it, packs) == ai.antigem.ui.components.pet.pack.PetStore.State.UPDATE }
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.18f), cardColor)))
            .border(BorderStroke(1.dp, accent.copy(alpha = 0.3f)), shape)
            .clickable(onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("🛍️", fontSize = 26.sp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(L.pets.store.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                if (updates > 0) L.pets.store.bannerUpdates(updates) else L.pets.store.bannerSub,
                fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(L.pets.store.open, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = accent)
    }
}
