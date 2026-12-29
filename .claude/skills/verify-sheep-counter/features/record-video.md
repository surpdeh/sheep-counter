# Record video

The user records what the camera sees while the app goes on counting. Each recording is a dated video with no boxes on it,
and a data file with the boxes, the count and the taps. [`docs/recording.md`](../../../../docs/recording.md) describes both.

## Sub-features

- `record-toggle` turns **Record** into **Stop recording**, shows the elapsed time, and says "Recording saved".
- `record-match` puts each analysed frame at the time that it has in the video. The count goes on, and gives the same count when counted again.
- `record-private` saves no sound and no location.
- `record-turn` keeps the screen as it is when the phone is turned.
- `record-leave` keeps the recording when the user leaves the app.
- `record-crash` leaves a video that plays when the app is killed.

## How to get to it (user POV)

- Tap **Record** on the camera screen, and later **Stop recording**.
- Leave the app, or open **Tallies**, while it records.

## Driving it with drive

```sh level-2
folder=/sdcard/Android/data/io.github.surpdeh.sheepcounter/files/recordings
restore() {
  adb shell settings delete secure accessibility_non_interactive_ui_timeout_ms
  adb shell settings put system user_rotation 0
  adb shell settings put system accelerometer_rotation 1
}
trap restore EXIT
adb shell settings put secure accessibility_non_interactive_ui_timeout_ms 30000
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 0

# Pulls the newest recording as $1.mp4 and $1.jsonl, and checks that it plays for at least $2 seconds and recounts the same.
fetch() {
  name="$(adb shell ls "$folder" | tr -d '\r' | grep mp4 | sort | tail -n 1)"
  adb pull "$folder/$name" "$OUT/$1.mp4"
  adb pull "$folder/${name%.mp4}.jsonl" "$OUT/$1.jsonl"
  ffmpeg -v error -xerror -i "$OUT/$1.mp4" -f null -
  bash scripts/replay.sh recount "$OUT/$1.jsonl" | tee "$OUT/$1-recount.json"
  python3 - "$OUT/$1-recount.json" "$2" <<'CHECK'
import json, sys
video = json.load(open(sys.argv[1]))[0]["video"]
assert video["seconds"] >= float(sys.argv[2]), video
assert video["analysedFrames"] > 0, video
CHECK
}

drive launch --fresh
adb shell pm grant io.github.surpdeh.sheepcounter android.permission.CAMERA
drive launch
drive wait "Counting point"
sleep 10
drive record
drive tap "Record"
drive wait "Stop recording"
sleep 3
drive tap "Add one"
drive screenshot recording
adb shell settings put system user_rotation 1
sleep 4
drive wait "Stop recording"
drive screenshot turned
adb shell settings put system user_rotation 0
drive tap "Stop recording"
drive wait "Recording saved"
drive wait "Record"
drive screenshot saved
drive stop
fetch stopped 4
grep '"type":"correct"' "$OUT/stopped.jsonl"
ffprobe -v error -show_entries stream=codec_type,codec_name,width,height:format_tags -of json "$OUT/stopped.mp4" | tee "$OUT/stopped-video.json"
if grep -iE 'audio|location' "$OUT/stopped-video.json"; then exit 1; fi

drive tap "Record"
drive wait "Stop recording"
sleep 6
drive key home
sleep 5
fetch left 3
adb shell am start -n io.github.surpdeh.sheepcounter/.app.MainActivity
drive wait "Recording saved"

sleep 5
drive tap "Record"
drive wait "Stop recording"
sleep 8
adb shell am force-stop io.github.surpdeh.sheepcounter
fetch killed 3
```

## Gotchas

- It needs `ffmpeg` and `ffprobe` on the computer.
- `drive launch --fresh` erases the app's data and its recordings, so this block stops there on a real phone.
- The elapsed time changes every second, so the block waits for **Stop recording** and sleeps while it records. Look at
  `recording.png` for the time.
- The emulator's camera shows a still picture, so nothing crosses the line here. `CountLogTest` checks the recount with mobs
  that cross while the recording starts at different moments.
- The emulator's processor cannot detect and encode at a camera's speed. The video gets about 2 frames a second here, so
  `foundInVideo` is low and proves nothing. `RecordingTest` records without the detector instead. It compares the picture
  and the times in the video with those of the analysed frames, in each rotation.
- `RecorderTest` checks a full phone, a hot phone and a camera that fails. The emulator cannot show those.
- The emulator proves nothing about speed or heat while recording. The Sheep benchmark app measures those on a phone.
