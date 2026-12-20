package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppLanguage
import com.example.model.AppThemeMode
import com.example.model.PersistedSession
import com.example.model.SplitTunnelConfig
import com.example.model.SplitTunnelMode
import com.example.model.SubscriptionInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.gloryDataStore by preferencesDataStore(name = "glory_vpn_prefs")

class GloryPreferencesStore(private val context: Context) {

    private object Keys {
        val SUB_URL = stringPreferencesKey("saved_sub_url")
        val PANEL_ORIGIN = stringPreferencesKey("saved_panel_origin")
        val TOKEN = stringPreferencesKey("saved_token")
        val USERNAME = stringPreferencesKey("saved_username")
        val DAYS_LEFT = intPreferencesKey("saved_days_left")
        val TOTAL_GB = doublePreferencesKey("saved_total_gb")
        val USED_BYTES = longPreferencesKey("saved_used_bytes")
        val EXPIRE_AT = longPreferencesKey("saved_expire_at")
        val BRAND_NAME = stringPreferencesKey("saved_brand_name")
        val LAST_SYNCED_AT = longPreferencesKey("saved_last_synced_at")
        val RAW_NODES_PAYLOAD = stringPreferencesKey("saved_raw_nodes_payload")
        val SELECTED_SERVER_ID = stringPreferencesKey("selected_server_id")
        val LANGUAGE = stringPreferencesKey("app_language")
        val THEME_MODE = stringPreferencesKey("app_theme_mode")
        val AUTO_BEST_SERVER = booleanPreferencesKey("auto_best_server")
        val BYPASS_IRAN = booleanPreferencesKey("bypass_iran_enabled")
        val PINNED_SERVER_KEYS = stringSetPreferencesKey("pinned_server_keys")
        val SEEN_ANNOUNCEMENT_IDS = stringSetPreferencesKey("seen_announcement_ids")
        val MAX_DEVICES = intPreferencesKey("saved_max_devices")
        val SUPPORT_URL = stringPreferencesKey("saved_support_url")
        val RENEW_URL = stringPreferencesKey("saved_renew_url")
        val PENDING_TRAFFIC_TX = longPreferencesKey("pending_traffic_tx_bytes")
        val PENDING_TRAFFIC_RX = longPreferencesKey("pending_traffic_rx_bytes")
        val SPLIT_ENABLED = booleanPreferencesKey("split_tunnel_enabled")
        val SPLIT_MODE = stringPreferencesKey("split_tunnel_mode")
        val SPLIT_PACKAGES = stringSetPreferencesKey("split_tunnel_packages")
    }

    val sessionFlow: Flow<PersistedSession> = context.gloryDataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
        val subUrl = prefs[Keys.SUB_URL]
        val origin = prefs[Keys.PANEL_ORIGIN]
        val token = prefs[Keys.TOKEN]

        val subscription = if (!subUrl.isNullOrBlank() && !origin.isNullOrBlank() && !token.isNullOrBlank()) {
            SubscriptionInfo(
                username = prefs[Keys.USERNAME] ?: "Glory User",
                daysLeft = prefs[Keys.DAYS_LEFT] ?: 0,
                totalGB = prefs[Keys.TOTAL_GB] ?: 0.0,
                usedBytes = prefs[Keys.USED_BYTES] ?: 0L,
                expireAt = prefs[Keys.EXPIRE_AT]?.takeIf { it > 0L },
                subUrl = subUrl,
                panelOrigin = origin,
                token = token,
                brandName = prefs[Keys.BRAND_NAME] ?: "GLORY VPN",
                maxDevices = prefs[Keys.MAX_DEVICES] ?: 0,
                supportUrl = prefs[Keys.SUPPORT_URL]?.takeIf { it.isNotBlank() },
                renewUrl = prefs[Keys.RENEW_URL]?.takeIf { it.isNotBlank() },
                lastSyncedAt = prefs[Keys.LAST_SYNCED_AT] ?: System.currentTimeMillis()
            )
        } else {
            null
        }

        val language = when (prefs[Keys.LANGUAGE]) {
            AppLanguage.EN.name -> AppLanguage.EN
            else -> AppLanguage.FA
        }

        val themeMode = when (prefs[Keys.THEME_MODE]) {
            AppThemeMode.LIGHT.name -> AppThemeMode.LIGHT
            else -> AppThemeMode.DARK
        }

        val splitMode = when (prefs[Keys.SPLIT_MODE]) {
            SplitTunnelMode.ALLOW_SELECTED.name -> SplitTunnelMode.ALLOW_SELECTED
            else -> SplitTunnelMode.BYPASS_SELECTED
        }

        PersistedSession(
            subscription = subscription,
            rawNodesPayload = prefs[Keys.RAW_NODES_PAYLOAD].orEmpty(),
            selectedServerId = prefs[Keys.SELECTED_SERVER_ID],
            language = language,
            themeMode = themeMode,
            autoBestServer = prefs[Keys.AUTO_BEST_SERVER] ?: true,
            bypassIran = prefs[Keys.BYPASS_IRAN] ?: true,
            pinnedServerKeys = prefs[Keys.PINNED_SERVER_KEYS] ?: emptySet(),
            seenAnnouncementIds = prefs[Keys.SEEN_ANNOUNCEMENT_IDS] ?: emptySet(),
            pendingTrafficTxBytes = prefs[Keys.PENDING_TRAFFIC_TX] ?: 0L,
            pendingTrafficRxBytes = prefs[Keys.PENDING_TRAFFIC_RX] ?: 0L,
            splitTunnelConfig = SplitTunnelConfig(
                enabled = prefs[Keys.SPLIT_ENABLED] ?: false,
                mode = splitMode,
                selectedPackages = prefs[Keys.SPLIT_PACKAGES] ?: emptySet()
            )
        )
    }

    suspend fun saveVerifiedSession(
        subscription: SubscriptionInfo,
        rawNodesPayload: String,
        selectedServerId: String?
    ) {
        context.gloryDataStore.edit { prefs ->
            prefs[Keys.SUB_URL] = subscription.subUrl
            prefs[Keys.PANEL_ORIGIN] = subscription.panelOrigin
            prefs[Keys.TOKEN] = subscription.token
            prefs[Keys.USERNAME] = subscription.username
            prefs[Keys.DAYS_LEFT] = subscription.daysLeft
            prefs[Keys.TOTAL_GB] = subscription.totalGB
            prefs[Keys.USED_BYTES] = subscription.usedBytes
            if (subscription.expireAt != null) {
                prefs[Keys.EXPIRE_AT] = subscription.expireAt
            } else {
                prefs.remove(Keys.EXPIRE_AT)
            }
            prefs[Keys.BRAND_NAME] = subscription.brandName
            prefs[Keys.MAX_DEVICES] = subscription.maxDevices
            if (!subscription.supportUrl.isNullOrBlank()) {
                prefs[Keys.SUPPORT_URL] = subscription.supportUrl
            } else {
                prefs.remove(Keys.SUPPORT_URL)
            }
            if (!subscription.renewUrl.isNullOrBlank()) {
                prefs[Keys.RENEW_URL] = subscription.renewUrl
            } else {
                prefs.remove(Keys.RENEW_URL)
            }
            prefs[Keys.LAST_SYNCED_AT] = subscription.lastSyncedAt
            prefs[Keys.RAW_NODES_PAYLOAD] = rawNodesPayload
            if (selectedServerId != null) {
                prefs[Keys.SELECTED_SERVER_ID] = selectedServerId
            }
        }
    }

    suspend fun saveSupportRenewUrls(supportUrl: String?, renewUrl: String?) {
        context.gloryDataStore.edit { prefs ->
            if (!supportUrl.isNullOrBlank()) {
                prefs[Keys.SUPPORT_URL] = supportUrl
            }
            if (!renewUrl.isNullOrBlank()) {
                prefs[Keys.RENEW_URL] = renewUrl
            }
        }
    }

    suspend fun saveSelectedServer(serverId: String) {
        context.gloryDataStore.edit { prefs ->
            prefs[Keys.SELECTED_SERVER_ID] = serverId
        }
    }

    suspend fun saveAutoBestServer(enabled: Boolean) {
        context.gloryDataStore.edit { prefs ->
            prefs[Keys.AUTO_BEST_SERVER] = enabled
        }
    }

    suspend fun saveBypassIran(enabled: Boolean) {
        context.gloryDataStore.edit { prefs ->
            prefs[Keys.BYPASS_IRAN] = enabled
        }
    }

    suspend fun savePinnedServerKeys(keys: Set<String>) {
        context.gloryDataStore.edit { prefs ->
            prefs[Keys.PINNED_SERVER_KEYS] = keys
        }
    }

    suspend fun saveSeenAnnouncementIds(ids: Set<String>) {
        context.gloryDataStore.edit { prefs ->
            prefs[Keys.SEEN_ANNOUNCEMENT_IDS] = ids.toList().takeLast(60).toSet()
        }
    }

    suspend fun savePendingTraffic(txBytes: Long, rxBytes: Long) {
        context.gloryDataStore.edit { prefs ->
            prefs[Keys.PENDING_TRAFFIC_TX] = txBytes.coerceAtLeast(0L)
            prefs[Keys.PENDING_TRAFFIC_RX] = rxBytes.coerceAtLeast(0L)
        }
    }

    suspend fun saveServerUsageUpdate(usedBytes: Long, totalGB: Double?) {
        context.gloryDataStore.edit { prefs ->
            prefs[Keys.USED_BYTES] = usedBytes.coerceAtLeast(0L)
            if (totalGB != null && totalGB >= 0.0) {
                prefs[Keys.TOTAL_GB] = totalGB
            }
        }
    }

    suspend fun saveLanguage(language: AppLanguage) {
        context.gloryDataStore.edit { prefs ->
            prefs[Keys.LANGUAGE] = language.name
        }
    }

    suspend fun saveThemeMode(mode: AppThemeMode) {
        context.gloryDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun saveSplitTunnelConfig(config: SplitTunnelConfig) {
        context.gloryDataStore.edit { prefs ->
            prefs[Keys.SPLIT_ENABLED] = config.enabled
            prefs[Keys.SPLIT_MODE] = config.mode.name
            prefs[Keys.SPLIT_PACKAGES] = config.selectedPackages
        }
    }

    suspend fun clearSession() {
        context.gloryDataStore.edit { prefs ->
            prefs.remove(Keys.SUB_URL)
            prefs.remove(Keys.PANEL_ORIGIN)
            prefs.remove(Keys.TOKEN)
            prefs.remove(Keys.USERNAME)
            prefs.remove(Keys.DAYS_LEFT)
            prefs.remove(Keys.TOTAL_GB)
            prefs.remove(Keys.USED_BYTES)
            prefs.remove(Keys.EXPIRE_AT)
            prefs.remove(Keys.BRAND_NAME)
            prefs.remove(Keys.MAX_DEVICES)
            prefs.remove(Keys.SUPPORT_URL)
            prefs.remove(Keys.RENEW_URL)
            prefs.remove(Keys.LAST_SYNCED_AT)
            prefs.remove(Keys.RAW_NODES_PAYLOAD)
            prefs.remove(Keys.SELECTED_SERVER_ID)
            prefs.remove(Keys.PENDING_TRAFFIC_TX)
            prefs.remove(Keys.PENDING_TRAFFIC_RX)
        }
    }
}
