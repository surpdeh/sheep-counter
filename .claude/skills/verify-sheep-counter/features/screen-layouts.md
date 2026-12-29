# Screen layouts

Every screen looks as Roger approved it, sideways and upright, at normal and 200% text. This covers counting,
recording, saved tallies, feedback and the camera messages, including states that are hard to reach on a phone.

## Sub-features

- `layout-match` draws each state in `SampleScreen` and compares it with its approved picture.
- `layout-actions` reports a tap on each button of the counting screen.

## How to get to it (user POV)

- Open `app/src/testDebug/screenshots/<state>-<layout>.png`.

## Driving it with drive

```sh level-1
./gradlew -q :app:testDebugUnitTest
cp app/build/test-results/testDebugUnitTest/TEST-*ScreenTest.xml app/build/test-results/testDebugUnitTest/TEST-*CountingActionsTest.xml "$OUT"
python3 - "$OUT" <<'PY'
import pathlib, sys
import xml.etree.ElementTree as ET
for file in sorted(pathlib.Path(sys.argv[1]).glob("TEST-*.xml")):
    suite = ET.parse(file).getroot()
    ran = int(suite.get("tests")) - int(suite.get("skipped"))
    print(f"{suite.get('name')}: {ran} ran, {suite.get('failures')} failed, {suite.get('errors')} errors")
    assert ran and suite.get("failures") == suite.get("errors") == "0"
PY
```

## Gotchas

- This draws the screens on a computer. It does not prove that the app shows them, so a feature that puts one of
  these screens in the app adds its own file with a `level-2` block.
- After a design change, run `./gradlew recordRoborazziDebug` and look at each new picture before you commit it.
- On a failure, `app/build/outputs/roborazzi/` holds a picture of each difference.
