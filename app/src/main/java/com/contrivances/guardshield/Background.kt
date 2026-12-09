package com.contrivances.guardshield

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import org.json.JSONObject

/** Every ~15 minutes: tell Guard the phone is alive, and start tracking if the owner reported it stolen from Guard. */
class HeartbeatJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        if (!Shield.paired(this)) return false
        Thread {
            try {
                val j = JSONObject()
                val b = try { (getSystemService(BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) } catch (e: Exception) { -1 }
                if (b >= 0) j.put("battery", b)
                val r = Shield.post(this, "/api/shield/poll", j)
                Shield.absorb(this, r)
                if (r.optString("mode") == "stolen") {
                    try { TrackService.start(applicationContext, theft = false) } catch (e: Exception) { Shield.log("could not start tracking from background: ${e.message}") }
                }
            } catch (e: Exception) { Shield.log("heartbeat: ${e.message}") }
            SimWatch.check(this, "heartbeat"); SimWatch.flush(this)
            jobFinished(params, false)
        }.start()
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        fun schedule(c: Context) {
            val js = c.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val info = JobInfo.Builder(42, ComponentName(c, HeartbeatJob::class.java))
                .setPeriodic(15 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
            js.schedule(info)
        }
    }
}

/** After a restart: keep the heartbeat, tell Guard, and resume tracking if the phone is still reported stolen. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (!Shield.paired(c)) return
        HeartbeatJob.schedule(c)
        SimJob.schedule(c, 90_000L)   // look at the SIM once it has started up
        Shield.prefs(c).edit().putBoolean("triggered", false).putInt("fails", 0).apply()
        if (Shield.mode(c) == "stolen") {
            try { TrackService.start(c.applicationContext, theft = false) } catch (e: Exception) { Shield.log("boot start: ${e.message}") }
            val pending = goAsync()
            Thread {
                // the network may take a moment after start-up
                for (i in 0 until 6) {
                    try { Shield.post(c, "/api/shield/event", Shield.quickState(c, JSONObject().put("type", "boot"))); break } catch (e: Exception) { Thread.sleep(5000) }
                }
                pending.finish()
            }.start()
        }
    }
}

/** The phone is being switched off: send the last location in the few seconds Android gives us. */
class ShutdownReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (!Shield.paired(c)) return
        val km = c.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        val locked = km.isKeyguardLocked
        // only report if the phone is reported stolen, or it is being switched off while locked
        if (Shield.mode(c) != "stolen" && !locked) return
        val pending = goAsync()
        Thread {
            try { Shield.post(c, "/api/shield/event", Shield.quickState(c, JSONObject().put("type", "shutdown").put("locked", locked)), timeoutMs = 3000) }
            catch (e: Exception) { Shield.log("shutdown report not sent: ${e.message}") }
            pending.finish()
        }.start()
    }
}
