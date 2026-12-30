package com.motionssalt.saltvault.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.motionssalt.saltvault.R
import com.motionssalt.saltvault.SaltVaultApp
import com.motionssalt.saltvault.core.transfer.TransferCoordinator

/**
 * Reused from EverBrowse DownloadService.kt (vjumbo264/forgebuild).
 * Foreground service that stays alive only while MTProto uploads/downloads are running or queued.
 * Uses FOREGROUND_SERVICE_TYPE_SPECIAL_USE (no 6h Android 15+ dataSync cap),
 * PARTIAL_WAKE_LOCK, and WifiLock so 1 GB transfers survive screen-off and app switching.
 */
class TransferService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private fun acquireLocks() {
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "saltvault:transfer")
                .apply {
                    setReferenceCounted(false)
                    acquire(4 * 60 * 60 * 1000L) // safety cap 4h per continuous transfer session
                }
        }
        if (wifiLock == null) {
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(mode, "saltvault:transfer")
                .apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                TransferCoordinator.CHANNEL_ID,
                "SaltVault Transfers",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Live upload and download progress for SaltVault"
            },
        )
        val notification = NotificationCompat.Builder(this, TransferCoordinator.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_saltvault)
            .setContentTitle("SaltVault transfers active")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        acquireLocks()
        val app = applicationContext as SaltVaultApp
        app.transfers.resumePendingQueue()
        if (!wanted) stopSelf()
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { wakeLock?.release() }
        runCatching { wifiLock?.release() }
        wakeLock = null
        wifiLock = null
        started = false
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_ID = 2001

        @Volatile
        private var wanted = false

        @Volatile
        private var started = false

        fun update(context: Context, activeCount: Int) {
            wanted = activeCount > 0
            val intent = Intent(context, TransferService::class.java)
            if (wanted && !started) {
                started = runCatching { context.startForegroundService(intent) }.isSuccess
            } else if (!wanted && started) {
                runCatching { context.stopService(intent) }
                started = false
            }
        }
    }
}
