# Feature map

One file per user feature. A PR that adds or changes a feature updates its file here.

## Features

- [Open the app](./open-the-app.md) covers first launch, leaving the app and coming back.
- [Camera access and interruptions](./camera.md) covers refusal, rotation, the lock screen and Android closing the app.
- [Detect objects](./detect-objects.md) covers the labelled boxes, live and on a clip.
- [Track animals](./track-animals.md) covers one number for each animal, also when it is hidden for a moment.
- [Live tally](./live-tally.md) covers the count on the camera screen, corrections, reset and undo.
- [Save tallies](./save-tallies.md) covers saving a count, the list of saved tallies, delete and undo.
- [Record video](./record-video.md) covers recording while counting, the data file, and recordings that are cut short.
- [Send feedback](./send-feedback.md) covers reporting a wrong count with a recording, also with no connection.
- [About](./about.md) covers the version, the model, the licences and the source code.
- [Upgrade](./upgrade.md) covers installing a new version without losing the saved tallies.
- [Replay a clip](./replay-a-clip.md) covers playing a video in place of the camera.
- [Count a clip](./count-a-clip.md) covers the counting line and the tally for clips with a known answer.
- [Score the count](./score-the-count.md) covers how far counts are from the truth, and why.
- [Screen layouts](./screen-layouts.md) covers the approved look of every screen, including those the app cannot reach yet.

## Shape of a feature file

An H1 title, one paragraph on what the user gets, then four H2 sections in this order:

1. `Sub-features` lists each behaviour with a short id.
2. `How to get to it (user POV)` lists every way in.
3. `Driving it with drive` holds the commands, in at most one block for each level. Open a block with
   ` ```sh level-1 ` or ` ```sh level-2 `.
4. `Gotchas` lists what wastes or spoils a run.

## Rules for the commands

- The block runs in `bash -euxo pipefail` from the repository root. The first command that fails ends it.
- `drive` is on the `PATH`. Save files in `$OUT`.
- A block starts from any state. A level 2 block starts with `drive launch`, or with a script that opens the app.
- Wait for a name. Sleep only for something that has no name, such as the camera picture, and say so in `Gotchas`.
- To check that something is absent, write `if <command>; then exit 1; fi`. Bash does not stop at a failed `! <command>`.
- Give every sub-feature a check that fails when the behaviour breaks. If a check cannot run, say so in `Gotchas`.
- Never weaken a check to make it pass. If a result is wrong today and an issue will fix it, check for exactly that
  wrong result and add `drive gap "<what is wrong> (#<issue>)"`. The gap then shows beside the result everywhere.
