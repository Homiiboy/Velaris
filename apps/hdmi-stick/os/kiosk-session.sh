#!/bin/bash
set -eu
xset s off
xset -dpms
xset s noblank
unclutter -idle 1 -root &
# A lightweight WM is required for modal dialogs and MPV fullscreen.
openbox --sm-disable &
wm=$!
trap 'kill "$wm" 2>/dev/null || true' EXIT
export VELARIS_CEC_ACTIVE="${VELARIS_CEC_ACTIVE:-1}"
export XDG_DATA_HOME="$HOME/.local/share"
export XDG_CACHE_HOME="$HOME/.cache"
exec python3 /opt/velaris/current/velaris.py
