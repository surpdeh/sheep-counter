#!/bin/bash
# Makes synthetic clips, and counts or tracks clips on this computer. Run it with no arguments for usage.
# Video needs the ffmpeg and ffprobe commands. Box lists (.json) do not.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
"$root/gradlew" -q -p "$root" :replay:installDist
export SHEEP_SCRIPTS="$root/scripts"
exec "$root/replay/build/install/replay/bin/replay" "$@"
