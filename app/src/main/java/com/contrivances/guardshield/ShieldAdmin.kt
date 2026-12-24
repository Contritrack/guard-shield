package com.contrivances.guardshield

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import org.json.JSONObject

/**
 * Device-admin receiver that only WATCHES unlock attempts (policy "watch-login").
 * On the threshold-th wrong attempt it opens CaptureActivity over the lock screen (front photo)
 * and starts TrackService (theft report + location every 30 s).
 */
class ShieldAdmin : DeviceAdminReceiver() {

    @Deprecated("Deprecated in Java")
    override fun onPasswordFailed(context: Context, intent: Intent) {
        if (!Shield.paired(context)) return
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val attempts = try { dpm.currentFailedPasswordAttempts } catch (e: SecurityException) { 0 }
        val p = Shield.prefs(context)
        val count = maxOf(attempts, p.getInt("fails", 0) + 1)
        p.edit().putInt("fails", count).apply()
        Shield.log("wrong unlock attempt $count (threshold ${Shield.threshold(context)})")
        if (count >= Shield.threshold(context) && !p.getBoolean("triggered", false)) {
            p.edit().putBoolean("triggered", true).putInt("attempts", count).apply()
            alarm(context)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onPasswordSucceeded(context: Context, intent: Intent) {
        val p = Shield.prefs(context)
        val wasTriggered = p.getBoolean("triggered", false)
        p.edit().putInt("fails", 0).putBoolean("triggered", false).apply()
        if (wasTriggered || Shield.mode(context) == "stolen") {
            Thread {
                try { Shield.post(context, "/api/shield/event", JSONObject().put("type", "unlock_ok")) } catch (e: Exception) { Shield.log("unlock_ok not sent: ${e.message}") }
            }.start()
        }
    }

    override fun onEnabled(context: Context, intent: Intent) { Shield.log("device admin enabled") }

    companion object {
        fun component(c: Context) = ComponentName(c, ShieldAdmin::class.java)

        fun isActive(c: Context): Boolean =
            (c.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager).isAdminActive(component(c))

        /** Start the anti-theft sequence (also used by the "Test" button). */
        fun alarm(c: Context, reason: String = "unlock") {
            val app = c.applicationContext
            Shield.prefs(app).edit().putString("reason", reason).apply()
            // 1. tracking + theft report
            try { TrackService.start(app, theft = true) } catch (e: Exception) { Shield.log("service start from background refused: ${e.message}") }
            // 2. photo: open CaptureActivity over the lock screen
            val i = Intent(app, CaptureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            var started = false
            if (Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(app)) {
                try { app.startActivity(i); started = true } catch (e: Exception) { Shield.log("activity start refused: ${e.message}") }
            }
            if (!started) fullScreen(app, i)
        }

        /** Fallback when the phone does not allow starting screens from the background. */
        private fun fullScreen(c: Context, i: Intent) {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("shield_alarm", "Guard Shield alarm", NotificationManager.IMPORTANCE_HIGH))
            val pi = PendingIntent.getActivity(c, 7, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            @Suppress("DEPRECATION")
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, "shield_alarm") else Notification.Builder(c)
            b.setSmallIcon(R.drawable.ic_stat).setContentTitle(Hide.title(c, "Guard Shield")).setContentText("Security check")
                .setCategory(Notification.CATEGORY_ALARM).setAutoCancel(true).setFullScreenIntent(pi, true)
            try { nm.notify(7, b.build()) } catch (e: SecurityException) { Shield.log("notification refused: ${e.message}") }
        }
    }
}
