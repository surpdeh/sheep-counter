# About

The user sees which version of the app is installed, what its model does and does not do, the licences of everything in
the app, and where the source code is.

## Sub-features

- `about-version` shows the version that is installed.
- `about-model` names the model and says that this version counts every object it labels, not only sheep.
- `about-source` opens the source code of that version on GitHub.
- `about-licences` opens each licence text, also the long one of LiteRT, and lists every library in the app.
- `about-back` goes up one page at a time, by the button and the back key.

## How to get to it (user POV)

- Tap **Tallies** on the camera screen, then **About**.

## Driving it with drive

```sh level-2
app=io.github.surpdeh.sheepcounter
version="$(sed -n 's/^appVersion=//p' gradle.properties)"
drive launch --fresh
adb shell pm grant "$app" android.permission.CAMERA
drive launch
drive record
drive tap "Tallies"
drive tap "About"
drive wait "Version $version"
drive wait "This version counts every object it labels, not only sheep."
drive wait "Model: YOLO26s by Ultralytics"
drive screenshot about
adb shell dumpsys package "$app" | grep "versionName=$version$"

drive tap "libyuv, part of the camera library"
drive wait "Copyright 2011 The LibYuv Project Authors. All rights reserved."
drive screenshot libyuv
drive tap "Back to About"
drive tap "LiteRT, which runs the model"
drive wait "   1. Definitions."
drive screenshot litert
adb shell input swipe 500 1500 500 400 200
sleep 3
drive screenshot litert-scrolled
if grep "1. Definitions" "$OUT/litert-scrolled.txt"; then exit 1; fi
[ "$(wc -l < "$OUT/litert-scrolled.txt")" -gt 5 ]
drive key back
drive tap "Everything in the app"
drive wait "YOLO26s model"
drive screenshot components
drive key back
drive wait "Version $version"
drive tap "Back to saved tallies"
drive wait "No saved tallies yet"

drive tap "About"
drive tap "Source code"
for attempt in {1..30}; do
  adb logcat -d > "$OUT/after-source.txt"
  if grep -E "START u0 .*VIEW dat=https://github.com|The phone has no browser" "$OUT/after-source.txt" > "$OUT/source.txt"; then break; fi
  sleep 1
done
rm "$OUT/after-source.txt"
grep "" "$OUT/source.txt"
drive stop
```

## Gotchas

- `drive launch --fresh` erases the app's data, so this block stops there on a real phone.
- An emulator can lack a browser. The app then only logs that, and the block accepts either. Android shortens the address
  in its log, so `AboutFlowTest` checks the whole address.
- The address holds the tag of the version, such as `v0.1.0`. It is not found on GitHub until that version is released.
- The swipe scrolls the page, which `drive` cannot do. The sleep lets the scrolling end. An emulator does not show how
  smoothly a phone scrolls.
- The build fails when a new library has no licence in `app/build.gradle.kts`.
