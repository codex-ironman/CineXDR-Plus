package com.cinexdr

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** Keeps the app awake and alive while something downloads, and says how far it is. */
class SaveService : Service() {
    companion object {
        private var now: SaveService? = null; private var what: String? = null; private var part = 0f; private var told = 0L; private var asked = false
        fun tell(context: Context, what: String?, part: Float) {
            this.what = what; this.part = part
            val s = now
            if (what == null) { s?.end(); return }
            if (s != null) { val t = System.currentTimeMillis(); if (t - told > 1000) { told = t; s.show() } }
            else if (!asked) { asked = true; runCatching { val i = Intent(context, SaveService::class.java); if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i) }.onFailure { asked = false } }
        }
    }
    private var wake: PowerManager.WakeLock? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        now = this
        val shown = runCatching { if (Build.VERSION.SDK_INT >= 29) startForeground(7, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(7, note()) }
        if (what == null || shown.isFailure) { end(); return START_NOT_STICKY }
        if (wake == null) wake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "streamlah:download").apply { setReferenceCounted(false); acquire(6 * 3_600_000L) }
        return START_NOT_STICKY
    }
    private fun note(): Notification {
        val m = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) m.createNotificationChannel(NotificationChannel("downloads", "Downloads", NotificationManager.IMPORTANCE_LOW))
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        @Suppress("DEPRECATION") val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "downloads") else Notification.Builder(this)
        return b.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(what ?: tr("Downloading")).setProgress(100, (part * 100).toInt(), part <= 0f).setContentText(if (part > 0) "${(part * 100).toInt()}%" else null).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open).build()
    }
    private fun show() { runCatching { getSystemService(NotificationManager::class.java).notify(7, note()) } }
    private fun end() { asked = false; now = null; runCatching { wake?.release() }; wake = null; @Suppress("DEPRECATION") stopForeground(true); stopSelf() }
    // Told after six hours of it in a day: it goes on while the app is open.
    override fun onTimeout(startId: Int, fgsType: Int) = end()
    override fun onDestroy() { if (now === this) { now = null; asked = false }; runCatching { wake?.release() }; super.onDestroy() }
}
