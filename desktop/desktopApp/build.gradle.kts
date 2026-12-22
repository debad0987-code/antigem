import ai.antigem.build.bridgeVersion
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm")
    alias(libs.plugins.kotlin.serialization)
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose") version "1.13.0"
}

val hostSkikoTarget: String = run {
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase()
    val osName = when {
        os.contains("mac") || os.contains("darwin") -> "macos"
        os.contains("win") -> "windows"
        else -> "linux"
    }
    val archName = when {
        arch == "aarch64" || arch == "arm64" -> "arm64"
        else -> "x64"
    }
    "$osName-$archName"
}

configurations.configureEach {
    // ui-skiko-desktop pulls all-platform Skiko runtimes (~45 MB); keep desktop builds host-scoped.
    exclude(group = "org.jetbrains.skiko", module = "skiko-awt-runtime-all")
}

kotlin {
    jvmToolchain(21)
    sourceSets.named("main") {
        kotlin.srcDir("../../app/src/main/java/ai/antigem")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/data/remote/core")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/data/remote")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/data/render")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/data/memory")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/data/teams")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/ui/agents")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/data/agent")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/data/devicelink")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/theme")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/i18n")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/ui/foundation")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/ui/components")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/ui/chat")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/ui/drawer")
        kotlin.srcDir("../../app/src/main/java/ai/antigem/ui/navigation")
        kotlin.include(
            "AppViewMode.kt",
            "LinkWire.kt", "LinkOwner.kt", "Pairing.kt", "PairingReview.kt", "Nearby.kt", "PeerChannels.kt",
            "LinkedServices.kt", "HostPermissions.kt", "HostPermissionsPage.kt",
            "AgentChatBackend.kt", "RunningCommand.kt", "ChatSessionStore.kt", "PromptText.kt",
            "HiddenChats.kt", "PinnedChatsStore.kt", "TeamModels.kt",
            "queue/QueueFiles.kt", "queue/MessageQueueManager.kt", "queue/QueueLimits.kt",
            "opencode/JsonHelpers.kt", "claude/BridgeUnreachable.kt",
            "codex/CodexBridgeClient.kt", "codex/CodexChatBackend.kt", "codex/CodexProviders.kt",
            "codex/CodexSettings.kt", "codex/CodexTranscript.kt",
            "MemoryPage.kt", "SlashCommandItem.kt", "AgentUninstallInfo.kt",
            "ai/**", "BridgeProtocol.kt", "TransportPolicy.kt", "LocalDirectProxySelector.kt", "HostFileUri.kt",
            "hubws/HubProtoJson.kt", "hubws/HubProtoSchema.kt", "hubws/HubWebSocket.kt",
            "hubws/WebSocketGrpcClient.kt",
            "RenderComponent.kt", "ChemNotation.kt",
            "AppTheme.kt", "Color.kt", "Type.kt", "EtaAppearance.kt", "ThemeState.kt",
            "ThemeFonts.kt", "ChatType.kt", "FontValidation.kt", "FontScale.kt", "UiEffects.kt",
            "LanguageLocals.kt",
            "PlatformUiSlots.kt",
            "ChatBackdropCore.kt", "ChatCircleButton.kt", "ChatActionIcons.kt", "WaveDivider.kt",
            "UiA11y.kt", "AgentBrand.kt", "MessageInk.kt", "ChatMenu.kt", "ChatMenuHost.kt",
            "StemKind.kt", "MemoryBlocks.kt", "FileLinkTypes.kt", "MarkdownGap.kt", "MarkdownParser.kt",
            "CodeHighlight.kt", "DiffHighlight.kt", "ToolCardText.kt", "ToolOutputPreview.kt",
            "ConversationExportCore.kt",
            "AgentStatusDot.kt",
            "ComposerCommands.kt", "StopGenerationDialog.kt", "ChatFrameMetrics.kt", "ChatHeaderFrame.kt", "FeedWindow.kt", "WindowedChatFeed.kt",
            "ConversationOrder.kt", "PromptNavigatorCore.kt",
            "HistoryRows.kt", "HistorySnapshot.kt", "HistoryListState.kt", "HistorySearchCore.kt",
            "NavigationCore.kt", "HistoryListAnchor.kt",
        )
    }
    sourceSets.named("test") {
        resources.srcDir("../../app/src/test/resources")
        val hub = "ai/antigem/data/remote/core/hubws"
        kotlin.srcDir("../../app/src/test/java/$hub")
        kotlin.srcDir("../../app/src/test/java/ai/antigem/domain/model")
        kotlin.srcDir("../../app/src/test/java/ai/antigem/domain/chat")
        kotlin.srcDir("../../app/src/test/java/ai/antigem/data/agent/queue")
        kotlin.srcDir("../../app/src/test/java/ai/antigem/data/devicelink")
        kotlin.srcDir("../../app/src/test/java/ai/antigem/theme")
        kotlin.srcDir("../../app/src/test/java/ai/antigem/ui/components")
        kotlin.srcDir("../../app/src/test/java/ai/antigem/ui/chat")
        kotlin.srcDir("../../app/src/test/java/ai/antigem/ui/drawer")
        kotlin.srcDir("../../app/src/test/java/ai/antigem/ui/navigation")
        kotlin.include(
            "LinkWireTest.kt", "PairingTest.kt", "NearbyTest.kt", "PeerChannelsTest.kt", "LinkedServicesTest.kt", "HostPermissionsTest.kt",
            "MessageQueueManagerTest.kt", "QueueFilesTest.kt",
            "ai/**", "HubProtoJsonTest.kt", "WireProtocolTest.kt",
            "ChatModelCompatibilityTest.kt", "NumberedLinesTest.kt", "TrajectoryIdleTest.kt",
            "TrajectoryToolExposureTest.kt", "TrajectoryToolImagesTest.kt", "TrajectoryStepTypesTest.kt",
            "EtaAppearanceTest.kt", "EtaPaletteTest.kt", "ChatRenderingTest.kt", "ChatMenuPositionTest.kt", "FeedWindowTest.kt", "ComposerCommandsTest.kt",
            "MarkdownGapTest.kt", "FootnoteTest.kt", "CodeBlockPreviewTest.kt", "DiffAndDetailsTest.kt", "ToolCardTextTest.kt",
            "MarkdownParserAndSafetyTest.kt",
            "HistoryPaneTest.kt", "HistorySnapshotTest.kt", "NavigationCoreTest.kt",
        )
    }
}

val generateBridgeVersion = tasks.register("generateBridgeVersion") {
    val source = rootProject.layout.projectDirectory.file("../version.json")
    val target = layout.buildDirectory.file("generated/compatibility/bridge-version.txt")
    inputs.file(source)
    outputs.file(target)
    doLast { target.get().asFile.writeText(bridgeVersion(source.asFile)) }
}

tasks.processResources {
    from(generateBridgeVersion)
    from("../../app/src/main/res/font") {
        include("jetbrains_mono_regular.ttf", "jetbrains_mono_bold.ttf")
        into("fonts")
    }
    from("../../app/src/main/res/drawable-nodpi") {
        include("agent_logo_*.png")
        into("logos")
    }
    from("../../app/src/main/assets/licenses") {
        into("licenses")
    }
}

val composeDesktopVersion = "1.13.0"
val miuixVersion = libs.versions.miuix.get()

dependencies {
    implementation(project(":i18n-core"))
    implementation(project(":wire-proto"))
    implementation(project(":chat-models"))
    implementation(project(":chat-engine"))
    implementation("org.jmdns:jmdns:3.6.5")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.ibm.icu:icu4j:76.1")
    implementation("org.jetbrains.compose.desktop:desktop-jvm:$composeDesktopVersion")
    implementation("org.jetbrains.compose.ui:ui-desktop:$composeDesktopVersion")
    implementation("org.jetbrains.compose.foundation:foundation-desktop:$composeDesktopVersion")
    implementation("org.jetbrains.skiko:skiko-awt-runtime-$hostSkikoTarget:0.156.1")
    implementation("org.jetbrains.compose.material3:material3-desktop:$composeDesktopVersion")
    implementation("org.jetbrains.compose.material:material-icons-extended-desktop:1.7.3")
    implementation("top.yukonga.miuix.kmp:miuix-core-desktop:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-ui-desktop:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-icons-symbol-desktop:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-squircle-desktop:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-material-desktop:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-glass-desktop:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-blur-desktop:$miuixVersion")
    implementation("androidx.navigationevent:navigationevent-compose-desktop:${libs.versions.navigationEvent.get()}")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:${libs.versions.coroutines.get()}")
    implementation(libs.kotlinx.serialization.json)
    implementation("net.java.dev.jna:jna:5.17.0")
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation("org.jetbrains.compose.ui:ui-test-junit4-desktop:$composeDesktopVersion")
    testImplementation("com.google.jimfs:jimfs:1.3.0")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.0")
}

// A temporary Go test binary changes on every opt-in cross-language run.
tasks.test {
    inputs.property("deviceLinkFixture", providers.environmentVariable("DL03_GO_TEST").orElse(""))
}

compose.desktop {
    application {
        mainClass = "ai.antigem.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "AntiGem"
            // Development packaging only. Desktop releases will have their own version policy.
            packageVersion = "1.0.0"
            macOS {
                bundleID = "ai.antigem.desktop"
            }
        }
    }
}
