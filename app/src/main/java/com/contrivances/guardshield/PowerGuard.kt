package com.contrivances.guardshield

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

/**
 * Power-off guard. While the phone is LOCKED and the power menu appears, it closes the menu
 * straight away and starts the theft alarm (photo, report, tracking). When the phone is unlocked
 * it does nothing, so the owner can switch off normally.
 * It cannot stop the forced restart (holding power + volume for ~10 s) — the shutdown report covers that.
 */
class PowerGuard : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var lastHit = 0L

    // words shown in power menus (English and French). Kept strict so Quick Settings toggles don't match.
    private val words = listOf("power off", "switch off", "shut down", "restart", "reboot", "éteindre", "redémarrer")

    override fun onServiceConnected() { Shield.log("power-off guard on") }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null || !Shield.paired(this)) return
        if (!Shield.prefs(this).getBoolean("powerGuard", true)) return
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isKeyguardLocked) return
        val pkg = e.packageName?.toString() ?: ""
        if (pkg != "android" && !pkg.contains("systemui", true) && !pkg.contains("globalactions", true)) return
        if (!isPowerMenu(e)) return

        // close it at once, twice to be sure, and re-lock
        performGlobalAction(GLOBAL_ACTION_BACK)
        main.postDelayed({ performGlobalAction(GLOBAL_ACTION_BACK) }, 120)
        if (Build.VERSION.SDK_INT >= 28) main.postDelayed({ performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }, 300)

        val now = System.currentTimeMillis()
        if (now - lastHit < 4000) return
        lastHit = now
        val p = Shield.prefs(this)
        Shield.log("power menu opened while locked — closed it")
        if (!p.getBoolean("triggered", false)) {
            p.edit().putBoolean("triggered", true).apply()
            ShieldAdmin.alarm(this, "power")
        }
    }

    private fun isPowerMenu(e: AccessibilityEvent): Boolean {
        val cls = e.className?.toString() ?: ""
        if (listOf("GlobalActions", "PowerMenu", "ShutDown", "PowerOff", "Shutdown").any { cls.contains(it, true) }) return true
        val txt = (e.text.joinToString(" ") + " " + (e.contentDescription ?: "")).lowercase()
        if (words.any { txt.contains(it) }) return true
        // some phones only show the words inside the window: look for them
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return false
        return try { words.take(3).any { w -> root.findAccessibilityNodeInfosByText(w).isNotEmpty() } } catch (_: Exception) { false }
    }

    override fun onInterrupt() {}

    companion object {
        fun isOn(c: Context): Boolean {
            val list = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = ComponentName(c, PowerGuard::class.java)
            return list.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
