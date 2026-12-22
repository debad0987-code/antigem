package ai.antigem.ui.onboarding

import ai.antigem.data.local.LocalEnvironmentManager
import ai.antigem.data.preferences.TerminalLauncherManager
import ai.antigem.data.updater.AppUpdateInfo
import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import ai.antigem.theme.AppColors
import ai.antigem.theme.themeWallpaper
import ai.antigem.ui.chat.ChatViewModel
import ai.antigem.ui.components.PermissionUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.launch

/**
 * The setup's pages in order. [number]: its place in "Step x of 5" (0: not counted). The server / PC page is part of
 * the Linux step (it is the other answer to "where do the agents run").
 */
enum class SetupStep(val number: Int) { WELCOME(0), PERMISSIONS(1), LINUX(2), SERVER(2), AGENTS(3), LOOK(4), SAFETY(5), DONE(0) }

private const val TOTAL_STEPS = 5

/**
 * The first-launch setup, one full screen with one page at a time (never dialogs on top of each other):
 * Welcome (with the language button) → 1 Permissions → 2 Linux environment (or a server / PC) → 3 Agents →
 * 4 Make it yours (theme, Gemmy, Terminal icon) → 5 Stay safe (the security check) → You're all set.
 *
 * Pages slide in the direction of travel (back slides the other way); the bar on top fills as steps are done. Back
 * goes to the page before, except while installing (nothing can leave an install halfway) and in the security quiz.
 * Every answer is kept as it is given ([FirstSetup]), so a setup closed halfway opens again on the same page. The
 * choices are applied when the last page is confirmed: the agents start, Gemmy and the Terminal icon are set, and the
 * questions meant for people who used the app before (Gemmy intro, Terminal icon, security review) are marked as done.
 * Nothing else pops up while it is open (MainActivity's start-up queue waits for [FirstSetup.done]).
 *
 * [updateInfo]: a newer app version, shown as a card on the welcome page; [onOpenUpdate] opens the update dialog.
 * [onFinished]: the setup is done; with where the agents run (Settings opens on the server / PC page for those).
 */
@Composable
fun OnboardingHost(
    viewModel: ChatViewModel,
    updateInfo: AppUpdateInfo?,
    onOpenUpdate: () -> Unit,
    onFinished: (FirstSetup.Linux?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = viewModel.authPreferences

    var step by remember { mutableStateOf(resumeStep(context)) }
    var forward by remember { mutableStateOf(true) }
    var linux by remember { mutableStateOf(FirstSetup.linux) }
    var agents by remember {
        val initial = FirstSetup.agents.ifEmpty { setOf(AgentKind.AGY, AgentKind.KIRO) }
        if (FirstSetup.agents.isEmpty()) FirstSetup.setAgents(initial)
        mutableStateOf(initial)
    }
    var gemmy by remember { mutableStateOf(FirstSetup.gemmy) }
    var terminalIcon by remember { mutableStateOf(FirstSetup.terminalIcon) }
    var terminalStyle by remember { mutableStateOf(FirstSetup.terminalStyle) }
    var safety by remember { mutableStateOf(FirstSetup.safety) }
    var retakeSafety by remember { mutableStateOf(false) }
    var safetyAtIntro by remember { mutableStateOf(true) }
    var installing by remember { mutableStateOf(false) }
    var finishing by remember { mutableStateOf(false) }
    var languageOpen by rememberSaveable { mutableStateOf(false) }
    val themeMode by viewModel.themeMode.collectAsState()
    val unsupported = remember { LocalEnvironmentManager.isUnsupported32BitDevice() }

    fun go(to: SetupStep) {
        forward = to.ordinal > step.ordinal
        step = to
        FirstSetup.saveStep(to.name)
    }

    fun setLinux(value: FirstSetup.Linux) {
        linux = value
        FirstSetup.setLinux(value)
    }

    val previous: SetupStep? = when (step) {
        SetupStep.WELCOME -> null
        SetupStep.PERMISSIONS -> SetupStep.WELCOME
        SetupStep.LINUX -> SetupStep.PERMISSIONS
        SetupStep.SERVER -> SetupStep.LINUX
        SetupStep.AGENTS -> if (linux == FirstSetup.Linux.SERVER || linux == FirstSetup.Linux.PC) SetupStep.SERVER else SetupStep.LINUX
        SetupStep.LOOK -> SetupStep.AGENTS
        SetupStep.SAFETY -> SetupStep.LOOK
        SetupStep.DONE -> SetupStep.SAFETY
    }
    // no way back while installing, in the middle of the security quiz, or once the app is opening
    val canGoBack = previous != null && !installing && !finishing &&
        !(step == SetupStep.SAFETY && (safety == null || retakeSafety) && !safetyAtIntro)
    val back: (() -> Unit)? = if (canGoBack) ({ previous?.let { go(it) } }) else null
    BackHandler(enabled = back != null && !languageOpen) { back?.invoke() }

    fun finish() {
        if (finishing) return
        finishing = true
        scope.launch {
            val chosen = agents.ifEmpty { setOf(AgentKind.AGY, AgentKind.KIRO) }
            prefs.setGemmyEnabled(gemmy)
            prefs.setHasSeenGemmyIntro(true)
            prefs.setTerminalLauncherEnabled(terminalIcon)
            prefs.setTerminalLauncherStyle(terminalStyle)
            prefs.setHasSeenTerminalLauncherOnboarding(true)
            TerminalLauncherManager.applyLauncherSetting(context, terminalIcon, terminalStyle)
            prefs.setHasCompletedSecurityReview(true)
            // the agents (and with them the local server) start now
            viewModel.applyAgents(chosen)
            FirstSetup.finish()
            onFinished(linux)
        }
    }

    val stepLabel = "${L.onboarding.host.stepOfTotal(step.number, TOTAL_STEPS)} · ${titleOf(step)}"

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val glow by animateColorAsState(
            (if (step == SetupStep.DONE) AppColors.success else MaterialTheme.colorScheme.primary).copy(alpha = 0.10f),
            tween(600),
            label = "setupGlow"
        )
        Box(
            Modifier
                .fillMaxSize()
                // the picked theme's wallpaper behind every page, as behind the chat (tapping a theme on "Make it yours"
                // shows it at once); nothing for a theme without one
                .themeWallpaper()
                .background(Brush.verticalGradient(listOf(glow, Color.Transparent, Color.Transparent)))
        ) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                AnimatedVisibility(
                    visible = step.number > 0,
                    enter = fadeIn(tween(300)) + expandVertically(tween(300, easing = EnterEasing)),
                    exit = fadeOut(tween(200)) + shrinkVertically(tween(260, easing = ExitEasing))
                ) {
                    SetupStepBar(step = step.number, total = TOTAL_STEPS, label = stepLabel, onBack = back)
                }
                val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        // forward: the new page comes from the end side; back: from the start side (mirrored in RTL)
                        val dir = (if (forward) 1 else -1) * (if (rtl) -1 else 1)
                        (slideInHorizontally(tween(380, easing = EnterEasing)) { dir * it / 3 } + fadeIn(tween(300, delayMillis = 70))) togetherWith
                            (slideOutHorizontally(tween(260, easing = ExitEasing)) { -dir * it / 4 } + fadeOut(tween(180)))
                    },
                    label = "setupStep",
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) { shown ->
                    // TalkBack says which page this is when it slides in
                    val pane = if (shown.number > 0) L.onboarding.host.stepOfTotal(shown.number, TOTAL_STEPS) + " · " + titleOf(shown) else titleOf(shown)
                    Box(Modifier.fillMaxSize().semantics { paneTitle = pane }) {
                        when (shown) {
                            SetupStep.WELCOME -> WelcomeStep(
                                updateInfo = updateInfo,
                                onOpenUpdate = onOpenUpdate,
                                onOpenLanguage = { languageOpen = true },
                                onNext = { go(SetupStep.PERMISSIONS) }
                            )

                            SetupStep.PERMISSIONS -> PermissionsStep {
                                // as when the old permissions screen closed: the background service may run now
                                ai.antigem.data.service.AntiGemService.start(context, fromForeground = true)
                                ai.antigem.data.local.LocalServerManager.autoStartOnAppLaunch(context)
                                go(SetupStep.LINUX)
                            }

                            SetupStep.LINUX -> LinuxSetupStep(
                                authPreferences = prefs,
                                standalone = false,
                                onDone = { setLinux(it); go(SetupStep.AGENTS) },
                                onServerOrPc = { go(SetupStep.SERVER) },
                                onSkip = { setLinux(FirstSetup.Linux.SKIPPED); go(SetupStep.AGENTS) },
                                onInstallingChange = { installing = it }
                            )

                            SetupStep.SERVER -> ServerOrPcStep(
                                unsupported = unsupported,
                                onChoose = { setLinux(it); go(SetupStep.AGENTS) },
                                onSkip = { setLinux(FirstSetup.Linux.SKIPPED); go(SetupStep.AGENTS) }
                            )

                            SetupStep.AGENTS -> AgentsStep(
                                selected = agents,
                                onSelect = { agents = it; FirstSetup.setAgents(it) },
                                waitingForPlace = linux != FirstSetup.Linux.INSTALLED && linux != FirstSetup.Linux.CHROOT,
                                onNext = { go(SetupStep.LOOK) }
                            )

                            SetupStep.LOOK -> LookStep(
                                themeMode = themeMode,
                                onThemeMode = { viewModel.setThemeMode(it) },
                                gemmy = gemmy,
                                onGemmy = { gemmy = it; FirstSetup.setGemmy(it) },
                                terminalIcon = terminalIcon,
                                terminalStyle = terminalStyle,
                                onTerminal = { on, style ->
                                    terminalIcon = on
                                    terminalStyle = style
                                    FirstSetup.setTerminalIcon(on, style)
                                },
                                onNext = { go(SetupStep.SAFETY) }
                            )

                            SetupStep.SAFETY -> {
                                val done = safety
                                if (done != null && !retakeSafety) {
                                    SafetyDoneStep(done, onNext = { go(SetupStep.DONE) }, onRetake = { retakeSafety = true; safetyAtIntro = true })
                                } else {
                                    SecurityReviewFlow(
                                        continueLabel = L.common.continueText,
                                        onComplete = { passed ->
                                            val result = if (passed) FirstSetup.Safety.PASSED else FirstSetup.Safety.SKIPPED
                                            safety = result
                                            FirstSetup.setSafety(result)
                                            retakeSafety = false
                                            scope.launch { prefs.setHasCompletedSecurityReview(true) }
                                            go(SetupStep.DONE)
                                        },
                                        onBackFromIntro = { if (retakeSafety) retakeSafety = false else go(SetupStep.LOOK) },
                                        onIntroShown = { safetyAtIntro = it }
                                    )
                                }
                            }

                            SetupStep.DONE -> DoneStep(
                                linux = linux,
                                agents = agents,
                                gemmy = gemmy,
                                terminalIcon = terminalIcon,
                                safety = safety,
                                finishing = finishing,
                                onFinish = { finish() }
                            )
                        }
                    }
                }
            }
            // over the welcome page (the setup's own sheet, not another window)
            LanguagePickerSheet(visible = languageOpen, onDismiss = { languageOpen = false })
        }
    }
}

private fun titleOf(step: SetupStep): String = when (step) {
    SetupStep.PERMISSIONS -> L.common.permissions
    SetupStep.LINUX -> L.onboarding.host.titleLinux
    SetupStep.SERVER -> L.onboarding.host.titleServer
    SetupStep.AGENTS -> L.onboarding.host.titleAgents
    SetupStep.LOOK -> L.onboarding.steps.lookTitle
    SetupStep.SAFETY -> L.onboarding.host.titleSafety
    SetupStep.WELCOME -> L.onboarding.steps.welcomeTitle
    SetupStep.DONE -> L.settings.fullScreenLocalToolsInstaller.youreAllSet
}

/**
 * The page to open on: where the setup was left, moved back to the first page whose answer is missing (a setup closed
 * halfway, or something changed meanwhile, e.g. notifications turned off).
 */
private fun resumeStep(context: android.content.Context): SetupStep {
    val saved = FirstSetup.savedStep()?.let { s -> SetupStep.entries.firstOrNull { it.name == s } } ?: return SetupStep.WELCOME
    return when {
        saved.ordinal > SetupStep.PERMISSIONS.ordinal && !PermissionUtils.hasNotificationPermission(context) -> SetupStep.PERMISSIONS
        saved.ordinal > SetupStep.SERVER.ordinal && FirstSetup.linux == null -> SetupStep.LINUX
        saved.ordinal > SetupStep.AGENTS.ordinal && FirstSetup.agents.isEmpty() -> SetupStep.AGENTS
        saved == SetupStep.DONE && FirstSetup.safety == null -> SetupStep.SAFETY
        else -> saved
    }
}
