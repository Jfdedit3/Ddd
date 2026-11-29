#!/bin/bash
set -u
# Run guest audio services without systemd or realtime privileges.
export PIPEWIRE_RUNTIME_DIR="$XDG_RUNTIME_DIR"
export PULSE_RUNTIME_PATH="$XDG_RUNTIME_DIR/pulse"
mkdir -p "$PULSE_RUNTIME_PATH" "$HOME/.config/pipewire/pipewire.conf.d"
cat > "$HOME/.config/pipewire/pipewire.conf.d/90-ddd-no-realtime.conf" <<'EOF'
context.properties = { module.rt = false }
EOF
pids=()
cleanup(){ for pid in "${pids[@]}"; do kill "$pid" 2>/dev/null || true; done; }
trap cleanup EXIT
trap 'exit 0' TERM INT
if ! command -v pipewire >/dev/null; then echo "PipeWire unavailable"; exit 1; fi
pipewire &
pids+=("$!")
for i in $(seq 1 40); do
    [ -S "$XDG_RUNTIME_DIR/pipewire-0" ] && break
    kill -0 "${pids[0]}" 2>/dev/null || exit 1
    sleep .25
done
if [ ! -S "$XDG_RUNTIME_DIR/pipewire-0" ]; then echo "PipeWire socket FAIL"; exit 1; fi
echo "PipeWire socket PASS"
if command -v wireplumber >/dev/null; then wireplumber & pids+=("$!"); fi
if command -v pipewire-pulse >/dev/null; then pipewire-pulse & pids+=("$!"); fi
sleep 2
if command -v wpctl >/dev/null; then timeout 5 wpctl status || true; fi
if command -v pactl >/dev/null; then timeout 5 pactl info || true; timeout 5 pactl list short sinks || true; fi
echo "Guest audio service test only; physical Android audio output requires separate verification."
wait "${pids[0]}"
