package com.cinexdr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller

/** Android's answer to an update: mostly "ask first", which opens its own install screen. */
class UpdateResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> android.util.Log.w("CineXDR+", "update: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }
}

/** Once Android has put the new version in place: back into it, or where the system won't allow that, a note to tap. */
class Updated : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return
        runCatching { context.startActivity(open) }
        runCatching {
            val m = context.getSystemService(android.app.NotificationManager::class.java)
            if (android.os.Build.VERSION.SDK_INT >= 26) m.createNotificationChannel(android.app.NotificationChannel("updates", "Updates", android.app.NotificationManager.IMPORTANCE_DEFAULT))
            val tap = android.app.PendingIntent.getActivity(context, 0, open, android.app.PendingIntent.FLAG_IMMUTABLE)
            val b = if (android.os.Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(context, "updates") else @Suppress("DEPRECATION") android.app.Notification.Builder(context)
            m.notify(8, b.setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("CineXDR+ $APP_VERSION").setContentText(updatedNote()).setContentIntent(tap).setAutoCancel(true).build())
        }
    }
}
