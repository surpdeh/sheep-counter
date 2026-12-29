# Recorded videos

**Record** on the camera screen makes two files with the same name, dated in the phone's own time zone:

- `sheep-2026-12-29-131205.mp4`: H.264, 1440 by 1080, with no boxes on it and no sound. About 45 MB a minute.
- `sheep-2026-12-29-131205.jsonl`: the data file, with what the app saw and counted.

Neither holds the location. They stay in the app's own folder on the phone, and are deleted with the app. A video leaves the
phone only when the tester sends it with **Feedback**. It then goes to a private bucket, and the count, the app and model versions
and the phone's model go into a public issue. The data file is never sent. A video over 500 MiB, about 11 minutes, is cut to its
last part first, and the recording stays as it is. See the [feedback service](../backend/feedback/README.md).

Connect the phone to a computer to copy them, from `Android/data/io.github.surpdeh.sheepcounter/files/recordings`. Videos of real sheep are
private: do not attach them to an issue or a PR.

A recording ends by itself, and is kept, when:

- the app leaves the camera screen, such as for a call, the lock screen, the list of tallies or the feedback form
- less than 200 MB is free on the phone. It does not start with less than 500 MB.
- Android reports critical heat, one level above what counting alone reaches on the Galaxy S22 Ultra
- the app is closed or crashes. The video plays up to its last second. After about ten minutes of recording, up to a sixth
  of the end can be missing.

The screen does not turn while recording.

## Count a recording again

```
bash scripts/replay.sh recount sheep-2026-12-29-131205.jsonl
```

It gives the recorded boxes to this version's tracker and counting engine, repeats the taps, and compares every crossing and
the tally with what the app recorded. It fails when they differ. With the video beside the data file it also checks
that the analysed frames are in the video at the same times: `foundInVideo` out of `analysedFrames`. That needs `ffprobe`.

## The data file

Each line is JSON of its own, so a file that broke off can be read up to there. `LogLine` in `counting` defines the lines, and
`type` names them:

| `type` | What it holds |
| --- | --- |
| `recording` | Start time in UTC, app version, model, processor, and the settings of the tracker and the counting engine |
| `start` | The count before the first frame in the file |
| `frame` | One analysed frame: its size, every box found, the tracks, the direction of travel, the tally, and events |
| `correct`, `reset`, `undo-reset`, `forget-reset`, `save` | A tap, or the end of the time to undo a reset |

- `timeNanos` is the time in the video. A tap has the time of the last frame before it.
- The file starts up to a minute before the video, with negative times. Without that, a recount would not know
  which animals were already in view.
- `box` is left, top, right and bottom, as fractions of the upright picture.
- `events` are the same as those that [`replay.sh run`](replay.md) prints. An event can be older than its frame.
- The video has every frame of the camera, and the data file only the ones that the detector had time for.
