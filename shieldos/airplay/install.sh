#!/usr/bin/env bash
# Build the shieldOS AirPlay receiver and install it on the Shield as a background service.
#
# Usage: shieldos/airplay/install.sh              build, install, grant the overlay, start
#        NAME="Living room" shieldos/airplay/install.sh   the name iPhones and Macs show (default: the TV's name)
#        SKIP_BUILD=1 shieldos/airplay/install.sh  install the APK already built
#        REPLACE_OTHER_RECEIVER=1 ...              disable (never uninstall) another AirPlay receiver first
#
# Needs adb, JDK 17 and the Android SDK with NDK 27.0.12077973 and CMake 3.22.1 (JAVA_HOME, ANDROID_HOME).
# TV_HOST comes from the environment or local/shield.env. Undo: `adb uninstall io.github.bencorb.shieldos.airplay`,
# and `adb shell pm enable <pkg>` for a receiver this script disabled.
set -euo pipefail
cd "$(dirname "$0")"
ROOT=$(cd ../.. && pwd)

if [ -z "${TV_HOST:-}" ] && [ -f "$ROOT/local/shield.env" ]; then
  # shellcheck disable=SC1091
  . "$ROOT/local/shield.env"
fi
: "${TV_HOST:?set TV_HOST to the Shield IP address, e.g. TV_HOST=192.168.1.50 $0}"
case "$TV_HOST" in *:*) SERIAL=$TV_HOST ;; *) SERIAL=$TV_HOST:5555 ;; esac

PKG=io.github.bencorb.shieldos.airplay
APK=app/build/outputs/apk/release/app-release.apk
# Receivers that would fight over port 7000 and the AirPlay name.
OTHER_RECEIVERS="io.github.jqssun.airplay"

adb connect "$SERIAL" >/dev/null
tv() { adb -s "$SERIAL" shell "$@"; }

SDK=$(tv getprop ro.build.version.sdk | tr -dc '0-9')
if [ "${SDK:-0}" -lt 26 ]; then
  echo "ERROR: the TV runs SDK $SDK; the receiver needs Android 8 (SDK 26) or later. Nothing was installed." >&2
  exit 1
fi

for other in $OTHER_RECEIVERS; do
  if tv pm list packages -e "$other" | grep -qx "package:$other"; then
    if [ "${REPLACE_OTHER_RECEIVER:-0}" = 1 ]; then
      echo "disabling $other (undo: adb shell pm enable $other)"
      tv pm disable-user --user 0 "$other"
    else
      echo "ERROR: $other is installed and enabled. Two receivers on one TV fight over port 7000 and the" >&2
      echo "AirPlay name. Re-run with REPLACE_OTHER_RECEIVER=1 to disable it (it stays installed). Nothing changed." >&2
      exit 1
    fi
  fi
done

if [ "${SKIP_BUILD:-0}" != 1 ]; then
  ./fetch-deps.sh
  [ -f local.properties ] || [ -z "${ANDROID_HOME:-}" ] || echo "sdk.dir=$ANDROID_HOME" > local.properties
  ./gradlew --no-daemon assembleRelease
fi
[ -f "$APK" ] || { echo "ERROR: no $APK; build it first (drop SKIP_BUILD)." >&2; exit 1; }

adb -s "$SERIAL" install -r "$APK"
# The overlay is how the mirrored screen appears without an app opening. Also lets the service
# start from the background on newer Android.
tv appops set "$PKG" SYSTEM_ALERT_WINDOW allow
# Keep it out of battery optimisation, so the TV never parks the receiver.
tv cmd deviceidle whitelist "+$PKG" >/dev/null 2>&1 || true

START=(am broadcast -f 0x20 -n "$PKG/.ControlReceiver" -a "$PKG.START")
[ -n "${NAME:-}" ] && START+=(--es name "'$NAME'")
tv "${START[@]}" >/dev/null

sleep 2
if tv dumpsys activity services "$PKG" | grep -q ReceiverService; then
  echo "AirPlay receiver running. On an iPhone: Control Centre > Screen Mirroring."
else
  echo "ERROR: the receiver did not start; see: adb -s $SERIAL logcat -s ShieldAirPlay" >&2
  exit 1
fi
