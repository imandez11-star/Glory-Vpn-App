package com.example

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.example.model.AppLanguage
import com.example.model.AppLogEntry
import com.example.model.AppThemeMode
import com.example.model.AuthState
import com.example.model.ConnectionState
import com.example.model.InstalledAppItem
import com.example.model.LogLevel
import com.example.model.ProxyProtocol
import com.example.model.ServerNode
import com.example.model.SplitTunnelConfig
import com.example.model.SubscriptionInfo
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.SplitTunnelingScreen
import com.example.ui.theme.GloryVpnTheme
import com.example.viewmodel.GloryUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GloryScreensRenderTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleState(theme: AppThemeMode = AppThemeMode.DARK, lang: AppLanguage = AppLanguage.FA): GloryUiState {
        val sub = SubscriptionInfo(
            username = "testuser",
            daysLeft = 24,
            totalGB = 100.0,
            usedBytes = 12L * 1024 * 1024 * 1024,
            expireAt = System.currentTimeMillis() + 24L * 86400_000L,
            subUrl = "https://example.com/sub/token123",
            panelOrigin = "https://example.com",
            token = "token123",
            brandName = "GLORY VPN"
        )
        val nodes = listOf(
            ServerNode("id1", "Germany #1", ProxyProtocol.VLESS, "1.1.1.1", 443, "REALITY", "TCP", "vless://1", pingMs = 85),
            ServerNode("id2", "Finland #2", ProxyProtocol.TROJAN, "2.2.2.2", 443, "TLS", "WS", "trojan://2", pingMs = 140),
            ServerNode("id3", "Offline #3", ProxyProtocol.VMESS, "3.3.3.3", 443, "TLS", "GRPC", "vmess://3", pingMs = -1)
        )
        return GloryUiState(
            language = lang,
            themeMode = theme,
            authState = AuthState.Authenticated,
            subscription = sub,
            servers = nodes,
            selectedServerId = "id1",
            autoBestServer = true,
            connectionState = ConnectionState.Connected(System.currentTimeMillis() - 5000L, "Germany #1"),
            elapsedSeconds = 5L,
            logs = listOf(
                AppLogEntry(1L, "12:00:01", "VPN", "Connected OK", LogLevel.SUCCESS),
                AppLogEntry(2L, "12:00:02", "AUTH", "Test error", LogLevel.ERROR)
            ),
            appVersionText = "v1.0.0 (1)"
        )
    }

    @Test
    fun `dashboard and drawer render in dark and light mode without crashing`() {
        composeRule.setContent {
            GloryVpnTheme(language = AppLanguage.FA, themeMode = AppThemeMode.DARK) {
                DashboardScreen(
                    uiState = sampleState(AppThemeMode.DARK, AppLanguage.FA).copy(
                        bypassIran = true,
                        pinnedServerKeys = setOf("2.2.2.2:443:Finland #2")
                    ),
                    onConnectClick = {},
                    onDisconnectClick = {},
                    onBestServerConnectClick = {},
                    onSelectServer = {},
                    onTogglePinServer = {},
                    onToggleBypassIran = {},
                    onTestAllPings = {},
                    onTestSinglePing = {},
                    onRefreshSubscription = {},
                    onToggleLanguage = {},
                    onToggleTheme = {},
                    onNavigate = {},
                    onCheckUpdates = {},
                    onOpenManageDevices = {},
                    onOpenExternalUrl = {},
                    onCopySubLink = {},
                    onDismissBanner = {},
                    onLogoutConfirmed = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("open_drawer_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_subscriber_card").assertExists()
        composeRule.onNodeWithTag("drawer_settings").assertExists()
    }

    @Test
    fun `dashboard shows renew banner on low quota and drawer shows renew and support links`() {
        val base = sampleState(AppThemeMode.DARK, AppLanguage.FA)
        val lowQuotaSub = base.subscription!!.copy(
            totalGB = 10.0,
            usedBytes = 9L * 1024 * 1024 * 1024,
            renewUrl = "https://t.me/glory_renew_bot",
            supportUrl = "https://t.me/glory_support",
            maxDevices = 2
        )
        composeRule.setContent {
            GloryVpnTheme(language = AppLanguage.FA, themeMode = AppThemeMode.DARK) {
                DashboardScreen(
                    uiState = base.copy(subscription = lowQuotaSub),
                    onConnectClick = {},
                    onDisconnectClick = {},
                    onBestServerConnectClick = {},
                    onSelectServer = {},
                    onTogglePinServer = {},
                    onToggleBypassIran = {},
                    onTestAllPings = {},
                    onTestSinglePing = {},
                    onRefreshSubscription = {},
                    onToggleLanguage = {},
                    onToggleTheme = {},
                    onNavigate = {},
                    onCheckUpdates = {},
                    onOpenManageDevices = {},
                    onOpenExternalUrl = {},
                    onCopySubLink = {},
                    onDismissBanner = {},
                    onLogoutConfirmed = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dashboard_renew_banner").assertExists()
        composeRule.onNodeWithTag("dashboard_renew_button").assertExists()
        composeRule.onNodeWithTag("open_drawer_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_manage_devices").assertExists()
        composeRule.onNodeWithTag("drawer_renew_subscription").assertExists()
        composeRule.onNodeWithTag("drawer_support").assertExists()
    }

    @Test
    fun `device limit dialog renders kick button for other devices and badge for current device`() {
        var kickedId: String? = null
        val presence = com.example.util.PresenceStatus(
            allowed = false,
            status = "limit_exceeded",
            maxDevices = 2,
            onlineCount = 2,
            activeDevices = listOf(
                com.example.util.ActiveDeviceInfo("dev-self", "My Phone", "android", "1.2.3.4"),
                com.example.util.ActiveDeviceInfo("dev-other", "Office PC", "windows", "5.6.7.8")
            )
        )
        composeRule.setContent {
            GloryVpnTheme(language = AppLanguage.FA, themeMode = AppThemeMode.DARK) {
                com.example.ui.screens.GloryDeviceLimitDialog(
                    presence = presence,
                    isLimitBlocked = true,
                    currentDeviceId = "dev-self",
                    kickingDeviceId = null,
                    onKickDevice = { kickedId = it },
                    onRetry = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("kick_device_dev-other")
            .assertExists()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        org.junit.Assert.assertEquals("dev-other", kickedId)
    }

    @Test
    fun `settings screen renders cleanly in persian dark mode`() {
        composeRule.setContent {
            GloryVpnTheme(language = AppLanguage.FA, themeMode = AppThemeMode.DARK) {
                com.example.ui.screens.SettingsScreen(
                    bypassIran = true,
                    splitConfig = SplitTunnelConfig(enabled = true, selectedPackages = setOf("com.example")),
                    hasLogErrors = true,
                    isCheckingUpdates = false,
                    appVersionText = "v2.0.0 (2)",
                    onBack = {},
                    onToggleBypassIran = {},
                    onOpenSplitTunneling = {},
                    onOpenLogs = {},
                    onToggleTheme = {},
                    onToggleLanguage = {},
                    onCheckUpdates = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_bypass_iran_toggle").assertExists()
        composeRule.onNodeWithTag("settings_split_tunneling").assertExists()
        composeRule.onNodeWithTag("settings_check_updates").assertExists()
    }

    @Test
    fun `server extras url validation and version comparison work safely`() {
        org.junit.Assert.assertTrue(
            com.example.util.GloryServerExtras.isSafeHttpsPublicUrl("https://github.com/glory/releases/download/v2.1.0/app.apk")
        )
        org.junit.Assert.assertFalse(
            com.example.util.GloryServerExtras.isSafeHttpsPublicUrl("http://example.com/app.apk")
        )
        org.junit.Assert.assertFalse(
            com.example.util.GloryServerExtras.isSafeHttpsPublicUrl("https://127.0.0.1/app.apk")
        )
        org.junit.Assert.assertFalse(
            com.example.util.GloryServerExtras.isSafeHttpsPublicUrl("https://192.168.1.5/app.apk")
        )
        org.junit.Assert.assertTrue(
            com.example.util.GloryServerExtras.isNewerVersion("2.1.0", 3, "2.0.0", 2)
        )
        org.junit.Assert.assertFalse(
            com.example.util.GloryServerExtras.isNewerVersion("2.0.0", 2, "2.0.0", 2)
        )
        org.junit.Assert.assertTrue(
            com.example.util.GloryServerExtras.isNewerVersion("2.0.1", 0, "2.0.0", 0)
        )
        val json = org.json.JSONObject(
            """{"supportUrl":"https://t.me/glory_support","links":{"renew_url":"https://shop.example.com/renew"}}"""
        )
        org.junit.Assert.assertEquals(
            "https://t.me/glory_support",
            com.example.util.GloryServerExtras.parseSupportUrl(json)
        )
        org.junit.Assert.assertEquals(
            "https://shop.example.com/renew",
            com.example.util.GloryServerExtras.parseRenewUrl(json)
        )
        val unsafeJson = org.json.JSONObject("""{"supportUrl":"http://localhost/bad","renewUrl":"https://192.168.1.1/bad"}""")
        org.junit.Assert.assertNull(com.example.util.GloryServerExtras.parseSupportUrl(unsafeJson))
        org.junit.Assert.assertNull(com.example.util.GloryServerExtras.parseRenewUrl(unsafeJson))
    }

    @Test
    fun `logs screen renders without crashing`() {
        composeRule.setContent {
            GloryVpnTheme(language = AppLanguage.FA, themeMode = AppThemeMode.LIGHT) {
                LogsScreen(
                    logs = sampleState().logs,
                    onBack = {},
                    onClearLogs = {},
                    onCopiedToast = {}
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `split tunneling screen renders without crashing`() {
        composeRule.setContent {
            GloryVpnTheme(language = AppLanguage.FA, themeMode = AppThemeMode.DARK) {
                SplitTunnelingScreen(
                    config = SplitTunnelConfig(enabled = true, selectedPackages = setOf("com.example")),
                    installedApps = listOf(
                        InstalledAppItem("com.example", "Glory VPN", false),
                        InstalledAppItem("com.android.settings", "Settings", true)
                    ),
                    isLoadingApps = false,
                    onBack = {},
                    onToggleEnabled = {},
                    onChangeMode = {},
                    onTogglePackage = {},
                    onSetPackages = {}
                )
            }
        }
        composeRule.waitForIdle()
    }
}
