package com.contrivances.guardshield

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Settings saved on the phone, and the calls to the Guard server. */
object Shield {
    const val TAG = "GuardShield"
    const val DEFAULT_SERVER = "https://guard.contrivancesengrg.com"

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("shield", Context.MODE_PRIVATE)

    fun server(c: Context): String = prefs(c).getString("server", DEFAULT_SERVER) ?: DEFAULT_SERVER
    fun token(c: Context): String? = prefs(c).getString("token", null)
    fun paired(c: Context) = token(c) != null
    fun threshold(c: Context) = prefs(c).getInt("threshold", 3)
    fun mode(c: Context): String = prefs(c).getString("mode", "normal") ?: "normal"
    fun setMode(c: Context, m: String) = prefs(c).edit().putString("mode", m).apply()

    /** the front-camera photo waiting to be uploaded */
    fun pendingPhoto(c: Context) = File(c.filesDir, "pending.jpg")

    class ApiError(val code: Int, msg: String) : Exception(msg)

    /** POST JSON to Guard (call from a background thread). */
    fun post(c: Context, path: String, body: JSONObject, auth: Boolean = true, timeoutMs: Int = 15000): JSONObject {
        val conn = URL(server(c).trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = timeoutMs; conn.readTimeout = timeoutMs + 5000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            if (auth) conn.setRequestProperty("X-Guard-Shield", token(c) ?: "")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            return read(conn)
        } finally { conn.disconnect() }
    }

    /** POST a JPEG photo to Guard (call from a background thread). */
    fun postPhoto(c: Context, jpg: ByteArray): JSONObject {
        val conn = URL(server(c).trimEnd('/') + "/api/shield/photo").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000; conn.readTimeout = 30000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "image/jpeg")
            conn.setRequestProperty("X-Guard-Shield", token(c) ?: "")
            conn.setFixedLengthStreamingMode(jpg.size)
            conn.outputStream.use { it.write(jpg) }
            return read(conn)
        } finally { conn.disconnect() }
    }

    private fun read(conn: HttpURLConnection): JSONObject {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
        val j = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
        if (code !in 200..299) throw ApiError(code, j.optString("error", "HTTP $code"))
        return j
    }

    /** remember what Guard says (mode, threshold) */
    fun absorb(c: Context, j: JSONObject) {
        val e = prefs(c).edit()
        if (j.has("mode")) e.putString("mode", j.getString("mode"))
        if (j.has("threshold")) e.putInt("threshold", j.getInt("threshold"))
        if (j.has("fleetId")) e.putString("fleetId", j.getString("fleetId"))
        if (j.has("subActive")) e.putBoolean("subActive", j.getBoolean("subActive"))
        if (j.has("subUntil") && !j.isNull("subUntil")) e.putLong("subUntil", j.getLong("subUntil"))
        e.apply()
    }

    fun deviceName(): String = (Build.MANUFACTURER.replaceFirstChar { it.uppercase() } + " " + Build.MODEL).trim()

    fun log(msg: String) { Log.i(TAG, msg) }

    /** last known position and battery, for quick reports (shutdown / boot) */
    @Suppress("MissingPermission")
    fun quickState(c: Context, j: JSONObject): JSONObject {
        try {
            val lm = c.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
            val l = listOf(android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER, android.location.LocationManager.PASSIVE_PROVIDER)
                .mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: Exception) { null } }.maxByOrNull { it.time }
            if (l != null) j.put("lat", l.latitude).put("lng", l.longitude).put("acc", l.accuracy.toDouble())
        } catch (_: Exception) {}
        try {
            val b = (c.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager).getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (b >= 0) j.put("battery", b)
        } catch (_: Exception) {}
        return j
    }
}
