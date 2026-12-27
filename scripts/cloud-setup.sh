#!/bin/bash
# Installs the Android SDK needed to build this project. Safe to run again.
# Needs network access to dl.google.com (see docs/cloud-environment.md).
#
# Writes local.properties into the repository so Gradle finds the SDK.
set -euo pipefail

repo="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${ANDROID_SDK_DIR:-/opt/android-sdk}"
tools_zip="commandlinetools-linux-13114758_latest.zip"
sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"

if [ ! -x "$sdkmanager" ]; then
    tmp="$(mktemp -d)"
    curl -fsSL -o "$tmp/$tools_zip" "https://dl.google.com/android/repository/$tools_zip"
    unzip -q "$tmp/$tools_zip" -d "$tmp"
    mkdir -p "$sdk/cmdline-tools"
    rm -rf "$sdk/cmdline-tools/latest"
    mv "$tmp/cmdline-tools" "$sdk/cmdline-tools/latest"
    rm -rf "$tmp"
fi

# sdkmanager does not read HTTPS_PROXY, so pass the proxy on when there is one.
proxy_args=()
if [ -n "${HTTPS_PROXY:-}" ]; then
    hostport="${HTTPS_PROXY#*://}"
    hostport="${hostport%/}"
    proxy_args=(--proxy=http "--proxy_host=${hostport%:*}" "--proxy_port=${hostport##*:}")
fi

# `yes` ends with SIGPIPE, which pipefail would report as a failure.
yes | "$sdkmanager" "${proxy_args[@]}" --sdk_root="$sdk" --licenses >/dev/null || true
"$sdkmanager" "${proxy_args[@]}" --sdk_root="$sdk" \
    "platform-tools" "platforms;android-37.0" "build-tools;36.0.0"

echo "sdk.dir=$sdk" > "$repo/local.properties"
git -C "$repo" config core.hooksPath .githooks
echo "Android SDK ready in $sdk"
