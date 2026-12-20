package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.GloryPreferencesStore
import com.example.data.GloryRepository
import com.example.data.SubscriptionLinkParser
import com.example.data.VerificationResult
import com.example.model.AppLanguage
import com.example.model.AppLogEntry
import com.example.model.AppThemeMode
import com.example.model.AuthState
import com.example.model.ConnectionState
import com.example.model.DashboardDestination
import com.example.model.InstalledAppItem
import com.example.model.LinkParseResult
import com.example.model.LinkValidationError
import com.example.model.LogLevel
import com.example.model.ServerNode
import com.example.model.SplitTunnelConfig
import com.example.model.SplitTunnelMode
import com.example.model.SubscriptionInfo
import com.example.model.SubscriptionLinkParts
import com.example.ui.strings.stringsFor
import com.example.vpn.GloryPresenceService
import com.example.vpn.GloryVpnService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

import android.net.TrafficStats
import android.os.Process
import android.provider.Settings
import com.example.data.UsageSyncResult
import com.example.util.AppUpdateInfo
import com.example.util.GloryServerExtras
import com.example.util.PresenceStatus
import com.example.util.ServerAnnouncementInfo
import java.io.File
import java.util.UUID

data class GloryUiState(
    val language: AppLanguage = AppLanguage.FA,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val authState: AuthState = AuthState.CheckingSession,
    val destination: DashboardDestination = DashboardDestination.HOME,
    val loginLinkInput: String = "",
    val subscription: SubscriptionInfo? = null,
    val servers: List<ServerNode> = emptyList(),
    val selectedServerId: String? = null,
    val autoBestServer: Boolean = true,
    val bypassIran: Boolean = true,
    val pinnedServerKeys: Set<String> = emptySet(),
    val seenAnnouncementIds: Set<String> = emptySet(),
    val pendingTrafficTxBytes: Long = 0L,
    val pendingTrafficRxBytes: Long = 0L,
    val sessionTrafficBytes: Long = 0L,
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val elapsedSeconds: Long = 0L,
    val isRefreshing: Boolean = false,
    val isTestingAllPings: Boolean = false,
    val bannerMessage: String? = null,
    val isBannerError: Boolean = false,
    val splitTunnelConfig: SplitTunnelConfig = SplitTunnelConfig(),
    val installedApps: List<InstalledAppItem> = emptyList(),
    val isLoadingApps: Boolean = false,
    val logs: List<AppLogEntry> = emptyList(),
    val appVersionText: String = "2.0.0",
    val presenceStatus: PresenceStatus? = null,
    val currentDeviceId: String = "",
    val deviceLimitBlocked: Boolean = false,
    val showDevicesDialog: Boolean = false,
    val kickingDeviceId: String? = null,
    val pendingUpdate: AppUpdateInfo? = null,
    val isCheckingUpdates: Boolean = false,
    val isDownloadingUpdate: Boolean = false,
    val updateDownloadProgress: Int = 0,
    val updateDownloadDetail: String? = null,
    val updateDownloadError: String? = null,
    val updateDownloadCompleted: Boolean = false,
    val activeAnnouncement: ServerAnnouncementInfo? = null
) {
    val selectedServer: ServerNode?
        get() = servers.firstOrNull { it.id == selectedServerId } ?: servers.firstOrNull()

    val fastestServer: ServerNode?
        get() = servers.filter { (it.pingMs ?: -1) > 0 }.minByOrNull { it.pingMs!! }

    val effectiveUsedBytes: Long
        get() = (subscription?.usedBytes ?: 0L) + pendingTrafficTxBytes + pendingTrafficRxBytes
}

class GloryViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = GloryRepository()
    private val preferencesStore = GloryPreferencesStore(application.applicationContext)

    private val _uiState = MutableStateFlow(GloryUiState(appVersionText = resolveAppVersion(application)))
    val uiState: StateFlow<GloryUiState> = _uiState.asStateFlow()

    private var timerJob: Job? = null
    private var pingAllJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var lastUidTxBytes: Long = -1L
    private var lastUidRxBytes: Long = -1L
    private var activeBatchId: String = UUID.randomUUID().toString()
    private var usageEndpointBackoffUntilMs: Long = 0L
    private var presenceEndpointBackoffUntilMs: Long = 0L
    private var metaEndpointBackoffUntilMs: Long = 0L
    private var lastPresenceHeartbeatMs: Long = 0L
    private var lastUsageSyncMs: Long = 0L
    private var lastTrafficPersistMs: Long = 0L
    private var isSyncingUsage: Boolean = false
    @Volatile
    private var isAppInForeground: Boolean = true
    @Volatile
    private var offlineSentSinceForeground: Boolean = false
    private val logIdCounter = AtomicLong(1L)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val localVersionName: String by lazy {
        try {
            application.packageManager.getPackageInfo(application.packageName, 0).versionName ?: "2.0.0"
        } catch (_: Throwable) {
            "2.0.0"
        }
    }

    private val localVersionCode: Int by lazy {
        try {
            val pInfo = application.packageManager.getPackageInfo(application.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pInfo.longVersionCode.toInt()
            else @Suppress("DEPRECATION") pInfo.versionCode
        } catch (_: Throwable) {
            2
        }
    }

    private val deviceDisplayName: String by lazy {
        val m = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        when {
            model.startsWith(m, ignoreCase = true) -> model
            m.isNotBlank() && model.isNotBlank() -> "$m $model"
            model.isNotBlank() -> model
            else -> "Android Device"
        }.take(48)
    }

    private val stableDeviceId: String by lazy {
        try {
            Settings.Secure.getString(application.contentResolver, Settings.Secure.ANDROID_ID)
                ?.takeIf { it.isNotBlank() }
                ?.hashCode()?.toUInt()?.toString(16)
                ?: "glory-android"
        } catch (_: Throwable) {
            "glory-android"
        }
    }

    init {
        _uiState.update { it.copy(currentDeviceId = stableDeviceId) }
        appendLog("APP", "Glory VPN initialized (${_uiState.value.appVersionText})", LogLevel.INFO)
        observeTunnelService()
        bootstrapSession()
    }

    private fun resolveAppVersion(app: Application): String {
        return try {
            val pInfo = app.packageManager.getPackageInfo(app.packageName, 0)
            val vName = pInfo.versionName ?: "1.0"
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pInfo.longVersionCode else @Suppress("DEPRECATION") pInfo.versionCode.toLong()
            "v$vName ($vCode)"
        } catch (_: Exception) {
            "v1.0 (1)"
        }
    }

    fun appendLog(tag: String, message: String, level: LogLevel = LogLevel.INFO) {
        val ts = synchronized(timeFormat) { timeFormat.format(Date()) }
        val entry = AppLogEntry(
            id = logIdCounter.getAndIncrement(),
            timestamp = ts,
            tag = tag,
            message = message,
            level = level
        )
        _uiState.update { state ->
            state.copy(logs = (state.logs + entry).takeLast(250))
        }
    }

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList()) }
        appendLog("LOG", "Logs cleared", LogLevel.INFO)
    }

    fun navigateTo(destination: DashboardDestination) {
        _uiState.update { it.copy(destination = destination) }
        if (destination == DashboardDestination.SPLIT_TUNNELING && _uiState.value.installedApps.isEmpty()) {
            loadInstalledApps()
        }
    }

    private fun observeTunnelService() {
        viewModelScope.launch {
            GloryVpnService.activeTunnel.collect { tunnel ->
                if (tunnel.isRunning) {
                    appendLog("VPN", "Tunnel active -> ${tunnel.serverName}", LogLevel.SUCCESS)
                    _uiState.update {
                        it.copy(
                            connectionState = ConnectionState.Connected(
                                connectedSinceMs = tunnel.startedAtMs,
                                serverName = tunnel.serverName
                            )
                        )
                    }
                    startTimer(tunnel.startedAtMs)
                    GloryPresenceService.setVpnConnected(getApplication(), true)
                    reportPresenceAsync(action = "online", vpnConnected = true)
                } else {
                    stopTimer()
                    GloryPresenceService.setVpnConnected(getApplication(), false)
                    val err = tunnel.lastError
                    if (!err.isNullOrBlank()) {
                        appendLog("VPN", "Tunnel failed: $err", LogLevel.ERROR)
                    }
                    var transitionedFromActive = false
                    _uiState.update { current ->
                        if (current.connectionState is ConnectionState.Connected ||
                            current.connectionState is ConnectionState.Disconnecting ||
                            (!err.isNullOrBlank() && current.connectionState is ConnectionState.Connecting)
                        ) {
                            transitionedFromActive = true
                            if (err.isNullOrBlank()) {
                                appendLog("VPN", "Tunnel disconnected", LogLevel.INFO)
                            }
                            current.copy(
                                connectionState = ConnectionState.Disconnected,
                                elapsedSeconds = 0L,
                                bannerMessage = err ?: current.bannerMessage,
                                isBannerError = if (err != null) true else current.isBannerError
                            )
                        } else {
                            current
                        }
                    }
                    if (transitionedFromActive) {
                        reportPresenceAsync(
                            action = if (isAppInForeground) "online" else "offline",
                            vpnConnected = false,
                            force = true
                        )
                    }
                }
            }
        }
    }

    private fun bootstrapSession() {
        viewModelScope.launch {
            val saved = preferencesStore.sessionFlow.first()
            _uiState.update {
                it.copy(
                    language = saved.language,
                    themeMode = saved.themeMode,
                    autoBestServer = saved.autoBestServer,
                    bypassIran = saved.bypassIran,
                    pinnedServerKeys = saved.pinnedServerKeys,
                    seenAnnouncementIds = saved.seenAnnouncementIds,
                    pendingTrafficTxBytes = saved.pendingTrafficTxBytes,
                    pendingTrafficRxBytes = saved.pendingTrafficRxBytes,
                    splitTunnelConfig = saved.splitTunnelConfig
                )
            }

            val sub = saved.subscription
            if (sub == null) {
                _uiState.update { it.copy(authState = AuthState.LoggedOut()) }
                return@launch
            }

            appendLog("AUTH", "Verifying saved subscription for ${sub.username}...", LogLevel.INFO)
            val parts = SubscriptionLinkParts(
                origin = sub.panelOrigin,
                token = sub.token,
                canonicalSubUrl = sub.subUrl
            )
            when (val result = repository.verifyAndFetchSubscription(parts)) {
                is VerificationResult.Valid -> {
                    val chosenId = result.nodes.firstOrNull { it.id == saved.selectedServerId }?.id
                        ?: result.nodes.firstOrNull()?.id
                    preferencesStore.saveVerifiedSession(
                        subscription = result.subscription,
                        rawNodesPayload = result.rawNodesPayload,
                        selectedServerId = chosenId
                    )
                    appendLog("SUB", "Loaded ${result.nodes.size} servers from panel (${result.subscription.username})", LogLevel.SUCCESS)
                    val ordered = sortServers(result.nodes, saved.pinnedServerKeys)
                    _uiState.update {
                        it.copy(
                            authState = AuthState.Authenticated,
                            subscription = result.subscription,
                            servers = ordered,
                            selectedServerId = chosenId,
                            loginLinkInput = result.subscription.subUrl
                        )
                    }
                    // Auto-ping all servers and sort ascending on launch
                    testAllServerPings(autoSelectFastest = saved.autoBestServer)
                    if (saved.pendingTrafficTxBytes + saved.pendingTrafficRxBytes > 0L) {
                        syncPendingTrafficToPanel(force = true)
                    }
                    reportPresenceAsync(action = "online", vpnConnected = GloryVpnService.activeTunnel.value.isRunning, force = true)
                    applyServerMeta(result.embeddedUpdate, result.embeddedAnnouncement)
                    checkServerMeta(manual = false)
                }

                is VerificationResult.Rejected -> {
                    appendLog("AUTH", "Subscription rejected: ${result.reason}", LogLevel.ERROR)
                    stopVpnService()
                    preferencesStore.clearSession()
                    _uiState.update {
                        it.copy(
                            authState = AuthState.LoggedOut(errorMessage = result.reason),
                            subscription = null,
                            servers = emptyList(),
                            selectedServerId = null,
                            loginLinkInput = sub.subUrl
                        )
                    }
                }

                is VerificationResult.NetworkError -> {
                    appendLog("AUTH", "Network check failed: ${result.message}", LogLevel.WARN)
                    val now = System.currentTimeMillis()
                    val expiredLocally = sub.expireAt != null && sub.expireAt > 0L && now > sub.expireAt
                    if (expiredLocally) {
                        preferencesStore.clearSession()
                        _uiState.update {
                            it.copy(
                                authState = AuthState.LoggedOut(
                                    errorMessage = "مهلت زمانی اشتراک شما به پایان رسیده است."
                                ),
                                subscription = null,
                                servers = emptyList(),
                                loginLinkInput = sub.subUrl
                            )
                        }
                    } else {
                        val cachedNodes = sortServers(
                            SubscriptionLinkParser.decodeSubscriptionBody(saved.rawNodesPayload),
                            saved.pinnedServerKeys
                        )
                        val chosenId = cachedNodes.firstOrNull { it.id == saved.selectedServerId }?.id
                            ?: cachedNodes.firstOrNull()?.id
                        _uiState.update {
                            it.copy(
                                authState = AuthState.Authenticated,
                                subscription = sub,
                                servers = cachedNodes,
                                selectedServerId = chosenId,
                                loginLinkInput = sub.subUrl,
                                bannerMessage = stringsFor(saved.language).errNetworkPrefix,
                                isBannerError = true
                            )
                        }
                        testAllServerPings(autoSelectFastest = saved.autoBestServer)
                    }
                }
            }
        }
    }

    fun onLoginLinkChanged(value: String) {
        _uiState.update { current ->
            val clearedAuth = if (current.authState is AuthState.LoggedOut) {
                AuthState.LoggedOut(errorMessage = null)
            } else {
                current.authState
            }
            current.copy(loginLinkInput = value, authState = clearedAuth)
        }
    }

    fun submitSubscriptionLink() {
        val current = _uiState.value
        val strings = stringsFor(current.language)

        when (val parsed = SubscriptionLinkParser.parsePanelLink(current.loginLinkInput)) {
            is LinkParseResult.Failure -> {
                val msg = when (parsed.error) {
                    LinkValidationError.EMPTY -> strings.errEmptyLink
                    LinkValidationError.INVALID_URL -> strings.errInvalidUrl
                    LinkValidationError.NOT_PANEL_SUB_LINK -> strings.errNotPanelLink
                }
                _uiState.update { it.copy(authState = AuthState.LoggedOut(errorMessage = msg)) }
                return
            }

            is LinkParseResult.Success -> verifyAndSignIn(parsed.parts)
        }
    }

    private fun verifyAndSignIn(parts: SubscriptionLinkParts) {
        viewModelScope.launch {
            _uiState.update { it.copy(authState = AuthState.Verifying) }
            appendLog("AUTH", "Checking subscription link...", LogLevel.INFO)

            when (val result = repository.verifyAndFetchSubscription(parts)) {
                is VerificationResult.Valid -> {
                    val chosenId = result.nodes.firstOrNull()?.id
                    preferencesStore.saveVerifiedSession(
                        subscription = result.subscription,
                        rawNodesPayload = result.rawNodesPayload,
                        selectedServerId = chosenId
                    )
                    appendLog("AUTH", "Verified OK (${result.subscription.username}, ${result.nodes.size} nodes)", LogLevel.SUCCESS)
                    val ordered = sortServers(result.nodes, _uiState.value.pinnedServerKeys)
                    _uiState.update {
                        it.copy(
                            authState = AuthState.Authenticated,
                            destination = DashboardDestination.HOME,
                            subscription = result.subscription,
                            servers = ordered,
                            selectedServerId = chosenId,
                            loginLinkInput = result.subscription.subUrl,
                            bannerMessage = null,
                            isBannerError = false
                        )
                    }
                    testAllServerPings(autoSelectFastest = _uiState.value.autoBestServer)
                    reportPresenceAsync(action = "online", vpnConnected = false, force = true)
                    applyServerMeta(result.embeddedUpdate, result.embeddedAnnouncement)
                    checkServerMeta(manual = false)
                }

                is VerificationResult.Rejected -> {
                    appendLog("AUTH", "Rejected: ${result.reason}", LogLevel.ERROR)
                    _uiState.update {
                        it.copy(authState = AuthState.LoggedOut(errorMessage = result.reason))
                    }
                }

                is VerificationResult.NetworkError -> {
                    appendLog("AUTH", "Network error: ${result.message}", LogLevel.ERROR)
                    val strings = stringsFor(_uiState.value.language)
                    _uiState.update {
                        it.copy(
                            authState = AuthState.LoggedOut(
                                errorMessage = "${strings.errNetworkPrefix} (${result.message})"
                            )
                        )
                    }
                }
            }
        }
    }

    fun refreshSubscription() {
        val sub = _uiState.value.subscription ?: return
        if (_uiState.value.isRefreshing) return

        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, bannerMessage = null) }
            appendLog("SUB", "Syncing subscription from Cloudflare panel...", LogLevel.INFO)
            val parts = SubscriptionLinkParts(
                origin = sub.panelOrigin,
                token = sub.token,
                canonicalSubUrl = sub.subUrl
            )
            val strings = stringsFor(_uiState.value.language)

            when (val result = repository.verifyAndFetchSubscription(parts)) {
                is VerificationResult.Valid -> {
                    val currentSelectedId = _uiState.value.selectedServerId
                    val chosenId = result.nodes.firstOrNull { it.id == currentSelectedId }?.id
                        ?: result.nodes.firstOrNull()?.id
                    preferencesStore.saveVerifiedSession(
                        subscription = result.subscription,
                        rawNodesPayload = result.rawNodesPayload,
                        selectedServerId = chosenId
                    )
                    appendLog("SUB", "Synced ${result.nodes.size} servers", LogLevel.SUCCESS)
                    val ordered = sortServers(result.nodes, _uiState.value.pinnedServerKeys)
                    _uiState.update {
                        it.copy(
                            isRefreshing = false,
                            subscription = result.subscription,
                            servers = ordered,
                            selectedServerId = chosenId,
                            bannerMessage = strings.refreshSuccessToast,
                            isBannerError = false
                        )
                    }
                    testAllServerPings(autoSelectFastest = _uiState.value.autoBestServer)
                    syncPendingTrafficToPanel(force = true)
                    reportPresenceAsync(
                        action = "online",
                        vpnConnected = _uiState.value.connectionState is ConnectionState.Connected,
                        force = true
                    )
                    applyServerMeta(result.embeddedUpdate, result.embeddedAnnouncement)
                    checkServerMeta(manual = false)
                }

                is VerificationResult.Rejected -> {
                    appendLog("SUB", "Subscription expired/revoked: ${result.reason}", LogLevel.ERROR)
                    stopVpnService()
                    preferencesStore.clearSession()
                    _uiState.update {
                        it.copy(
                            isRefreshing = false,
                            authState = AuthState.LoggedOut(errorMessage = result.reason),
                            subscription = null,
                            servers = emptyList(),
                            selectedServerId = null,
                            connectionState = ConnectionState.Disconnected,
                            elapsedSeconds = 0L
                        )
                    }
                }

                is VerificationResult.NetworkError -> {
                    appendLog("SUB", "Sync failed: ${result.message}", LogLevel.ERROR)
                    _uiState.update {
                        it.copy(
                            isRefreshing = false,
                            bannerMessage = strings.errNetworkPrefix,
                            isBannerError = true
                        )
                    }
                }
            }
        }
    }

    fun selectServer(serverId: String) {
        viewModelScope.launch {
            preferencesStore.saveSelectedServer(serverId)
            preferencesStore.saveAutoBestServer(false)
            val wasConnected = _uiState.value.connectionState is ConnectionState.Connected
            _uiState.update { it.copy(selectedServerId = serverId, autoBestServer = false) }
            val nextServer = _uiState.value.servers.firstOrNull { it.id == serverId }
            if (nextServer != null) {
                appendLog("NODE", "Selected manually: ${nextServer.remark}", LogLevel.INFO)
                if (wasConnected) {
                    startVpnService(nextServer.remark)
                }
            }
        }
    }

    fun enableBestServerAndConnect(requestConnect: () -> Unit) {
        viewModelScope.launch {
            preferencesStore.saveAutoBestServer(true)
            _uiState.update { it.copy(autoBestServer = true) }
            val best = _uiState.value.fastestServer
            if (best != null) {
                preferencesStore.saveSelectedServer(best.id)
                _uiState.update { it.copy(selectedServerId = best.id) }
                appendLog("BEST", "Auto-selected fastest server: ${best.remark} (${best.pingMs} ms)", LogLevel.SUCCESS)
                if (_uiState.value.connectionState is ConnectionState.Connected) {
                    startVpnService(best.remark)
                } else {
                    requestConnect()
                }
            } else {
                appendLog("BEST", "Running quick ping sweep to find fastest server...", LogLevel.INFO)
                runPingSweepInternal(autoSelectFastest = true)
                val found = _uiState.value.fastestServer ?: _uiState.value.servers.firstOrNull()
                if (found != null) {
                    preferencesStore.saveSelectedServer(found.id)
                    _uiState.update { it.copy(selectedServerId = found.id) }
                    if (_uiState.value.connectionState is ConnectionState.Connected) {
                        startVpnService(found.remark)
                    } else {
                        requestConnect()
                    }
                }
            }
        }
    }

    fun testAllServerPings(autoSelectFastest: Boolean = _uiState.value.autoBestServer) {
        val currentServers = _uiState.value.servers
        if (currentServers.isEmpty()) return
        pingAllJob?.cancel()
        pingAllJob = viewModelScope.launch {
            runPingSweepInternal(autoSelectFastest)
        }
    }

    private suspend fun runPingSweepInternal(autoSelectFastest: Boolean) {
        val currentServers = _uiState.value.servers
        if (currentServers.isEmpty()) return

        _uiState.update { state ->
            state.copy(
                isTestingAllPings = true,
                servers = state.servers.map { it.copy(isTestingPing = true) }
            )
        }
        appendLog("PING", "Testing latency for ${currentServers.size} servers...", LogLevel.INFO)

        try {
            val gate = Semaphore(permits = 12)
            val measured = coroutineScope {
                currentServers.map { node ->
                    async(Dispatchers.IO) {
                        gate.withPermit {
                            val latency = repository.measureTcpLatency(node.host, node.port)
                            node.id to latency
                        }
                    }
                }.awaitAll().toMap()
            }

            _uiState.update { state ->
                val updated = state.servers.map { node ->
                    node.copy(
                        pingMs = measured[node.id] ?: -1,
                        isTestingPing = false
                    )
                }
                val sorted = sortServers(updated, state.pinnedServerKeys)
                val fastest = sorted.filter { (it.pingMs ?: -1) > 0 }.minByOrNull { it.pingMs!! }
                val bestId = if (autoSelectFastest) {
                    fastest?.id ?: state.selectedServerId
                } else {
                    state.selectedServerId
                }
                state.copy(
                    isTestingAllPings = false,
                    servers = sorted,
                    selectedServerId = bestId
                )
            }

            val top = _uiState.value.fastestServer
            if (top != null) {
                if (autoSelectFastest) {
                    preferencesStore.saveSelectedServer(top.id)
                }
                appendLog("PING", "Sorted ascending. Fastest: ${top.remark} (${top.pingMs} ms)", LogLevel.SUCCESS)
            } else {
                appendLog("PING", "Ping sweep complete (no reachable TCP replies)", LogLevel.WARN)
            }
        } catch (ce: CancellationException) {
            _uiState.update { state ->
                state.copy(
                    isTestingAllPings = false,
                    servers = state.servers.map { it.copy(isTestingPing = false) }
                )
            }
            throw ce
        } catch (e: Throwable) {
            appendLog("PING", "Ping sweep interrupted: ${e.message}", LogLevel.WARN)
            _uiState.update { state ->
                state.copy(
                    isTestingAllPings = false,
                    servers = state.servers.map { it.copy(isTestingPing = false) }
                )
            }
        }
    }

    private fun sortServers(list: List<ServerNode>, pinnedKeys: Set<String>): List<ServerNode> {
        return list.sortedWith(
            compareBy<ServerNode>(
                { node -> if (node.stablePinKey in pinnedKeys) 0 else 1 },
                { node ->
                    val p = node.pingMs
                    when {
                        p != null && p > 0 -> 0
                        p == null -> 1
                        else -> 2
                    }
                },
                { node -> node.pingMs?.takeIf { it > 0 } ?: Int.MAX_VALUE }
            )
        )
    }

    fun togglePinServer(server: ServerNode) {
        viewModelScope.launch {
            val key = server.stablePinKey
            val current = _uiState.value.pinnedServerKeys
            val next = if (key in current) current - key else current + key
            preferencesStore.savePinnedServerKeys(next)
            _uiState.update { state ->
                state.copy(
                    pinnedServerKeys = next,
                    servers = sortServers(state.servers, next)
                )
            }
            appendLog(
                "PIN",
                if (key in next) "Pinned favorite: ${server.remark}" else "Unpinned: ${server.remark}",
                LogLevel.INFO
            )
        }
    }

    fun toggleBypassIran() {
        viewModelScope.launch {
            val next = !_uiState.value.bypassIran
            preferencesStore.saveBypassIran(next)
            _uiState.update { it.copy(bypassIran = next) }
            appendLog(
                "ROUTE",
                "Bypass Iran Sites & IPs -> ${if (next) "ON (geoip:ir + geosite:category-ir + .ir -> DIRECT)" else "OFF (Global Proxy)"}",
                LogLevel.INFO
            )
            if (_uiState.value.connectionState is ConnectionState.Connected) {
                _uiState.value.selectedServer?.let { startVpnService(it.remark) }
            }
        }
    }

    fun testSingleServerPing(serverId: String) {
        val target = _uiState.value.servers.firstOrNull { it.id == serverId } ?: return
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    servers = state.servers.map {
                        if (it.id == serverId) it.copy(isTestingPing = true) else it
                    }
                )
            }
            val latency = repository.measureTcpLatency(target.host, target.port)
            _uiState.update { state ->
                val updated = state.servers.map {
                    if (it.id == serverId) it.copy(pingMs = latency, isTestingPing = false) else it
                }
                state.copy(servers = sortServers(updated, state.pinnedServerKeys))
            }
        }
    }

    fun onVpnPermissionGrantedAndConnect() {
        val state = _uiState.value
        val server = if (state.autoBestServer) {
            state.fastestServer ?: state.selectedServer
        } else {
            state.selectedServer
        }
        val strings = stringsFor(state.language)
        if (server == null) {
            _uiState.update { it.copy(bannerMessage = strings.selectServerPrompt, isBannerError = true) }
            return
        }

        viewModelScope.launch {
            preferencesStore.saveSelectedServer(server.id)
            _uiState.update {
                it.copy(
                    selectedServerId = server.id,
                    connectionState = ConnectionState.Connecting,
                    bannerMessage = null
                )
            }
            // Enforce concurrent device limit before starting VPN tunnel
            val allowed = checkPresenceBeforeConnect()
            if (!allowed) {
                _uiState.update { it.copy(connectionState = ConnectionState.Disconnected) }
                return@launch
            }
            appendLog("VPN", "Connecting to ${server.remark} (${server.protocol.label})...", LogLevel.INFO)
            val ping = repository.measureTcpLatency(server.host, server.port)
            _uiState.update { st ->
                val updated = st.servers.map { if (it.id == server.id) it.copy(pingMs = ping) else it }
                st.copy(servers = sortServers(updated, st.pinnedServerKeys))
            }
            startVpnService(server.remark)
        }
    }

    fun onVpnPermissionDenied() {
        val strings = stringsFor(_uiState.value.language)
        appendLog("PERM", "VpnService permission denied by user", LogLevel.ERROR)
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Disconnected,
                bannerMessage = strings.vpnPermissionDenied,
                isBannerError = true
            )
        }
    }

    fun disconnectVpn() {
        appendLog("VPN", "User requested disconnect", LogLevel.INFO)
        _uiState.update { it.copy(connectionState = ConnectionState.Disconnecting) }
        stopVpnService()
        syncPendingTrafficToPanel(force = true)
    }

    fun toggleLanguage() {
        val next = if (_uiState.value.language == AppLanguage.FA) AppLanguage.EN else AppLanguage.FA
        viewModelScope.launch {
            preferencesStore.saveLanguage(next)
            _uiState.update { it.copy(language = next) }
        }
    }

    fun toggleThemeMode() {
        val next = if (_uiState.value.themeMode == AppThemeMode.DARK) AppThemeMode.LIGHT else AppThemeMode.DARK
        viewModelScope.launch {
            preferencesStore.saveThemeMode(next)
            _uiState.update { it.copy(themeMode = next) }
        }
    }

    fun loadInstalledApps() {
        if (_uiState.value.isLoadingApps) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingApps = true) }
            val apps = withContext(Dispatchers.IO) {
                try {
                    val pm = getApplication<Application>().packageManager
                    val selfPkg = getApplication<Application>().packageName
                    val raw = try {
                        pm.getInstalledApplications(0)
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    val launcherApps = try {
                        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                        pm.queryIntentActivities(mainIntent, 0).mapNotNull { it.activityInfo?.applicationInfo }
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    (raw + launcherApps)
                        .distinctBy { it.packageName }
                        .filter { it.packageName != selfPkg }
                        .map { info ->
                            val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                            val label = try {
                                pm.getApplicationLabel(info).toString().ifBlank { info.packageName }
                            } catch (_: Throwable) {
                                info.packageName
                            }
                            InstalledAppItem(
                                packageName = info.packageName,
                                appName = label,
                                isSystemApp = isSys
                            )
                        }
                        .sortedWith(compareBy<InstalledAppItem>({ it.isSystemApp }, { it.appName.lowercase(Locale.US) }))
                } catch (_: Throwable) {
                    emptyList()
                }
            }
            _uiState.update { it.copy(installedApps = apps, isLoadingApps = false) }
        }
    }

    fun setSplitTunnelEnabled(enabled: Boolean) {
        updateSplitTunnel { it.copy(enabled = enabled) }
    }

    fun setSplitTunnelMode(mode: SplitTunnelMode) {
        updateSplitTunnel { it.copy(mode = mode) }
    }

    fun toggleSplitTunnelPackage(packageName: String) {
        updateSplitTunnel { cfg ->
            val next = if (packageName in cfg.selectedPackages) {
                cfg.selectedPackages - packageName
            } else {
                cfg.selectedPackages + packageName
            }
            cfg.copy(selectedPackages = next)
        }
    }

    fun setSplitTunnelPackages(packages: Set<String>) {
        updateSplitTunnel { it.copy(selectedPackages = packages) }
    }

    private fun updateSplitTunnel(transform: (SplitTunnelConfig) -> SplitTunnelConfig) {
        val next = transform(_uiState.value.splitTunnelConfig)
        _uiState.update { it.copy(splitTunnelConfig = next) }
        viewModelScope.launch {
            preferencesStore.saveSplitTunnelConfig(next)
            appendLog(
                "SPLIT",
                "Split tunneling updated: enabled=${next.enabled}, mode=${next.mode.name}, apps=${next.selectedPackages.size}",
                LogLevel.INFO
            )
            if (_uiState.value.connectionState is ConnectionState.Connected) {
                _uiState.value.selectedServer?.let { startVpnService(it.remark) }
            }
        }
    }

    fun showTransientBanner(message: String, isError: Boolean = false) {
        _uiState.update { it.copy(bannerMessage = message, isBannerError = isError) }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    fun logout() {
        val currentSub = _uiState.value.subscription
        GloryPresenceService.clearAndStop(getApplication())
        if (currentSub != null) {
            sendOfflinePresenceDetached(currentSub)
        }
        viewModelScope.launch {
            stopVpnService()
            preferencesStore.clearSession()
            appendLog("AUTH", "Signed out of subscription", LogLevel.INFO)
            _uiState.update {
                it.copy(
                    authState = AuthState.LoggedOut(),
                    destination = DashboardDestination.HOME,
                    subscription = null,
                    servers = emptyList(),
                    selectedServerId = null,
                    connectionState = ConnectionState.Disconnected,
                    elapsedSeconds = 0L,
                    loginLinkInput = "",
                    bannerMessage = null,
                    presenceStatus = null,
                    deviceLimitBlocked = false,
                    showDevicesDialog = false,
                    kickingDeviceId = null
                )
            }
        }
    }

    private fun startVpnService(serverName: String) {
        val ctx = getApplication<Application>()
        val state = _uiState.value
        val split = state.splitTunnelConfig
        val sub = state.subscription
        if (sub != null && !sub.isUnlimitedQuota && state.effectiveUsedBytes >= sub.totalBytes) {
            val msg = stringsFor(state.language).quotaExceededMessage
            appendLog("QUOTA", msg, LogLevel.ERROR)
            _uiState.update {
                it.copy(
                    connectionState = ConnectionState.Disconnected,
                    bannerMessage = msg,
                    isBannerError = true
                )
            }
            return
        }

        val intent = Intent(ctx, GloryVpnService::class.java).apply {
            action = GloryVpnService.ACTION_START
            putExtra(GloryVpnService.EXTRA_SERVER_NAME, serverName)
            putExtra(GloryVpnService.EXTRA_SPLIT_ENABLED, split.enabled)
            putExtra(GloryVpnService.EXTRA_SPLIT_BYPASS, split.mode == SplitTunnelMode.BYPASS_SELECTED)
            putStringArrayListExtra(GloryVpnService.EXTRA_SPLIT_PACKAGES, ArrayList(split.selectedPackages))
            putExtra(GloryVpnService.EXTRA_BYPASS_IRAN, state.bypassIran)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        } catch (t: Throwable) {
            appendLog("VPN", "Failed to launch VPN service: ${t.message}", LogLevel.ERROR)
            _uiState.update {
                it.copy(
                    connectionState = ConnectionState.Disconnected,
                    bannerMessage = t.message ?: "Unable to start VPN service",
                    isBannerError = true
                )
            }
        }
    }

    private fun stopVpnService() {
        val ctx = getApplication<Application>()
        try {
            if (GloryVpnService.activeTunnel.value.isRunning) {
                val intent = Intent(ctx, GloryVpnService::class.java).apply {
                    action = GloryVpnService.ACTION_STOP
                }
                ctx.startService(intent)
            } else {
                ctx.stopService(Intent(ctx, GloryVpnService::class.java))
            }
        } catch (_: Throwable) {
            try {
                ctx.stopService(Intent(ctx, GloryVpnService::class.java))
            } catch (_: Throwable) {
            }
        }
    }

    private fun startTimer(startedAtMs: Long) {
        timerJob?.cancel()
        val uid = Process.myUid()
        lastUidTxBytes = safeUidTx(uid)
        lastUidRxBytes = safeUidRx(uid)
        _uiState.update { it.copy(sessionTrafficBytes = 0L) }

        timerJob = viewModelScope.launch {
            while (true) {
                val now = System.currentTimeMillis()
                val secs = ((now - startedAtMs) / 1000L).coerceAtLeast(0L)

                val curTx = safeUidTx(uid)
                val curRx = safeUidRx(uid)
                val dTx = if (lastUidTxBytes >= 0L && curTx >= lastUidTxBytes) curTx - lastUidTxBytes else 0L
                val dRx = if (lastUidRxBytes >= 0L && curRx >= lastUidRxBytes) curRx - lastUidRxBytes else 0L
                if (curTx >= 0L) lastUidTxBytes = curTx
                if (curRx >= 0L) lastUidRxBytes = curRx

                _uiState.update { st ->
                    st.copy(
                        elapsedSeconds = secs,
                        pendingTrafficTxBytes = st.pendingTrafficTxBytes + dTx,
                        pendingTrafficRxBytes = st.pendingTrafficRxBytes + dRx,
                        sessionTrafficBytes = st.sessionTrafficBytes + dTx + dRx
                    )
                }

                val st = _uiState.value
                val pendingTotal = st.pendingTrafficTxBytes + st.pendingTrafficRxBytes
                if (dTx + dRx > 0L && now - lastTrafficPersistMs >= 10_000L) {
                    lastTrafficPersistMs = now
                    preferencesStore.savePendingTraffic(st.pendingTrafficTxBytes, st.pendingTrafficRxBytes)
                }

                // Cloudflare Free KV-friendly batching (1,000 KV writes/day limit)
                val sub = st.subscription
                val isUnlimited = sub?.isUnlimitedQuota ?: true
                val minIntervalMs = if (isUnlimited) 30L * 60_000L else 15L * 60_000L
                val minPeriodicBytes = if (isUnlimited) 20L * 1024L * 1024L else 5L * 1024L * 1024L
                val burstBytes = if (isUnlimited) 250L * 1024L * 1024L else 100L * 1024L * 1024L
                val minBurstCooldownMs = if (isUnlimited) 120_000L else 60_000L

                val shouldPeriodicSync = pendingTotal >= minPeriodicBytes && (now - lastUsageSyncMs >= minIntervalMs)
                val shouldBurstSync = pendingTotal >= burstBytes && (now - lastUsageSyncMs >= minBurstCooldownMs)
                if (shouldPeriodicSync || shouldBurstSync) {
                    syncPendingTrafficToPanel(force = false)
                }

                // Periodic 4-minute presence heartbeat while tunnel is active
                if (now - lastPresenceHeartbeatMs >= 240_000L) {
                    lastPresenceHeartbeatMs = now
                    reportPresenceAsync(action = "heartbeat", vpnConnected = true)
                }

                // Local quota enforcement if panel provided a finite totalGB limit
                if (sub != null && !sub.isUnlimitedQuota && st.effectiveUsedBytes >= sub.totalBytes) {
                    val msg = stringsFor(st.language).quotaExceededMessage
                    appendLog("QUOTA", "Local quota limit reached -> disconnecting", LogLevel.ERROR)
                    stopVpnService()
                    syncPendingTrafficToPanel(force = true, bypassMinThreshold = true)
                    _uiState.update { it.copy(bannerMessage = msg, isBannerError = true) }
                    break
                }

                delay(1000L)
            }
        }
    }

    private fun syncPendingTrafficToPanel(force: Boolean, bypassMinThreshold: Boolean = false) {
        val state = _uiState.value
        val sub = state.subscription ?: return
        val tx = state.pendingTrafficTxBytes
        val rx = state.pendingTrafficRxBytes
        val minBytes = when {
            bypassMinThreshold -> 1L
            force -> 1L * 1024L * 1024L
            else -> 5L * 1024L * 1024L
        }
        if (tx + rx < minBytes || isSyncingUsage) return

        val now = System.currentTimeMillis()
        if (!force && now < usageEndpointBackoffUntilMs) return

        isSyncingUsage = true
        lastUsageSyncMs = now
        val batchId = activeBatchId

        viewModelScope.launch {
            try {
                preferencesStore.savePendingTraffic(tx, rx)
                when (
                    val res = repository.reportTrafficUsage(
                        panelOrigin = sub.panelOrigin,
                        token = sub.token,
                        txBytes = tx,
                        rxBytes = rx,
                        batchId = batchId,
                        deviceId = stableDeviceId,
                        appVersion = state.appVersionText
                    )
                ) {
                    is UsageSyncResult.Accepted -> {
                        activeBatchId = UUID.randomUUID().toString()
                        val remainingTx = (_uiState.value.pendingTrafficTxBytes - tx).coerceAtLeast(0L)
                        val remainingRx = (_uiState.value.pendingTrafficRxBytes - rx).coerceAtLeast(0L)
                        preferencesStore.savePendingTraffic(remainingTx, remainingRx)
                        val newServerUsed = if (res.serverUsedBytes >= 0L) res.serverUsedBytes else sub.usedBytes + tx + rx
                        preferencesStore.saveServerUsageUpdate(newServerUsed, res.totalGB)
                        _uiState.update { cur ->
                            cur.copy(
                                pendingTrafficTxBytes = remainingTx,
                                pendingTrafficRxBytes = remainingRx,
                                subscription = cur.subscription?.copy(
                                    usedBytes = newServerUsed,
                                    totalGB = res.totalGB ?: cur.subscription.totalGB
                                )
                            )
                        }
                        appendLog("TRAFFIC", "Synced ${(tx + rx) / 1024} KB to panel", LogLevel.SUCCESS)
                        if (res.quotaExceeded) {
                            val msg = res.reason ?: stringsFor(_uiState.value.language).quotaExceededMessage
                            stopVpnService()
                            _uiState.update { it.copy(bannerMessage = msg, isBannerError = true) }
                        }
                    }

                    is UsageSyncResult.EndpointNotEnabledYet -> {
                        usageEndpointBackoffUntilMs = System.currentTimeMillis() + 15 * 60_000L
                        appendLog(
                            "TRAFFIC",
                            "Panel /api/app/usage not enabled yet; metering accurately on device",
                            LogLevel.INFO
                        )
                    }

                    is UsageSyncResult.Rejected -> {
                        appendLog("QUOTA", "Panel rejected usage: ${res.reason}", LogLevel.ERROR)
                        stopVpnService()
                        _uiState.update { it.copy(bannerMessage = res.reason, isBannerError = true) }
                    }

                    is UsageSyncResult.NetworkError -> {
                        // Keep pending delta intact for next retry with same batchId
                        appendLog("TRAFFIC", "Usage sync deferred (${res.message})", LogLevel.WARN)
                    }
                }
            } finally {
                isSyncingUsage = false
            }
        }
    }

    fun onAppForegrounded() {
        isAppInForeground = true
        offlineSentSinceForeground = false
        val sub = _uiState.value.subscription
        if (_uiState.value.authState is AuthState.Authenticated && sub != null) {
            val vpnOn = _uiState.value.connectionState is ConnectionState.Connected ||
                GloryVpnService.activeTunnel.value.isRunning
            GloryPresenceService.markOnline(
                context = getApplication(),
                origin = sub.panelOrigin,
                token = sub.token,
                deviceId = stableDeviceId,
                deviceName = deviceDisplayName,
                appVersion = localVersionName,
                vpnConnected = vpnOn
            )
            reportPresenceAsync(
                action = "online",
                vpnConnected = vpnOn,
                force = true
            )
        }
    }

    fun onAppBackgrounded(isChangingConfigurations: Boolean = false) {
        if (isChangingConfigurations) return
        isAppInForeground = false
        val isVpnActive = _uiState.value.connectionState is ConnectionState.Connected ||
            GloryVpnService.activeTunnel.value.isRunning
        GloryPresenceService.setVpnConnected(getApplication(), isVpnActive)
        if (_uiState.value.authState is AuthState.Authenticated && !isVpnActive) {
            val sub = _uiState.value.subscription ?: return
            if (!offlineSentSinceForeground) {
                offlineSentSinceForeground = true
                sendOfflinePresenceDetached(sub)
            }
        }
    }

    private fun sendOfflinePresenceDetached(sub: SubscriptionInfo) {
        val appCtx = getApplication<Application>().applicationContext
        val origin = sub.panelOrigin
        val token = sub.token
        val devId = stableDeviceId
        val devName = deviceDisplayName
        val ver = localVersionName
        Thread {
            repository.reportOfflinePresenceBlocking(
                panelOrigin = origin,
                token = token,
                deviceId = devId,
                deviceName = devName,
                appVersion = ver
            )
            GloryPresenceService.markOfflineConfirmed(appCtx)
        }.apply {
            name = "glory-offline-presence"
            isDaemon = true
            start()
        }
    }

    private suspend fun checkPresenceBeforeConnect(): Boolean {
        val sub = _uiState.value.subscription ?: return true
        val now = System.currentTimeMillis()
        if (now < presenceEndpointBackoffUntilMs) return true
        val res = repository.reportPresence(
            panelOrigin = sub.panelOrigin,
            token = sub.token,
            action = "online",
            deviceId = stableDeviceId,
            deviceName = deviceDisplayName,
            appVersion = localVersionName,
            vpnConnected = true
        ) ?: return true
        if (res.endpointNotEnabled) {
            presenceEndpointBackoffUntilMs = now + 15 * 60_000L
            return true
        }
        lastPresenceHeartbeatMs = now
        _uiState.update {
            it.copy(
                presenceStatus = res,
                deviceLimitBlocked = !res.allowed
            )
        }
        if (!res.allowed) {
            appendLog("LIMIT", res.reason ?: "Concurrent device limit exceeded", LogLevel.ERROR)
            return false
        }
        return true
    }

    fun reportPresenceAsync(action: String, vpnConnected: Boolean, force: Boolean = false) {
        val sub = _uiState.value.subscription ?: return
        val now = System.currentTimeMillis()
        if (!force && action != "offline" && now < presenceEndpointBackoffUntilMs) return
        viewModelScope.launch {
            val res = repository.reportPresence(
                panelOrigin = sub.panelOrigin,
                token = sub.token,
                action = action,
                deviceId = stableDeviceId,
                deviceName = deviceDisplayName,
                appVersion = localVersionName,
                vpnConnected = vpnConnected
            ) ?: return@launch
            if (res.endpointNotEnabled) {
                presenceEndpointBackoffUntilMs = System.currentTimeMillis() + 15 * 60_000L
                return@launch
            }
            if (action == "offline") {
                GloryPresenceService.markOfflineConfirmed(getApplication())
            } else if (res.allowed) {
                GloryPresenceService.markOnline(
                    context = getApplication(),
                    origin = sub.panelOrigin,
                    token = sub.token,
                    deviceId = stableDeviceId,
                    deviceName = deviceDisplayName,
                    appVersion = localVersionName,
                    vpnConnected = vpnConnected
                )
            }
            lastPresenceHeartbeatMs = System.currentTimeMillis()
            _uiState.update {
                it.copy(
                    presenceStatus = res,
                    deviceLimitBlocked = if (action == "offline") false else !res.allowed
                )
            }
            if (!res.allowed && action != "offline") {
                appendLog("LIMIT", res.reason ?: "Concurrent device limit exceeded", LogLevel.ERROR)
                stopVpnService()
            } else if (res.clientIp.isNotBlank() && action == "online") {
                appendLog("PRESENCE", "Online (${res.onlineCount}/${if (res.maxDevices > 0) res.maxDevices else "∞"}) • IP: ${res.clientIp}", LogLevel.INFO)
            }
        }
    }

    fun openManageDevicesDialog() {
        _uiState.update { it.copy(showDevicesDialog = true) }
        reportPresenceAsync(
            action = "online",
            vpnConnected = _uiState.value.connectionState is ConnectionState.Connected,
            force = true
        )
    }

    fun kickActiveDevice(targetDeviceId: String) {
        val sub = _uiState.value.subscription ?: return
        if (targetDeviceId.isBlank() || targetDeviceId == stableDeviceId) return
        if (_uiState.value.kickingDeviceId != null) return

        val strings = stringsFor(_uiState.value.language)
        viewModelScope.launch {
            _uiState.update { it.copy(kickingDeviceId = targetDeviceId) }
            val res = repository.reportPresence(
                panelOrigin = sub.panelOrigin,
                token = sub.token,
                action = "kick",
                deviceId = stableDeviceId,
                deviceName = deviceDisplayName,
                appVersion = localVersionName,
                vpnConnected = _uiState.value.connectionState is ConnectionState.Connected,
                targetDeviceId = targetDeviceId
            )
            if (res == null || res.endpointNotEnabled) {
                appendLog("LIMIT", "Kick device request failed or unsupported", LogLevel.WARN)
                _uiState.update {
                    it.copy(
                        kickingDeviceId = null,
                        bannerMessage = strings.kickNotSupportedToast,
                        isBannerError = true
                    )
                }
                return@launch
            }
            appendLog("LIMIT", "Kicked device $targetDeviceId (online: ${res.onlineCount}/${res.maxDevices})", LogLevel.SUCCESS)
            _uiState.update { cur ->
                cur.copy(
                    kickingDeviceId = null,
                    presenceStatus = res,
                    deviceLimitBlocked = if (cur.deviceLimitBlocked) !res.allowed else false,
                    bannerMessage = strings.deviceKickedToast,
                    isBannerError = false
                )
            }
        }
    }

    fun retryAfterDeviceLimit() {
        _uiState.update { it.copy(deviceLimitBlocked = false) }
        reportPresenceAsync(
            action = "online",
            vpnConnected = _uiState.value.connectionState is ConnectionState.Connected,
            force = true
        )
    }

    fun dismissDeviceLimitDialog() {
        _uiState.update { it.copy(deviceLimitBlocked = false, showDevicesDialog = false) }
    }

    fun checkServerMeta(manual: Boolean = false) {
        val sub = _uiState.value.subscription ?: return
        val now = System.currentTimeMillis()
        if (!manual && now < metaEndpointBackoffUntilMs) return
        if (_uiState.value.isCheckingUpdates) return
        viewModelScope.launch {
            if (manual) {
                _uiState.update { it.copy(isCheckingUpdates = true) }
            }
            val meta = repository.fetchAppMeta(
                panelOrigin = sub.panelOrigin,
                token = sub.token,
                appVersion = localVersionName,
                versionCode = localVersionCode
            )
            if (meta.endpointNotEnabled) {
                metaEndpointBackoffUntilMs = System.currentTimeMillis() + 15 * 60_000L
            }
            if (!meta.supportUrl.isNullOrBlank() || !meta.renewUrl.isNullOrBlank()) {
                val mergedSupport = meta.supportUrl ?: _uiState.value.subscription?.supportUrl
                val mergedRenew = meta.renewUrl ?: _uiState.value.subscription?.renewUrl
                preferencesStore.saveSupportRenewUrls(mergedSupport, mergedRenew)
                _uiState.update { cur ->
                    cur.copy(
                        subscription = cur.subscription?.copy(
                            supportUrl = mergedSupport,
                            renewUrl = mergedRenew
                        )
                    )
                }
            }
            val hasNewUpdate = applyServerMeta(meta.update, meta.announcement)
            if (manual) {
                val strings = stringsFor(_uiState.value.language)
                val isFa = _uiState.value.language == AppLanguage.FA
                val (msg, isErr) = when {
                    hasNewUpdate -> null to false
                    meta.endpointNotEnabled -> (if (isFa) "بخش بررسی آپدیت هنوز در پنل فعال نیست." else "Update endpoint is not enabled on panel.") to true
                    !meta.errorMessage.isNullOrBlank() -> (if (isFa) "خطا در بررسی آپدیت: ${meta.errorMessage}" else "Update check failed: ${meta.errorMessage}") to true
                    else -> strings.appUpToDateToast to false
                }
                _uiState.update {
                    it.copy(
                        isCheckingUpdates = false,
                        bannerMessage = msg ?: it.bannerMessage,
                        isBannerError = if (msg != null) isErr else it.isBannerError
                    )
                }
            }
        }
    }

    private fun applyServerMeta(update: AppUpdateInfo?, announcement: ServerAnnouncementInfo?): Boolean {
        var foundUpdate = false
        if (update != null && GloryServerExtras.isNewerVersion(
                remoteVersion = update.version,
                remoteVersionCode = update.versionCode,
                localVersion = localVersionName,
                localVersionCode = localVersionCode
            )
        ) {
            foundUpdate = true
            appendLog("UPDATE", "New version available: v${update.version}", LogLevel.INFO)
            _uiState.update {
                it.copy(
                    pendingUpdate = update,
                    updateDownloadError = null,
                    updateDownloadCompleted = false,
                    updateDownloadProgress = 0
                )
            }
        }

        if (announcement != null && announcement.id !in _uiState.value.seenAnnouncementIds) {
            val nextSeen = _uiState.value.seenAnnouncementIds + announcement.id
            _uiState.update {
                it.copy(
                    seenAnnouncementIds = nextSeen,
                    activeAnnouncement = announcement
                )
            }
            viewModelScope.launch {
                preferencesStore.saveSeenAnnouncementIds(nextSeen)
            }
            if (announcement.notify) {
                GloryServerExtras.postAnnouncementNotification(getApplication(), announcement)
            }
            appendLog("MSG", "Server announcement received: ${announcement.title}", LogLevel.INFO)
        }
        return foundUpdate
    }

    fun startUpdateDownload(onReadyToOpenUrl: (String) -> Unit) {
        val update = _uiState.value.pendingUpdate ?: return
        if (_uiState.value.isDownloadingUpdate) return
        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isDownloadingUpdate = true,
                    updateDownloadProgress = 0,
                    updateDownloadDetail = null,
                    updateDownloadError = null,
                    updateDownloadCompleted = false
                )
            }
            val destFile = File(getApplication<Application>().cacheDir, "updates/gloryvpn-update.apk")
            val result = repository.downloadUpdateFile(
                url = update.downloadUrl,
                destFile = destFile
            ) { pct, downloaded, total ->
                val dlMb = String.format(Locale.US, "%.1f MB", downloaded / (1024.0 * 1024.0))
                val detail = if (total > 0L) {
                    val totMb = String.format(Locale.US, "%.1f MB", total / (1024.0 * 1024.0))
                    "$pct% • $dlMb / $totMb"
                } else {
                    dlMb
                }
                _uiState.update {
                    it.copy(
                        updateDownloadProgress = pct,
                        updateDownloadDetail = detail
                    )
                }
            }
            result.fold(
                onSuccess = {
                    appendLog("UPDATE", "Downloaded v${update.version} update package", LogLevel.SUCCESS)
                    _uiState.update {
                        it.copy(
                            isDownloadingUpdate = false,
                            updateDownloadProgress = 100,
                            updateDownloadCompleted = true
                        )
                    }
                    onReadyToOpenUrl(update.downloadUrl)
                },
                onFailure = { err ->
                    appendLog("UPDATE", "Update download failed: ${err.message}", LogLevel.ERROR)
                    _uiState.update {
                        it.copy(
                            isDownloadingUpdate = false,
                            updateDownloadError = err.localizedMessage ?: "Download failed"
                        )
                    }
                }
            )
        }
    }

    fun dismissUpdateDialog() {
        val upd = _uiState.value.pendingUpdate
        if (upd != null && upd.force) return
        updateDownloadJob?.cancel()
        _uiState.update {
            it.copy(
                pendingUpdate = null,
                isDownloadingUpdate = false,
                updateDownloadError = null
            )
        }
    }

    fun dismissAnnouncementDialog() {
        _uiState.update { it.copy(activeAnnouncement = null) }
    }

    private fun safeUidTx(uid: Int): Long = try {
        TrafficStats.getUidTxBytes(uid).takeIf { it != TrafficStats.UNSUPPORTED.toLong() } ?: -1L
    } catch (_: Throwable) {
        -1L
    }

    private fun safeUidRx(uid: Int): Long = try {
        TrafficStats.getUidRxBytes(uid).takeIf { it != TrafficStats.UNSUPPORTED.toLong() } ?: -1L
    } catch (_: Throwable) {
        -1L
    }

    private fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
        lastUidTxBytes = -1L
        lastUidRxBytes = -1L
    }

    override fun onCleared() {
        val isVpnActive = _uiState.value.connectionState is ConnectionState.Connected ||
            GloryVpnService.activeTunnel.value.isRunning
        val sub = _uiState.value.subscription
        if (!isVpnActive && sub != null && !offlineSentSinceForeground) {
            offlineSentSinceForeground = true
            sendOfflinePresenceDetached(sub)
        }
        stopTimer()
        pingAllJob?.cancel()
        updateDownloadJob?.cancel()
        super.onCleared()
    }
}
