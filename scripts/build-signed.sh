#!/bin/bash
# Builds the release app at a version, signed with the key in RELEASE_KEYSTORE, and copies it.
#   RELEASE_KEYSTORE=<path> RELEASE_KEYSTORE_PASSWORD=<password> build-signed.sh <version> <out.apk>
set -euo pipefail

version="${1:?Give a version, such as 0.1.0}"
out="${2:?Give a file for the app}"
: "${RELEASE_KEYSTORE:?Set RELEASE_KEYSTORE to the path of the key}"

./gradlew -q :app:assembleRelease "-PappVersion=$version"
cp app/build/outputs/apk/release/app-release.apk "$out"
echo "Built version $version: $out"
