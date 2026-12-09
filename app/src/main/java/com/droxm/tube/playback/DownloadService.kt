package com.droxm.tube.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.droxm.tube.MainActivity
import com.droxm.tube.R
import com.droxm.tube.download.ActiveDownload
import com.droxm.tube.download.DownloadState
import com.droxm.tube.download.Downloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Mantiene vivo el proceso mientras la cola de descargas se vacía. Adaptado de Droxm-Music. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification(Downloads.active.value),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        observer = scope.launch {
            Downloads.active.collectLatest { downloads ->
                if (!Downloads.busy()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collectLatest
                }
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(downloads))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        observer?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(downloads: List<ActiveDownload>): Notification {
        val running = downloads.mapNotNull { it.state as? DownloadState.Running }
        val pending = downloads.count { it.state !is DownloadState.Failed }
        val fraction = if (running.isEmpty()) 0f else running.map { it.fraction }.average().toFloat()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.download_notification_title))
            .setContentText(
                running.firstOrNull()?.phase?.takeIf { pending == 1 }
                    ?: if (pending == 1) getString(R.string.download_notification_one)
                    else getString(R.string.download_notification_many, pending)
            )
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, (fraction * 100).toInt().coerceIn(0, 100), running.isEmpty())
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.download_notification_channel), NotificationManager.IMPORTANCE_LOW)
        )
    }

    private companion object {
        const val CHANNEL = "downloads"
        const val NOTIFICATION_ID = 42
    }
}
