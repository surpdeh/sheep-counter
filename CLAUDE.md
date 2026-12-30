# sheep-counter

An open-source Android app that counts sheep live from the phone camera.
The plan overview is issue #1. Each piece of work is its own issue.

## Commands

```
bash scripts/cloud-setup.sh                               # install the Android SDK once
./gradlew assembleDebug testDebugUnitTest lintDebug       # build, test, lint
./gradlew recordRoborazziDebug                            # redraw the reference screenshots after a design change
python3 scripts/check_media.py                            # no photos, video or weights in git
python3 scripts/test_check_media.py                       # tests for that check
python3 scripts/dataset.py --help                         # private photo and video store, see docs/dataset.md
python3 scripts/review.py --help                          # check labels and hand out training files, see docs/dataset.md
python3 scripts/update-pstack.py [commit]                 # recopy pstack into .claude/
.claude/skills/verify-sheep-counter/drive prove --all      # run the feature map and save proof
.claude/skills/verify-sheep-counter/drive ci               # read the proof GitHub Actions made for HEAD
bash scripts/launch-smoke.sh                              # needs a phone or emulator
bash scripts/live-emulator.sh check                       # private emulator on Roger's machine, see docs/live-emulator.md
bash scripts/replay.sh generate build/clips               # synthetic clips with known tallies
bash scripts/replay.sh run build/clips/*.mp4              # count clips, print JSON (video needs ffmpeg)
bash scripts/replay.sh run --mobs 1 2 3                   # count made-up mobs of a hundred
bash scripts/replay.sh track build/clips/*.mp4             # follow each animal, print JSON
bash scripts/replay.sh recount sheep-….jsonl               # count a recording of the app again, see docs/recording.md
python3 scripts/benchmark.py report                       # how far the app's counts are from the truth, see docs/benchmark.md
bash scripts/replay-on-device.sh clip.mp4                 # show a clip in place of the camera (phone or emulator)
bash scripts/check-release.sh                             # no replay entry point or test service in the release app
bash scripts/build-signed.sh 0.1.0 app.apk                # signed release app, needs a key, see docs/release.md
node backend/feedback/scripts/serve-local.mjs --key K --issues F.json # feedback service on this computer, see its README
python3 scripts/desktop-reference.py                      # what the desktop models find, see docs/detection.md
python3 scripts/camera_flow.py                            # camera states; clears the app's data, needs an emulator
```

## Architecture

| Module | Holds | Android? |
| --- | --- | --- |
| `counting` | Core types, hardware interfaces, tracking and counting rules | No |
| `testing` | Fakes for the hardware interfaces, synthetic clips with known tallies, made-up mobs, the tracker's score | No |
| `replay` | Command-line clip maker and runner. Not in the app | No |
| `detect` | `Detector` implementations | Yes |
| `capture` | Camera and video, `FrameSource` implementations | Yes |
| `feedback` | Stored reports, and the jobs that send them | Yes |
| `app` | Screens (Jetpack Compose) and wiring | Yes |

`backend/feedback` is the feedback service, a Cloudflare Worker in TypeScript. Its [README](backend/feedback/README.md) has its commands, API and setup.

- Counting code is pure Kotlin with no `android.*` imports, so it is tested without a phone.
- Hardware sits behind `FrameSource`, `Detector` and `Clock` in `counting`, and `VideoSource` in `capture`.
- Frame timestamps (`FrameTime`) are the time base, never the wall clock. `Clock` only dates saved records.
- Screens take a state object and callbacks. Every state is listed in `SampleScreen`, which feeds the previews and the
  screenshot tests. A new state goes there, and its screenshots go in `scripts/media-allowlist.txt`.
- The app never vibrates or gives other haptic feedback when sheep move or are counted. Roger ruled it out, so do not add it, not even as an option.
- The app's version is `appVersion` in `gradle.properties`. A tag `v` plus that version publishes it, see `docs/release.md`.
- Versions of dependencies live in `gradle/libs.versions.toml`. `minSdk` is 29 (Android 10). The reference phone is a Galaxy S22 Ultra.

## Privacy

- Photos, video and frames of real sheep stay in private storage. They never go in the repo, issues, PRs or public logs, unless openly licensed.
- Model weights are not committed.
- Benchmark clips are never used for training. `scripts/benchmark.py` keeps them apart.
- Do not use drone footage for training or testing. The app is used from hand or gate height.
- No keys or tokens in the app or the repo.

## pstack

`.claude/skills` and `.claude/agents` hold [pstack](https://github.com/cursor/plugins/tree/main/pstack) (MIT, `.claude/pstack/LICENSE`), copied at the commit in `.claude/pstack/COMMIT`. Do not edit the copied files: change `scripts/update-pstack.py` and rerun it. Model choices are in `.claude/rules/pstack-models.md`.

## Licence

The project is AGPL-3.0. Every dependency that ships in the app must be compatible with it.
Say which licence a new dependency has in the PR. The build stops until it is in the table in `app/build.gradle.kts`.

## Workflow

- A thread that works on an issue follows `/poteto-mode`, even when the command is missing from its first message or arrives as plain text. Read `.claude/skills/poteto-mode/SKILL.md`, pick the playbook, and open its steps as a task list before any other work.
- One issue, one branch, one PR that closes it. Roger reviews and merges.
- A PR that adds or changes a user feature updates its file in `.claude/skills/verify-sheep-counter/features/`. GitHub Actions runs those files.
- The PR's **Verification** section carries the evidence. Anything not checked is marked **inconclusive**.
- Verification levels:
  1. Claude's cloud machine: counting rules, replayed clips and screen layouts. No usable emulator.
  2. GitHub Actions emulator on every PR that can affect the app. `scripts/needs_emulator.py` decides.
  3. Live emulator on Roger's Linux machine.
  4. Galaxy S22 Ultra: camera, speed, heat and real sheep.
- No sheep model ships until Roger has reviewed the labelling rules, random label samples, the dataset split, and the comparison with the current model. The deciding measure is count error on held-out clips.
