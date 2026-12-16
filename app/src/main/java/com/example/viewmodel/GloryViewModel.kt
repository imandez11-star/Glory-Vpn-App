package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.GloryPreferencesStore
import com.example.data.GloryRepository
import com.example.data.SubscriptionLinkParser
import com.example.data.VerificationResult
import com.example.model.AppLanguage
import com.example.model.AuthState
import com.example.model.ConnectionState
import com.example.model.LinkParseResult
import com.example.model.LinkValidationError
import com.example.model.ServerNode
import com.example.model.SubscriptionInfo
import com.example.model.SubscriptionLinkParts
import com.example.ui.strings.stringsFor
import com.example.vpn.GloryVpnService
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GloryUiState(
    val language: AppLanguage = AppLanguage.FA,
    val authState: AuthState = AuthState.CheckingSession,
    val loginLinkInput: String = "https://sub.spotacc.ir/sub/2doD12KKCGOttprf",
    val subscription: SubscriptionInfo? = null,
    val servers: List<ServerNode> = emptyList(),
    val selectedServerId: String? = null,
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val elapsedSeconds: Long = 0L,
    val isRefreshing: Boolean = false,
    val isTestingAllPings: Boolean = false,
    val bannerMessage: String? = null,
    val isBannerError: Boolean = false
) {
    val selectedServer: ServerNode?
        get() = servers.firstOrNull { it.id == selectedServerId } ?: servers.firstOrNull()
}

class GloryViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = GloryRepository()
    private val preferencesStore = GloryPreferencesStore(application.applicationContext)

    private val _uiState = MutableStateFlow(GloryUiState())
    val uiState: StateFlow<GloryUiState> = _uiState.asStateFlow()

    private var timerJob: Job? = null

    init {
        observeTunnelService()
        bootstrapSession()
    }

    private fun observeTunnelService() {
        viewModelScope.launch {
            GloryVpnService.activeTunnel.collect { tunnel ->
                if (tunnel.isRunning) {
                    _uiState.update {
                        it.copy(
                            connectionState = ConnectionState.Connected(
                                connectedSinceMs = tunnel.startedAtMs,
                                serverName = tunnel.serverName
                            )
                        )
                    }
                    startTimer(tunnel.startedAtMs)
                } else {
                    stopTimer()
                    _uiState.update { current ->
                        if (current.connectionState is ConnectionState.Connected ||
                            current.connectionState is ConnectionState.Disconnecting
                        ) {
                            current.copy(
                                connectionState = ConnectionState.Disconnected,
                                elapsedSeconds = 0L
                            )
                        } else {
                            current
                        }
                    }
                }
            }
        }
    }

    private fun bootstrapSession() {
        viewModelScope.launch {
            val saved = preferencesStore.sessionFlow.first()
            _uiState.update { it.copy(language = saved.language) }

            val sub = saved.subscription
            if (sub == null) {
                _uiState.update { it.copy(authState = AuthState.LoggedOut()) }
                return@launch
            }

            // Re-validate stored subscription online against /api/app/check/{token}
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
                    _uiState.update {
                        it.copy(
                            authState = AuthState.Authenticated,
                            subscription = result.subscription,
                            servers = result.nodes,
                            selectedServerId = chosenId,
                            loginLinkInput = result.subscription.subUrl
                        )
                    }
                }

                is VerificationResult.Rejected -> {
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
                    // Check local expiry before allowing cached offline entry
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
                        val cachedNodes = SubscriptionLinkParser.decodeSubscriptionBody(saved.rawNodesPayload)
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

            is LinkParseResult.Success -> {
                verifyAndSignIn(parsed.parts)
            }
        }
    }

    private fun verifyAndSignIn(parts: SubscriptionLinkParts) {
        viewModelScope.launch {
            _uiState.update { it.copy(authState = AuthState.Verifying) }

            when (val result = repository.verifyAndFetchSubscription(parts)) {
                is VerificationResult.Valid -> {
                    val chosenId = result.nodes.firstOrNull()?.id
                    preferencesStore.saveVerifiedSession(
                        subscription = result.subscription,
                        rawNodesPayload = result.rawNodesPayload,
                        selectedServerId = chosenId
                    )
                    _uiState.update {
                        it.copy(
                            authState = AuthState.Authenticated,
                            subscription = result.subscription,
                            servers = result.nodes,
                            selectedServerId = chosenId,
                            loginLinkInput = result.subscription.subUrl,
                            bannerMessage = null,
                            isBannerError = false
                        )
                    }
                }

                is VerificationResult.Rejected -> {
                    _uiState.update {
                        it.copy(authState = AuthState.LoggedOut(errorMessage = result.reason))
                    }
                }

                is VerificationResult.NetworkError -> {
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
                    _uiState.update {
                        it.copy(
                            isRefreshing = false,
                            subscription = result.subscription,
                            servers = result.nodes,
                            selectedServerId = chosenId,
                            bannerMessage = strings.refreshSuccessToast,
                            isBannerError = false
                        )
                    }
                }

                is VerificationResult.Rejected -> {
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
            val wasConnected = _uiState.value.connectionState is ConnectionState.Connected
            _uiState.update { it.copy(selectedServerId = serverId) }
            if (wasConnected) {
                val nextServer = _uiState.value.servers.firstOrNull { it.id == serverId }
                if (nextServer != null) {
                    startVpnService(nextServer.remark)
                }
            }
        }
    }

    fun testAllServerPings() {
        val currentServers = _uiState.value.servers
        if (currentServers.isEmpty() || _uiState.value.isTestingAllPings) return

        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    isTestingAllPings = true,
                    servers = state.servers.map { it.copy(isTestingPing = true) }
                )
            }

            val measured = currentServers.map { node ->
                async {
                    val latency = repository.measureTcpLatency(node.host, node.port)
                    node.id to latency
                }
            }.awaitAll().toMap()

            _uiState.update { state ->
                val updatedList = state.servers.map { node ->
                    node.copy(
                        pingMs = measured[node.id] ?: -1,
                        isTestingPing = false
                    )
                }
                state.copy(
                    isTestingAllPings = false,
                    servers = updatedList
                )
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
                state.copy(
                    servers = state.servers.map {
                        if (it.id == serverId) it.copy(pingMs = latency, isTestingPing = false) else it
                    }
                )
            }
        }
    }

    fun onVpnPermissionGrantedAndConnect() {
        val server = _uiState.value.selectedServer
        val strings = stringsFor(_uiState.value.language)
        if (server == null) {
            _uiState.update { it.copy(bannerMessage = strings.selectServerPrompt, isBannerError = true) }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    connectionState = ConnectionState.Connecting,
                    bannerMessage = null
                )
            }
            // Measure real latency on the selected server during handshake
            val ping = repository.measureTcpLatency(server.host, server.port)
            _uiState.update { state ->
                state.copy(
                    servers = state.servers.map {
                        if (it.id == server.id) it.copy(pingMs = ping) else it
                    }
                )
            }
            startVpnService(server.remark)
        }
    }

    fun onVpnPermissionDenied() {
        val strings = stringsFor(_uiState.value.language)
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Disconnected,
                bannerMessage = strings.vpnPermissionDenied,
                isBannerError = true
            )
        }
    }

    fun disconnectVpn() {
        _uiState.update { it.copy(connectionState = ConnectionState.Disconnecting) }
        stopVpnService()
    }

    fun toggleLanguage() {
        val next = if (_uiState.value.language == AppLanguage.FA) AppLanguage.EN else AppLanguage.FA
        viewModelScope.launch {
            preferencesStore.saveLanguage(next)
            _uiState.update { it.copy(language = next) }
        }
    }

    fun showTransientBanner(message: String, isError: Boolean = false) {
        _uiState.update { it.copy(bannerMessage = message, isBannerError = isError) }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    fun logout() {
        viewModelScope.launch {
            stopVpnService()
            preferencesStore.clearSession()
            _uiState.update {
                it.copy(
                    authState = AuthState.LoggedOut(),
                    subscription = null,
                    servers = emptyList(),
                    selectedServerId = null,
                    connectionState = ConnectionState.Disconnected,
                    elapsedSeconds = 0L,
                    loginLinkInput = "",
                    bannerMessage = null
                )
            }
        }
    }

    private fun startVpnService(serverName: String) {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, GloryVpnService::class.java).apply {
            action = GloryVpnService.ACTION_START
            putExtra(GloryVpnService.EXTRA_SERVER_NAME, serverName)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(intent)
        } else {
            ctx.startService(intent)
        }
    }

    private fun stopVpnService() {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, GloryVpnService::class.java).apply {
            action = GloryVpnService.ACTION_STOP
        }
        ctx.startService(intent)
    }

    private fun startTimer(startedAtMs: Long) {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (true) {
                val secs = ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L)
                _uiState.update { it.copy(elapsedSeconds = secs) }
                delay(1000L)
            }
        }
    }

    private fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
    }

    override fun onCleared() {
        stopTimer()
        super.onCleared()
    }
}
