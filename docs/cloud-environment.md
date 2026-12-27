# Claude cloud environment

The default environment refuses `dl.google.com`, which serves both the Android SDK
and Google's Maven repository. Without it nothing Android can build.

## Network

Keep the default package managers, and add these allowed domains:

```
dl.google.com
productionresultssa0.blob.core.windows.net
```

Add the second one 20 times, numbered `productionresultssa0` to `productionresultssa19`. GitHub stores the
files of an Actions run on any of them. `drive ci` needs them to download the emulator's screenshots and
recordings (see `.claude/skills/verify-sheep-counter`).

The build also uses these, which the default environment already allows:
`maven.google.com`, `repo.maven.apache.org`, `plugins.gradle.org`,
`services.gradle.org` and `release-assets.githubusercontent.com`.

## Variables

```
ANDROID_HOME=/opt/android-sdk
ANDROID_SDK_ROOT=/opt/android-sdk
```

## Setup script

Paste the whole of [`scripts/cloud-setup.sh`](../scripts/cloud-setup.sh). It
installs the SDK and runs one build to fill the Gradle caches.

## Caching

- The cloud environment snapshots the disk after the setup script and starts
  later sessions from it. The snapshot is rebuilt when the script or allowed
  hosts change, or after about two days. A script that runs longer than about
  five minutes is not cached.
- Gradle's build cache and configuration cache are on (`gradle.properties`).

## Where to set it

In the project's settings, open the Cloud environment menu, choose or add the
`sheep-counter` environment, and save. Sessions started after that use it.
