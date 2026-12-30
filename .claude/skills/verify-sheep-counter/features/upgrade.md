# Upgrade

The user installs a new version over the old one and keeps the saved tallies. Android accepts only an app that is signed
with the same key.

## Sub-features

- `upgrade-keeps-tallies` still lists the saved tallies, with their times, after the new version is installed.
- `upgrade-version` shows the new version in About.
- `upgrade-same-key` refuses an app that is signed with another key, and leaves the installed one as it was.

## How to get to it (user POV)

- Open a newer release APK on a phone that has the app.

## Driving it with drive

```sh level-2
drive launch --fresh
app=io.github.surpdeh.sheepcounter
version="$(sed -n 's/^appVersion=//p' gradle.properties)"
next="${version%.*}.$((${version##*.} + 1))"
folder="$(mktemp -d)"
remove_release() {
  adb uninstall "$app" || true
  rm -rf "$folder"
}
stopped() {
  drive screenshot release-app || true
  remove_release
}
trap stopped EXIT

export RELEASE_KEYSTORE="$folder/throwaway.p12" RELEASE_KEYSTORE_PASSWORD=throwaway
keytool -genkeypair -noprompt -keystore "$RELEASE_KEYSTORE" -storetype PKCS12 -storepass throwaway \
  -alias sheep-counter -keyalg RSA -keysize 2048 -validity 2 -dname CN=throwaway
bash scripts/build-signed.sh "$version" "$folder/first.apk"
bash scripts/build-signed.sh "$next" "$folder/second.apk"

adb uninstall "$app"
adb install "$folder/first.apk"
adb shell pm grant "$app" android.permission.CAMERA
drive record
adb shell am start -n "$app/.app.MainActivity"
drive tap "Add one"
drive tap "Add one"
drive wait "Corrected +2"
drive tap "Save tally"
drive wait "Objects counted"
drive tap "Add one"
drive wait "Corrected +1"
drive tap "Save tally"
drive wait "Objects counted"
drive tap "Tallies"
drive wait "Delete tally of 2"
drive wait "Delete tally of 1"
drive screenshot before
rows() { grep -oE "Counted .*|Delete tally of .*|[0-9]+:[0-9]+ [ap]m" "$OUT/$1.txt"; }
rows before > "$OUT/tallies-before.txt"
[ "$(grep -c "Delete tally" "$OUT/tallies-before.txt")" = 2 ]
[ "$(grep -cE "[ap]m$" "$OUT/tallies-before.txt")" -ge 2 ]
drive tap "About"
drive wait "Version $version"

adb install -r app/build/outputs/apk/debug/app-debug.apk > "$OUT/another-key.txt" 2>&1 || true
grep INSTALL_FAILED_UPDATE_INCOMPATIBLE "$OUT/another-key.txt"

adb install -r "$folder/second.apk"
adb shell dumpsys package "$app" | grep "versionName=$next$"
adb shell am start -n "$app/.app.MainActivity"
drive tap "Tallies"
drive wait "Delete tally of 2"
drive screenshot after
rows after | diff "$OUT/tallies-before.txt" -
drive tap "About"
drive wait "Version $next"
drive screenshot new-version
drive stop

trap - EXIT
remove_release
drive launch
```

## Gotchas

- `drive launch --fresh` erases the saved tallies, so this block stops there on a real phone. It must stay the first
  command, because the block also removes the app.
- The key is made for this run and thrown away. The real key is never needed here. If it is lost, no phone can upgrade
  without removing the app and its tallies.
- The debug app stands in for an app with another key, because the debug key signs it. It has the version of the first
  release app, so Android does not refuse it for being older.
- The block removes the release app at the end, because the debug app cannot be installed over it. If the block fails,
  `release-app.png` shows where, and `stopped-here.png` only shows the home screen.
- Building the first release app takes a minute or more.
