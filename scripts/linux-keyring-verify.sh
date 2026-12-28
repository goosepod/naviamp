#!/usr/bin/env bash
# Starts the real Linux app without a session bus, brings the bus and a keyring back, and checks that
# Retry recovers with the same credential key. Everything runs in a disposable profile, keyring, bus
# and X display; the user's own session is never contacted.
#
# usage: scripts/linux-keyring-verify.sh [app launcher]   (default: the app staged by linux-verify)
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP_PATH="${1:-$ROOT_DIR/build/local-test/Naviamp/bin/Naviamp}"
OUTPUT_DIR="${NAVIAMP_KEYRING_OUTPUT:-$ROOT_DIR/build/linux-keyring-test}"
STEP_SECONDS="${NAVIAMP_KEYRING_STEP_SECONDS:-60}"

[[ "$(uname -s)" == "Linux" ]] || { echo "linux-keyring-verify must run on Linux." >&2; exit 1; }
for tool in dbus-daemon gdbus gnome-keyring-daemon python3 secret-tool xdotool xvfb-run; do
    command -v "$tool" >/dev/null || { echo "Required keyring verification tool is missing: $tool" >&2; exit 1; }
done
[[ -x "$APP_PATH" ]] || { echo "App launcher is missing or not executable: $APP_PATH" >&2; exit 1; }
if [[ -z "${NAVIAMP_KEYRING_PRIVATE_DISPLAY:-}" ]]; then
    NAVIAMP_KEYRING_PRIVATE_DISPLAY=1 exec xvfb-run -a -s '-screen 0 1280x800x24' "$0" "$@"
fi

mkdir -p "$OUTPUT_DIR"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/naviamp-keyring.XXXXXX")"
BUS="$WORK/bus"
export HOME="$WORK/home" XDG_RUNTIME_DIR="$WORK/run"
export XDG_CONFIG_HOME="$HOME/.config" XDG_DATA_HOME="$HOME/.local/share"
export XDG_STATE_HOME="$HOME/.local/state" XDG_CACHE_HOME="$HOME/.cache"
export DBUS_SESSION_BUS_ADDRESS="unix:path=$BUS"
# Java takes user.home from the account database, not from HOME.
export JAVA_TOOL_OPTIONS="-Duser.home=$HOME"
printf '%s\n' 'pcm.!default { type null }' > "$WORK/asound.conf"
export LC_ALL=C.UTF-8 ALSA_CONFIG_PATH="$WORK/asound.conf"
unset WAYLAND_DISPLAY GNOME_KEYRING_CONTROL
mkdir -p "$HOME"
mkdir -m 700 "$XDG_RUNTIME_DIR"
KEY=(application app.naviamp purpose credential-key)
app_pid= bus_pid= keyring_pid=

stop() { if [[ -n "$1" ]]; then kill "$1" 2>/dev/null || true; wait "$1" 2>/dev/null || true; fi; }
stop_services() { stop "$keyring_pid"; stop "$bus_pid"; keyring_pid= bus_pid=; rm -f "$BUS"; }
cleanup() { stop "$app_pid"; stop_services; rm -rf "$WORK"; }
trap cleanup EXIT
fail() { echo "FAILED: $1" >&2; echo "Evidence: $OUTPUT_DIR" >&2; exit 1; }

wait_for() {
    local description="$1" deadline=$((SECONDS + STEP_SECONDS)); shift
    until "$@"; do
        [[ -z "$app_pid" ]] || kill -0 "$app_pid" 2>/dev/null || fail "the app exited while waiting for $description"
        (( SECONDS < deadline )) || fail "timed out waiting for $description"
        sleep 0.25
    done
}
start_services() {
    dbus-daemon --session --address="unix:path=$BUS" --nofork --nopidfile > "$OUTPUT_DIR/bus.log" 2>&1 &
    bus_pid=$!
    wait_for "the private bus" test -S "$BUS"
    # printf supplies the password of the disposable keyring.
    printf naviamp-test-only | gnome-keyring-daemon --foreground --unlock --components=secrets \
        > "$OUTPUT_DIR/keyring.log" 2>&1 &
    keyring_pid=$!
    gdbus wait --session --timeout 20 org.freedesktop.secrets
}
start_app() {
    "$APP_PATH" > "$OUTPUT_DIR/$1.log" 2>&1 &
    app_pid=$!
}
stop_app() { stop "$app_pid"; app_pid=; }
log_count() { { grep -rhF "$1" "$HOME" --include='*.log' 2>/dev/null || true; } | wc -l; }
logged_more_than() { (( $(log_count "$1") > $2 )); }
window() { xdotool search --onlyvisible --name '^Naviamp$' 2>/dev/null | head -n 1; }
has_window() { [[ -n "$(window)" ]]; }
capture() { if command -v import >/dev/null; then import -window root "$OUTPUT_DIR/$1.png" || true; fi; }
# Clicks the Retry button, whose place follows from the default window size and the English text. A
# private display has no window manager, so the window cannot take keyboard focus.
retry() {
    local id; id="$(window)"
    eval "$(xdotool getwindowgeometry --shell "$id" | grep -E '^(WIDTH|HEIGHT)=')"
    xdotool mousemove --window "$id" 137 $((HEIGHT / 2 + 78)); sleep 0.5; xdotool click 1
}
stored_key() { timeout 10 secret-tool lookup "${KEY[@]}" < /dev/null; }
has_key() { stored_key > /dev/null 2>&1; }
identity() {
    python3 -c 'import json,sys; print(json.load(open(sys.argv[1])).get("naviamp.connect.identity.private.v1") or "")' \
        "$XDG_CONFIG_HOME"/*aviamp*/settings.json 2>/dev/null || true
}
has_identity() { [[ -n "$(identity)" ]]; }
no_uncaught() {
    if grep -E 'Exception in thread|IllegalStateException|StorageCredentialServiceException' "$OUTPUT_DIR/$1.log"; then
        fail "the app reported an uncaught error ($1)"
    fi
}

echo '1. Fresh profile, no session bus: a status is shown and the app stays open.'
start_app fresh-missing-bus
wait_for "the unavailable status" logged_more_than credentials.startup.unavailable 0
wait_for "the window" has_window
sleep 3
kill -0 "$app_pid" || fail "the app exited"
capture 1-unavailable
no_uncaught fresh-missing-bus

echo '2. The service returns: Retry opens the app and creates the key.'
start_services
retry
wait_for "the credential key" has_key
wait_for "the app's protected identity" has_identity
sleep 3
capture 2-recovered
no_uncaught fresh-missing-bus
key_before="$(stored_key)" identity_before="$(identity)"
stop_app

echo '3. Existing profile, no session bus: nothing stored changes, and Retry recovers the same key.'
stop_services
before="$(log_count credentials.startup.unavailable)"
start_app existing-missing-bus
wait_for "the unavailable status" logged_more_than credentials.startup.unavailable "$before"
wait_for "the window" has_window
sleep 2
capture 3-existing-unavailable
[[ "$(identity)" == "$identity_before" ]] || fail "stored credentials changed while the bus was missing"
start_services
retry
sleep 8
capture 4-existing-recovered
kill -0 "$app_pid" || fail "the app exited after Retry"
[[ "$(stored_key)" == "$key_before" ]] || fail "the credential key was replaced"
[[ "$(identity)" == "$identity_before" ]] || fail "stored credentials were replaced"
no_uncaught existing-missing-bus
stop_app

echo '4. Locked keyring with no answered prompt: the locked status is shown and the key is kept.'
gdbus call --session --dest org.freedesktop.secrets --object-path /org/freedesktop/secrets \
    --method org.freedesktop.Secret.Service.Lock "['/org/freedesktop/secrets/collection/login']" > /dev/null
# The prompter must not open on the private display, so the unlock request counts as dismissed.
gdbus call --session --dest org.freedesktop.DBus --object-path /org/freedesktop/DBus \
    --method org.freedesktop.DBus.UpdateActivationEnvironment "{'DISPLAY': ''}" > /dev/null
start_app existing-locked
wait_for "the locked status" logged_more_than credentials.startup.locked 0
sleep 2
capture 5-locked
no_uncaught existing-locked
[[ "$(identity)" == "$identity_before" ]] || fail "stored credentials changed while the keyring was locked"
stop_app
stop_services
start_services
[[ "$(stored_key)" == "$key_before" ]] || fail "the credential key was replaced while the keyring was locked"

echo "Linux keyring verification passed. Evidence: $OUTPUT_DIR"
