package com.contrivances.guardshield

import android.app.Activity
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Hide / disguise Guard Shield. Android 10+ always shows an icon for an installed app that has none,
 * so on those phones the icon is swapped for a plain "Device Services" gear rather than removed.
 */
object Hide {
    const val NAME = "Device Services"
    const val CODE = "4827"
    fun on(c: Context) = Shield.prefs(c).getBoolean("hidden", false)

    fun set(c: Context, hide: Boolean) {
        Shield.prefs(c).edit().putBoolean("hidden", hide).apply()
        val pm = c.packageManager
        fun state(alias: String, enabled: Boolean) = pm.setComponentEnabledSetting(ComponentName(c, "${c.packageName}.$alias"),
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        state("LauncherShield", !hide)
        // before Android 10 the icon can disappear completely
        state("LauncherDisguise", hide && Build.VERSION.SDK_INT >= 29)
    }

    /** Recent-apps card shows the disguise name too. */
    @Suppress("DEPRECATION")
    fun task(a: Activity) {
        try { a.setTaskDescription(ActivityManager.TaskDescription(if (on(a)) NAME else a.getString(R.string.app_name))) } catch (_: Exception) {}
    }

    fun title(c: Context, normal: String) = if (on(c)) NAME else normal
}

/** *#*#4827#*#* in the phone dialer opens Guard Shield. */
class SecretCodeReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val open = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { c.startActivity(open) } catch (e: Exception) { Shield.log("secret code: ${e.message}") }
        // some phones block opening screens from the background: also offer a tap-to-open notification
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(android.app.NotificationChannel("shield_open", Hide.title(c, "Guard Shield"), android.app.NotificationManager.IMPORTANCE_HIGH))
            val pi = android.app.PendingIntent.getActivity(c, 9, open, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
            @Suppress("DEPRECATION")
            val b = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(c, "shield_open") else android.app.Notification.Builder(c)
            nm.notify(9, b.setSmallIcon(android.R.drawable.stat_notify_sync_noanim).setContentTitle(Hide.title(c, "Guard Shield")).setContentText("Tap to open")
                .setAutoCancel(true).setTimeoutAfter(60_000).setContentIntent(pi).build())
        } catch (_: Exception) {}
    }
}
