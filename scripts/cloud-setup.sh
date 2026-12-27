#!/bin/bash
# Installs the Android SDK and downloads what the build needs. Safe to run again.
# Needs network access to dl.google.com (see docs/cloud-environment.md).
#
# This whole file is also the cloud environment's setup script. That environment
# snapshots the disk afterwards, so later sessions start with the SDK and the
# Gradle downloads already there. Keep it under five minutes or it is not cached.
set -euo pipefail

# As an environment setup script it starts in the directory above the checkout.
repo=""
for dir in sheep-counter . "$(dirname "$0")/.."; do
    if [ -f "$dir/settings.gradle.kts" ]; then
        repo="$(cd "$dir" && pwd)"
        break
    fi
done
sdk="${ANDROID_SDK_DIR:-/opt/android-sdk}"
tools_zip="commandlinetools-linux-13114758_latest.zip"
sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"
# Space separated. scripts/live-emulator.sh adds the emulator this way.
read -ra extra_packages <<<"${ANDROID_SDK_EXTRA_PACKAGES:-}"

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
    "platform-tools" "platforms;android-37.1" "build-tools;36.0.0" "${extra_packages[@]}"

echo "Android SDK ready in $sdk"

if [ -n "$repo" ]; then
    echo "sdk.dir=$sdk" > "$repo/local.properties"
    git -C "$repo" config core.hooksPath .githooks
    # Fills the Gradle caches. A failure or timeout here must not stop a session.
    (cd "$repo" && timeout 200 ./gradlew --no-daemon assembleDebug testDebugUnitTest lintDebug) ||
        echo "Gradle warm-up did not finish; the first build will download the rest."
fi
