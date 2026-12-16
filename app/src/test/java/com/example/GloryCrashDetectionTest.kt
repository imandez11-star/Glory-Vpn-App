package com.example

import android.content.Intent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
import com.example.vpn.GloryVpnService
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GloryCrashDetectionTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `main activity launches and toggles theme and language without crashing`() {
        composeRule.waitForIdle()
        // Wait briefly for bootstrapSession to move from CheckingSession -> LoggedOut
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("login_theme_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("login_language_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("login_theme_toggle").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `vpn service start and stop do not crash`() {
        val controller = Robolectric.buildService(GloryVpnService::class.java)
        val service = controller.create().get()
        val startIntent = Intent(service, GloryVpnService::class.java).apply {
            action = GloryVpnService.ACTION_START
            putExtra(GloryVpnService.EXTRA_SERVER_NAME, "Germany #1")
            putExtra(GloryVpnService.EXTRA_SPLIT_ENABLED, true)
            putExtra(GloryVpnService.EXTRA_SPLIT_BYPASS, true)
            putStringArrayListExtra(GloryVpnService.EXTRA_SPLIT_PACKAGES, arrayListOf("com.android.chrome"))
        }
        service.onStartCommand(startIntent, 0, 1)
        val stopIntent = Intent(service, GloryVpnService::class.java).apply {
            action = GloryVpnService.ACTION_STOP
        }
        service.onStartCommand(stopIntent, 0, 2)
        controller.destroy()
    }
}
