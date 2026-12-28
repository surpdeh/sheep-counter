#!/bin/bash
# Draws detect/src/androidTest/assets/passing-objects.mp4 from the reference picture. It needs ffmpeg.
# A person and two cats pass the middle to the right, and the second cat comes back, so the true tally is 2.
set -euo pipefail

cd "$(dirname "$0")/.."
ffmpeg -v error -y -f lavfi -i color=c=0xEAEAE2:s=960x720:r=15:d=8 -i testing/src/main/resources/reference/picture.jpg \
    -filter_complex "
        [1]crop=600:600:30:40,scale=260:-2[person];
        [1]crop=600:400:660:30,scale=270:-2,split=2[cat][returning];
        [0][person]overlay=x='-260+t*300':y=60:eval=frame[a];
        [a][cat]overlay=x='-270+(t-1.2)*300':y=500:eval=frame[b];
        [b][returning]overlay=x='if(lt(t,5),-270+(t-2.6)*340,546-(t-5)*300)':y=280:eval=frame,format=yuv420p" \
    -c:v libx264 -crf 26 -preset slow -movflags +faststart -t 8 detect/src/androidTest/assets/passing-objects.mp4
