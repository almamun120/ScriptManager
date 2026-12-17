package app.scriptmanager.data.execution

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import app.scriptmanager.MainActivity
import app.scriptmanager.R

/**
 * Foreground service that keeps the app process (and its scripts) alive while at least one script
 * is active. It does not run anything itself; the engine starts and stops it.
 */
class ExecutionService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val count = intent?.getIntExtra(EXTRA_COUNT, 1) ?: 1
        startForeground(NOTIFICATION_ID, buildNotification(count))
        if (wakeLock == null) {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "scriptmanager:running").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    private fun buildNotification(count: Int): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Running scripts", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Script Manager")
            .setContentText(if (count == 1) "1 script is active" else "$count scripts are active")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val EXTRA_COUNT = "count"
        private const val CHANNEL_ID = "running-scripts"
        private const val NOTIFICATION_ID = 1001
    }
}

class ServiceController(private val context: Context) {
    /** Starts the service (or refreshes its notification) while [activeCount] > 0 and stops it at 0. */
    fun update(activeCount: Int) {
        val intent = Intent(context, ExecutionService::class.java)
        if (activeCount > 0) {
            intent.putExtra(ExecutionService.EXTRA_COUNT, activeCount)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (e: RuntimeException) {
                // Android refuses to start a foreground service from the background; scripts still run
                // while the app process lives.
            }
        } else {
            context.stopService(intent)
        }
    }
}
