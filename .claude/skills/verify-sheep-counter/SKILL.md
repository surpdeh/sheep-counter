---
name: verify-sheep-counter
description: Launch, drive and check the Sheep counter Android app, and collect proof for a PR. Use before you claim that a change to the app works, when a PR needs verification evidence, or when you add or change a user feature.
---

# Verify Sheep counter

`drive` in this folder does the work. Run every command from the repository root. Put `drive` on the `PATH` first,
in each new shell.

```
export PATH="$PWD/.claude/skills/verify-sheep-counter:$PATH"
drive prove --all        # run every feature's commands and save proof
drive prove open-the-app # one feature
drive ci                 # collect the proof that GitHub Actions made for HEAD
drive ci --commit 383fd3d replay-a-clip # another commit, one feature
drive --help
```

Each file in [`features/`](features/README.md) covers one user feature. Its `sh level-1` and `sh level-2`
blocks are the commands that `drive prove` and GitHub Actions run, so the map cannot drift from the proof.

| Level | Runs on | How you get the result |
| --- | --- | --- |
| 1 | Any computer, with no phone or emulator | `drive prove --level 1 --all` |
| 2 | An emulator or phone that `adb devices` lists | `drive prove --level 2 --all` |
| 2, live on Roger's machine | Its emulator, for agents that need to tap, look and retry | Connect with Remote Control, then follow [`docs/live-emulator.md`](../../../docs/live-emulator.md) |
| 2, from a Claude cloud machine | The GitHub Actions emulator, on a PR that can affect the app | Push, wait for the run, then `drive ci` |

A Claude cloud machine cannot run the emulator. Do not install one there. `drive doctor`, `drive launch` and
`drive cleanup` say **inconclusive** there, because there is no device. That is expected, and there is nothing to clean up.

If Roger's machine is off or not connected, say so in your report. Then push and use `drive ci` instead.

GitHub Actions skips the emulator when a change cannot affect the app, and after a merge whose files already passed in
the pull request. `scripts/needs_emulator.py` decides. `drive ci` then says that the emulator job was skipped.

## Results

| Exit code | Meaning |
| --- | --- |
| 0 | Passed |
| 1 | Failed. The app did the wrong thing, or a command broke. |
| 3 | Inconclusive. A step could not run. |

Report **inconclusive** as inconclusive. It is never a pass, and a level 1 pass does not stand in for level 2.
A **known gap** under a pass is a wrong result that an open issue will fix. Report it with the pass.

## Launch

```
drive launch          # build, install if the build changed, open the app
drive launch --fresh  # the same, as a first launch. Erases the app's data, so it refuses a real phone.
```

It is ready when `drive wait "<a name on the first screen>"` passes. [`open-the-app`](features/open-the-app.md)
has that name. `drive cleanup` closes the app.

## Doctor

```
drive doctor
```

It changes nothing. It checks that one device is ready, that it has Android 10 or later, and that the installed
app is this checkout's build. Run it first when a drive surprises you. With more than one device, set
`ANDROID_SERIAL`. One device holds one copy of the app, so never drive a device that another run is using.

## Drive

```
drive see                    # every name on screen
drive wait "Counting point"  # up to 30 seconds
drive tap "Add one"
drive tap "Save tally" --twice # a double tap
drive tap "Send feedback" --last # the button, not the title with the same name
drive key home               # home, back, sleep, wakeup
```

A name is a text, description or resource id, exactly as `drive see` prints it. Do not tap coordinates.
Every command goes through the `adb` on your `PATH`, so a remote emulator needs only an `adb` that reaches it.

## Evidence

```
drive record
drive screenshot after-save  # after-save.png, and after-save.txt with the names on screen
drive stop                   # recording.mp4
```

- `drive prove` saves to `build/evidence/verify/<feature>/level-<n>/`: `log.txt`, `result.json` and whatever the
  commands save in `$OUT`. A failure adds `stopped-here.png` and `logcat.txt`, or `crash.txt`.
- `drive ci` saves to `build/evidence/ci/<commit>/`. The transcripts are `<feature>-level-<n>.txt`. The files that
  `drive prove` saved on GitHub are in `verification-level-<n>/<feature>/level-<n>/`.
- Commands that you run by hand save to `$OUT`, or `build/evidence/verify/by-hand/`.

A proof has to:

1. Take the path that a user takes. `ReplayActivity` may stand in for the camera and nothing else.
2. Show the action and the result, not only the last screen.
3. Check what the screen does not show, such as a saved file or a tally that survives a restart.
4. Name the commit. `result.json` has it, and `-dirty` means that uncommitted changes were in the build.
   For a PR, GitHub Actions builds that commit merged into `main`.

Look at the pictures before you say how a screen looks. To look at a recording, turn it into one picture:

```
ffmpeg -i recording.mp4 -vf "fps=1,scale=240:-1,tile=8x3" -frames:v 1 /tmp/recording.png
```

`drive ci` says when it could not download the pictures. In that case the look is inconclusive, and the PR links the files so that Roger can check.

Evidence from a real phone can show real sheep. Never attach it to an issue or a PR.

## Cleanup

```
drive cleanup
```

It saves an unfinished recording, closes the app and removes this skill's files from the device. It keeps the
app, its data and all evidence. `drive prove` does it before and after each level 2 feature.

## Add or change a feature

1. Copy the shape of a file in `features/` and add it to the index in [`features/README.md`](features/README.md).
2. Write the commands. Run level 1 here. For level 2, push and read `drive ci`.
3. Put the results in the PR's **Verification** section, with links to the files that `drive ci` prints.
