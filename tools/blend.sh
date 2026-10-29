#!/usr/bin/env bash
# Desktop blend harness: the app's own blend and JPEG code (tools/pure-sources.txt) run on JPEGs on the PC.
#   tools/blend.sh MODE OUT_DIR a.jpg b.jpg [c.jpg ...] [--method old|new] [--scale N] [--png] [param=value ...]
# See tools/desktop/com/multiexpo/BlendTool.java.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
classes="$root/out/desktop"
rm -rf "$classes" && mkdir -p "$classes"
( cd "$root" && javac -encoding UTF-8 -nowarn -d "$classes" $(grep -v '^#' tools/pure-sources.txt) \
    tools/desktop/com/multiexpo/BlendTool.java )
exec java -Xmx4g -cp "$classes" com.multiexpo.BlendTool "$@"
