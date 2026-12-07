# Guard Shield — Android anti-theft app for Guard

Contrivances Engineering · pairs with https://guard.contrivancesengrg.com

**Subscription:** ₦20,000 per phone per year (includes the Fleet Tracker), paid in Guard. Expired phones show "not protected" and raise no new alarms.

**What it does:** on the 3rd wrong screen-unlock attempt (you can set 2–5 in Guard), Guard Shield
1. takes a photo with the **front camera** (it opens over the lock screen for about 1 second),
2. reports the phone **stolen** to Guard with its location,
3. sends the location **every 30 seconds** to Guard and the **Contrivances Fleet Tracker** (device `SHIELD…`),
4. alerts the owner, their trusted contacts, the Guard control room and the security email (photo attached).

**Switch-off protection (v1.1):**
* **Power-off guard** (Accessibility service): while the phone is **locked**, the power menu is closed at once and the alarm starts (photo, report "tried to switch off", tracking). Unlocked, the owner switches off normally. Set-up step 6 turns it on.
* **Shutdown report:** if the phone is switched off while locked (or while reported stolen), it sends its last location in the few seconds Android allows. Guard tells the owner "switched off at…" (or "battery ran out").
* **Back on:** when a stolen phone is switched on again it reports "back on" and resumes tracking.
* No app can block the forced restart (power + volume held ~10 s), a factory reset or a dead battery. The setup screen also points the owner to Google **Theft protection** (Theft Detection Lock, Offline Device Lock) and the phone's own "require password to power off" setting where the brand has one.

Tracking stops when the owner taps **"I have my phone"** (in Guard, or in this app after unlocking).
The owner can also **report the phone stolen from Guard**; the phone starts tracking at its next check-in (every ~15 min).

No libraries are used — only the Android SDK (Camera2, LocationManager, DevicePolicyManager "watch-login", JobScheduler).

## Build the APK (Android Studio)
1. Install **Android Studio** (Koala or newer) from developer.android.com/studio.
2. **File → Open** → choose this `guard-shield` folder. Let Gradle sync (it downloads Android Gradle Plugin 8.5.2 and Kotlin 1.9.24). If asked, let it create the Gradle wrapper.
3. **Build → Generate Signed App Bundle / APK → APK** → create a keystore (keep it safe — you need the same one for every update) → **release**.
4. The APK is in `app/release/app-release.apk`. Rename it `guard-shield.apk`.
5. Put it on the Guard server as `public/downloads/guard-shield.apk` (include it in the next Guard zip) — the **⬇ Guard Shield app** button in Guard then works. Users must allow "Install unknown apps" for their browser.

If the build stops with an error, copy the red error text and send it to Claude.

## Set up on a phone
1. Install the APK → open **Guard Shield**.
2. In Guard (any phone or PC): Settings → **🛡 Anti-theft** → **Protect a phone** → enter the 6-digit code in Guard Shield → **Pair**.
3. Do the 6 steps on screen: permissions (camera, location, notifications) · location **"Allow all the time"** · **Activate** device admin (it only counts wrong unlocks) · **Display over other apps** · battery **No restrictions** (and **Auto-start** on Tecno / Infinix / itel / Xiaomi / Samsung) · **Accessibility → Guard Shield power-off guard**.
4. Tap **Test the alarm**: you should get a "🧪 TEST" notice in Guard with the photo and location. Then tap **I have my phone**.

## Limits (be honest with users)
* A thief who **switches the phone off, removes the SIM/data or factory-resets** it stops the tracking. Shield resumes after a restart only if the phone is not reset.
* Some phones block apps from opening over the lock screen or kill background apps aggressively; step 5 (battery / auto-start) matters. **Test on each phone model** you support.
* Works with PIN, pattern and password locks. Fingerprint/face failures are not counted by Android — only the PIN/pattern/password entered after them.
* Android 14+: "Display over other apps" and "Full-screen notifications" may need to be allowed by hand.
* Photos are of whoever holds the phone — the owner must tell family members the phone is protected.
* The power-off guard recognises the power menu by its window and words ("Power off", "Restart"…). Test it on each phone model: lock the phone, hold the power button — the menu should close and a TEST-free alarm start (tap "I have my phone" after).
* Play Store: Google restricts Accessibility and device-admin use; publishing there needs a policy declaration. Installing the APK directly (sideload) is not affected.
