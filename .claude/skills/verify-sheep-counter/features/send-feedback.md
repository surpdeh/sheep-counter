# Send feedback

The user reports a wrong count with a comment and a recording. The report waits on the phone until there is a connection, also
when the app is closed, and then becomes exactly one GitHub issue. The video stays private.

## Sub-features

- `feedback-needs-video` keeps **Feedback** disabled until there is a recording, and tells screen readers why.
- `feedback-form` takes a comment, the latest or another recording, and the tester key the first time.
- `feedback-offline` sends a report that was written in airplane mode, after the app was closed.
- `feedback-cut-off` sends the whole video again when the connection drops, and still makes one issue.
- `feedback-list` shows each report as waiting, sending, sent with its issue, or failed with a reason and **Try again**.
- `feedback-mobile-data` waits for Wi-Fi unless the user allows mobile data.
- `feedback-new-key` asks for another key when the service refuses the last one, and then sends what it refused.
- `feedback-long-video` sends the last part of a video over 500 MiB, and says so before sending.

## How to get to it (user POV)

- Tap **Feedback** on the camera screen, once there is a recording.
- Tap **Show earlier feedback** on the form to see what was sent.

## Driving it with drive

```sh level-2
folder=/sdcard/Android/data/io.github.surpdeh.sheepcounter/files/recordings
app=io.github.surpdeh.sheepcounter
server=""
stop_service() {
  if [ -n "$server" ]; then kill "$server"; wait "$server" || true; fi
  server=""
}
restore() {
  stop_service
  adb shell cmd connectivity airplane-mode disable
  adb shell settings delete secure accessibility_non_interactive_ui_timeout_ms
  adb reverse --remove tcp:8790 || true
}
trap restore EXIT
if [ ! -d backend/feedback/node_modules ]; then (cd backend/feedback && npm ci); fi

# Runs the real service on this computer, with a stand-in for GitHub that writes its issues to $1-issues.json.
serve() {
  name="$1"
  shift
  node backend/feedback/scripts/serve-local.mjs --key local-test-key --issues "$OUT/$name-issues.json" "$@" > "$OUT/$name-service.txt" 2>&1 &
  server=$!
  for attempt in {1..60}; do
    if grep "^Ready" "$OUT/$name-service.txt"; then return; fi
    sleep 1
  done
  return 1
}

# How many issues there are in $1-issues.json.
issues() { python3 -c 'import json, sys; print(len(json.load(open(sys.argv[1]))))' "$OUT/$1-issues.json"; }

# Waits up to 4 minutes for an issue, then checks that no second one follows.
one_issue() {
  for attempt in {1..240}; do
    if [ "$(issues "$1")" != 0 ]; then break; fi
    sleep 1
  done
  sleep 20
  [ "$(issues "$1")" = 1 ]
}

# Types $2 into the field named $1, and puts the keyboard away once all of it is there.
fill() {
  drive tap "$1"
  sleep 2
  adb shell input text "${2// /%s}"
  drive wait "$2"
  if adb shell dumpsys input_method | grep "mInputShown=true"; then drive key back; fi
}

drive launch --fresh
adb shell pm grant "$app" android.permission.CAMERA
adb shell settings put secure accessibility_non_interactive_ui_timeout_ms 30000
serve offline
adb reverse tcp:8790 tcp:8790
drive launch
adb shell "run-as $app sh -c 'mkdir -p files; echo http://localhost:8790 > files/feedback-url'"
drive wait "Counting point"
drive screenshot no-recording
drive tap "Feedback"
sleep 2
drive see > "$OUT/still-camera.txt"
grep "Counting point" "$OUT/still-camera.txt"
if grep "What went wrong" "$OUT/still-camera.txt"; then exit 1; fi

drive tap "Record"
drive wait "Stop recording"
for attempt in {1..60}; do
  if adb shell ls "$folder" | grep jsonl; then break; fi
  sleep 1
done
sleep 5
drive tap "Stop recording"
drive wait "Recording saved"

adb shell cmd connectivity airplane-mode enable
drive record
drive tap "Feedback"
fill "What went wrong?" "Added one too many"
fill "Tester key" "local-test-key"
drive screenshot form
grep "The video stays private." "$OUT/form.txt"
drive tap "Send feedback" --last
drive wait "Feedback queued"
drive wait "Waiting for Wi-Fi"
drive screenshot waiting
drive key home
sleep 2
adb shell am kill "$app"
for attempt in {1..30}; do
  if ! adb shell pidof "$app"; then break; fi
  sleep 1
done
if adb shell pidof "$app"; then exit 1; fi
[ "$(issues offline)" = 0 ]
adb shell cmd connectivity airplane-mode disable
one_issue offline
grep "Added one too many" "$OUT/offline-issues.json"
drive launch
drive tap "Feedback"
drive tap "Show earlier feedback"
drive wait "Sent as issue 1"
drive wait "Open issue 1"
drive screenshot sent
drive stop

stop_service
serve cut --cut-first-upload
drive tap "Back to camera"
drive tap "Feedback"
fill "What went wrong?" "Missed two"
drive tap "Send feedback" --last
drive wait "Feedback queued"
one_issue cut
grep "^cut PUT" "$OUT/cut-service.txt"
grep "Missed two" "$OUT/cut-issues.json"
drive wait "Your feedback"
drive screenshot sent-after-cut
```

## Gotchas

- It needs Node 22.19 or later.
- `drive launch --fresh` erases the app's data and its recordings, so this block stops there on a real phone.
- The debug app reads the service's address from its private file `feedback-url`. The release app has no such code, which
  `scripts/check-release.sh` checks. Without the file, a debug app sends to the real service and makes a real issue.
- A slow emulator still types after `input text` has ended. Closing the keyboard then loses the rest, so `fill` waits for the whole text.
- `adb reverse` works in airplane mode, so only Android's wait for Wi-Fi holds the report back.
- **Send feedback** is also the title, so the block taps the last one.
- After the cut the app tries again in the same job, after 5 and 30 seconds. When those fail too, Android decides when the job
  runs again, which took over 4 minutes on the emulator. Opening the app tries at once. `FeedbackTest` checks both.
- `am kill` closes the app as Android does to save memory. `am force-stop` also drops its jobs. The app then schedules them
  again when it opens, which `FeedbackTest` checks.
- `drive` cannot see why a button is disabled. `CountingActionsTest` checks that text.
- `ReportSenderTest` checks every answer in the service's README, and an answer that is lost. `CopyLastPartTest` cuts a
  short video on the device. `FeedbackFlowTest` checks the form, the list of recordings and the draft. No check here sends a video
  over 500 MiB.
