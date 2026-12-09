package com.contrivances.guardshield

import android.Manifest
import android.app.KeyguardManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * SIM card watch. Remembers the phone's SIM card(s); when they change (new SIM, or SIM taken out)
 * Guard tells the owner. If the change happens while the phone is locked, the theft alarm starts too.
 * A change must still be there a minute later, so the SIM briefly "disappearing" during start-up never alarms.
 */
object SimWatch {
    private const val CONFIRM_MS = 45_000L
    class Snap(val fp: String, val sims: JSONArray)

    private fun granted(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun fullAccess(c: Context) = granted(c, Manifest.permission.READ_PHONE_STATE)

    /** null = the SIM is still starting up, don't judge yet */
    @Suppress("DEPRECATION", "MissingPermission")
    fun read(c: Context): Snap? {
        val tm = c.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        if (fullAccess(c)) {
            // with "Phone" permission: every SIM slot, and a new SIM of the same network is still noticed
            val sm = c.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager
            val subs = try { sm.activeSubscriptionInfoList ?: emptyList() } catch (e: Exception) { return null }
            if (subs.isEmpty()) return if (tm.simState == TelephonyManager.SIM_STATE_ABSENT) Snap("p:none", JSONArray()) else null
            val arr = JSONArray(); val keys = mutableListOf<String>()
            for (s in subs.sortedBy { it.simSlotIndex }) {
                val mccmnc = if (Build.VERSION.SDK_INT >= 29) (s.mccString ?: "") + (s.mncString ?: "") else "%03d%02d".format(s.mcc, s.mnc)
                var number = ""
                if (granted(c, Manifest.permission.READ_PHONE_NUMBERS) || Build.VERSION.SDK_INT < 26) {
                    number = try { if (Build.VERSION.SDK_INT >= 33) sm.getPhoneNumber(s.subscriptionId) else (s.number ?: "") } catch (_: Exception) { "" }
                }
                arr.put(JSONObject().put("slot", s.simSlotIndex).put("carrier", (s.carrierName ?: s.displayName ?: "").toString())
                    .put("mccmnc", mccmnc).put("country", s.countryIso ?: "").put("number", number))
                // subscription ids are new for every new SIM card, even of the same network
                keys.add("${s.simSlotIndex}:${s.subscriptionId}:$mccmnc")
            }
            return Snap("p:" + keys.joinToString("|"), arr)
        }
        // without the permission: the network of the SIM in the main slot
        return when (tm.simState) {
            TelephonyManager.SIM_STATE_ABSENT -> Snap("o:none", JSONArray())
            TelephonyManager.SIM_STATE_READY -> {
                val op = tm.simOperator ?: ""
                if (op.isEmpty()) null
                else Snap("o:$op", JSONArray().put(JSONObject().put("slot", 0).put("carrier", tm.simOperatorName ?: "").put("mccmnc", op).put("country", tm.simCountryIso ?: "")))
            }
            else -> null
        }
    }

    /** Run on a background thread. */
    fun check(c: Context, source: String) {
        if (!Shield.paired(c)) return
        val p = Shield.prefs(c)
        try {
            val s = read(c) ?: return
            val old = p.getString("simFp", null)
            if (old == null || old.take(2) != s.fp.take(2)) {
                // first look (or the permission changed what we can see): remember it, tell Guard quietly
                p.edit().putString("simFp", s.fp).putString("simJson", s.sims.toString()).remove("simPending").apply()
                queue(c, JSONObject().put("type", "sim").put("baseline", true).put("sims", s.sims))
                return
            }
            if (old == s.fp) { if (p.contains("simPending")) p.edit().remove("simPending").remove("simPendingTs").apply(); flush(c); return }
            // something changed — make sure it is still so a minute later
            if (p.getString("simPending", null) != s.fp) {
                p.edit().putString("simPending", s.fp).putLong("simPendingTs", System.currentTimeMillis()).apply()
                SimJob.schedule(c, 60_000L); return
            }
            if (System.currentTimeMillis() - p.getLong("simPendingTs", 0L) < CONFIRM_MS) { SimJob.schedule(c, 60_000L); return }
            val locked = (c.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
            p.edit().putString("simFp", s.fp).putString("simJson", s.sims.toString()).remove("simPending").remove("simPendingTs").apply()
            Shield.log("SIM changed ($source): $old -> ${s.fp}, locked=$locked")
            queue(c, Shield.quickState(c, JSONObject().put("type", "sim").put("sims", s.sims).put("locked", locked)))
            // changed while locked: very likely a thief — start the full alarm (photo + tracking)
            if (locked && Shield.mode(c) != "stolen" && !p.getBoolean("triggered", false)) {
                p.edit().putBoolean("triggered", true).putInt("attempts", 0).apply()
                ShieldAdmin.alarm(c.applicationContext, "sim")
            }
        } catch (e: Exception) { Shield.log("sim check: ${e.message}") }
    }

    /** SIM reports wait here until there is internet (a new SIM may have no data yet). */
    private fun queue(c: Context, ev: JSONObject) {
        val p = Shield.prefs(c)
        val q = try { JSONArray(p.getString("simQueue", "[]")) } catch (_: Exception) { JSONArray() }
        q.put(ev); while (q.length() > 5) q.remove(0)
        p.edit().putString("simQueue", q.toString()).apply()
        flush(c)
    }
    fun flush(c: Context) {
        val p = Shield.prefs(c)
        val q = try { JSONArray(p.getString("simQueue", "[]")) } catch (_: Exception) { return }
        if (q.length() == 0) return
        val left = JSONArray()
        for (i in 0 until q.length()) {
            try { Shield.post(c, "/api/shield/event", q.getJSONObject(i)) }
            catch (e: Shield.ApiError) { if (e.code < 500 && e.code != 429) continue else left.put(q.getJSONObject(i)) }   // a refusal will not get better
            catch (e: Exception) { left.put(q.getJSONObject(i)) }
        }
        p.edit().putString("simQueue", left.toString()).apply()
        if (left.length() > 0) SimJob.schedule(c, 5 * 60_000L, network = true)
    }
}

/** Android tells us the SIM / network changed. */
class SimReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (!Shield.paired(c)) return
        val pending = goAsync()
        Thread { try { Thread.sleep(3000); SimWatch.check(c, intent.action ?: "sim") } finally { pending.finish() } }.start()
    }
}

/** One-off check a minute later (confirm a change), or a retry of unsent SIM reports. */
class SimJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread { SimWatch.check(this, "job"); SimWatch.flush(this); jobFinished(params, false) }.start()
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean = true
    companion object {
        fun schedule(c: Context, delayMs: Long, network: Boolean = false) {
            try {
                val b = JobInfo.Builder(if (network) 45 else 44, ComponentName(c, SimJob::class.java)).setMinimumLatency(delayMs).setPersisted(true)
                if (network) b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY) else b.setOverrideDeadline(delayMs + 4 * 60_000L)
                (c.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).schedule(b.build())
            } catch (e: Exception) { Shield.log("sim job: ${e.message}") }
        }
    }
}
