package com.contrivances.guardshield.powerguard

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** One screen: is Guard Shield installed, and is Power Guard switched on in Accessibility? */
class SetupActivity : Activity() {
    private lateinit var box: LinearLayout
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sv = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#0B0F17")) }
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(22), dp(18), dp(30)) }
        sv.addView(box); setContentView(sv)
    }

    override fun onResume() { super.onResume(); render() }

    private fun line(t: String, size: Float = 15f, bold: Boolean = false, color: Int = Color.parseColor("#E8EEF5")) =
        TextView(this).apply { text = t; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(6), 0, dp(6)) }

    private fun render() {
        box.removeAllViews()
        box.addView(line("🛡 Guard Shield Power Guard", 24f, true, Color.parseColor("#3DDC97")))
        val main = try { packageManager.getPackageInfo("com.contrivances.guardshield", 0); true } catch (e: Exception) { false }
        val on = (Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "").split(':').any { it.startsWith("$packageName/") }
        box.addView(line("While your phone is locked, Power Guard closes the power-off menu and tells Guard Shield, which starts the theft alarm (photo, alert, tracking). Unlocked, you switch off normally."))
        box.addView(line(if (main) "✅ Guard Shield is installed" else "⚠ Install Guard Shield first, then reinstall this add-on (it must come after Guard Shield).", 15f, true, if (main) Color.parseColor("#3DDC97") else Color.parseColor("#FF8A9A")))
        box.addView(line(if (on) "✅ Power Guard is ON" else "⬜ Power Guard is OFF — tap below, open \"Installed apps\" (or \"Downloaded apps\"), choose Guard Shield Power Guard and turn it on.", 15f, true, if (on) Color.parseColor("#3DDC97") else Color.WHITE))
        if (!on) box.addView(Button(this).apply {
            text = "Open Accessibility settings"; isAllCaps = false; setTextColor(Color.parseColor("#0B0F17"))
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(Color.parseColor("#3DDC97")) }
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        box.addView(line("Android 13+: if Accessibility says \"Restricted setting\", open Settings → Apps → Guard Shield Power Guard → ⋮ (top right) → \"Allow restricted settings\", then try again.\n\nNo app can stop a forced restart (holding power + volume ~10 s). Guard Shield still saves the last location.", 13f, color = Color.parseColor("#9AA7B8")))
    }
}
