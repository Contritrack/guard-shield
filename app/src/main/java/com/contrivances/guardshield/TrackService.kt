package com.contrivances.guardshield

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import org.json.JSONObject

/**
 * Runs while the phone is reported stolen: sends the theft report, uploads the photo, then the
 * location every 30 s, until Guard says the owner has the phone back ("normal").
 */
class TrackService : Service() {
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var best: Location? = null
    private var wake: PowerManager.WakeLock? = null
    private var stopped = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            val b = best
            // keep the newer fix unless it is much less accurate and only a little newer
            if (b == null || l.time - b.time > 20000 || l.accuracy <= b.accuracy + 15) best = l
        }
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("shield-track").also { it.start() }
        handler = Handler(thread.looper)
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("shield_track", Hide.title(this, "Guard Shield"), NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "shield_track") else Notification.Builder(this)
        // hidden: look like an ordinary system sync so a thief is not warned
        val n = b.setSmallIcon(if (Hide.on(this)) android.R.drawable.stat_notify_sync_noanim else R.drawable.ic_stat).setContentTitle(if (Hide.on(this)) "${Hide.NAME} · syncing" else "Guard Shield is active").setOngoing(true).setContentIntent(open).build()
        // Android 14+ refuses a location service without location permission: never crash, just stop
        val canLocate = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        try {
            if (Build.VERSION.SDK_INT >= 29 && canLocate) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else if (Build.VERSION.SDK_INT >= 34) { Shield.log("no location permission — cannot track"); startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) }
            else startForeground(1, n)
        } catch (e: Exception) {
            Shield.log("tracking service refused by Android: ${e.message}")
            stopped = true
            // still report the theft once without tracking
            Thread { try { if (Shield.prefs(this).getBoolean("theftPending", false)) { Shield.post(this, "/api/shield/event", JSONObject().put("type", "theft").put("attempts", Shield.prefs(this).getInt("attempts", 3)).put("reason", Shield.prefs(this).getString("reason", "unlock"))); Shield.prefs(this).edit().putBoolean("theftPending", false).apply() } } catch (_: Exception) {} }.start()
            stopSelf(); return
        }
        wake = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "guardshield:track").apply { acquire(6 * 60 * 60 * 1000L) }
        startLocation()
        handler.post(loop)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getBooleanExtra("theft", false) == true && Shield.mode(this) != "stolen") {
            Shield.prefs(this).edit().putBoolean("theftPending", true).apply()
        }
        if (intent?.getBooleanExtra("kick", false) == true) { handler.removeCallbacks(loop); handler.post(loop) }
        return START_STICKY
    }

    private fun startLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) { Shield.log("no location permission"); return }
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                if (lm.isProviderEnabled(p)) {
                    @Suppress("MissingPermission")
                    lm.requestLocationUpdates(p, 10000L, 0f, listener, thread.looper)
                    @Suppress("MissingPermission")
                    lm.getLastKnownLocation(p)?.let { listener.onLocationChanged(it) }
                }
            } catch (e: Exception) { Shield.log("location $p: ${e.message}") }
        }
    }

    private fun battery(): Int = try { (getSystemService(BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) } catch (e: Exception) { -1 }

    private fun withLoc(j: JSONObject): JSONObject {
        best?.let { l ->
            j.put("lat", l.latitude).put("lng", l.longitude).put("acc", l.accuracy.toDouble())
            if (l.hasSpeed()) j.put("kmh", l.speed * 3.6)
            if (l.hasBearing()) j.put("bearing", l.bearing.toDouble())
        }
        val b = battery(); if (b >= 0) j.put("battery", b)
        return j
    }

    private val loop = object : Runnable {
        override fun run() {
            if (stopped) return
            val p = Shield.prefs(this@TrackService)
            try {
                if (p.getBoolean("theftPending", false)) {
                    val r = Shield.post(this@TrackService, "/api/shield/event", withLoc(JSONObject().put("type", "theft").put("attempts", p.getInt("attempts", Shield.threshold(this@TrackService))).put("test", p.getBoolean("test", false)).put("reason", p.getString("reason", "unlock"))))
                    Shield.absorb(this@TrackService, r)
                    p.edit().putBoolean("theftPending", false).putBoolean("test", false).putString("reason", "unlock").apply()
                    Shield.log("theft reported")
                } else if (best != null) {
                    Shield.absorb(this@TrackService, Shield.post(this@TrackService, "/api/shield/loc", withLoc(JSONObject())))
                } else {
                    Shield.absorb(this@TrackService, Shield.post(this@TrackService, "/api/shield/poll", withLoc(JSONObject())))
                }
                // photo from CaptureActivity
                val f = Shield.pendingPhoto(this@TrackService)
                if (f.exists() && !p.getBoolean("theftPending", false)) {
                    try { Shield.postPhoto(this@TrackService, f.readBytes()); f.delete(); Shield.log("photo sent") }
                    catch (e: Shield.ApiError) { if (e.code == 409 || e.code == 429 || e.code == 400) f.delete() }
                }
                if (Shield.mode(this@TrackService) != "stolen" && !p.getBoolean("theftPending", false)) {
                    Shield.log("Guard says the phone is safe — stopping"); stopAll(); return
                }
            } catch (e: Shield.ApiError) {
                Shield.log("Guard: ${e.message}")
                if (e.code == 401) { stopAll(); return }    // unpaired
                if (e.code == 402) {                          // subscription ended: Guard has told the owner
                    p.edit().putBoolean("theftPending", false).putBoolean("subActive", false).apply()
                    Shield.pendingPhoto(this@TrackService).delete(); stopAll(); return
                }
            } catch (e: Exception) {
                Shield.log("no connection: ${e.message}")   // keep trying; no internet yet
            }
            handler.postDelayed(this, 30000)
        }
    }

    private fun stopAll() {
        stopped = true
        try { (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(listener) } catch (_: Exception) {}
        try { if (wake?.isHeld == true) wake?.release() } catch (_: Exception) {}
        stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        try { (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(listener) } catch (_: Exception) {}
        try { if (wake?.isHeld == true) wake?.release() } catch (_: Exception) {}
        thread.quitSafely()
        super.onDestroy()
    }

    companion object {
        fun start(c: Context, theft: Boolean) {
            // without location permission Android won't run a location service: report the theft only
            if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
                c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                if (theft) Thread {
                    try {
                        val p = Shield.prefs(c)
                        Shield.absorb(c, Shield.post(c, "/api/shield/event", JSONObject().put("type", "theft").put("attempts", p.getInt("attempts", 3))
                            .put("reason", p.getString("reason", "unlock")).put("test", p.getBoolean("test", false))))
                        p.edit().putBoolean("test", false).apply()
                    } catch (e: Exception) { Shield.log("theft report (no location): ${e.message}") }
                }.start()
                return
            }
            val i = Intent(c, TrackService::class.java).putExtra("theft", theft)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
        }
        /** run the loop now (e.g. a new photo is ready) */
        fun kick(c: Context) {
            if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
                c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                // upload the photo directly
                Thread { try { val f = Shield.pendingPhoto(c); if (f.exists()) { Thread.sleep(3000); Shield.postPhoto(c, f.readBytes()); f.delete() } } catch (_: Exception) {} }.start()
                return
            }
            val i = Intent(c, TrackService::class.java).putExtra("kick", true)
            try { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) } catch (e: Exception) { Shield.log("kick: ${e.message}") }
        }
    }
}
