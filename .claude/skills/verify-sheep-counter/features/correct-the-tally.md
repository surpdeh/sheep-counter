# Correct the tally

The user adds or subtracts one when the automatic count is wrong, and resets the tally to zero.

## Sub-features

- `correct-add` and `correct-subtract` change the tally by one, and show the correction apart from the count.
- `correct-reset` clears the count and the correction.

## How to get to it (user POV)

- Tap **+1**, **−1** or **Reset** on the live view.

## Driving it with drive

```sh level-2
drive launch --fresh
drive tap permission_allow_foreground_only_button
drive wait "Objects counted"
drive record
drive tap "Add one"
drive tap "Add one"
drive wait "Corrected +2"
drive tap "Subtract one"
drive wait "Corrected +1"
drive screenshot corrected
drive tap "Reset"
drive wait "Objects counted"
drive screenshot reset
if grep "Corrected" "$OUT/reset.txt"; then exit 1; fi
drive stop
```

## Gotchas

- The names of the buttons are "Add one" and "Subtract one", not the "+1" and "−1" that they show.
- The live screen does not count automatically yet (#13), so every number here comes from a correction.
