#!/bin/bash
# Runs Guard Shield on an emulator: unpaired, then paired (prefs injected), then with permissions. Saves logcat + screenshots.
P=com.contrivances.guardshield
O=/tmp/emu; mkdir -p $O
adb install -r app/build/outputs/apk/debug/app-debug.apk 2>&1 | tee $O/install.txt
adb logcat -c
shot() { adb exec-out screencap -p > $O/$1.png; adb shell pidof $P > $O/$1.pid || echo "NOT RUNNING" > $O/$1.pid; }
adb shell am start -W -n $P/.MainActivity; sleep 6; shot 1-unpaired
adb shell am force-stop $P
NOW=$(( $(date +%s) * 1000 )); UNTIL=$(( NOW + 31536000000 ))
cat > $O/shield.xml <<X
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="server">https://guard.contrivancesengrg.com</string>
    <string name="token">sh_0000000000000000000000000000000000000000</string>
    <string name="owner">Emulator Test</string>
    <int name="threshold" value="3" />
    <string name="fleetId">SHIELDTEST</string>
    <string name="mode">normal</string>
    <long name="subUntil" value="$UNTIL" />
    <boolean name="subActive" value="true" />
</map>
X
adb shell run-as $P mkdir -p shared_prefs
cat $O/shield.xml | adb shell "run-as $P sh -c 'cat > shared_prefs/shield.xml'"
adb shell run-as $P cat shared_prefs/shield.xml > $O/prefs-check.txt
adb shell am start -W -n $P/.MainActivity; sleep 10; shot 2-paired
adb shell am force-stop $P
for p in READ_PHONE_STATE READ_PHONE_NUMBERS CAMERA ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $P android.permission.$p; done
adb shell appops set $P SYSTEM_ALERT_WINDOW allow
adb shell am start -W -n $P/.MainActivity; sleep 10; shot 3-perms
adb shell am broadcast -a android.intent.action.SIM_STATE_CHANGED -p $P; sleep 8; shot 4-simbroadcast
adb shell run-as $P cat shared_prefs/shield.xml > $O/prefs-after.txt 2>&1
adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER | grep -i guardshield > $O/launcher.txt
adb shell am force-stop $P; adb shell am start -W -a android.intent.action.VIEW -d guardshield://open > $O/link.txt 2>&1; sleep 4; shot 5-link
adb shell am force-stop $P; adb shell am broadcast -a android.telephony.action.SECRET_CODE -d android_secret_code://4827 > $O/code.txt 2>&1; sleep 4; shot 6-code
adb shell run-as $P ls -la files > $O/files.txt 2>&1
adb shell run-as $P cat files/crash.txt > $O/crash.txt 2>&1
adb shell run-as $P cat files/crash-sent.txt >> $O/crash.txt 2>&1
adb logcat -d > $O/logcat-all.txt
grep -E "AndroidRuntime|GuardShield|FATAL|$P" $O/logcat-all.txt > $O/logcat.txt
exit 0
