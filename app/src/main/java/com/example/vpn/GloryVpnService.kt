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
 * Lightweight Android VpnService controller for the Glory VPN standalone preview app.
 * Note: In the automated GitHub Actions build based on 2dust/v2rayNG, full Xray + TUN routing
 * is executed natively by libv2ray.aar + libhev-socks5-tunnel.so via V2RayServiceManager.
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
                establishTunnel(serverName)
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun establishTunnel(serverName: String) {
        teardownTunnel()
        try {
            val builder = Builder()
                .setSession("Glory VPN • $serverName")
                .setMtu(1500)
                // Bind a local non-blackholing link-local tunnel address so API refreshes continue working
                .addAddress("10.200.0.2", 30)

            vpnInterface = builder.establish()
            startForeground(NOTIFICATION_ID, buildNotification(serverName))
            _activeTunnel.value = TunnelStatus(
                isRunning = vpnInterface != null,
                serverName = serverName,
                startedAtMs = System.currentTimeMillis()
            )
        } catch (_: Exception) {
            _activeTunnel.value = TunnelStatus(isRunning = false)
            stopSelf()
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

    private fun buildNotification(serverName: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Glory VPN Connection",
                NotificationManager.IMPORTANCE_LOW
            )
            manager?.createNotificationChannel(channel)
        }

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setContentTitle("Glory VPN")
            .setContentText("Connected • $serverName")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(openIntent)
            .setOngoing(true)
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
        private const val CHANNEL_ID = "glory_vpn_tunnel_channel"
        private const val NOTIFICATION_ID = 4101

        private val _activeTunnel = MutableStateFlow(TunnelStatus())
        val activeTunnel: StateFlow<TunnelStatus> = _activeTunnel.asStateFlow()
    }
}
