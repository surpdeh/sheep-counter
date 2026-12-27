# Open the app

The app opens from its icon to its first screen, and keeps that screen when the user leaves and comes back.
The first screen is a placeholder until the live camera (#9) replaces it.

## Sub-features

- `open-first` opens to the first screen on a new install.
- `open-return` shows the same screen after the user goes to the home screen and opens the app again.

## How to get to it (user POV)

- Tap the **Sheep counter** icon.

## Driving it with drive

```sh level-2
drive record
drive launch --fresh
drive wait "Sheep counter"
drive screenshot first-launch
drive key home
adb shell dumpsys activity activities | grep ResumedActivity | tee "$OUT/after-home.txt"
if grep sheepcounter "$OUT/after-home.txt"; then exit 1; fi
adb shell am start -W -n io.github.surpdeh.sheepcounter/.app.MainActivity
drive wait "Sheep counter"
drive screenshot back-again
drive stop
```

## Gotchas

- "Sheep counter" is also the label under the icon on the home screen. The `after-home` check proves that the app
  was left, and the `am start` line opens it again. Do not take `drive wait "Sheep counter"` alone as proof.
