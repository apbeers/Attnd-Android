#!/usr/bin/env bash
# Capture raw Play Store screenshots of the debug app on a headless emulator (ubuntu-latest).
#
#   scripts/ci/screenshots.sh [app-debug.apk]
#
# The APK must be a DEBUG build (screenshot mode is debug-only) with BuildConfig.ATTND_SERVER and
# ATTND_API_KEY pointing at a server that has the DEMO event, and MAPS_API_KEY for the map tiles.
# For each screen in store/en-US/captions.txt it clears the app's data, launches
#   am start ... --es attnd_screenshot <screen>
# (the app joins DEMO through the normal lookup/join path and shows that screen), waits, and saves
# build/screenshots/raw/<screen>.png. compose_screenshots.py turns those into listing images.
# Special screens: `assistant` (Ask Attnd with two turns answered by the rules; checked by its title)
# and `live` (POST_NOTIFICATIONS granted first; once the Live Update is posted, the screen is turned
# off and on so the lock screen shows it under the clock (silent notifications, such as the emulator's
# keyboard and serial console notices, stay hidden there; the app posts it on a DEFAULT-importance
# screenshot channel so it isn't one of them), captured, then unlocked for the next screen). For `live`
# the device clock is set to LIVE_CLOCK today in LIVE_ZONE (the lock screen's big clock can't be
# faked by demo mode) before the app starts, and restored afterwards.
#
# Env (all optional):
#   SYSTEM_IMAGE     default system-images;android-37.0;google_apis;x86_64 (targetSdk 37; stable
#                    channel, 4 KB pages, needs emulator >= 37.2.11; sdkmanager installs the latest)
#   DEVICE_PROFILES  avdmanager profiles to try in order (first one available wins). cmdline-tools
#                    23.0 (Nov 2026) knows up to pixel_9_pro_xl; pixel_10_pro_xl is tried first
#                    for when a newer avdmanager adds it.
#   SCREENS          space-separated screens (default: the keys in store/en-US/captions.txt)
#   SETTLE_SECONDS   wait after launch before capturing (default 25; the map needs tiles)
#   LIVE_WAIT_SECONDS  how long `live` waits for the Live Update to be posted (default 30)
#   LIVE_CLOCK       the lock screen's time for `live` (default 09:41, as the demo status bar)
#   LIVE_ZONE        its time zone (default America/Chicago: the DEMO event is in Fort Worth)
#   OUT              output directory (default build/screenshots/raw)
#   STORY_PLAN       "See it work" story mode (attnd-web docs/web/see-it-work-story.md): instead of the store
#                    screens, capture each "android" entry of attnd-web's home/story/apps.json: the app's story
#                    state at its story clock (--es attnd_story_clock / attnd_story_opens; demo-mode status bar
#                    at that time; for lock-screen steps the device clock too), the test tags' boxes from
#                    `uiautomator dump` (story_elements.py) and a few seconds of `screenrecord` ->
#                    $STORY_OUT/<track>/<step>.png, .dark.png (night mode; STORY_DARK=0: none), .elements.json, .mp4
#                    (default build/story/android). `walk` and `launch` grant location and put
#                    the emulator ~250 m from the place (STORY_WALK_FROM lon,lat): the route / the events nearby.
set -euo pipefail

APK=${1:-app/build/outputs/apk/debug/app-debug.apk}
OUT=${OUT:-build/screenshots/raw}
LOG_DIR=$(dirname "$OUT")
SYSTEM_IMAGE=${SYSTEM_IMAGE:-"system-images;android-37.0;google_apis;x86_64"}
DEVICE_PROFILES=${DEVICE_PROFILES:-"pixel_10_pro_xl pixel_9_pro_xl pixel_8_pro pixel_7_pro"}
SETTLE_SECONDS=${SETTLE_SECONDS:-25}
LIVE_WAIT_SECONDS=${LIVE_WAIT_SECONDS:-30}
LIVE_CLOCK=${LIVE_CLOCK:-09:41}
LIVE_ZONE=${LIVE_ZONE:-America/Chicago}
LIVE_NOTIFICATION_ID=7001  # LiveNotifications.LIVE_NOTIFICATION_ID
CAPTIONS=${CAPTIONS:-store/en-US/captions.txt}
AVD_NAME=attnd_store
PACKAGE=${SCREENSHOT_PACKAGE:-com.arcu.attnd.debug}  # com.arcu.attnd for -PstoreScreenshots builds
ACTIVITY=com.arcu.attnd.MainActivity

: "${ANDROID_HOME:?ANDROID_HOME must point at the Android SDK}"
SDKMANAGER="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
AVDMANAGER="$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager"
EMULATOR="$ANDROID_HOME/emulator/emulator"
ADB="$ANDROID_HOME/platform-tools/adb"

[ -f "$APK" ] || { echo "No APK at $APK (build it with ./gradlew assembleDebug)" >&2; exit 1; }
if [ -z "${SCREENS:-}" ]; then
  SCREENS=$(grep -v '^[[:space:]]*#' "$CAPTIONS" | grep '=' | cut -d= -f1 | tr -d ' ' | tr '\n' ' ')
fi
mkdir -p "$OUT"

log() { echo "::group::$*" 2>/dev/null || true; }
endlog() { echo "::endgroup::" 2>/dev/null || true; }

# ── KVM (GitHub's Linux runners expose /dev/kvm, but only to root by default) ────────────
if [ -n "${CI:-}" ] && [ -e /dev/kvm ]; then
  echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' \
    | sudo tee /etc/udev/rules.d/99-kvm4all.rules > /dev/null
  sudo udevadm control --reload-rules
  sudo udevadm trigger --name-match=kvm
  sudo udevadm settle || true
  # The udev trigger can lag behind; set the mode directly as well.
  sudo chmod 666 /dev/kvm || true
fi
ls -l /dev/kvm 2> /dev/null || echo "no /dev/kvm on this runner" >&2
if ! { [ -r /dev/kvm ] && [ -w /dev/kvm ]; }; then
  echo "::error::/dev/kvm is not usable: an x86_64 API 37 emulator will not boot in time without KVM" >&2
  exit 1
fi

# Shared libraries the emulator links against (even headless with -no-audio) that newer
# ubuntu-latest images no longer ship, e.g. libpulse.so.0.
if [ -n "${CI:-}" ] && command -v apt-get > /dev/null; then
  log "Emulator system libraries"
  sudo apt-get update -qq > /dev/null || true
  # NEEDRESTART_SUSPEND: skip needrestart's "Restarting services… / restarts being deferred" report.
  for pkg in libpulse0 libnss3 libgl1 libxkbfile1 libxcursor1 libxdamage1 libxcomposite1 libxi6 \
             libxtst6 libxrandr2 libasound2t64; do
    sudo NEEDRESTART_SUSPEND=1 DEBIAN_FRONTEND=noninteractive apt-get install -y -qq --no-install-recommends "$pkg" > /dev/null \
      || echo "::warning::could not install $pkg (the emulator may not start)" >&2
  done
  endlog
fi

# ── SDK packages ─────────────────────────────────────────────────────────────────────────
log "Install emulator and $SYSTEM_IMAGE"
yes 2> /dev/null | "$SDKMANAGER" --licenses > /dev/null || true
"$SDKMANAGER" --install emulator platform-tools "$SYSTEM_IMAGE" > /dev/null
QEMU="$(dirname "$EMULATOR")/qemu/linux-x86_64/qemu-system-x86_64"
if [ -x "$QEMU" ]; then
  missing=$(LD_LIBRARY_PATH="$(dirname "$EMULATOR")/lib64:$(dirname "$EMULATOR")/lib64/qt/lib:${LD_LIBRARY_PATH:-}" \
    ldd "$QEMU" | awk '/not found/ {print $1}' | sort -u | tr '\n' ' ')
  [ -z "$missing" ] || { echo "::error::The emulator is missing system libraries: $missing" >&2; exit 1; }
fi
"$EMULATOR" -version | head -n 1
endlog

# ── AVD: the newest large Pixel profile this avdmanager knows ────────────────────────────
AVAILABLE=$("$AVDMANAGER" list device -c)
PROFILE=""
for candidate in $DEVICE_PROFILES; do
  if grep -qx "$candidate" <<< "$AVAILABLE"; then PROFILE=$candidate; break; fi
done
[ -n "$PROFILE" ] || { echo "None of [$DEVICE_PROFILES] in: $AVAILABLE" >&2; exit 1; }
echo "Device profile: $PROFILE"
# Pin the AVD location for both avdmanager and the emulator (newer tools otherwise pick their own
# default, e.g. under ~/.config, and the two can disagree).
export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"
mkdir -p "$ANDROID_AVD_HOME"
echo no | "$AVDMANAGER" create avd --force -n "$AVD_NAME" -k "$SYSTEM_IMAGE" -d "$PROFILE" -p "$ANDROID_AVD_HOME/$AVD_NAME.avd"
AVD_DIR="$ANDROID_AVD_HOME/$AVD_NAME.avd"
[ -f "$AVD_DIR/config.ini" ] || { echo "::error::avdmanager did not create $AVD_DIR/config.ini"; ls -la "$ANDROID_AVD_HOME" "$HOME/.android" 2>&1 || true; exit 1; }
# Replace (not append) each key: avdmanager already writes some of them, e.g. hw.ramSize.
set_avd() {
  sed -i "/^$1[[:space:]]*=/d" "$AVD_DIR/config.ini"
  echo "$1=$2" >> "$AVD_DIR/config.ini"
}
set_avd hw.ramSize 4096
set_avd disk.dataPartition.size 6G
# No hardware keyboard: with one, Android leaves touch mode and focuses the first text field
# (the schedule search), which brings up the on-screen keyboard.
set_avd hw.keyboard no
set_avd hw.camera.back none
set_avd hw.camera.front none
set_avd showDeviceFrame no

# ── Boot headless ────────────────────────────────────────────────────────────────────────
"$ADB" start-server > /dev/null
"$EMULATOR" -avd "$AVD_NAME" -no-window -no-audio -no-boot-anim -no-snapshot \
  -gpu swiftshader_indirect -camera-back none -camera-front none \
  > "$LOG_DIR/emulator.log" 2>&1 &
EMULATOR_PID=$!
cleanup() {
  "$ADB" emu kill > /dev/null 2>&1 || true
  sleep 2
  kill "$EMULATOR_PID" 2> /dev/null || true
}
trap cleanup EXIT

echo "Waiting for the emulator to boot…"
timeout 120 "$ADB" wait-for-device
BOOTED=""
for _ in $(seq 1 120); do
  if [ "$("$ADB" shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = "1" ]; then BOOTED=1; break; fi
  if ! kill -0 "$EMULATOR_PID" 2> /dev/null; then break; fi
  sleep 5
done
if [ -z "$BOOTED" ]; then
  echo "Emulator did not boot. Last log lines:" >&2
  tail -n 50 "$LOG_DIR/emulator.log" >&2
  exit 1
fi
echo "Booted: $("$ADB" shell getprop ro.build.version.release | tr -d '\r') (API $("$ADB" shell getprop ro.build.version.sdk | tr -d '\r'))"
sleep 20  # let the launcher and Play services settle after boot

# ── Device state: light theme, no animations, screen on, clean demo-mode status bar ──────
sh_adb() { "$ADB" shell "$@" > /dev/null; }
sh_adb settings put global window_animation_scale 0
sh_adb settings put global transition_animation_scale 0
sh_adb settings put global animator_duration_scale 0
sh_adb settings put secure show_ime_with_hard_keyboard 0
sh_adb settings put secure immersive_mode_confirmations confirmed
sh_adb settings put system screen_off_timeout 1800000
sh_adb cmd uimode night no
sh_adb svc power stayon true
sh_adb input keyevent KEYCODE_WAKEUP
sh_adb wm dismiss-keyguard

demo() { sh_adb am broadcast -a com.android.systemui.demo -e command "$@"; }
sh_adb settings put global sysui_demo_allowed 1
demo enter
demo clock -e hhmm 0941
demo battery -e level 100 -e plugged false -e powersave false
demo network -e wifi show -e level 4 -e fully true
demo network -e mobile hide
demo network -e airplane hide
demo notifications -e visible false
demo status -e volume hide -e bluetooth hide -e location hide -e alarm hide -e sync hide -e mute hide

# ── App ──────────────────────────────────────────────────────────────────────────────────
log "Install $APK"
"$ADB" install -r "$APK"
endlog

ui_dump() {
  # The previous step's dump is removed first: `uiautomator dump` can fail with exit status 0 (no idle state on the
  # lock screen, where the Live Update's timer ticks), and the old file would give this step another screen's boxes.
  "$ADB" shell rm -f /sdcard/attnd_ui.xml > /dev/null 2>&1 || true
  "$ADB" shell uiautomator dump /sdcard/attnd_ui.xml > /dev/null 2>&1 && "$ADB" shell cat /sdcard/attnd_ui.xml 2> /dev/null || true
}

# Whether the app's Live Update (an ongoing notification, id LIVE_NOTIFICATION_ID) is posted.
live_posted() {
  "$ADB" shell dumpsys notification --noredact 2> /dev/null | grep -qF "|$PACKAGE|$LIVE_NOTIFICATION_ID|"
}

# The lock screen shows notifications (private ones in full) but not silent ones, whatever the image's
# defaults; the emulator has no PIN, so waking it shows the lock screen without a challenge.
lock_screen_settings() {
  sh_adb locksettings set-disabled false || true  # a swipe lock screen, in case the image starts without one
  sh_adb settings put secure lock_screen_show_notifications 1
  sh_adb settings put secure lock_screen_allow_private_notifications 1
  sh_adb settings put secure lock_screen_show_silent_notifications 0
}

# The device clock at LIVE_CLOCK today in LIVE_ZONE (auto time off), for the lock screen's big clock.
# `cmd alarm` needs no root; `adb root` + `date` is the fallback. restore_clock undoes it.
CLOCK_SET=""
set_clock() {
  local target now
  target=$(TZ="$LIVE_ZONE" date -d "today $LIVE_CLOCK" +%s)
  SAVED_ZONE=$("$ADB" shell getprop persist.sys.timezone | tr -d '\r')
  SAVED_AUTO_TIME=$("$ADB" shell settings get global auto_time | tr -d '\r')
  SAVED_AUTO_ZONE=$("$ADB" shell settings get global auto_time_zone | tr -d '\r')
  CLOCK_SET=1
  sh_adb settings put global auto_time 0
  sh_adb settings put global auto_time_zone 0
  sh_adb cmd alarm set-timezone "$LIVE_ZONE" \
    || { "$ADB" root > /dev/null 2>&1; "$ADB" wait-for-device; sh_adb setprop persist.sys.timezone "$LIVE_ZONE"; } || true
  sh_adb cmd alarm set-time "${target}000" \
    || { "$ADB" root > /dev/null 2>&1; "$ADB" wait-for-device; sh_adb date "@$target"; } || true
  now=$("$ADB" shell date +%H:%M | tr -d '\r')
  if [ "$now" != "$LIVE_CLOCK" ]; then
    echo "::warning::live: could not set the device clock to $LIVE_CLOCK $LIVE_ZONE (it shows $now); the lock screen shows the real time"
  fi
}

restore_clock() {
  [ -n "$CLOCK_SET" ] || return 0
  CLOCK_SET=""
  sh_adb cmd alarm set-time "$(date +%s%3N)" || sh_adb date "@$(date +%s)" || true
  [ -z "$SAVED_ZONE" ] || sh_adb cmd alarm set-timezone "$SAVED_ZONE" || sh_adb setprop persist.sys.timezone "$SAVED_ZONE" || true
  sh_adb settings put global auto_time "${SAVED_AUTO_TIME:-1}" || true
  sh_adb settings put global auto_time_zone "${SAVED_AUTO_ZONE:-1}" || true
}

unlock() {
  sh_adb input keyevent KEYCODE_WAKEUP
  sh_adb wm dismiss-keyguard
  sleep 2
}

capture() {
  local screen=$1
  unlock  # a lock screen left by a failed `live` attempt
  restore_clock  # and its clock
  sh_adb am force-stop "$PACKAGE"
  sh_adb pm clear "$PACKAGE"  # fresh start: no saved event, no dismissed banners (and no permissions)
  # The Live Update needs the notification permission (screenshot mode never asks for it).
  # The lock screen's clock: set before the app starts, so the Live Update is made for that time too.
  if [ "$screen" = live ]; then
    sh_adb pm grant "$PACKAGE" android.permission.POST_NOTIFICATIONS
    set_clock
  fi
  sh_adb am start -W -n "$PACKAGE/$ACTIVITY" --es attnd_screenshot "$screen"
  sleep "$SETTLE_SECONDS"
  demo clock -e hhmm 0941  # re-assert in case SystemUI restarted

  local focus
  focus=$("$ADB" shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' | head -n 2 || true)
  if ! grep -q "$PACKAGE" <<< "$focus"; then
    echo "  $screen: the app is not in front ($focus)" >&2
    return 1
  fi
  # A focused text field can still raise the keyboard: BACK hides it (and does nothing else while it's up).
  if "$ADB" shell dumpsys input_method | grep -q 'mInputShown=true'; then
    sh_adb input keyevent KEYCODE_BACK
    sleep 1
  fi
  local ui
  ui=$(ui_dump)
  if [ "$screen" != launch ] && grep -q 'Welcome to Attnd' <<< "$ui"; then
    echo "  $screen: still on the launch screen; joining the event failed (API key, server or DEMO event?)" >&2
    return 1
  fi
  if [ "$screen" = assistant ] && ! grep -q 'Ask Attnd' <<< "$ui"; then
    echo "  assistant: Ask Attnd is not on screen" >&2
    return 1
  fi
  if [ "$screen" = live ]; then
    local waited=0
    until live_posted; do
      if [ "$waited" -ge "$LIVE_WAIT_SECONDS" ]; then
        echo "  live: no Live Update posted after ${LIVE_WAIT_SECONDS}s (see logcat: live.start / live.start.failed)" >&2
        return 1
      fi
      sleep 2
      waited=$((waited + 2))
    done
    lock_screen_settings
    sh_adb input keyevent KEYCODE_SLEEP
    sleep 3
    sh_adb input keyevent KEYCODE_WAKEUP  # no PIN: the lock screen, not swiped away
    sleep 2
    demo clock -e hhmm 0941
    sleep 4  # the lock screen's notification list and the Live Update's progress drawing
    if ! "$ADB" shell dumpsys window 2> /dev/null | grep -qiE 'keyguardshowing=true|showinglockscreen=true'; then
      echo "::warning::live: the lock screen may not be showing (dumpsys window reports no keyguard)"
    fi
    "$ADB" exec-out screencap -p > "$OUT/$screen.png"
    unlock
    restore_clock
    echo "  $OUT/$screen.png ($(stat -c %s "$OUT/$screen.png") bytes, lock screen)"
    return 0
  fi
  "$ADB" exec-out screencap -p > "$OUT/$screen.png"
  echo "  $OUT/$screen.png ($(stat -c %s "$OUT/$screen.png") bytes)"
}

# ── "See it work" story (STORY_PLAN) ──────────────────────────────────────────────────────────
story_capture() {  # track step screen clock opens location lock seconds [dark]
  local track=$1 step=$2 screen=$3 clock=$4 opens=$5 location=$6 lock=$7 seconds=$8 dark=${9:-}
  local dest="$STORY_OUT/$track" file hhmm args
  mkdir -p "$dest"
  file="$dest/$step${dark:+.dark}.png"
  # Dark: the same step launched again in night mode (switching a running app recreates it: maps lose tiles,
  # fields take focus), screenshot only.
  if [ -n "$dark" ]; then sh_adb cmd uimode night yes; else sh_adb cmd uimode night no; fi
  hhmm=${clock/:/}
  unlock
  restore_clock
  sh_adb am force-stop "$PACKAGE"
  sh_adb pm clear "$PACKAGE"
  args=(--es attnd_screenshot "$screen")
  [ "$clock" != - ] && args+=(--es attnd_story_clock "$clock")
  [ "$opens" != - ] && args+=(--es attnd_story_opens "$opens")
  # `adb shell` joins its arguments into one command line for the device's shell: a place name with spaces
  # ("Taco Row") must be quoted for it, or the app gets "Taco" and shows the Places list instead of the place.
  [ "$location" != - ] && args+=(--es attnd_screenshot_location "'${location//\'/}'")
  if [ "$lock" = True ]; then
    sh_adb pm grant "$PACKAGE" android.permission.POST_NOTIFICATIONS
    [ "$clock" != - ] && LIVE_CLOCK=$clock set_clock
  fi
  # walk: the route from here; launch: the events nearby (no permission prompt over the screen).
  if [ "$screen" = walk ] || [ "$screen" = launch ]; then
    sh_adb pm grant "$PACKAGE" android.permission.ACCESS_FINE_LOCATION || true
    sh_adb pm grant "$PACKAGE" android.permission.ACCESS_COARSE_LOCATION || true
    "$ADB" emu geo fix ${STORY_WALK_FROM:--97.33160 32.74941} > /dev/null 2>&1 || echo "::warning::story: couldn't set the emulator's position"
  fi
  sh_adb am start -W -n "$PACKAGE/$ACTIVITY" "${args[@]}"
  sleep "$SETTLE_SECONDS"
  [ "$clock" != - ] && demo clock -e hhmm "$hhmm"
  if [ "$screen" = walk ]; then "$ADB" emu geo fix ${STORY_WALK_FROM:--97.33160 32.74941} > /dev/null 2>&1 || true; sleep 5; fi
  # A search field can bring the keyboard up (Schedule, Places): BACK only hides it.
  if "$ADB" shell dumpsys input_method | grep -q 'mInputShown=true'; then sh_adb input keyevent KEYCODE_BACK; sleep 1; fi
  if [ "$lock" = True ]; then
    local waited=0
    until live_posted; do
      if [ "$waited" -ge "$LIVE_WAIT_SECONDS" ]; then echo "::warning::story $track/$step: no Live Update posted"; restore_clock; sh_adb cmd uimode night no; return 1; fi
      sleep 2; waited=$((waited + 2))
    done
    lock_screen_settings
    sh_adb input keyevent KEYCODE_SLEEP; sleep 3
    sh_adb input keyevent KEYCODE_WAKEUP; sleep 2
    [ "$clock" != - ] && demo clock -e hhmm "$hhmm"
    sleep 4
  fi
  "$ADB" exec-out screencap -p > "$file"
  if [ -n "$dark" ]; then
    if [ "$lock" = True ]; then unlock; restore_clock; fi
    sh_adb cmd uimode night no
    echo "  $file ($(stat -c %s "$file") bytes, night mode)"
    return 0
  fi
  ui_dump > "$dest/$step.ui.xml"
  python3 "$(dirname "$0")/story_elements.py" "$dest/$step.ui.xml" "$file" > "$dest/$step.elements.json" || rm -f "$dest/$step.elements.json"
  rm -f "$dest/$step.ui.xml"
  # A few seconds of the screen as it is, for the clips (STORY_VIDEO=0: none, the platform graph's screens).
  if [ "${STORY_VIDEO:-1}" = 1 ]; then
    sh_adb rm -f /sdcard/attnd_story.mp4 || true
    "$ADB" shell screenrecord --time-limit "${seconds%.*}" /sdcard/attnd_story.mp4 > /dev/null 2>&1 || true
    "$ADB" pull /sdcard/attnd_story.mp4 "$dest/$step.mp4" > /dev/null 2>&1 || true
  fi
  if [ "$lock" = True ]; then unlock; restore_clock; fi
  echo "  $file ($(stat -c %s "$file") bytes, clock $clock)"
}

if [ -n "${STORY_PLAN:-}" ]; then
  STORY_OUT=${STORY_OUT:-build/story/android}
  rm -rf "$STORY_OUT" && mkdir -p "$STORY_OUT"
  python3 - "$STORY_PLAN" > "$LOG_DIR/story-plan.tsv" <<'PY'
import json, sys
for e in json.load(open(sys.argv[1])).get('android', []):
    print('\t'.join(str(e.get(k) if e.get(k) is not None else '-') for k in
                    ('track', 'step', 'screen', 'clock', 'opens', 'location', 'lock', 'seconds')))
PY
  captured=0
  while IFS=$'\t' read -r track step screen clock opens location lock seconds <&3; do
    if [ "$screen" = clip ]; then echo "  $track/$step: skipped (App Clips are iOS only)"; continue; fi
    if story_capture "$track" "$step" "$screen" "$clock" "$opens" "$location" "$lock" "$seconds" \
      || { sh_adb input keyevent KEYCODE_BACK; sleep 5; story_capture "$track" "$step" "$screen" "$clock" "$opens" "$location" "$lock" "$seconds"; }; then
      captured=$((captured + 1))
      # The same step in dark mode (<step>.dark.png; the page shows it under prefers-color-scheme: dark).
      if [ "${STORY_DARK:-1}" = 1 ]; then
        story_capture "$track" "$step" "$screen" "$clock" "$opens" "$location" "$lock" "$seconds" dark \
          || echo "::warning::story $track/$step: no dark capture"
      fi
    else
      echo "::warning::story $track/$step: not captured"
    fi
  done 3< "$LOG_DIR/story-plan.tsv"
  demo clock -e hhmm 0941
  "$ADB" logcat -d > "$LOG_DIR/logcat.txt" 2>/dev/null || true
  echo "Story captures: $captured"; find "$STORY_OUT" -type f | sort
  [ "$captured" -gt 0 ] || { echo "::error::No story captures"; exit 1; }
  exit 0
fi

echo "Screens: $SCREENS"
for screen in $SCREENS; do
  # One retry: a system dialog (e.g. "isn't responding") or a slow first map load on CI.
  capture "$screen" || { sh_adb input keyevent KEYCODE_BACK; sleep 5; capture "$screen"; }
done
"$ADB" logcat -d > "$LOG_DIR/logcat.txt" 2>/dev/null || true
# A blank map is almost always the Maps key's app restriction rejecting this debug build.
if grep -qiE 'Authorization failure|API key not found|Ensure that the "Maps SDK for Android"' "$LOG_DIR/logcat.txt"; then
  echo "::warning::Google Maps rejected the key in the screenshot build (blank map). The key must allow package $PACKAGE with this build's signing certificate (store-screenshots.yml signs with the upload key). Details:"
  grep -iE -A3 'Authorization failure|API key not found' "$LOG_DIR/logcat.txt" | head -n 20
fi
"$ADB" exec-out screencap -p > /dev/null  # keep adb happy before the emulator is killed
echo "Raw screenshots in $OUT"
