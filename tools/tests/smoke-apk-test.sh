#!/usr/bin/env sh

set -eu

script_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
repo_root=$(CDPATH= cd -- "$script_dir/../.." && pwd)
temp_dir=$(mktemp -d)
trap 'rm -rf "$temp_dir"' EXIT

cat > "$temp_dir/aapt2" <<'FAKE_AAPT2'
#!/usr/bin/env sh
printf 'com.streamvault.app\n'
FAKE_AAPT2

# FAKE_SCENARIO picks what goes wrong. A tap switches from the welcome to the setup screen.
cat > "$temp_dir/adb" <<'FAKE_ADB'
#!/usr/bin/env sh
set -eu
[ "$1 $2" = "-s emulator-5554" ] || { printf 'wrong device: %s\n' "$*" >&2; exit 1; }
shift 2
state=${FAKE_STATE:?}
node() { printf '<node text="%s" package="com.streamvault.app" bounds="[100,200][300,260]" />' "$1"; }
printf '%s\n' "$*" >> "$state/calls"
case "$*" in
  get-state) printf 'device\n' ;;
  "shell pm path "*) [ "$FAKE_SCENARIO" != installed ] || printf 'package:/data/app/base.apk\n' ;;
  install*) printf 'Success\n' ;;
  "shell am start"*) printf 'Status: ok\n' ;;
  "shell pidof "*)
    count=$(($(cat "$state/pidof" 2>/dev/null || printf 0) + 1))
    printf '%s\n' "$count" > "$state/pidof"
    [ "$FAKE_SCENARIO" = dies ] && [ "$count" -gt 1 ] || printf '4242\n'
    ;;
  "logcat -d"*)
    case "$FAKE_SCENARIO" in
      fatal) printf '12-24 10:00:00.000  4242  4242 E AndroidRuntime: Process: com.streamvault.app, PID: 4242\n' ;;
      missing-class) printf '12-24 10:00:00.000  4242  4250 E Sync: java.lang.ClassNotFoundException: a.b\n' ;;
    esac
    # Other processes and the app's own warnings never fail the run.
    printf '12-24 10:00:00.000   999   999 E AndroidRuntime: Process: com.example.other, PID: 999\n'
    printf '12-24 10:00:00.000   999   999 E Other: java.lang.NoSuchMethodError: x\n'
    printf '12-24 10:00:00.000  4242  4242 W Probe: java.lang.NoSuchFieldException: y\n'
    ;;
  "shell input tap "*) : > "$state/tapped" ;;
  "shell cat "*)
    if [ "$FAKE_SCENARIO" = no-screen ]; then
      node 'Opening'
    elif [ -f "$state/tapped" ]; then
      node 'Add provider'
    else
      node 'Setup Provider'
      node 'Set up later'
    fi
    ;;
esac
FAKE_ADB
chmod +x "$temp_dir/adb" "$temp_dir/aapt2"
: > "$temp_dir/app.apk"

run_scenario() {
  scenario=$1
  expected_status=$2
  expected_output=$3
  state="$temp_dir/$scenario"
  mkdir -p "$state"
  set +e
  output=$(
    PATH="$temp_dir:$PATH" \
    FAKE_STATE="$state" \
    FAKE_SCENARIO="$scenario" \
    SMOKE_AAPT2="$temp_dir/aapt2" \
    SMOKE_ARTIFACT_DIR="$state/artifacts" \
    SMOKE_SCREEN_ATTEMPTS=3 \
    SMOKE_SETTLE_CHECKS=2 \
    SMOKE_POLL_SECONDS=0 \
    sh "$repo_root/tools/smoke-apk.sh" emulator-5554 "$temp_dir/app.apk" 2>&1
  )
  status=$?
  set -e
  if [ "$status" -ne "$expected_status" ] || ! printf '%s\n' "$output" | grep -qF "$expected_output"; then
    printf 'scenario %s: status %s, expected %s with "%s"\n%s\n' \
      "$scenario" "$status" "$expected_status" "$expected_output" "$output" >&2
    exit 1
  fi
}

run_scenario healthy 0 'APK smoke passed'
grep -qF 'shell input tap 200 230' "$temp_dir/healthy/calls"
run_scenario fatal 1 'fatal exception'
run_scenario dies 1 'died or restarted'
run_scenario missing-class 1 'removed or renamed by R8'
run_scenario no-screen 1 'welcome screen never appeared'
run_scenario installed 2 'already installed'
if grep -q '^uninstall\|^install' "$temp_dir/installed/calls"; then
  printf 'an installed app must be left alone\n' >&2
  exit 1
fi

# Both publishing workflows wait for the smoke run.
grep -qF 'needs: [test, build-beta, apk-smoke]' "$repo_root/.github/workflows/beta.yml"
grep -qF 'needs: [build, platform-smoke, apk-smoke]' "$repo_root/.github/workflows/release.yml"
grep -qF 'tools/smoke-apk.sh' "$repo_root/.github/workflows/apk-smoke.yml"

printf 'apk smoke test passed\n'
