package ai.antigem.data.local

import ai.antigem.data.agent.AgentPreferences
import ai.antigem.data.devicelink.*
import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import android.content.Context
import android.os.Environment
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.AgyBridgeService
import ai.antigem.data.local.chroot.ChrootManager
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

sealed class LocalServerStatus {
    object Idle : LocalServerStatus()
    object Starting : LocalServerStatus()
    data class Running(val startTimeMs: Long = System.currentTimeMillis()) : LocalServerStatus()
    object Stopping : LocalServerStatus()
    data class Stopped(val exitCode: Int? = null, val stopTimeMs: Long = System.currentTimeMillis()) :
        LocalServerStatus()

    data class Error(val message: String) : LocalServerStatus()
}

object LocalServerManager {

    private const val TAG = "LocalServerManager"

    private val _status = MutableStateFlow<LocalServerStatus>(LocalServerStatus.Idle)
    val status: StateFlow<LocalServerStatus> = _status.asStateFlow()

    /** The SSH-managed remote server reports through the same status flow, so the existing UI needs no change. */
    internal fun publishRemoteStatus(status: LocalServerStatus) {
        _status.value = status
    }

    private val _serverSession = MutableStateFlow<LocalPtySession?>(null)
    val serverSession: StateFlow<LocalPtySession?> = _serverSession.asStateFlow()

    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var exitObserverJob: Job? = null
    @Volatile private var activeJob: Job? = null
    private val operationLock = Mutex()
    private var localContext: Context? = null
    @Volatile private var recoveryEnabled = false

    private fun stopKey(context: Context) =
        if (ChrootManager.isActive(context)) "chroot_manually_stopped" else "manually_stopped"

    private fun manuallyStopped(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(stopKey(context), false)

    private fun rememberStop(context: Context, stopped: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(stopKey(context), stopped).apply()
    }

    // A cancelled blocking HTTP call or PTY launch may still be finishing. Wait for it before
    // touching the session again, and let a user action supersede a pending foreground check.
    @Synchronized
    private fun submitLocal(operation: suspend () -> Unit): Job {
        activeJob?.cancel()
        return managerScope.launch(start = CoroutineStart.LAZY) {
            operationLock.withLock {
                ensureActive()
                try {
                    operation()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    ensureActive()
                    Log.e(TAG, "Local server operation failed", failure)
                    _status.value = LocalServerStatus.Error(failure.message ?: L.local.serverManager.operationFailed)
                }
            }
        }.also {
            activeJob = it
            it.start()
        }
    }

    // Track whether auto-start has already run during the lifetime of this app process
    @Volatile private var hasInitialAutoStarted = false

    private const val PREFS_NAME = "local_server_prefs"
    private const val KEY_BRIDGE_LAST_UPDATE_TIME = "bridge_last_update_time"
    /** The command the Ubuntu chroot's bridge was last started with (a running one is reused only with the same). */
    private const val KEY_CHROOT_BRIDGE_COMMAND = "chroot_bridge_command"

    fun hasServerScript(context: Context): Boolean {
        // the chroot gets this app's Linux bridge at every start (ChrootManager.start)
        if (ChrootManager.isActive(context)) return true
        val binBridge = File(LocalEnvironmentManager.getBinDir(context), "agy_ide_bridge")
        if (binBridge.exists()) return true
        return try {
            context.assets.list("bin")?.contains(BRIDGE_ASSET) == true
        } catch (_: Exception) {
            false
        }
    }

    /** The IDE bridge is shipped xz-compressed (see compressAgyIdeBridge in app/build.gradle.kts). */
    private const val BRIDGE_ASSET = "agy_ide_bridge.xz"

    /** Opens assets/bin/[assetName], decompressing it on the fly when it is an .xz file. */
    private fun openBinAsset(context: Context, assetName: String): java.io.InputStream {
        val raw = context.assets.open("bin/$assetName")
        // Both extraction and the refresh comparison must see the same shebang and fallback paths.
        if (assetName in BUNDLED_SCRIPTS && context.packageName != "ai.antigem") {
            val script = raw.bufferedReader().use { it.readText() }
            return script.replace("/data/data/ai.antigem", "/data/data/${context.packageName}").byteInputStream()
        }
        return if (assetName.endsWith(".xz")) org.tukaani.xz.XZInputStream(java.io.BufferedInputStream(raw, 64 * 1024)) else raw
    }

    private fun extractAssetToBin(
        context: Context,
        binDir: File,
        assetName: String,
        targetFileName: String = assetName
    ) {
        val targetFile = File(binDir, targetFileName)
        openBinAsset(context, assetName).use { input ->
            val tempFile = File(binDir, "$targetFileName.tmp")
            tempFile.outputStream().use { output ->
                input.copyTo(output)
            }
            tempFile.setExecutable(true, false)
            tempFile.setReadable(true, false)
            if (targetFile.exists()) {
                targetFile.delete()
            }
            tempFile.renameTo(targetFile)
            targetFile.setExecutable(true, false)
            targetFile.setReadable(true, false)
        }
    }

    /** The helper scripts shipped in assets/bin (copied from scripts/<name>.sh by copyScriptsToAssets in app/build.gradle.kts). */
    private val BUNDLED_SCRIPTS = setOf("backup_bootstrap", "backup_chats", "restore_chats", "backup_projects", "restore_projects", "git_clone")

    /**
     * Puts this APK's copy of the helper script [name] in bin/ when it is missing or differs. Settings → Backups can run
     * one right after an app update or a rootfs restore, before a server start unpacked the new ones: an old script
     * would get arguments it does not know.
     */
    internal fun ensureBundledScript(context: Context, name: String) {
        if (name !in BUNDLED_SCRIPTS) return
        try {
            val bytes = openBinAsset(context, name).use { it.readBytes() }
            val binDir = LocalEnvironmentManager.getBinDir(context)
            val target = File(binDir, name)
            if (target.isFile && target.length() == bytes.size.toLong() && target.readBytes().contentEquals(bytes)) return
            if (!binDir.exists()) binDir.mkdirs()
            extractAssetToBin(context, binDir, name)
        } catch (e: Exception) {
            Log.w(TAG, "$name asset not refreshed", e)
        }
    }

    /** Unpacks the IDE bridge (and the helper scripts) after an app update. Also called by TermuxRelocation: the bridge holds the fast .deb relocator its hooks run. */
    private val bridgeUnpackLock = Any()

    @Volatile private var linkWindow: Job? = null
    private var cachedLinkBridge: File? = null

    // Explicit UI lease only. Never run the Termux installer, shell, Downloads copy or chroot here.
    internal suspend fun <T> withDeviceLink(
        context: Context, binding: LinkBinding, port: Int, bind: String, current: () -> Boolean, use: suspend LinkSession.() -> T,
    ): T {
        val app = context.applicationContext
        val window = currentCoroutineContext().job
        return try {
            LinkOwner.bind(binding, current, {
                linkWindow = window
                if (ChrootManager.isActive(app)) throw LinkFailure(LinkFault.UNSUPPORTED)
                if (activeJob?.isActive == true || _serverSession.value?.isExited?.value == false ||
                    _status.value is LocalServerStatus.Starting || _status.value is LocalServerStatus.Running
                ) throw LinkFailure(LinkFault.BUSY)
                val state = File(app.noBackupFilesDir, "device-link")
                // Same compressed bridge as the normal launcher. Avoid a writable shell prefix.
                val binary = cachedLinkBridge?.takeIf { it.isFile && it.canExecute() }
                    ?: extractLinkBridge(app, window).also { cachedLinkBridge = it }
                window.ensureActive()
                LinkLaunch(binary, state, port, bind).start(binding)
            }, use)
        } finally {
            if (linkWindow === window) linkWindow = null
        }
    }

    private fun extractLinkBridge(app: Context, window: Job): File {
        val dir = File(app.codeCacheDir, "device-link")
        if (!dir.isDirectory && !dir.mkdirs()) throw LinkFailure(LinkFault.UNAVAILABLE)
        val binary = File(dir, "agy_ide_bridge")
        val temp = File.createTempFile("bridge", ".tmp", dir)
        try {
            openBinAsset(app, BRIDGE_ASSET).use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        window.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                    }
                }
            }
            if (!temp.setExecutable(true, true) || !temp.renameTo(binary)) throw LinkFailure(LinkFault.UNAVAILABLE)
            return binary
        } finally {
            temp.delete()
        }
    }

    internal fun ensureBridgeBinary(context: Context) = synchronized(bridgeUnpackLock) { unpackBridgeIfNeeded(context) }

    private fun unpackBridgeIfNeeded(context: Context) {
        val binDir = LocalEnvironmentManager.getBinDir(context)
        val bridgeFile = File(binDir, "agy_ide_bridge")
        val backupFile = File(binDir, "backup_bootstrap")
        val backupChatsFile = File(binDir, "backup_chats")
        val restoreChatsFile = File(binDir, "restore_chats")
        val backupProjectsFile = File(binDir, "backup_projects")
        val restoreProjectsFile = File(binDir, "restore_projects")
        val gitCloneFile = File(binDir, "git_clone")

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastSavedUpdate = prefs.getLong(KEY_BRIDGE_LAST_UPDATE_TIME, 0L)
        val packageInfo = try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
        } catch (_: Exception) {
            null
        }
        val currentAppUpdateTime = packageInfo?.lastUpdateTime ?: 0L

        val needsCopy =
            !bridgeFile.exists() || !backupFile.exists() || !backupChatsFile.exists() || !restoreChatsFile.exists() || !backupProjectsFile.exists() || !restoreProjectsFile.exists() || !gitCloneFile.exists() || (currentAppUpdateTime > 0L && currentAppUpdateTime != lastSavedUpdate)

        if (needsCopy) {
            try {
                if (!binDir.exists()) {
                    binDir.mkdirs()
                }
                extractAssetToBin(context, binDir, BRIDGE_ASSET, "agy_ide_bridge")
                try {
                    extractAssetToBin(context, binDir, "backup_bootstrap")
                } catch (e: Exception) {
                    Log.w(TAG, "backup_bootstrap asset not extracted", e)
                }
                try {
                    extractAssetToBin(context, binDir, "backup_chats")
                } catch (e: Exception) {
                    Log.w(TAG, "backup_chats asset not extracted", e)
                }
                try {
                    extractAssetToBin(context, binDir, "restore_chats")
                } catch (e: Exception) {
                    Log.w(TAG, "restore_chats asset not extracted", e)
                }
                try {
                    extractAssetToBin(context, binDir, "backup_projects")
                } catch (e: Exception) {
                    Log.w(TAG, "backup_projects asset not extracted", e)
                }
                try {
                    extractAssetToBin(context, binDir, "restore_projects")
                } catch (e: Exception) {
                    Log.w(TAG, "restore_projects asset not extracted", e)
                }
                try {
                    extractAssetToBin(context, binDir, "git_clone")
                } catch (e: Exception) {
                    Log.w(TAG, "git_clone asset not extracted", e)
                }

                // Also copy agy_ide_bridge to public Downloads folder for user access
                saveBridgeToDownloads(context)

                if (currentAppUpdateTime > 0L) {
                    prefs.edit().putLong(KEY_BRIDGE_LAST_UPDATE_TIME, currentAppUpdateTime).apply()
                }
                Log.d(TAG, "[ServerManager] Successfully extracted assets to ${binDir.absolutePath}")
            } catch (e: Exception) {
                Log.e(TAG, "[ServerManager] Failed to extract assets from bin/", e)
            }
        }
    }

    /**
     * Copies agy_ide_bridge executable to the device's public Download folder.
     */
    fun saveBridgeToDownloads(context: Context): File? {
        return try {
            val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!downloadDir.exists()) downloadDir.mkdirs()
            val destFile = File(downloadDir, "agy_ide_bridge")
            val binDir = LocalEnvironmentManager.getBinDir(context)
            val bridgeFile = File(binDir, "agy_ide_bridge")

            if (bridgeFile.exists() && bridgeFile.length() > 0) {
                bridgeFile.copyTo(destFile, overwrite = true)
            } else {
                openBinAsset(context, BRIDGE_ASSET).use { input ->
                    destFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
            destFile.setExecutable(true, false)
            destFile.setReadable(true, false)
            Log.d(TAG, "[ServerManager] agy_ide_bridge saved to Downloads: ${destFile.absolutePath}")
            destFile
        } catch (e: Exception) {
            Log.e(TAG, "[ServerManager] Failed to save agy_ide_bridge to Downloads", e)
            null
        }
    }

    /** The command that starts this phone's bridge (also shown, token hidden, on Settings → Troubleshoot). */
    internal fun resolveServerCommand(context: Context): String? {
        val authPrefs = AuthPreferences(context)
        // the chroot is a plain Linux system with its own agent paths (Where agents run → Agent paths); blank = where
        // each agent's own installer puts it in the chroot's home
        val isChroot = ChrootManager.isActive(context)
        val bridgeCmd = if (isChroot) {
            authPrefs.getChrootBridgeBinSync().trim().ifBlank { ChrootManager.BRIDGE_IN_CHROOT }
        } else {
            authPrefs.getAgyBridgeBinaryPathSync().trim().ifBlank { AuthPreferences.DEFAULT_BRIDGE_BINARY_PATH }
        }
        val agyCmd = if (isChroot) authPrefs.getChrootAgyBinSync().trim().ifBlank { ai.antigem.data.remote.RemoteServerManager.DEFAULT_AGY_BIN }
            else authPrefs.getAgyBinaryPathSync().trim().ifBlank { AuthPreferences.DEFAULT_AGY_BINARY_PATH }

        val token = authPrefs.getSecurityTokenSync()
        val bridgePort = try {
            java.net.URI(AuthPreferences.currentBridgeHttpUrl).port.takeIf { it > 0 } ?: ai.antigem.BuildConfig.BRIDGE_PORT
        } catch (_: Exception) {
            ai.antigem.BuildConfig.BRIDGE_PORT
        }
        val hubPort = try {
            java.net.URI(AuthPreferences.currentHubUrl).port.takeIf { it > 0 } ?: ai.antigem.BuildConfig.HUB_PORT
        } catch (_: Exception) {
            ai.antigem.BuildConfig.HUB_PORT
        }
        val tzOffset = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000

        val binParam = if (agyCmd.isNotBlank()) {
            " --bin \"$agyCmd\""
        } else {
            ""
        }
        val claudeCmd = if (isChroot) authPrefs.getChrootClaudeBinSync().trim().ifBlank { ai.antigem.data.remote.RemoteServerManager.DEFAULT_CLAUDE_BIN }
            else authPrefs.getClaudeBinaryPathSync().trim()
        val claudeBinParam = if (claudeCmd.isNotBlank() && AgentKind.CLAUDE in AgentPreferences.enabledSync(context)) {
            " --claude-bin \"$claudeCmd\""
        } else {
            ""
        }

        val openCodeCmd = if (isChroot) authPrefs.getChrootOpenCodeBinSync().trim().ifBlank { ai.antigem.data.remote.RemoteServerManager.DEFAULT_OPENCODE_BIN }
            else authPrefs.getOpenCodeBinaryPathSync().trim()
        val openCodeBinParam = if (openCodeCmd.isNotBlank() && AgentKind.OPENCODE in AgentPreferences.enabledSync(context)) {
            " --opencode-bin \"$openCodeCmd\""
        } else {
            ""
        }

        val codexCmd = if (isChroot) authPrefs.getChrootCodexBinSync().trim().ifBlank { ai.antigem.data.remote.RemoteServerManager.DEFAULT_CODEX_BIN }
            else authPrefs.getCodexBinaryPathSync().trim()
        val codexBinParam = if (codexCmd.isNotBlank() && AgentKind.CODEX in AgentPreferences.enabledSync(context)) {
            " --codex-bin \"$codexCmd\""
        } else {
            ""
        }

        // agents switched off in the app never run (no AGY hub / no Claude Code endpoints)
        val agentFlags = AgentPreferences.bridgeFlags(context)

        // --no-proxy-headers: on the phone every app reaches the bridge on loopback, so X-Forwarded-For can't be trusted
        // (it would let them get around the failure limit); an older bridge ignores the flag
        return "$bridgeCmd -f --token $token -p $bridgePort --hub-port $hubPort --tz-offset $tzOffset --no-proxy-headers$binParam$claudeBinParam$openCodeBinParam$codexBinParam$agentFlags"
    }

    /**
     * Clear terminal transcript logs upon user request
     */
    fun clearLogs() {
        val session = _serverSession.value ?: return
        try {
            session.terminalSession.emulator?.screen?.clearTranscript()
            session.terminalSession.emulator?.reset()
            session.notifyTextChanged()
        } catch (_: Exception) {
        }
    }

    /**
     * Immediate force kill for service notification exit (closes session and finishes processes)
     */
    @Synchronized
    fun forceKillAll() {
        if (AuthPreferences.currentRemoteMode) {
            // Leaving the app must not stop the server: only drop the SSH connection and its forwards
            ai.antigem.data.remote.RemoteServerManager.disconnect()
            return
        }
        recoveryEnabled = false
        exitObserverJob?.cancel()
        exitObserverJob = null
        activeJob?.cancel()
        activeJob = null

        val session = _serverSession.value
        if (session != null) {
            try {
                // in the chroot this session only follows the bridge's log (the bridge runs detached)
                if (!chrootBridgeMode) session.write("\u0003")
                session.terminalSession.finishIfRunning()
                session.close()
            } catch (_: Exception) {
            }
        }

        _serverSession.value = null
        chrootBridgeMode = false
        _status.value = LocalServerStatus.Stopped(exitCode = 0)
    }

    @Synchronized
    fun resetAutoStartFlag() {
        hasInitialAutoStarted = false
    }

    @Synchronized
    fun autoStartOnAppLaunch(context: Context) {
        if (AuthPreferences.currentRemoteMode) {
            // The server is another machine managed over SSH: no local bootstrap needed
            if (hasInitialAutoStarted) return
            if (!AgentPreferences.hasChosenSync(context)) return
            hasInitialAutoStarted = true
            ai.antigem.data.remote.RemoteServerManager.autoStart(context)
            return
        }
        localContext = context.applicationContext
        if (hasInitialAutoStarted || manuallyStopped(context)) return
        if (!LocalEnvironmentManager.isInstalled(context)) {
            Log.d(TAG, "[ServerManager] Bootstrap not installed yet, deferring auto-start until installation completes")
            return
        }
        if (!hasServerScript(context)) {
            Log.d(TAG, "[ServerManager] No server executable found in home directory, skipping autoStartOnAppLaunch")
            return
        }
        if (!AgentPreferences.hasChosenSync(context)) {
            // the server starts with the agent flags: wait for the first-launch agent choice
            Log.d(TAG, "[ServerManager] Agents not chosen yet, deferring auto-start until the choice is made")
            return
        }
        hasInitialAutoStarted = true
        startServer(context, forceRestart = false)
    }

    /** Called once when a chat window becomes visible, never from the background service. */
    fun onChatVisible(context: Context) = checkLocalRecovery(context, hubOnly = false)

    /** A managed AGY reported an error while a chat was in use. Never cycle the
     * bridge or stop other agents in response to a chat failure. */
    internal fun onLiveHubError(context: Context) = checkLocalRecovery(context, hubOnly = true)

    @Synchronized
    private fun checkLocalRecovery(context: Context, hubOnly: Boolean) {
        if (!recoveryEnabled || AuthPreferences.isRemoteEndpoint() || activeJob?.isActive == true ||
            linkWindow != null || manuallyStopped(context)
        ) return
        val app = context.applicationContext
        val session = _serverSession.value ?: return
        val url = AuthPreferences.currentBridgeHttpUrl.trimEnd('/')
        submitLocal {
            fun stillLocal() = recoveryEnabled && !AuthPreferences.isRemoteEndpoint() &&
                url == AuthPreferences.currentBridgeHttpUrl.trimEnd('/') && session === _serverSession.value &&
                linkWindow == null && chrootBridgeMode == ChrootManager.isActive(app) && !manuallyStopped(app)

            val checkHub = !chrootBridgeMode && AgentKind.AGY in AgentPreferences.enabledSync(app)
            if (hubOnly && !checkHub) return@submitLocal
            val action = foregroundRecovery(
                eligible = ::stillLocal,
                listening = { bridgeStillUp("$url/api/health") },
                hubStatus = { if (checkHub) AgyBridgeService.instance.fetchServerStatus(url)?.status else "disabled" }
            )
            currentCoroutineContext().ensureActive()
            if (!stillLocal()) return@submitLocal
            when (action) {
                ForegroundRecovery.NONE -> return@submitLocal
                ForegroundRecovery.BRIDGE -> {
                    if (hubOnly) return@submitLocal
                    Log.i(TAG, "Local bridge disappeared, restarting once on foreground")
                    startServerInternal(app, forceRestart = true)
                    return@submitLocal
                }
                ForegroundRecovery.HUB -> Unit
            }

            // The bridge survived. It can revive its own exited hub without interrupting other agents.
            val request = Request.Builder().url("$url/api/agy/hub/recover").post("{}".toRequestBody(null)).build()
            try {
                AgyBridgeService.instance.fastClient.newCall(request).execute().use {
                    if (!it.isSuccessful) Log.w(TAG, "AGY recovery request returned HTTP ${it.code}")
                }
            } catch (e: java.io.IOException) {
                Log.w(TAG, "Could not request AGY recovery", e)
            }
        }
    }

    @Synchronized
    fun startServer(context: Context, forceRestart: Boolean = false) {
        if (AuthPreferences.currentRemoteMode) {
            hasInitialAutoStarted = true
            ai.antigem.data.remote.RemoteServerManager.start(context, forceRestart)
            return
        }
        launchLocal(context.applicationContext, forceRestart)
    }

    @Synchronized
    private fun launchLocal(app: Context, forceRestart: Boolean): Job {
        localContext = app
        rememberStop(app, false)
        linkWindow?.cancel()
        if (hasServerScript(app)) hasInitialAutoStarted = true
        return submitLocal { startServerInternal(app, forceRestart) }
    }

    private suspend fun startServerInternal(appContext: Context, forceRestart: Boolean) {
        val existingSession = _serverSession.value
        if (!forceRestart && existingSession != null && !existingSession.isExited.value &&
            _status.value is LocalServerStatus.Running && bridgeStillUp(healthUrl())
        ) return
        if (!LocalEnvironmentManager.isInstalled(appContext)) return
        recoveryEnabled = false
        exitObserverJob?.cancelAndJoin()
        exitObserverJob = null
        _status.value = LocalServerStatus.Starting
        if (ChrootManager.isActive(appContext)) {
            startChrootServer(appContext, forceRestart, existingSession)
            recoveryEnabled = _status.value is LocalServerStatus.Running
            return
        }

        chrootBridgeMode = false
        val processes = LocalServerProcesses(appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
        if (existingSession != null || forceRestart || (processes.hasPreviousRun && bridgeStillUp(healthUrl()))) {
            retireServerSession(existingSession)
            currentCoroutineContext().ensureActive()
        }
        processes.finishPreviousRun()
        if (!AuthPreferences.isRemoteEndpoint() && !awaitPortRelease()) {
            // Never launch another bridge on a port that has not been released.
            _status.value = LocalServerStatus.Error(L.local.serverManager.portBusy)
            return
        }

        ensureBridgeBinary(appContext)
        // the bridge starts Claude Code through the app's launcher (--claude-bin)
        LocalEnvironmentManager.ensureGlibcEnvironment(appContext)
        LocalEnvironmentManager.ensureClaudeWrapper(appContext)
        // `opencode` in the terminal (only while the in-app install exists)
        LocalEnvironmentManager.ensureOpenCodeWrapper(appContext)
        // `rish` (Shizuku) in the terminal, and the local server's port/key it reads
        ai.antigem.data.adb.DeviceAccess.ensureTerminalCommands(appContext)
        // after an app update the package hooks and the dpkg wrapper are refreshed here too, not only in a new terminal
        TermuxRelocation.ensurePackageHooks(appContext)
        // termux-* commands: AntiGem's dispatcher; then the default packages (termux-api, which provides the commands, and ripgrep)
        LocalEnvironmentManager.ensureTermuxApiDispatcher(appContext)
        LocalEnvironmentManager.ensureDefaultPackages(appContext)

        val command = resolveServerCommand(appContext)?.let { base ->
            if (AgentKind.AGY in AgentPreferences.enabledSync(appContext) &&
                ai.antigem.data.agent.agy.AgyProvider.supported()
            ) base + ai.antigem.data.agent.agy.AgyProvider.launchFlags() else base
        }
        if (command == null) {
            _status.value = LocalServerStatus.Error("No bridge command")
            return
        }

        currentCoroutineContext().ensureActive()
        val launch = processes.command(command)
        val session = withContext(Dispatchers.Main) {
            LocalPtySession(
                id = "server-runner-pty",
                initialTitle = "Server Runner",
                context = appContext,
                isSsh = false,
                initialCommand = launch,
                execShellAfterCommand = false,
                showExitNotice = false,
                initialCols = 80,
                initialRows = 24
            ).also { _serverSession.value = it }
        }

        val health = healthUrl()
        val ready = withTimeoutOrNull(15_000L) {
            while (!session.isExited.value && !bridgeHealthy(health)) delay(200)
            !session.isExited.value
        } == true
        currentCoroutineContext().ensureActive()
        if (ready) {
            _status.value = LocalServerStatus.Running()
            recoveryEnabled = true
        } else if (!session.isExited.value) {
            _status.value = LocalServerStatus.Error(L.local.serverManager.startTimeout)
        }
        exitObserverJob = managerScope.launch {
            session.isExited.first { it }
            if (isActive && session === _serverSession.value) {
                _status.value = LocalServerStatus.Stopped(exitCode = session.terminalSession.exitStatus)
            }
        }
    }

    /** In the Ubuntu chroot the bridge runs detached; the server session only follows its log. */
    @Volatile
    private var chrootBridgeMode = false
    private var chrootContext: Context? = null

    /**
     * The Ubuntu chroot: mounts it, puts this app's Linux bridge into it and starts the bridge there detached, so the
     * exit setting can keep it working while AntiGem is closed. A bridge still running from before (closed with
     * "Keep running") is kept when it is this app's bridge, so agents at work are not interrupted.
     * The Server Runner terminal follows the bridge's log.
     */
    private suspend fun startChrootServer(context: Context, forceRestart: Boolean, existingSession: LocalPtySession?) {
        _status.value = LocalServerStatus.Starting
        chrootContext = context
        val start = ChrootManager.start(context, withBridge = true)
        if (!start.ok) {
            Log.e(TAG, "[ServerManager] Ubuntu chroot start failed: ${start.message}")
            _status.value = LocalServerStatus.Error("Ubuntu chroot: ${start.message}")
            return
        }
        // `rish` and `android-su` in the chroot (and the port/key they read), off the start path
        managerScope.launch { runCatching { ai.antigem.data.adb.DeviceAccess.ensureChrootCommands(context) } }
        // the chroot's own ports (an install from before they existed still had the Termux defaults; set ones stay)
        AuthPreferences(context).applyLocalRuntimeUrls(chroot = true)
        val healthUrl = AuthPreferences.currentBridgeHttpUrl.trimEnd('/') + "/api/health"
        val command = resolveServerCommand(context)
        if (command == null) {
            _status.value = LocalServerStatus.Error("No bridge command")
            return
        }
        // the running bridge is kept only when it is this app's binary started with the same command (token, ports,
        // agents): a changed setting must reach the bridge
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val reuse = !forceRestart && !start.bridgeUpdated && start.bridgePid != null &&
            prefs.getString(KEY_CHROOT_BRIDGE_COMMAND, null) == command && bridgeHealthy(healthUrl)
        if (!reuse) {
            if (start.bridgePid != null) {
                // let it stop its agents cleanly; bridge-start ends whatever is left
                requestBridgeShutdown()
                withTimeoutOrNull(5_000L) { while (bridgeStillUp(healthUrl)) delay(250) }
            }
            val r = ChrootManager.startBridge(context, command)
            if (!r.ok) {
                Log.e(TAG, "[ServerManager] Ubuntu chroot bridge start failed: ${r.message()}")
                _status.value = LocalServerStatus.Error("Ubuntu chroot bridge: ${r.message()}")
                return
            }
            prefs.edit().putString(KEY_CHROOT_BRIDGE_COMMAND, command).apply()
        } else {
            Log.d(TAG, "[ServerManager] Reusing the bridge already running in the Ubuntu chroot (pid ${start.bridgePid})")
        }
        chrootBridgeMode = true
        existingSession?.let { runCatching { it.close() } }
        val session = withContext(Dispatchers.Main) {
            LocalPtySession(
                id = "server-runner-pty",
                initialTitle = "Server Runner",
                context = context,
                isSsh = false,
                initialCols = 80,
                initialRows = 24,
                rawShellArgs = ChrootManager.bridgeLogArgs(context)
            )
        }
        _serverSession.value = session
        _status.value = LocalServerStatus.Running()
        // the status follows the bridge (closing the log view does not stop it)
        exitObserverJob?.cancel()
        exitObserverJob = managerScope.launch {
            delay(15_000L)
            var misses = 0
            while (isActive && chrootBridgeMode) {
                misses = if (bridgeStillUp(healthUrl)) 0 else misses + 1
                if (misses >= 3) {
                    _status.value = LocalServerStatus.Stopped(exitCode = null)
                    break
                }
                delay(10_000L)
            }
        }
    }

    /**
     * The Ubuntu chroot was stopped on its page (its bridge went with it): the server shows stopped at once, without
     * the shutdown request and waits of a normal stop.
     */
    fun onChrootStopped() {
        if (!chrootBridgeMode) return
        recoveryEnabled = false
        chrootContext?.let { rememberStop(it, true) }
        activeJob?.cancel()
        exitObserverJob?.cancel()
        exitObserverJob = null
        AgyBridgeService.instance.notifyLocalStopped()
        _status.value = LocalServerStatus.Stopped(exitCode = 0)
    }

    private suspend fun stopChrootServer() {
        exitObserverJob?.cancel()
        exitObserverJob = null
        val healthUrl = AuthPreferences.currentBridgeHttpUrl.trimEnd('/') + "/api/health"
        requestBridgeShutdown()
        withTimeoutOrNull(5_000L) { while (bridgeStillUp(healthUrl)) delay(250) }
        chrootContext?.let { ChrootManager.stopBridge(it) }
        AgyBridgeService.instance.notifyLocalStopped()
        // the log session stays, so its last lines remain readable
        _status.value = LocalServerStatus.Stopped(exitCode = 0)
    }

    private suspend fun requestBridgeShutdown() = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(AuthPreferences.currentBridgeHttpUrl.trimEnd('/') + "/api/shutdown")
                .post("{}".toRequestBody(null))
                .build()
            AgyBridgeService.instance.fastClient.newCall(req).execute().close()
        } catch (_: Exception) {
        }
    }

    private fun bridgeHealthy(healthUrl: String): Boolean = try {
        AgyBridgeService.instance.fastClient.newCall(Request.Builder().url(healthUrl).get().build()).execute().use { it.isSuccessful }
    } catch (_: Exception) {
        false
    }

    private fun healthUrl() = AuthPreferences.currentBridgeHttpUrl.trimEnd('/') + "/api/health"

    private suspend fun awaitPortRelease(): Boolean {
        val health = healthUrl()
        return withTimeoutOrNull(2_000L) {
            while (bridgeStillUp(health)) delay(100)
            true
        } == true
    }

    /** The PTY and the listener can disappear in either order. Keep the transcript for the log dialog. */
    private suspend fun retireServerSession(session: LocalPtySession?) {
        val health = healthUrl()
        requestBridgeShutdown()
        withTimeoutOrNull(5_000L) {
            while (bridgeStillUp(health) || session?.isExited?.value == false) delay(150)
        }
        if (session != null && !session.isExited.value) session.close()
        AgyBridgeService.instance.notifyLocalStopped()
    }

    // Use a fresh connection. A pooled socket can report EOF long after Android killed
    // the bridge. Only a refused connection is evidence that the port is free.
    private fun bridgeStillUp(healthUrl: String): Boolean = try {
        val uri = java.net.URI(healthUrl)
        val port = uri.port.takeIf { it > 0 } ?: uri.toURL().defaultPort
        java.net.Socket(java.net.Proxy.NO_PROXY).use {
            it.connect(java.net.InetSocketAddress(uri.host, port), 500)
        }
        true
    } catch (_: java.net.ConnectException) {
        false
    } catch (_: Exception) {
        true
    }

    @Synchronized
    fun stopServer() {
        if (AuthPreferences.currentRemoteMode) {
            ai.antigem.data.remote.RemoteServerManager.stop()
            return
        }
        localContext?.let { rememberStop(it, true) }
        recoveryEnabled = false
        submitLocal { stopServerInternal() }
    }

    private suspend fun stopServerInternal() {
        exitObserverJob?.cancelAndJoin()
        exitObserverJob = null
        recoveryEnabled = false
        _status.value = LocalServerStatus.Stopping
        if (chrootBridgeMode) {
            stopChrootServer()
            return
        }
        retireServerSession(_serverSession.value)
        localContext?.let {
            LocalServerProcesses(it.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)).finishPreviousRun()
        }
        _status.value = LocalServerStatus.Stopped(exitCode = 0)
    }

    suspend fun restartServerAndWait(context: Context) {
        if (AuthPreferences.currentRemoteMode) {
            hasInitialAutoStarted = true
            ai.antigem.data.remote.RemoteServerManager.restartAndWait(context)
            return
        }
        launchLocal(context.applicationContext, forceRestart = true).join()
    }

    /** Internal teardown for a runtime or configuration change, not a manual Stop. */
    suspend fun stopServerCompletely() {
        hasInitialAutoStarted = true
        if (AuthPreferences.currentRemoteMode) {
            ai.antigem.data.remote.RemoteServerManager.stopCompletely()
            return
        }
        recoveryEnabled = false
        submitLocal {
            stopServerInternal()
            _serverSession.value?.close()
            _serverSession.value = null
            chrootBridgeMode = false
        }.join()
    }

    fun restartServer(context: Context) {
        if (AuthPreferences.currentRemoteMode) {
            hasInitialAutoStarted = true
            ai.antigem.data.remote.RemoteServerManager.restart(context)
            return
        }
        launchLocal(context.applicationContext, forceRestart = true)
    }
}
