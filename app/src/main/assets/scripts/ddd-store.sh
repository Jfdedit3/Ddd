#!/bin/bash
set -euo pipefail
if python3 -c 'import tkinter' >/dev/null 2>&1; then
    exec python3 /usr/local/lib/ddd/store.py
fi
exec xterm -T "Ddd Store - installation" -geometry 90x24 -e bash -c '
    set -o pipefail
    mkdir -p /root/.local/state/ddd
    if { apt-get update && DEBIAN_FRONTEND=noninteractive apt-get -y --no-remove install python3-tk; } 2>&1 | tee -a /root/.local/state/ddd/store.log; then
        exec python3 /usr/local/lib/ddd/store.py
    fi
    echo "Installation impossible. Vérifie Internet et les verrous APT."
    read -r -p "Entrée pour fermer..." _
'
