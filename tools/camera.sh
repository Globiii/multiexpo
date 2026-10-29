#!/usr/bin/env bash
# USB workflow for the camera (USB Connection = Mass Storage). No Wi-Fi or Tweak needed.
#   tools/camera.sh install   install dist/MultiExpo.apk with Sony-PMCA-RE
#   tools/camera.sh log       copy MULTIEXP/LOG.TXT off the mounted memory card into out/logs/
set -euo pipefail
cd "$(dirname "$0")/.."
: "${PMCA:=$HOME/Sony-PMCA-RE/pmca-console.py}"

case "${1:-}" in
  install)
    python3 "$PMCA" install -f dist/MultiExpo.apk ;;
  log)
    card=$(find /media/"$USER" /run/media/"$USER" -maxdepth 2 -type d -name MULTIEXP 2>/dev/null | head -1 || true)
    [ -n "$card" ] || { echo "No mounted card with MULTIEXP/ found. Is the camera on USB in Mass Storage mode?" >&2; exit 1; }
    mkdir -p out/logs
    stamp=$(date +%Y%m%d-%H%M%S)
    for f in LOG1.TXT LOG.TXT; do
      [ -e "$card/$f" ] && cp "$card/$f" "out/logs/$stamp-$f" && echo "copied $card/$f -> out/logs/$stamp-$f"
    done ;;
  *)
    echo "usage: $0 install|log" >&2; exit 2 ;;
esac
