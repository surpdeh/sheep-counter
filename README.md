# sheep-counter

An open-source Android app that counts sheep live from the phone camera.

It opens to the camera, draws a box around each animal, and adds to a tally as
they pass a counting point in the middle of the view. This version counts every
object it labels, not only sheep, and misses many sheep in a dense mob. See issue #1
for the plan.

## Install

Get the APK from [Releases](https://github.com/surpdeh/sheep-counter/releases).
It needs Android 10 or later. To publish a version, see [docs/release.md](docs/release.md).

## Build

Needs JDK 17 or later and the Android SDK (platform 37.1, Android 10 or later to run).

```
./gradlew assembleDebug testDebugUnitTest lintDebug
```

With no SDK installed on Linux, `bash scripts/cloud-setup.sh` installs one.
Set `ANDROID_SDK_DIR` to choose where. For Claude cloud sessions, see
[docs/cloud-environment.md](docs/cloud-environment.md).

To block accidental commits of photos, video or model weights:

```
git config core.hooksPath .githooks
```

## Licence

[GNU Affero General Public License v3.0](LICENSE).
