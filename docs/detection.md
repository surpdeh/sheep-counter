# Object detection

`YoloDetector` in `detect` finds objects in a frame. It runs a stock YOLO26 model with LiteRT.

## The model

| | |
| --- | --- |
| Model | YOLO26s |
| Source | Ultralytics' own phone file, release `v0.7.0` of `ultralytics/yolo-flutter-app` |
| Input | 640 by 640 pixels, with grey bars beside a frame of another shape |
| Precision | 8-bit weights. The GPU calculates in 16-bit floats, and the CPU in 32-bit |
| Labels | The 80 COCO labels, all shown |
| Licence | AGPL-3.0. LiteRT is Apache-2.0 |

`:detect:fetchModels` downloads the model when you build, and fails if its SHA-256 differs from the one in
`detect/build.gradle.kts`. To change a model, change the address and the hash there.

An object gets one box, even when the model gives it two labels, because each box may be counted.
Boxes below 10% confidence are left out. Of two boxes that overlap by more than half, the surer one stays.

The tracker takes the boxes, and the app draws its tracks. A box from 25% confidence can start a track. A fainter one can
only continue a track that was seen in the last frame, so faint boxes never show as new objects. `TrackerConfig` in
`counting` holds both numbers.

## GPU, CPU and NPU

The app uses the phone's GPU. It moves to the CPU when the GPU cannot run the model, or stops working. It does not use the NPU. On a
Qualcomm phone that needs Qualcomm's QNN library, whose licence is not open source, so an AGPL app should not ship it.

## Compare with the desktop

`scripts/desktop-reference.py` draws a reference picture and lists what the original model finds in it.
A phone agrees with the desktop when every object that is clear to either one (60% confidence) is found by both, the
box edges are within 2% of the picture's size, and the confidence is within 0.1. `Agreement` in `testing` checks this.

## Measure a phone

Run the [benchmark-apk workflow](https://github.com/surpdeh/sheep-counter/actions/workflows/benchmark-apk.yml) on the branch to
measure. The run's page then has the APK for 14 days. It installs beside the app as "Sheep benchmark".

1. Unplug the phone, and close other apps.
2. Open Sheep benchmark, allow the camera, and stand the phone up with a view of some objects.
3. Tap **Start**. Leave it alone for 20 to 35 minutes.
4. Tap **Share the result**.

It first times the tracker on a made-up mob, with about 110 objects in each frame. The result is `tracker`, where
`medianMs` and `slowest5PercentMs` should be under 5.

It then waits up to 5 minutes for the phone to cool, compares the model with the desktop, then runs it for 10 minutes on the
GPU, or on the CPU if the GPU cannot run it. Then it does the same while recording video, which shows what recording costs. That
run's `setup` ends in `recording`. The video is deleted.
In the result, `heat` is Android's thermal status, where 0 is none and 3 is severe.

## Results on the Galaxy S22 Ultra

### Second run

28 December 2026, unplugged, commit `3e0b9e6` or later. The result file does not name its commit. YOLO26s on the GPU for
10 minutes, from a cool phone. It matched the desktop and ran wholly on the GPU.

| Part of the run | Frames a second | Median detection | Heat |
| --- | --- | --- | --- |
| First 10 seconds | 29.5 | 32.6 ms | 0 |
| All 10 minutes | 15.1 | 70.1 ms | 0 to 3 |
| Last 10 seconds | 13.1 | 74.3 ms | 3 |

- The speed fell for the first 2 minutes, then stayed between 13 and 14 frames a second.
- The tracker took 1.2 ms a frame (median) and 2.1 ms (slowest 5%), with 110 objects on average. The limit is 5 ms.

### First run

28 December 2026, unplugged, commit `32b3367`. Both models matched the desktop and ran wholly on the GPU. Input 640 by
640, 8-bit weights, 16-bit floats.

| Run | Frames a second | Median detection | Heat |
| --- | --- | --- | --- |
| YOLO26s, GPU, 30 seconds | 18.5 | 32.5 ms | 0 to 1 |
| YOLO26n, GPU, 30 seconds | 26.8 | 19.5 ms | 1 |
| YOLO26s, CPU, 30 seconds | 7.1 | 131.4 ms | 1 to 2 |
| YOLO26n, CPU, 30 seconds | 11.3 | 72.7 ms | 2 |
| YOLO26s, GPU, 10 minutes | 11.3 | 65.0 ms | 2 to 3 |

- The 10-minute run began on a hot phone and stayed between 11 and 11.5 frames a second. It misses the target of 15.
- The 30-second GPU runs read low, because each counts about 3 seconds in which the model was still loading.
- YOLO26n has no 10-minute result.
- Commit `c0d581d` moved the camera work off the detector's thread after this run. The second run has it.

**Decision:** Roger accepted YOLO26s at 11 frames a second on 28 December 2026. YOLO26n is faster, but it found no sheep
in a photo of a distant mob where YOLO26s did. The app no longer holds YOLO26n.
