#!/usr/bin/env sh
# Smoke test for a shrunk (R8) APK: install it, start it, open provider setup.
#
#   tools/smoke-apk.sh <serial> <apk>
#
# Fails if the app's process dies or restarts, logs a fatal exception or an error that points at
# code R8 removed or renamed, or never shows the welcome screen. Only the given device is touched.
# The device must use English, because screens are recognised by their button texts.
#
# An installed copy of the same package is never removed unless SMOKE_REPLACE=1 (its data is lost).
# After a pass the app is uninstalled again unless SMOKE_KEEP=1; after a failure it stays.

set -eu

if [ "$#" -ne 2 ]; then
  printf 'usage: %s <serial> <apk>\n' "$0" >&2
  exit 2
fi

serial=$1
apk=$2
artifact_dir="${SMOKE_ARTIFACT_DIR:-build/apk-smoke}"
screen_attempts="${SMOKE_SCREEN_ATTEMPTS:-60}"
settle_checks="${SMOKE_SETTLE_CHECKS:-10}"
interval="${SMOKE_POLL_SECONDS:-2}"
activity="com.streamvault.app.MainActivity"
setup_text="Setup Provider"
welcome_only_text="Set up later"
device_dump="/data/local/tmp/streamvault-smoke-ui.xml"
# Signs that R8 removed or renamed something that is looked up at run time.
shrink_errors='ClassNotFoundException|NoClassDefFoundError|NoSuchMethod(Error|Exception)|NoSuchField(Error|Exception)|SerializationException|InvalidClassException|NotSerializableException|AbstractMethodError|UnsatisfiedLinkError'

fail() {
  printf 'APK smoke failed: %s\n' "$1" >&2
  mkdir -p "$artifact_dir"
  adb -s "$serial" logcat -d -b main,system,crash -v threadtime > "$artifact_dir/logcat.txt" 2>&1 || true
  adb -s "$serial" exec-out screencap -p > "$artifact_dir/screen.png" 2>/dev/null || true
  printf 'Diagnostics are in %s\n' "$artifact_dir" >&2
  exit 1
}

[ -f "$apk" ] || { printf 'APK not found: %s\n' "$apk" >&2; exit 2; }

# Git Bash on Windows rewrites device paths such as /data/local/tmp unless told not to.
if command -v cygpath >/dev/null 2>&1; then
  apk=$(cygpath -m "$apk")
  export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*'
fi

find_aapt2() {
  if [ -n "${SMOKE_AAPT2:-}" ]; then
    printf '%s\n' "$SMOKE_AAPT2"
    return
  fi
  adb_path=$(command -v adb || true)
  for sdk in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "${adb_path%/platform-tools/*}" "${LOCALAPPDATA:-}/Android/Sdk"; do
    [ -d "$sdk/build-tools" ] || continue
    for version in $(ls "$sdk/build-tools" | sort -rV); do
      for candidate in "$sdk/build-tools/$version/aapt2" "$sdk/build-tools/$version/aapt2.exe"; do
        if [ -f "$candidate" ]; then
          printf '%s\n' "$candidate"
          return
        fi
      done
    done
  done
}

aapt2=$(find_aapt2)
[ -n "$aapt2" ] || { printf 'aapt2 not found: set ANDROID_HOME to the Android SDK.\n' >&2; exit 2; }
package=$("$aapt2" dump packagename "$apk" | tr -d '\r')
[ -n "$package" ] || { printf 'Could not read the package name of %s\n' "$apk" >&2; exit 2; }
package_pattern=$(printf '%s' "$package" | sed 's/\./\\./g')

[ "$(adb -s "$serial" get-state 2>/dev/null | tr -d '\r')" = "device" ] ||
  { printf 'Device %s is not connected.\n' "$serial" >&2; exit 2; }

if adb -s "$serial" shell pm path "$package" 2>/dev/null | grep -q '^package:'; then
  if [ "${SMOKE_REPLACE:-0}" != "1" ]; then
    printf '%s is already installed on %s. Set SMOKE_REPLACE=1 to uninstall it (its data is lost).\n' \
      "$package" "$serial" >&2
    exit 2
  fi
  adb -s "$serial" uninstall "$package" >/dev/null
fi

printf 'Installing %s on %s\n' "$package" "$serial"
install_output=$(adb -s "$serial" install -g "$apk" 2>&1) || true
case "$install_output" in
  *Success*) ;;
  *)
    printf '%s\n' "$install_output" >&2
    fail "the APK did not install (an ARM-only APK needs an ARM device or an x86_64 image with ARM translation)"
    ;;
esac

adb -s "$serial" logcat -c >/dev/null 2>&1 || true
adb -s "$serial" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
adb -s "$serial" shell wm dismiss-keyguard >/dev/null 2>&1 || true

start_output=$(adb -s "$serial" shell am start -W -n "$package/$activity" \
  -a android.intent.action.MAIN -c android.intent.category.LAUNCHER 2>&1) || true
case "$start_output" in
  *Error*)
    printf '%s\n' "$start_output" >&2
    fail "the app could not be started"
    ;;
esac

app_pid=$(adb -s "$serial" shell pidof "$package" 2>/dev/null | tr -d '\r' || true)

# Fails on a dead or restarted process, a fatal exception, or a shrinking error from the app.
check_health() {
  mkdir -p "$artifact_dir"
  log="$artifact_dir/logcat.txt"
  adb -s "$serial" logcat -d -b main,system,crash -v threadtime 2>/dev/null | tr -d '\r' > "$log" || true

  if grep -E "Process: $package_pattern(:[^ ,]+)?, PID|>>> $package_pattern(:[^ ]+)? <<<" "$log" >&2; then
    grep -A 30 'FATAL EXCEPTION' "$log" | head -n 60 >&2 || true
    fail "fatal exception in $package"
  fi

  current_pid=$(adb -s "$serial" shell pidof "$package" 2>/dev/null | tr -d '\r' || true)
  [ -n "$app_pid" ] && [ "$current_pid" = "$app_pid" ] ||
    fail "the app process died or restarted (was '$app_pid', now '$current_pid')"

  # threadtime columns: date time pid tid level tag. Only the app's own errors count.
  errors=$(awk -v pid="$app_pid" '$3 == pid && ($5 == "E" || $5 == "F")' "$log" | grep -E "$shrink_errors" || true)
  if [ -n "$errors" ]; then
    printf '%s\n' "$errors" | head -n 20 >&2
    fail "errors that point at code removed or renamed by R8"
  fi
}

# Reads the screen into $screen, one node per line. Empty while the dump is not possible.
read_screen() {
  adb -s "$serial" shell rm -f "$device_dump" >/dev/null 2>&1 || true
  adb -s "$serial" shell uiautomator dump "$device_dump" >/dev/null 2>&1 || true
  screen=$(adb -s "$serial" shell cat "$device_dump" 2>/dev/null | tr -d '\r' | tr '>' '\n' || true)
}

app_node() {
  printf '%s\n' "$screen" | grep -F "package=\"$package\"" | grep -F "text=\"$1\"" | head -n 1
}

attempt=1
while :; do
  check_health
  read_screen
  setup_node=$(app_node "$setup_text")
  [ -z "$setup_node" ] || break
  [ "$attempt" -lt "$screen_attempts" ] || fail "the welcome screen never appeared"
  attempt=$((attempt + 1))
  sleep "$interval"
done
printf 'Welcome screen is shown.\n'

# Open provider setup: one navigation into another feature module, with its view model.
center=$(printf '%s\n' "$setup_node" |
  sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p' |
  awk '{ printf "%d %d", ($1 + $3) / 2, ($2 + $4) / 2 }')
[ -n "$center" ] || fail "no position for the '$setup_text' button"
# shellcheck disable=SC2086 # two coordinates
adb -s "$serial" shell input tap $center

attempt=1
while :; do
  sleep "$interval"
  check_health
  read_screen
  if printf '%s\n' "$screen" | grep -qF "package=\"$package\"" && [ -z "$(app_node "$welcome_only_text")" ]; then
    break
  fi
  [ "$attempt" -lt "$screen_attempts" ] || fail "provider setup did not open"
  attempt=$((attempt + 1))
done
printf 'Provider setup is open.\n'

# Work started at launch runs on for a while: the app must still be healthy after it.
check=1
while [ "$check" -le "$settle_checks" ]; do
  sleep "$interval"
  check_health
  check=$((check + 1))
done

if [ "${SMOKE_KEEP:-0}" != "1" ]; then
  adb -s "$serial" uninstall "$package" >/dev/null 2>&1 || true
fi
printf 'APK smoke passed: %s\n' "$package"
