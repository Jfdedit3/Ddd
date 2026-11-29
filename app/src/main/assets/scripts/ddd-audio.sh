#!/bin/bash
set -u
export PIPEWIRE_RUNTIME_DIR="$XDG_RUNTIME_DIR"
export PULSE_RUNTIME_PATH="$XDG_RUNTIME_DIR/pulse"
export PULSE_SERVER="unix:$PULSE_RUNTIME_PATH/native"
export PULSE_SINK=ddd_android
mkdir -p "$PULSE_RUNTIME_PATH" "$HOME/.config/wireplumber/wireplumber.conf.d"
# Match DroidDeck's private-session access policy; Android disallows /proc/pid/root.
for conf in pipewire client client-rt pipewire-pulse; do
    mkdir -p "$HOME/.config/pipewire/$conf.conf.d"
    cat > "$HOME/.config/pipewire/$conf.conf.d/90-ddd-no-realtime.conf" <<'EOF'
context.properties = { module.rt = false }
EOF
done
cat > "$HOME/.config/pipewire/pipewire.conf.d/91-ddd-access.conf" <<'EOF'
context.properties = { module.access = false }
context.modules = [
    { name = libpipewire-module-access
      args = { access.socket = { pipewire-0 = "unrestricted" pipewire-0-manager = "unrestricted" } }
    }
]
EOF
cat > "$HOME/.config/wireplumber/wireplumber.conf.d/91-ddd-access.conf" <<'EOF'
access.rules = [
    { matches = [ { pipewire.access = "unrestricted" } ]
      actions = { update-props = { default_permissions = "all" } }
    }
]
EOF
# Create the sink inside the PipeWire server, avoiding the failing client-side
# module-null-sink creation. This configuration is confined to the guest.
cat > "$HOME/.config/pipewire/pipewire.conf.d/92-ddd-android-sink.conf" <<'EOF'
context.objects = [
    { factory = adapter
      args = {
        factory.name = support.null-audio-sink
        node.name = ddd_android
        node.description = "Android"
        media.class = "Audio/Sink"
        audio.rate = 48000
        audio.position = [ FL FR ]
        monitor.channel-volumes = true
        adapter.auto-port-config = {
            mode = dsp
            monitor = true
            position = preserve
        }
      }
    }
]
EOF
pids=()
cleanup(){
    for pid in "${pids[@]}"; do kill "$pid" 2>/dev/null || true; done
    for pid in "${pids[@]}"; do wait "$pid" 2>/dev/null || true; done
}
trap cleanup EXIT
trap 'exit 0' TERM INT
for bin in pipewire wireplumber pipewire-pulse pactl parec; do
    if ! command -v "$bin" >/dev/null; then echo "Audio dependency missing: $bin"; exit 1; fi
done
pipewire & pids+=("$!")
for i in $(seq 1 40); do
    [ -S "$XDG_RUNTIME_DIR/pipewire-0" ] && break
    kill -0 "${pids[0]}" 2>/dev/null || exit 1
    sleep .25
done
[ -S "$XDG_RUNTIME_DIR/pipewire-0" ] || { echo "PipeWire socket FAIL"; exit 1; }
echo "PipeWire socket PASS"
wireplumber & pids+=("$!")
pipewire-pulse & pids+=("$!")
ready=0
for i in $(seq 1 15); do
    if timeout -k 1 2 pactl info; then ready=1; break; fi
    sleep 1
done
[ "$ready" = 1 ] || { echo "Pulse protocol FAIL"; exit 1; }
echo "Pulse protocol PASS"
sink_ready=0
for i in $(seq 1 20); do
    if timeout -k 1 3 pactl list short sinks | awk '$2=="ddd_android"{found=1} END{exit !found}'; then
        sink_ready=1
        break
    fi
    sleep 1
done
if [ "$sink_ready" != 1 ]; then
    echo "Server-side Android sink FAIL"
    timeout -k 1 5 pw-cli ls Node || true
    timeout -k 1 5 wpctl status || true
    exit 1
fi
echo "Server-side Android sink PASS"
monitor_ready=0
for i in $(seq 1 20); do
    if timeout -k 1 3 pactl list short sources | awk '$2=="ddd_android.monitor"{found=1} END{exit !found}'; then
        monitor_ready=1
        break
    fi
    sleep 1
done
[ "$monitor_ready" = 1 ] || { echo "Android monitor source FAIL"; exit 1; }
echo "Android monitor source PASS"
# The sink is usable before WirePlumber has finished creating default metadata.
# Explicitly routed Pulse clients and the monitor must not fail because of it.
select_default() {
    for i in $(seq 1 15); do
        if timeout -k 1 3 pactl set-default-sink ddd_android; then
            echo "Pulse default sink PASS"
            return 0
        fi
        if command -v wpctl >/dev/null; then
            node=$(timeout -k 1 3 pactl list short sinks | awk '$2=="ddd_android"{print $1; exit}')
            if [[ "$node" =~ ^[0-9]+$ ]] && timeout -k 1 3 wpctl set-default "$node"; then
                echo "WirePlumber default sink selected"
                return 0
            fi
        fi
        sleep 1
    done
    echo "Default metadata not ready; explicit PULSE_SINK=ddd_android remains active"
    return 0
}
select_default & pids+=("$!")
timeout -k 1 5 pactl list short sinks || true
timeout -k 1 5 pactl list short sources || true
echo "Android virtual sink configured"
python3 /usr/local/bin/ddd-audio-stream "$DDD_SESSION_DIR/audio.endpoint" & pids+=("$!")
wait -n "${pids[0]}" "${pids[1]}" "${pids[2]}" "${pids[${#pids[@]}-1]}"
rc=$?
echo "Audio component exited: $rc"
exit "$rc"
