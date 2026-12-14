#!/usr/bin/env bash
# Open the emulator WITH A WINDOW, install the app and launch it, then leave it alone for you
# to click around in.
#
#   ./run.sh                 # build + install + launch, half-size window
#   AVD=deepseek35 ./run.sh   # pick the AVD (default: first with an installed image)
#   SCALE=0.75 ./run.sh      # bigger window
#   GPU=host ./run.sh        # NVIDIA instead of swiftshader
#   ./run.sh --no-build      # just relaunch
#   ./run.sh --kill          # stop the emulator
#
# Two things this does for you, both measured on this machine:
#   * the emulator restores its window position from emulator-user.ini and can come up fully
#     off-screen while still capturing fine in screenshots — check the window, not the PNG;
#   * under Wayland the compositor decides which window gets the keys: click the emulator once
#     before typing, otherwise the keystrokes go to the terminal.
set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
cd "$ROOT"

sdk=$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null | head -1)
for cand in "$sdk" "${ANDROID_HOME:-}" "$HOME/.android-sdk" "$HOME/Android/Sdk"; do
  if [ -n "$cand" ] && [ -x "$cand/platform-tools/adb" ]; then ANDROID_HOME=$cand; break; fi
done
: "${ANDROID_HOME:?no Android SDK found}"
export ANDROID_HOME
export PATH=$PATH:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator

GRADLE="${GRADLE_BIN:-}"
if [ -z "$GRADLE" ]; then
  if command -v gradle >/dev/null 2>&1; then GRADLE=$(command -v gradle)
  elif [ -x ./gradlew ]; then GRADLE=./gradlew
  else GRADLE=$(ls -1 "$HOME"/tools/gradle-*/bin/gradle 2>/dev/null | sort -V | tail -1 || true); fi
fi
: "${GRADLE:?gradle not found}"

APP_ID=${APP_ID:-$(sed -n 's/^[[:space:]]*namespace = "\(.*\)"/\1/p' app/build.gradle.kts | head -1)}
ACTIVITY=${ACTIVITY:-$APP_ID/.MainActivity}
# --- AVD: never boot one whose system image is missing ------------------------------------
# An AVD directory can exist (and `emulator -list-avds` can list it) while its config.ini
# points at a system-images/... tree that is not installed. The boot then dies with
#   FATAL | Cannot find AVD system path. Please define ANDROID_SDK_ROOT
# after everything else looked fine. Prefer an AVD whose image exists; $AVD still wins when
# it is usable.
AVD_HOME=${ANDROID_AVD_HOME:-$HOME/.android/avd}
avd_image() { # name -> image.sysdir.1 from the AVD's config.ini
  local ini="$AVD_HOME/$1.ini" cfg
  cfg=$(sed -n 's/^path=//p' "$ini" 2>/dev/null | tail -1)
  [ -n "$cfg" ] && [ -d "$cfg" ] || cfg="$AVD_HOME/$1.avd"
  sed -n 's/^image\.sysdir\.1=//p' "$cfg/config.ini" 2>/dev/null | tail -1 | sed 's:/*$::'
}
avd_ok() { local image; image=$(avd_image "$1"); [ -n "$image" ] && [ -d "$ANDROID_HOME/$image" ]; }
list_avds() {
  local ini
  for ini in "$AVD_HOME"/*.ini; do
    [ -f "$ini" ] && basename "$ini" .ini
  done
}
pick_avd() {
  local candidate
  if [ -n "${AVD:-}" ]; then
    avd_ok "$AVD" && { printf '%s\n' "$AVD"; return 0; }
    echo "warning: AVD '$AVD' points at a missing system image — picking a bootable one" >&2
  fi
  for candidate in pixel7_api34 test_api34 $(list_avds); do
    avd_ok "$candidate" && { printf '%s\n' "$candidate"; return 0; }
  done
  {
    echo "!! no bootable AVD: no AVD's system image is installed under $ANDROID_HOME"
    for candidate in $(list_avds); do
      echo "   $candidate -> $(avd_image "$candidate" || echo '?')"
    done
  } >&2
  return 1
}
AVD=$(pick_avd) || exit 1
SCALE=${SCALE:-0.5}
GPU=${GPU:-swiftshader_indirect}

if [ "${1:-}" = "--kill" ]; then
  adb emu kill || true
  exit 0
fi

if ! adb get-state >/dev/null 2>&1; then
  echo "==> booting $AVD (windowed, scale $SCALE, gpu $GPU)"
  nohup "$ANDROID_HOME/emulator/emulator" -avd "$AVD" -no-audio -no-boot-anim \
    -gpu "$GPU" -scale "$SCALE" >/tmp/emu-$AVD.log 2>&1 &
  adb wait-for-device
  for _ in $(seq 1 90); do
    [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
    sleep 2
  done
fi

if [ "${1:-}" != "--no-build" ]; then
  echo "==> building + installing"
  "$GRADLE" :app:installDebug -q --console=plain || {
    adb uninstall "$APP_ID" >/dev/null 2>&1 || true
    "$GRADLE" :app:installDebug -q --console=plain
  }
fi

echo "==> launching"
adb shell am start -n "$ACTIVITY" >/dev/null
echo
echo "Drive it from the terminal with ./ui.sh (tap/type/swipe by text or pixel)."
echo "Tip: ./ui.sh here  prints every text and content-description on screen with its centre."
