package com.example.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android VpnService controller for the Glory VPN standalone preview app.
 * - Immediately promotes to foreground with FOREGROUND_SERVICE_TYPE_SPECIAL_USE (API 34+)
 *   and a valid monochrome vector small icon to prevent RemoteServiceException and
 *   ForegroundServiceDidNotStartInTimeException on Android 12-16.
 * - Supports Split Tunneling (Bypass / Allow-Only) and a rich foreground notification
 *   with live chronometer duration and one-tap Disconnect action.
 */
class GloryVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        when (action) {
            ACTION_STOP -> {
                teardownTunnel()
                safeStopForeground()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val serverName = intent.getStringExtra(EXTRA_SERVER_NAME).orEmpty().ifBlank { "Glory Node" }
                val splitEnabled = intent.getBooleanExtra(EXTRA_SPLIT_ENABLED, false)
                val splitBypass = intent.getBooleanExtra(EXTRA_SPLIT_BYPASS, true)
                val splitPackages = intent.getStringArrayListExtra(EXTRA_SPLIT_PACKAGES)?.toSet() ?: emptySet()
                val bypassIran = intent.getBooleanExtra(EXTRA_BYPASS_IRAN, true)
                val startedAt = System.currentTimeMillis()

                // CRITICAL for startForegroundService(): enter foreground IMMEDIATELY before VPN setup
                if (!enterForegroundSafely(serverName, startedAt, bypassIran)) {
                    _activeTunnel.value = TunnelStatus(isRunning = false, lastError = "Notification init failed")
                    stopSelf()
                    return START_NOT_STICKY
                }

                establishTunnel(serverName, startedAt, splitEnabled, splitBypass, splitPackages, bypassIran)
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun enterForegroundSafely(serverName: String, startedAtMs: Long, bypassIran: Boolean): Boolean {
        return try {
            val notification = buildNotification(serverName, startedAtMs, bypassIran)
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun establishTunnel(
        serverName: String,
        startedAtMs: Long,
        splitEnabled: Boolean,
        splitBypass: Boolean,
        splitPackages: Set<String>,
        bypassIran: Boolean
    ) {
        closeInterfaceOnly()
        try {
            val builder = Builder()
                .setSession("Glory VPN • $serverName")
                .setMtu(1500)
                .addAddress("10.200.0.2", 30)

            applySplitTunneling(builder, splitEnabled, splitBypass, splitPackages)

            val established = builder.establish()
            vpnInterface = established
            if (established != null) {
                _activeTunnel.value = TunnelStatus(
                    isRunning = true,
                    serverName = serverName,
                    startedAtMs = startedAtMs,
                    bypassIran = bypassIran,
                    lastError = null
                )
            } else {
                _activeTunnel.value = TunnelStatus(
                    isRunning = false,
                    lastError = "VPN interface not established (permission missing or revoked)"
                )
                safeStopForeground()
                stopSelf()
            }
        } catch (t: Throwable) {
            _activeTunnel.value = TunnelStatus(
                isRunning = false,
                lastError = t.message ?: t.javaClass.simpleName
            )
            safeStopForeground()
            stopSelf()
        }
    }

    private fun applySplitTunneling(
        builder: Builder,
        splitEnabled: Boolean,
        splitBypass: Boolean,
        splitPackages: Set<String>
    ) {
        if (!splitEnabled || splitPackages.isEmpty()) {
            try {
                builder.addDisallowedApplication(packageName)
            } catch (_: Throwable) {
            }
            return
        }
        if (splitBypass) {
            val disallowed = splitPackages + packageName
            disallowed.forEach { pkg ->
                try {
                    builder.addDisallowedApplication(pkg)
                } catch (_: Throwable) {
                }
            }
        } else {
            val allowed = splitPackages - packageName
            var addedCount = 0
            allowed.forEach { pkg ->
                try {
                    builder.addAllowedApplication(pkg)
                    addedCount++
                } catch (_: Throwable) {
                }
            }
            if (addedCount == 0) {
                try {
                    builder.addDisallowedApplication(packageName)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun closeInterfaceOnly() {
        try {
            vpnInterface?.close()
        } catch (_: Throwable) {
        } finally {
            vpnInterface = null
        }
    }

    private fun teardownTunnel() {
        closeInterfaceOnly()
        _activeTunnel.value = TunnelStatus(isRunning = false)
    }

    private fun safeStopForeground() {
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
    }

    override fun onRevoke() {
        teardownTunnel()
        safeStopForeground()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        teardownTunnel()
        super.onDestroy()
    }

    private fun buildNotification(serverName: String, startedAtMs: Long, bypassIran: Boolean): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Glory VPN Connection",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active Glory VPN tunnel status and controls"
                setShowBadge(false)
            }
            manager?.createNotificationChannel(channel)
        }

        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            flags
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, GloryVpnService::class.java).apply { action = ACTION_STOP },
            flags
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val routeLabel = if (bypassIran) "متصل و ایمن • دور زدن ایران فعال" else "متصل و ایمن • Tunnel Active"
        return builder
            .setContentTitle("⚡ Glory VPN • $serverName")
            .setContentText(routeLabel)
            .setSubText("Glory VPN")
            .setSmallIcon(R.drawable.ic_vpn_notification)
            .setColor(0xFF0284C7.toInt())
            .setWhen(startedAtMs)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(
                Notification.Action.Builder(
                    null,
                    "قطع اتصال / Disconnect",
                    stopIntent
                ).build()
            )
            .build()
    }

    data class TunnelStatus(
        val isRunning: Boolean = false,
        val serverName: String = "",
        val startedAtMs: Long = 0L,
        val bypassIran: Boolean = true,
        val lastError: String? = null
    )

    companion object {
        const val ACTION_START = "com.example.vpn.ACTION_START"
        const val ACTION_STOP = "com.example.vpn.ACTION_STOP"
        const val EXTRA_SERVER_NAME = "extra_server_name"
        const val EXTRA_SPLIT_ENABLED = "extra_split_enabled"
        const val EXTRA_SPLIT_BYPASS = "extra_split_bypass"
        const val EXTRA_SPLIT_PACKAGES = "extra_split_packages"
        const val EXTRA_BYPASS_IRAN = "extra_bypass_iran"
        private const val CHANNEL_ID = "glory_vpn_tunnel_channel"
        private const val NOTIFICATION_ID = 4101

        private val _activeTunnel = MutableStateFlow(TunnelStatus())
        val activeTunnel: StateFlow<TunnelStatus> = _activeTunnel.asStateFlow()
    }
}
