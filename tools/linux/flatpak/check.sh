#!/bin/sh
# Inside tools/linux/flatpak's container: the Flatpak installed as a person would, and the app's own check run in it.
#   check.sh <.flatpak>
set -u
# Flatpak asks the system's message bus, which a container doesn't start.
mkdir -p /run/dbus && dbus-daemon --system --fork 2>/dev/null
flatpak install --user -y --noninteractive --bundle "$1" >/dev/null 2>&1 || { echo "it didn't install" >&2; exit 1; }
export LANG=en_US.UTF-8
# x64 on an ARM Mac is emulated, and the sandbox's system call filter can't be: installed is all that is tried.
if [ "${ONLY_INSTALL:-}" = 1 ]; then flatpak info --user com.cinexdr.app | grep -E '^ *(Ref|Version|Installed):' && echo "installed; not run (emulated here, so its sandbox can't start: the AppImage inside was tried on x64)"; exit 0; fi
R=$(timeout 300 xvfb-run -a dbus-launch flatpak run com.cinexdr.app --check 2>/dev/null | grep -E '^(engine|player):')
echo "$R" | cut -c1-160
echo "$R" | grep -q '"result"' && echo "$R" | grep -Eq 'player: showing true, first picture after [0-9]+ ms, [1-9][0-9]+ pictures'
