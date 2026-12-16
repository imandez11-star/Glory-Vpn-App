package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppLanguage
import com.example.model.PersistedSession
import com.example.model.SubscriptionInfo
import kotlinx.coroutines.flow.Flow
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
    }

    val sessionFlow: Flow<PersistedSession> = context.gloryDataStore.data.map { prefs ->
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
                lastSyncedAt = prefs[Keys.LAST_SYNCED_AT] ?: System.currentTimeMillis()
            )
        } else {
            null
        }

        val language = when (prefs[Keys.LANGUAGE]) {
            AppLanguage.EN.name -> AppLanguage.EN
            else -> AppLanguage.FA
        }

        PersistedSession(
            subscription = subscription,
            rawNodesPayload = prefs[Keys.RAW_NODES_PAYLOAD].orEmpty(),
            selectedServerId = prefs[Keys.SELECTED_SERVER_ID],
            language = language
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
            prefs[Keys.LAST_SYNCED_AT] = subscription.lastSyncedAt
            prefs[Keys.RAW_NODES_PAYLOAD] = rawNodesPayload
            if (selectedServerId != null) {
                prefs[Keys.SELECTED_SERVER_ID] = selectedServerId
            }
        }
    }

    suspend fun saveSelectedServer(serverId: String) {
        context.gloryDataStore.edit { prefs ->
            prefs[Keys.SELECTED_SERVER_ID] = serverId
        }
    }

    suspend fun saveLanguage(language: AppLanguage) {
        context.gloryDataStore.edit { prefs ->
            prefs[Keys.LANGUAGE] = language.name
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
            prefs.remove(Keys.LAST_SYNCED_AT)
            prefs.remove(Keys.RAW_NODES_PAYLOAD)
            prefs.remove(Keys.SELECTED_SERVER_ID)
        }
    }
}
