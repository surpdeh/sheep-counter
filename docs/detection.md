# Object detection

`YoloDetector` in `detect` finds objects in a frame. It runs a stock YOLO26 model with LiteRT.

## The model

| | |
| --- | --- |
| Models | YOLO26s, and YOLO26n to compare. The app opens YOLO26s |
| Source | Ultralytics' own phone files, release `v0.7.0` of `ultralytics/yolo-flutter-app` |
| Input | 640 by 640 pixels, with grey bars beside a frame of another shape |
| Precision | 8-bit weights. The GPU calculates in 16-bit floats, and the CPU in 32-bit |
| Labels | The 80 COCO labels, all shown |
| Licence | AGPL-3.0. LiteRT is Apache-2.0 |

`:detect:fetchModels` downloads the models when you build, and fails if a SHA-256 differs from the one in
`detect/build.gradle.kts`. To change a model, change the address and the hash there.

An object gets one box, even when the model gives it two labels, because each box may be counted.
Boxes below 25% confidence are left out. Of two boxes that overlap by more than half, the surer one stays.

## GPU, CPU and NPU

The app uses the phone's GPU. It moves to the CPU when the GPU cannot run the model, or stops working. It does not use the NPU. On a
Qualcomm phone that needs Qualcomm's QNN library, whose licence is not open source, so an AGPL app should not ship it.

## Compare with the desktop

`scripts/desktop-reference.py` draws a reference picture and lists what the original models find in it.
A phone agrees with the desktop when every object that is clear to either one (60% confidence) is found by both, the
box edges are within 2% of the picture's size, and the confidence is within 0.1. `Agreement` in `testing` checks this.

## Measure a phone

Each pull request has a **Benchmark APK** link. It installs beside the app as "Sheep benchmark".

1. Unplug the phone, and close other apps.
2. Open Sheep benchmark, allow the camera, and stand the phone up with a view of some objects.
3. Tap **Start**. Leave it alone for about 13 minutes.
4. Tap **Share the result**.

It compares each model with the desktop, runs each for 30 seconds on the GPU and on the CPU, and then runs one for
10 minutes. The long run uses the first that reaches 15 frames a second, in the order YOLO26s on the GPU, YOLO26n on
the GPU, YOLO26s on the CPU, YOLO26n on the CPU. If none does, it uses the fastest.
In the result, `heat` is Android's thermal status, where 0 is none and 3 is severe.
