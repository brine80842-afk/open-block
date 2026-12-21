package org.openblock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings

/**
 * Keeps OpenBlock alive in the background for the whole session. Android restarts it if the process is killed,
 * and it re-enforces the lock if the app is swiped away. If Accessibility gets switched off it raises an alert.
 */
class GuardService : Service() {
    companion object {
        private const val CH = "guard"
        private const val CH_ALERT = "guard_alert"
        private const val ID = 4201
        private const val ALERT_ID = 4202

        fun start(ctx: Context) {
            try {
                val i = Intent(ctx, GuardService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (_: Exception) {}
        }
        fun stop(ctx: Context) { try { ctx.stopService(Intent(ctx, GuardService::class.java)) } catch (_: Exception) {} }
    }

    private val h = Handler(Looper.getMainLooper())
    private lateinit var st: Store
    private var alertUp = false
    private val tick = object : Runnable {
        override fun run() {
            st.settle()
            if (!st.sessionActive()) { clearAlert(); stopSelf(); return }
            if (BlockService.isRunning()) clearAlert() else showAlert()
            h.postDelayed(this, 3000)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        st = Store(this)
        createChannels()
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID, n)
        h.removeCallbacks(tick); h.post(tick)
        if (st.lockedNow()) BlockService.enforceNow()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (::st.isInitialized && st.lockedNow()) BlockService.enforceNow()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() { h.removeCallbacks(tick); clearAlert(); super.onDestroy() }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Focus session", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Blocking needs attention", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        val left = maxOf(0L, st.sessionEnd - st.now())
        return Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("Focus session running")
            .setContentText("OpenBlock is keeping your phone locked.")
            .setOngoing(true).setShowWhen(true)
            .setWhen(System.currentTimeMillis() + left)
            .setUsesChronometer(true).setChronometerCountDown(true)
            .setContentIntent(open).build()
    }

    private fun showAlert() {
        if (alertUp) return
        alertUp = true
        val fix = PendingIntent.getActivity(this, 1, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CH_ALERT)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Accessibility is off")
            .setContentText("Turn OpenBlock back on so your session stays locked.")
            .setContentIntent(fix).setAutoCancel(true).build()
        getSystemService(NotificationManager::class.java).notify(ALERT_ID, n)
    }

    private fun clearAlert() {
        if (!alertUp) return
        alertUp = false
        getSystemService(NotificationManager::class.java).cancel(ALERT_ID)
    }
}
