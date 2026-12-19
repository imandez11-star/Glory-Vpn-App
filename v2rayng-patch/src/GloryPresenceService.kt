package com.v2ray.ang.glory

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder

/**
 * Lightweight background watchdog (`stopWithTask="false"`) that receives `onTaskRemoved()`
 * when the user swipes Glory VPN away or taps "Close All" in Android Recents.
 * Executes a fast blocking `offline` POST to the panel before exiting whenever VPN is not active.
 */
class GloryPresenceService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        try {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val onlineActive = prefs.getBoolean(KEY_ONLINE_ACTIVE, false)
            val vpnConnected = prefs.getBoolean(KEY_VPN_CONNECTED, false)
            val origin = prefs.getString(KEY_ORIGIN, "").orEmpty()
            val token = prefs.getString(KEY_TOKEN, "").orEmpty()
            val deviceId = prefs.getString(KEY_DEVICE_ID, "").orEmpty()
            val deviceName = prefs.getString(KEY_DEVICE_NAME, "Android Device").orEmpty()
            val appVersion = prefs.getString(KEY_APP_VERSION, "2.0.0").orEmpty()

            if (onlineActive && !vpnConnected && origin.isNotBlank() && token.isNotBlank() && deviceId.isNotBlank()) {
                val worker = Thread {
                    try {
                        val res = GloryCloudflareClient.reportPresence(
                            panelOrigin = origin,
                            token = token,
                            action = "offline",
                            deviceId = deviceId,
                            deviceName = deviceName,
                            appVersion = appVersion,
                            vpnConnected = false
                        )
                        if (res != null) {
                            prefs.edit().putBoolean(KEY_ONLINE_ACTIVE, false).apply()
                        }
                    } catch (_: Throwable) {
                    }
                }.apply {
                    name = "glory-task-removed-offline"
                    start()
                }
                try {
                    worker.join(3200L)
                } catch (_: InterruptedException) {
                }
            }
        } catch (_: Throwable) {
        } finally {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    companion object {
        private const val PREFS_NAME = "glory_presence_watchdog"
        private const val KEY_ORIGIN = "origin"
        private const val KEY_TOKEN = "token"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_APP_VERSION = "app_version"
        private const val KEY_ONLINE_ACTIVE = "online_active"
        private const val KEY_VPN_CONNECTED = "vpn_connected"

        fun markOnline(
            context: Context,
            origin: String,
            token: String,
            deviceId: String,
            deviceName: String,
            appVersion: String,
            vpnConnected: Boolean
        ) {
            try {
                val appCtx = context.applicationContext
                appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_ORIGIN, origin)
                    .putString(KEY_TOKEN, token)
                    .putString(KEY_DEVICE_ID, deviceId)
                    .putString(KEY_DEVICE_NAME, deviceName)
                    .putString(KEY_APP_VERSION, appVersion)
                    .putBoolean(KEY_ONLINE_ACTIVE, true)
                    .putBoolean(KEY_VPN_CONNECTED, vpnConnected)
                    .apply()
                appCtx.startService(Intent(appCtx, GloryPresenceService::class.java))
            } catch (_: Throwable) {
            }
        }

        fun setVpnConnected(context: Context, connected: Boolean) {
            try {
                context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_VPN_CONNECTED, connected)
                    .apply()
            } catch (_: Throwable) {
            }
        }

        fun markOfflineConfirmed(context: Context) {
            try {
                context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_ONLINE_ACTIVE, false)
                    .putBoolean(KEY_VPN_CONNECTED, false)
                    .apply()
            } catch (_: Throwable) {
            }
        }

        fun clearAndStop(context: Context) {
            try {
                val appCtx = context.applicationContext
                appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .clear()
                    .apply()
                appCtx.stopService(Intent(appCtx, GloryPresenceService::class.java))
            } catch (_: Throwable) {
            }
        }
    }
}
