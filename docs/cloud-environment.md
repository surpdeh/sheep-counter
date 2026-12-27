# Claude cloud environment

The default environment refuses `dl.google.com`, which serves both the Android SDK
and Google's Maven repository. Without it nothing Android can build.

## Network

Keep the default package managers, and add one allowed domain:

```
dl.google.com
```

The build also uses these, which the default environment already allows:
`maven.google.com`, `repo.maven.apache.org`, `plugins.gradle.org`,
`services.gradle.org` and `release-assets.githubusercontent.com`.

## Setup script

```
if [ -f sheep-counter/scripts/cloud-setup.sh ]; then bash sheep-counter/scripts/cloud-setup.sh; fi
```

## Where to set it

In the project's settings, open the Cloud environment menu, choose
**Add cloud environment**, add the domain and the setup script, and save.
Sessions started after that use it.
