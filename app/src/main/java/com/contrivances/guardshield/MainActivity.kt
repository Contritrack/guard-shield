package com.contrivances.guardshield

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/** Set-up screen: pair with Guard, grant permissions, turn on the alarm, and "I have my phone". */
class MainActivity : Activity() {
    private lateinit var box: LinearLayout
    private val bg = Color.parseColor("#0B0F17")
    private val panel = Color.parseColor("#151C28")
    private val accent = Color.parseColor("#3DDC97")
    private val red = Color.parseColor("#E53935")
    private val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        val sv = ScrollView(this).apply { setBackgroundColor(bg) }
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(22), dp(18), dp(30)) }
        sv.addView(box); setContentView(sv)
    }

    override fun onResume() { super.onResume(); Hide.task(this); render() }

    /** never close on an error: show it, save it and send it so it can be fixed */
    private fun render() {
        try { renderInner() } catch (e: Throwable) {
            val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
            val report = "Guard Shield ${App.version(this)} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\nScreen error\n$sw"
            try { App.crashFile(this).writeText(report.take(12000)) } catch (_: Throwable) {}
            Thread { App.sendCrash(this) }.start()
            try {
                box.addView(text("⚠ Something went wrong on this screen. The report is being sent to Contrivances Engineering. Please take a screenshot.", 15f, true, Color.parseColor("#FFD166")))
                box.addView(text(report.take(1500), 11f, color = Color.parseColor("#9AA7B8")))
            } catch (_: Throwable) {}
        }
    }

    // ---------------------------------------------------------------- UI helpers
    private fun text(t: String, size: Float = 15f, bold: Boolean = false, color: Int = Color.parseColor("#E8EEF5")) =
        TextView(this).apply { text = t; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(6), 0, dp(6)) }
    private fun button(t: String, color: Int = accent, dark: Boolean = true, onClick: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 15f; setTextColor(if (dark) bg else Color.WHITE)
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(color) }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        setOnClickListener { onClick() }
    }
    private fun input(hint: String, value: String, type: Int) = EditText(this).apply {
        this.hint = hint; setText(value); inputType = type; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
        background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(panel) }; setPadding(dp(12), dp(12), dp(12), dp(12))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    }
    private fun step(done: Boolean, title: String, why: String, action: String, onClick: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(panel) }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        }
        card.addView(text((if (done) "✅  " else "⬜  ") + title, 16f, true))
        card.addView(text(why, 13f, color = Color.parseColor("#9AA7B8")))
        if (!done) card.addView(button(action, onClick = onClick))
        return card
    }
    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    /** 0 = add-on not installed, 1 = installed but not switched on in Accessibility, 2 = on */
    private fun addonState(): Int {
        val pkg = "com.contrivances.guardshield.powerguard"
        try { packageManager.getPackageInfo(pkg, 0) } catch (e: Exception) { return 0 }
        val on = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return if (on.split(':').any { it.startsWith("$pkg/") }) 2 else 1
    }

    // ---------------------------------------------------------------- screens
    private fun renderInner() {
        box.removeAllViews()
        box.addView(text("🛡 Guard Shield", 26f, true, accent))
        val crash = java.io.File(filesDir, "crash-sent.txt").takeIf { it.exists() } ?: App.crashFile(this).takeIf { it.exists() }
        if (crash != null) {
            box.addView(text("Guard Shield stopped unexpectedly last time. The report ${if (crash.name == "crash-sent.txt") "was sent" else "will be sent"} to Contrivances Engineering so it can be fixed.", 13f, color = Color.parseColor("#FFD166")))
            box.addView(button("OK", Color.parseColor("#2A3546"), dark = false) { java.io.File(filesDir, "crash-sent.txt").delete(); render() })
        }
        if (!Shield.paired(this)) { renderPair(); return }

        val p = Shield.prefs(this)
        val stolen = Shield.mode(this) == "stolen"
        box.addView(text("Protecting this phone for ${p.getString("owner", "you")} · alarm after ${Shield.threshold(this)} wrong unlocks", 14f, color = Color.parseColor("#9AA7B8")))
        val until = p.getLong("subUntil", 0L)
        if (until > 0L) {
            val ok = p.getBoolean("subActive", true) && until > System.currentTimeMillis()
            box.addView(text(if (ok) "Subscription: protected until " + java.text.DateFormat.getDateInstance().format(java.util.Date(until))
                             else "⚠ Subscription ended — this phone is NOT protected. Renew in Guard → Settings → Anti-theft (₦20,000/year).", 14f, !ok, if (ok) accent else Color.parseColor("#FF8A9A")))
        }
        if (stolen) {
            box.addView(text("⚠ This phone is reported STOLEN. Guard is tracking it.", 17f, true, Color.parseColor("#FF8A9A")))
            box.addView(button("✓ I have my phone — stop tracking", accent) { ownerOk() })
        }

        val bgLoc = Build.VERSION.SDK_INT < 29 || has(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        val fgOk = has(Manifest.permission.CAMERA) && has(Manifest.permission.ACCESS_FINE_LOCATION) && (Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS))
        val overlay = Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(this)
        // Some phones (e.g. Samsung "Unrestricted") don't report the setting to apps, so the owner can also confirm it
        val bgRestricted = Build.VERSION.SDK_INT >= 28 && (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).isBackgroundRestricted
        val batteryOs = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        val battery = batteryOs || (p.getBoolean("batteryOk", false) && !bgRestricted)
        val ready = fgOk && bgLoc && ShieldAdmin.isActive(this) && overlay

        box.addView(text(if (ready) "✅ Protection is ON" else "Finish these steps to turn protection on:", 17f, true, if (ready) accent else Color.WHITE))
        box.addView(step(fgOk, "1. Camera, location and notifications", "To take the photo and find the phone.", "Allow") {
            val want = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) want.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(want.toTypedArray(), 1)
        })
        box.addView(step(bgLoc, "2. Location: \"Allow all the time\"", "So the phone can be tracked while it is locked or in a pocket.", "Open location setting") {
            if (!has(Manifest.permission.ACCESS_FINE_LOCATION)) { toast("Do step 1 first"); return@step }
            if (Build.VERSION.SDK_INT == 29) requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 2)
            else startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })
        box.addView(step(ShieldAdmin.isActive(this), "3. Watch wrong unlock attempts", "Android asks you to activate Guard Shield as a device admin. It only COUNTS wrong attempts — it never locks or wipes your phone.", "Activate") {
            startActivity(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ShieldAdmin.component(this))
                .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.admin_desc)))
        })
        box.addView(step(overlay, "4. Allow over the lock screen", "Turn on \"Display over other apps\" so the photo can be taken while the phone is locked.", "Open setting") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        box.addView(step(battery, "5. Don't stop Guard Shield (battery)",
            if (bgRestricted) "Battery use is RESTRICTED for Guard Shield — tap below, open Battery and choose \"Unrestricted\"."
            else "Tap below and choose \"Allow\". If a settings page opens instead: Battery → \"Unrestricted\" / \"No restrictions\". On Tecno, Infinix, itel and Xiaomi also allow Auto-start.", "Allow") {
            p.edit().putBoolean("batteryTried", true).apply()
            // 1st choice: Android's own "Let app always run in background?" box — it is what apps can read back
            val asked = !batteryOs && !bgRestricted && try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))); true
            } catch (e: Exception) { false }
            if (!asked) try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
                        catch (e: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        })
        if (!battery && !bgRestricted && p.getBoolean("batteryTried", false)) {
            box.addView(text("Already set to \"Unrestricted\" but still not ticked? Some phones don't tell apps.", 12f, color = Color.parseColor("#9AA7B8")))
            box.addView(button("Open app settings", Color.parseColor("#2A3546"), dark = false) {
                try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } catch (_: Exception) {}
            })
            box.addView(button("✓ It is set to Unrestricted", Color.parseColor("#2A3546"), dark = false) {
                p.edit().putBoolean("batteryOk", true).apply(); render()
            })
        }

        val simOk = SimWatch.fullAccess(this)
        box.addView(step(simOk, "6. Watch the SIM card", "Allow \"Phone\" so Guard Shield notices any new SIM card — even one from the same network — and tells you its network. A SIM changed while the phone is locked starts the alarm.", "Allow") {
            val want = mutableListOf(Manifest.permission.READ_PHONE_STATE)
            if (Build.VERSION.SDK_INT >= 26) want.add(Manifest.permission.READ_PHONE_NUMBERS)
            requestPermissions(want.toTypedArray(), 6)
        })
        Thread { SimWatch.check(applicationContext, "app") }.start()

        val addon = addonState()
        box.addView(step(addon == 2, "7. Optional: Power Guard add-on", when (addon) {
                0 -> "A small extra app that closes the power menu while the phone is locked and starts the alarm. Google Play Protect blocks it in Nigeria because it uses Accessibility — install it only if you can turn Play Protect off for a moment. Guard Shield works without it."
                else -> "Installed. Now turn on \"Guard Shield Power Guard\" in Accessibility (Installed apps / Downloaded apps)."
            }, if (addon == 0) "Download the add-on" else "Open Accessibility") {
            if (addon == 0) startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Shield.server(this).trimEnd('/') + "/downloads/guard-shield-powerguard.apk")))
            else startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        val tips = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(panel) }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        }
        tips.addView(text("💡 Also turn on your phone's own protection", 16f, true))
        tips.addView(text("• Google Theft protection: Settings → Google → All services → Theft protection → turn on Theft Detection Lock and Offline Device Lock.\n• If your phone has \"Require password to power off\" (or \"Shutdown protection\") in Security or Find My Device settings, turn it on.\n• No app can stop a forced restart (holding power + volume ~10 s). Guard Shield then saves the last location and tracks again when the phone comes back on.", 13f, color = Color.parseColor("#9AA7B8")))
        tips.addView(button("Open phone settings", Color.parseColor("#2A3546"), dark = false) { startActivity(Intent(Settings.ACTION_SETTINGS)) })
        box.addView(tips)

        box.addView(text(" ", 6f))
        box.addView(button("Test the alarm (sends a TEST alert)", Color.parseColor("#2A3546"), dark = false) {
            AlertDialog.Builder(this).setTitle("Test the alarm?")
                .setMessage("Guard Shield will take a photo and send a TEST alert with your location to you and your trusted contacts. Tap \"I have my phone\" afterwards to stop tracking.")
                .setPositiveButton("Test") { _, _ -> Shield.prefs(this).edit().putBoolean("test", true).putInt("attempts", 0).apply(); ShieldAdmin.alarm(this); toast("Test started") }
                .setNegativeButton("Cancel", null).show()
        })
        box.addView(text("Fleet Tracker device ID: ${p.getString("fleetId", "—")}\nGuard: ${Shield.server(this)}", 12f, color = Color.parseColor("#9AA7B8")))
        // hide / disguise
        val hid = Hide.on(this)
        val hideCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(panel) }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(6) }
        }
        hideCard.addView(text(if (hid) "🙈 Guard Shield is hidden" else "🙈 Hide Guard Shield", 16f, true))
        hideCard.addView(text((if (hid) "Its icon is now " + (if (Build.VERSION.SDK_INT >= 29) "a grey gear called \"${Hide.NAME}\"" else "gone") + ", and its notification looks like a system sync. "
            else "So a thief does not see it: the icon becomes " + (if (Build.VERSION.SDK_INT >= 29) "a grey gear called \"${Hide.NAME}\" (Android always shows an icon for every app)" else "invisible") + " and its notification looks like a system sync. ") +
            "To open it again: in Guard tap Anti-theft → \"Open Guard Shield\" on this phone, or dial *#*#${Hide.CODE}#*#* (works on most phones)." +
            (if (Build.VERSION.SDK_INT >= 29) "\n\nTo remove the icon completely, also use your phone's own hiding: Samsung — Home screen settings → Hide apps; Tecno/Infinix/itel — Settings → Hide apps / App lock; Xiaomi — Settings → Apps → Hide apps." else ""),
            13f, color = Color.parseColor("#9AA7B8")))
        hideCard.addView(button(if (hid) "Show Guard Shield again" else "Hide Guard Shield", if (hid) Color.parseColor("#2A3546") else accent, dark = !hid) {
            if (hid) { Hide.set(this, false); toast("Guard Shield icon is back"); render() }
            else AlertDialog.Builder(this).setTitle("Hide Guard Shield?")
                .setMessage("Remember how to open it again:\n• Guard → Anti-theft → \"Open Guard Shield\"\n• or dial *#*#${Hide.CODE}#*#*\n\nThe icon may take a few seconds to change.")
                .setPositiveButton("Hide") { _, _ -> Hide.set(this, true); Hide.task(this); toast("Hidden — opens with *#*#${Hide.CODE}#*#*"); render() }
                .setNegativeButton("Cancel", null).show()
        })
        box.addView(hideCard)
        box.addView(button("Unpair this phone", Color.parseColor("#2A3546"), dark = false) {
            AlertDialog.Builder(this).setMessage("Stop protecting this phone?").setPositiveButton("Unpair") { _, _ ->
                Hide.set(this, false)
                Shield.prefs(this).edit().clear().apply()
                try { (getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager).removeActiveAdmin(ShieldAdmin.component(this)) } catch (_: Exception) {}
                stopService(Intent(this, TrackService::class.java)); render()
            }.setNegativeButton("Cancel", null).show()
        })
        try { HeartbeatJob.schedule(this) } catch (e: Exception) { Shield.log("schedule: ${e.message}") }
        // refresh subscription status
        Thread { try { val r = Shield.post(this, "/api/shield/poll", JSONObject()); Shield.absorb(this, r); val nu = r.optLong("subUntil", 0L)
            if (nu != until) runOnUiThread { render() } } catch (_: Exception) {} }.start()
    }

    private fun renderPair() {
        box.addView(text("Protect this phone against theft. If someone gets your screen lock wrong ${3} times, Guard Shield takes a photo with the front camera and Guard starts tracking the phone.", 15f))
        box.addView(text("In Guard on any phone: Settings → 🛡 Anti-theft → Protect a phone (₦20,000 per phone per year, includes the Fleet Tracker). Enter the 6-digit code here.", 14f, color = Color.parseColor("#9AA7B8")))
        val server = input("Guard address", Shield.server(this), InputType.TYPE_TEXT_VARIATION_URI)
        val code = input("Pairing code (6 digits)", "", InputType.TYPE_CLASS_NUMBER).apply { textSize = 24f; gravity = Gravity.CENTER }
        box.addView(code); box.addView(server)
        box.addView(button("Pair with Guard") {
            val c = code.text.toString().filter { it.isDigit() }
            if (c.length != 6) { toast("Enter the 6-digit code"); return@button }
            var url = server.text.toString().trim().trimEnd('/')
            if (!url.startsWith("http")) url = "https://$url"
            Shield.prefs(this).edit().putString("server", url).apply()
            Thread {
                try {
                    val r = Shield.post(this, "/api/shield/pair", JSONObject().put("code", c).put("model", Shield.deviceName()).put("name", Shield.deviceName()).put("android", Build.VERSION.RELEASE), auth = false)
                    Shield.prefs(this).edit().putString("token", r.getString("token")).putString("owner", r.optString("owner")).putInt("threshold", r.optInt("threshold", 3))
                        .putString("fleetId", r.optString("fleetId")).putString("mode", "normal").putLong("subUntil", r.optLong("subUntil", 0L)).putBoolean("subActive", true).apply()
                    runOnUiThread { toast("Paired — now finish the steps"); try { HeartbeatJob.schedule(this) } catch (_: Exception) {}; render() }
                } catch (e: Exception) { runOnUiThread { toast(e.message ?: "Could not reach Guard") } }
            }.start()
        })
    }

    private fun ownerOk() {
        Thread {
            try {
                val r = Shield.post(this, "/api/shield/event", JSONObject().put("type", "owner_ok"))
                Shield.absorb(this, r)
            } catch (e: Exception) { Shield.setMode(this, "normal") }
            Shield.prefs(this).edit().putBoolean("theftPending", false).putBoolean("triggered", false).putInt("fails", 0).apply()
            Shield.pendingPhoto(this).delete()
            runOnUiThread { stopService(Intent(this, TrackService::class.java)); toast("Tracking stopped"); render() }
        }.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults); render()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()
}
