#!/usr/bin/env bash
# Boot a headless emulator for the customer journey's Android participant, run a command against it, shut it down
# (docs/ci-and-store.md → Customer journey). The same emulator setup as scripts/ci/screenshots.sh (KVM, the system
# libraries newer ubuntu-latest images lack, a Pixel profile), plain sdkmanager / avdmanager, no third-party action.
#
#   scripts/journey/emulator.sh prep       # optional, first: KVM and the system libraries in the background
#   scripts/journey/emulator.sh start      # optional: set up and boot it in the background (returns at once)
#   scripts/journey/emulator.sh python3 scripts/journey/run.py app/build/outputs/apk/debug/app-debug.apk
#
# `prep` runs while journey.yml restores the emulator from its cache; `start` lets the boot (sdkmanager, the AVD,
# the boot itself) run while Gradle builds (it waits for `prep` when that ran); the command form waits for that
# boot, or does it itself when nothing was started.
#
# Env (optional): SYSTEM_IMAGE (default system-images;android-37.0;google_apis;x86_64: Google Play services, no Play
# Store), DEVICE_PROFILES (first one avdmanager knows wins), JOURNEY_OUT (emulator.log goes there).
set -euo pipefail

SYSTEM_IMAGE=${SYSTEM_IMAGE:-"system-images;android-37.0;google_apis;x86_64"}
DEVICE_PROFILES=${DEVICE_PROFILES:-"pixel_9 pixel_8 pixel_7 pixel_9_pro_xl"}
OUT=${JOURNEY_OUT:-journey-android}
AVD_NAME=attnd_journey
: "${ANDROID_HOME:?ANDROID_HOME must point at the Android SDK}"
SDKMANAGER="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
AVDMANAGER="$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager"
EMULATOR="$ANDROID_HOME/emulator/emulator"
ADB="$ANDROID_HOME/platform-tools/adb"
PID_FILE="$OUT/emulator.pid"
FAILED_FILE="$OUT/emulator.failed"
PREP_DONE="$OUT/prep.done"
mkdir -p "$OUT"

prep_system() {
  if [ -n "${CI:-}" ] && [ -e /dev/kvm ]; then
    echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' \
      | sudo tee /etc/udev/rules.d/99-kvm4all.rules > /dev/null
    sudo udevadm control --reload-rules && sudo udevadm trigger --name-match=kvm && sudo udevadm settle || true
    sudo chmod 666 /dev/kvm || true
  fi
  if ! { [ -r /dev/kvm ] && [ -w /dev/kvm ]; }; then
    echo "::error::/dev/kvm is not usable: an x86_64 emulator does not boot without KVM (dry run: JOURNEY_DRY=1)" >&2
    return 1
  fi
  if [ -n "${CI:-}" ] && command -v apt-get > /dev/null; then
    # Only what the runner image lacks (usually nothing: then no apt at all, which took ~30 s for 11 installs).
    MISSING=()
    for pkg in libpulse0 libnss3 libgl1 libxkbfile1 libxcursor1 libxdamage1 libxcomposite1 libxi6 libxtst6 libxrandr2 \
               libasound2t64; do
      dpkg -s "$pkg" > /dev/null 2>&1 || MISSING+=("$pkg")
    done
    if [ ${#MISSING[@]} -gt 0 ]; then
      echo "apt: ${MISSING[*]}"
      sudo apt-get update -qq > /dev/null || true
      for pkg in "${MISSING[@]}"; do
        sudo NEEDRESTART_SUSPEND=1 DEBIAN_FRONTEND=noninteractive apt-get install -y -qq --no-install-recommends "$pkg" \
          > /dev/null || echo "::warning::could not install $pkg" >&2
      done
    fi
  fi
  echo "$(date +%T) system libraries ready"
}

boot() {
  if [ -f "$OUT/emulator-prep.log" ]; then  # `prep` ran: wait for it
    for _ in $(seq 1 180); do [ -f "$PREP_DONE" ] && break; sleep 2; done
    cat "$OUT/emulator-prep.log"
  else
    prep_system
  fi
  if ! { [ -r /dev/kvm ] && [ -w /dev/kvm ]; }; then
    echo "::error::/dev/kvm is not usable: an x86_64 emulator does not boot without KVM (dry run: JOURNEY_DRY=1)" >&2
    return 1
  fi

  yes 2> /dev/null | "$SDKMANAGER" --licenses > /dev/null || true
  # Only what's missing is fetched: journey.yml restores the system image and the emulator from the Actions cache.
  "$SDKMANAGER" --install emulator platform-tools "$SYSTEM_IMAGE" > /dev/null
  echo "$(date +%T) SDK packages ready"
  "$EMULATOR" -version | head -n 1

  AVAILABLE=$("$AVDMANAGER" list device -c)
  PROFILE=""
  for candidate in $DEVICE_PROFILES; do
    if grep -qx "$candidate" <<< "$AVAILABLE"; then PROFILE=$candidate; break; fi
  done
  [ -n "$PROFILE" ] || { echo "None of [$DEVICE_PROFILES] in: $AVAILABLE" >&2; return 1; }
  export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"
  mkdir -p "$ANDROID_AVD_HOME"
  echo no | "$AVDMANAGER" create avd --force -n "$AVD_NAME" -k "$SYSTEM_IMAGE" -d "$PROFILE" \
    -p "$ANDROID_AVD_HOME/$AVD_NAME.avd" > /dev/null
  AVD_DIR="$ANDROID_AVD_HOME/$AVD_NAME.avd"
  set_avd() { sed -i "/^$1[[:space:]]*=/d" "$AVD_DIR/config.ini"; echo "$1=$2" >> "$AVD_DIR/config.ini"; }
  set_avd hw.ramSize 4096
  set_avd disk.dataPartition.size 6G
  set_avd hw.keyboard no   # a hardware keyboard takes the app out of touch mode and focuses search fields
  set_avd hw.camera.back none
  set_avd hw.camera.front none

  "$ADB" start-server > /dev/null
  setsid nohup "$EMULATOR" -avd "$AVD_NAME" -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect \
    -camera-back none -camera-front none > "$OUT/emulator.log" 2>&1 < /dev/null &
  echo $! > "$PID_FILE"
  echo "$(date +%T) emulator started; device profile $PROFILE"
}

if [ "${1:-}" = prep ]; then
  rm -f "$PREP_DONE"
  ( prep_system || true; touch "$PREP_DONE" ) > "$OUT/emulator-prep.log" 2>&1 < /dev/null &
  echo "KVM and system libraries in the background (log: $OUT/emulator-prep.log)"
  exit 0
fi
if [ "${1:-}" = start ]; then
  rm -f "$PID_FILE" "$FAILED_FILE"
  ( boot || touch "$FAILED_FILE" ) > "$OUT/emulator-start.log" 2>&1 < /dev/null &
  echo "Booting the emulator in the background (log: $OUT/emulator-start.log)"
  exit 0
fi
[ $# -gt 0 ] || { echo "usage: $0 start | $0 <command…>" >&2; exit 2; }

if [ -f "$OUT/emulator-start.log" ]; then  # `start` ran: wait for its setup to launch the emulator
  for _ in $(seq 1 180); do [ -f "$PID_FILE" ] || [ -f "$FAILED_FILE" ] && break; sleep 2; done
  cat "$OUT/emulator-start.log"
  [ -f "$PID_FILE" ] || { echo "::error::The emulator's setup failed" >&2; exit 1; }
else
  boot
fi
EMULATOR_PID=$(cat "$PID_FILE")
cleanup() { "$ADB" emu kill > /dev/null 2>&1 || true; sleep 2; kill "$EMULATOR_PID" 2> /dev/null || true; }
trap cleanup EXIT

echo "Waiting for the emulator to boot…"
timeout 180 "$ADB" wait-for-device
BOOTED=""
for _ in $(seq 1 120); do
  if [ "$("$ADB" shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = "1" ]; then BOOTED=1; break; fi
  kill -0 "$EMULATOR_PID" 2> /dev/null || break
  sleep 5
done
if [ -z "$BOOTED" ]; then
  echo "::error::The emulator did not boot" >&2
  tail -n 50 "$OUT/emulator.log" >&2
  exit 1
fi
echo "Booted: Android $("$ADB" shell getprop ro.build.version.release | tr -d '\r')"
sleep 5  # the launcher settles; the participant closes any dialog left (Participant.settle)
"$@"
