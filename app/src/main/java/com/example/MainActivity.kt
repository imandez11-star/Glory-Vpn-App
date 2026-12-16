package com.example

import android.app.Activity
import android.graphics.Color
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.AuthState
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.SessionCheckingScreen
import com.example.ui.theme.GloryVpnTheme
import com.example.viewmodel.GloryViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        setContent {
            val viewModel: GloryViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val context = LocalContext.current

            val vpnPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult()
            ) { result ->
                if (result.resultCode == Activity.RESULT_OK) {
                    viewModel.onVpnPermissionGrantedAndConnect()
                } else {
                    viewModel.onVpnPermissionDenied()
                }
            }

            GloryVpnTheme(language = uiState.language) {
                Crossfade(
                    targetState = uiState.authState,
                    animationSpec = tween(durationMillis = 260),
                    label = "auth_gate_transition"
                ) { auth ->
                    when (auth) {
                        is AuthState.CheckingSession -> {
                            SessionCheckingScreen()
                        }

                        is AuthState.LoggedOut -> {
                            LoginScreen(
                                linkInput = uiState.loginLinkInput,
                                isVerifying = false,
                                errorMessage = auth.errorMessage,
                                onLinkChanged = viewModel::onLoginLinkChanged,
                                onSubmit = viewModel::submitSubscriptionLink,
                                onToggleLanguage = viewModel::toggleLanguage
                            )
                        }

                        is AuthState.Verifying -> {
                            LoginScreen(
                                linkInput = uiState.loginLinkInput,
                                isVerifying = true,
                                errorMessage = null,
                                onLinkChanged = viewModel::onLoginLinkChanged,
                                onSubmit = viewModel::submitSubscriptionLink,
                                onToggleLanguage = viewModel::toggleLanguage
                            )
                        }

                        is AuthState.Authenticated -> {
                            DashboardScreen(
                                uiState = uiState,
                                onConnectClick = {
                                    val prepareIntent = VpnService.prepare(context)
                                    if (prepareIntent != null) {
                                        vpnPermissionLauncher.launch(prepareIntent)
                                    } else {
                                        viewModel.onVpnPermissionGrantedAndConnect()
                                    }
                                },
                                onDisconnectClick = viewModel::disconnectVpn,
                                onSelectServer = viewModel::selectServer,
                                onTestAllPings = viewModel::testAllServerPings,
                                onTestSinglePing = viewModel::testSingleServerPing,
                                onRefreshSubscription = viewModel::refreshSubscription,
                                onToggleLanguage = viewModel::toggleLanguage,
                                onCopySubLink = { msg -> viewModel.showTransientBanner(msg, isError = false) },
                                onDismissBanner = viewModel::dismissBanner,
                                onLogoutConfirmed = viewModel::logout
                            )
                        }
                    }
                }
            }
        }
    }
}
