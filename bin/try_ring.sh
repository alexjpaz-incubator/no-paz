#!/usr/bin/env bash
# Ignores a nudge on a running emulator whose screen is off, and checks that the phone rings, that a snooze quiets it
# for a while, and that it stops on "I moved".
# Needs an emulator that allows `adb root`, and the debug build.
set -euo pipefail

app=com.agentjpaz.nopaz.preview
receiver=$app/com.agentjpaz.nopaz.NudgeReceiver
cd "$(dirname "$0")/.."

# Prints what dumpsys says, once it matches. Everything is read before the search, so a pipe can't break early.
wait_for() { # <what> <seconds> <yes|no> <pattern> <dumpsys arguments...>
  local what=$1 seconds=$2 wanted=$3 pattern=$4 dump
  shift 4
  for _ in $(seq "$seconds"); do
    dump=$(adb shell dumpsys "$@")
    if grep -qE "$pattern" <<< "$dump"; then found=yes; else found=no; fi
    if [ "$found" = "$wanted" ]; then
      echo "ok: $what"
      return
    fi
    sleep 1
  done
  echo "FAILED: $what"
  grep -E "$app|ocus" <<< "$dump" | head -40 || true
  adb logcat -d -t 400 | grep -E "AndroidRuntime|nopaz|ForegroundService|AudioHardening" || true
  exit 1
}

adb root > /dev/null
sleep 3
adb wait-for-device
adb install -r android/no-paz/build/outputs/apk/debug/no-paz-debug.apk
if [ "$(adb shell getprop ro.build.version.sdk)" -ge 33 ]; then
  adb shell pm grant "$app" android.permission.POST_NOTIFICATIONS
fi

# Nudges are running, one is due now, and it rings after 30 seconds.
prefs=$(mktemp)
cat > "$prefs" << XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
  <string name="config">{&quot;minutes&quot;:5,&quot;hours&quot;:0,&quot;steps&quot;:[{&quot;after&quot;:30,&quot;vibrate&quot;:&quot;strong&quot;,&quot;sound&quot;:true}],&quot;snooze&quot;:10,&quot;timers&quot;:&quot;own&quot;,&quot;presets&quot;:[{&quot;label&quot;:&quot;Nap&quot;,&quot;seconds&quot;:1200,&quot;icon&quot;:&quot;bed&quot;,&quot;color&quot;:&quot;#22c58b&quot;}]}</string>
  <int name="minutes" value="5" />
  <long name="next" value="$(($(adb shell date +%s) * 1000 - 1000))" />
</map>
XML
data=/data/data/$app
owner=$(adb shell stat -c %U "$data")
adb shell mkdir -p "$data/shared_prefs"
adb push "$prefs" "$data/shared_prefs/no-paz.xml"
adb shell chown -R "$owner:$owner" "$data/shared_prefs"
adb shell restorecon -R "$data/shared_prefs"

adb logcat -c
adb shell am broadcast -n "$receiver" -a com.agentjpaz.nopaz.NUDGE
wait_for "the nudge shows" 10 yes "Time to move" notification --noredact
wait_for "it doesn't ring yet" 1 no "$app.*RingService" activity services "$app"
# No deep sleep to try: Android refuses it ("stopped at INACTIVE") while an alarm clock is about to go off.
adb shell dumpsys battery unplug
adb shell input keyevent KEYCODE_SLEEP

wait_for "it rings, with the screen off" 60 yes "isForeground=true" activity services "$app"
wait_for "it has the sound, so music pauses" 5 yes "pack: $app.*GAIN_TRANSIENT" audio
wait_for "the sound plays, as an alarm" 5 yes "state:started.*USAGE_ALARM" audio
wait_for "the notification asks again" 5 yes "Still sitting" notification --noredact

# A snooze, as from the notification's button: ten seconds here.
adb shell am broadcast -n "$receiver" -a com.agentjpaz.nopaz.SNOOZE
wait_for "a snooze quiets it" 8 no "isForeground=true" activity services "$app"
wait_for "it goes on after the snooze" 30 yes "isForeground=true" activity services "$app"

adb shell am broadcast -n "$receiver" -a com.agentjpaz.nopaz.MOVED
wait_for "it stops on I moved" 10 no "RingService" activity services "$app"
wait_for "music gets the sound back" 5 no "pack: $app" audio
wait_for "its notification is gone" 5 no "Still sitting" notification --noredact

# The screen itself opens, on the first of its pages.
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell am start -W -n "$app/com.agentjpaz.nopaz.MainActivity" > /dev/null
wait_for "the app opens" 15 yes "ResumedActivity.*$app/" activity activities
sleep 3

# The app runs a timer itself (set so above; by itself it does so only where Android keeps the countdown in view).
adb shell am start -n "$app/com.agentjpaz.nopaz.TapActivity" -a com.agentjpaz.nopaz.TIMER --ei index 0 > /dev/null
wait_for "a timer runs in the app" 10 yes "android.title=.*Nap" notification --noredact
# Android 16 keeps it at the top of the screen as a "Live Update", where that is switched on: the first release's
# emulator doesn't have it, so this only says what it found.
if adb shell dumpsys notification --noredact | grep -q "PROMOTED_ONGOING"; then
  echo "ok: Android keeps the countdown at the top"
else
  echo "note: this Android doesn't promote the countdown (can post promoted: $(adb shell cmd notification help 2>/dev/null | grep -c promot || true))"
fi
# The Quick Settings tile stops that timer, which is the first of the list, and starts it again.
tile=$app/com.agentjpaz.nopaz.TimerTile
adb shell cmd statusbar add-tile "$tile"
sleep 3
adb shell cmd statusbar click-tile "$tile"
wait_for "the tile stops the first timer" 10 no "android.title=.*Nap" notification --noredact
adb shell cmd statusbar click-tile "$tile"
wait_for "the tile starts it" 10 yes "android.title=.*Nap" notification --noredact
if adb logcat -d | grep -A 20 "FATAL EXCEPTION"; then exit 1; fi
echo "All good on Android $(adb shell getprop ro.build.version.release)"
