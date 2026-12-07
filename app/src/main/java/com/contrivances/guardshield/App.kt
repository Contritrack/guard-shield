package com.contrivances.guardshield

import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/** Catches crashes: saves the report and sends it to Guard so Contrivances can fix it. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                val report = "Guard Shield ${version(this)} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\nThread: ${t.name}\n$sw"
                crashFile(this).writeText(report.take(12000))
                // try to send it now (the next start also retries)
                val th = Thread { sendCrash(this) }; th.start(); th.join(9000)
            } catch (_: Throwable) {}
            previous?.uncaughtException(t, e)
        }
        Thread { sendCrash(this) }.start()   // a report left from last time
    }

    companion object {
        fun crashFile(c: Context) = File(c.filesDir, "crash.txt")
        fun version(c: Context): String = try { c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "?" } catch (_: Exception) { "?" }
        fun sendCrash(c: Context) {
            val f = crashFile(c); if (!f.exists()) return
            try {
                Shield.post(c, "/api/shield/crash", JSONObject().put("report", f.readText()).put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
                    .put("android", Build.VERSION.RELEASE).put("version", version(c)).put("paired", Shield.paired(c)), auth = Shield.paired(c), timeoutMs = 8000)
                f.renameTo(File(c.filesDir, "crash-sent.txt"))
            } catch (_: Exception) {}
        }
    }
}

/** From the Power Guard add-on: someone opened the power menu while the phone was locked. */
class PowerMenuReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (!Shield.paired(c)) return
        val km = c.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isKeyguardLocked) return
        val p = Shield.prefs(c)
        Shield.log("power menu opened while locked (from Power Guard add-on)")
        if (!p.getBoolean("triggered", false)) {
            p.edit().putBoolean("triggered", true).apply()
            ShieldAdmin.alarm(c, "power")
        }
    }
}
