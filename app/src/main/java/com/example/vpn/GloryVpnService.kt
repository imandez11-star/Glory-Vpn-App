package com.example.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android VpnService controller for the Glory VPN standalone preview app.
 * Supports Split Tunneling (Bypass / Allow-Only) and a rich foreground notification
 * with live chronometer duration and one-tap Disconnect action.
 */
class GloryVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                teardownTunnel()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val serverName = intent.getStringExtra(EXTRA_SERVER_NAME).orEmpty().ifBlank { "Glory Node" }
                val splitEnabled = intent.getBooleanExtra(EXTRA_SPLIT_ENABLED, false)
                val splitBypass = intent.getBooleanExtra(EXTRA_SPLIT_BYPASS, true)
                val splitPackages = intent.getStringArrayListExtra(EXTRA_SPLIT_PACKAGES)?.toSet() ?: emptySet()
                establishTunnel(serverName, splitEnabled, splitBypass, splitPackages)
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun establishTunnel(
        serverName: String,
        splitEnabled: Boolean,
        splitBypass: Boolean,
        splitPackages: Set<String>
    ) {
        teardownTunnel()
        try {
            val builder = Builder()
                .setSession("Glory VPN • $serverName")
                .setMtu(1500)
                .addAddress("10.200.0.2", 30)

            applySplitTunneling(builder, splitEnabled, splitBypass, splitPackages)

            vpnInterface = builder.establish()
            val startedAt = System.currentTimeMillis()
            startForeground(NOTIFICATION_ID, buildNotification(serverName, startedAt))
            _activeTunnel.value = TunnelStatus(
                isRunning = vpnInterface != null,
                serverName = serverName,
                startedAtMs = startedAt
            )
        } catch (_: Exception) {
            _activeTunnel.value = TunnelStatus(isRunning = false)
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
            } catch (_: Exception) {
            }
            return
        }
        if (splitBypass) {
            val disallowed = splitPackages + packageName
            disallowed.forEach { pkg ->
                try {
                    builder.addDisallowedApplication(pkg)
                } catch (_: Exception) {
                }
            }
        } else {
            val allowed = splitPackages - packageName
            allowed.forEach { pkg ->
                try {
                    builder.addAllowedApplication(pkg)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun teardownTunnel() {
        try {
            vpnInterface?.close()
        } catch (_: Exception) {
        } finally {
            vpnInterface = null
            _activeTunnel.value = TunnelStatus(isRunning = false)
        }
    }

    override fun onRevoke() {
        teardownTunnel()
        super.onRevoke()
    }

    override fun onDestroy() {
        teardownTunnel()
        super.onDestroy()
    }

    private fun buildNotification(serverName: String, startedAtMs: Long): Notification {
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

        return builder
            .setContentTitle("⚡ Glory VPN • $serverName")
            .setContentText("متصل و ایمن  •  Tunnel Active")
            .setSubText("Glory VPN")
            .setSmallIcon(R.mipmap.ic_launcher)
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
        val startedAtMs: Long = 0L
    )

    companion object {
        const val ACTION_START = "com.example.vpn.ACTION_START"
        const val ACTION_STOP = "com.example.vpn.ACTION_STOP"
        const val EXTRA_SERVER_NAME = "extra_server_name"
        const val EXTRA_SPLIT_ENABLED = "extra_split_enabled"
        const val EXTRA_SPLIT_BYPASS = "extra_split_bypass"
        const val EXTRA_SPLIT_PACKAGES = "extra_split_packages"
        private const val CHANNEL_ID = "glory_vpn_tunnel_channel"
        private const val NOTIFICATION_ID = 4101

        private val _activeTunnel = MutableStateFlow(TunnelStatus())
        val activeTunnel: StateFlow<TunnelStatus> = _activeTunnel.asStateFlow()
    }
}
