# Field test

Install the release on the Galaxy S22 Ultra, count real sheep with it, and compare each count with a count by hand.

The stock model misses many sheep. On the one real clip so far it counted 27 of 69, so expect low counts. The field test
measures how low, and finds what else goes wrong.

## Install the release

The builds from pull requests have another signature, so Android refuses to install the release over one.

1. If a build from a pull request is on the phone, copy what you want to keep. [Recordings](recording.md) says where the
   videos are. Write down the saved tallies.
2. Remove that build. **This deletes its tallies, recordings and tester key.**
3. On the phone, sign in to GitHub and open the [Releases page](https://github.com/surpdeh/sheep-counter/releases).
4. Download the APK and open it. Allow the browser to install apps when Android asks.
5. Open Sheep counter and allow the camera.
6. Tap **Tallies**, then **About**. Check that the version is the one you downloaded.

Do not install a build from a pull request during the field test. You would have to remove the release first.

## Film and count at least 5 clips

Film at least one clip each at a gate, in a race and in a paddock. Hold the phone still, at hand or gate height.

For each clip:

1. Point the counting point at the place where the sheep will pass.
2. Tap **Reset**, unless the count is 0.
3. Tap **Record**. The app counts while it records.
4. Let the sheep pass. Do not tap **+1** or **−1**.
5. Tap **Stop recording**.
6. Write down the count. This is the app count.
7. Tap **Save tally**.

Then count by hand:

1. Play the video slowly. Count each sheep that passes the middle of the picture, and subtract each one that goes back.
2. Count again. If the two counts differ, count a third time.
3. Write down the true count.

## Report each failure

A failure is a count that is not the true count, a crash, or anything else that the app did wrong.

1. Tap **Feedback** on the camera screen.
2. Choose the recording, and write the true count and what went wrong.
3. Send it. It becomes an issue with the count data. The video stays private.

Clips with the same cause can share one issue.

## Check the upgrade

Do this when the next version is on the Releases page.

1. Open **Tallies**, and take a screenshot.
2. Download the new APK and open it. Do not remove the old app.
3. Open **Tallies** again. Check that every tally is there.
4. Check the new version in **About**.

## Results

Version:

| Clip | Place | Date | True count | App count | Error | Issue |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | Gate | | | | | |
| 2 | Gate | | | | | |
| 3 | Race | | | | | |
| 4 | Race | | | | | |
| 5 | Paddock | | | | | |

| Check | Result |
| --- | --- |
| The release installs on the S22 Ultra | |
| An upgrade keeps the saved tallies | |

Error is the app count minus the true count, as a share of the true count. Do not add pictures or video of sheep here.
