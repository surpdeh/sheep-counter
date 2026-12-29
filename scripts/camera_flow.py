#!/usr/bin/env python3
"""Walk the installed debug app through its camera states on an emulator or phone.

  camera_flow.py [evidence folder]

Checks first launch, refusal, grant, rotation, leaving the app, screen lock and Android
closing the app. Records the screen and saves a screenshot of each state.
It clears the app's data first, so do not run it on a phone that holds tallies you want.
"""

import pathlib
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "io.github.surpdeh.sheepcounter"
RECORDING = "/data/local/tmp/camera-flow.mp4"
TIMEOUT = 30
ADB_TIMEOUT = 60

# The system's permission dialog, by resource id, because its wording changes between versions.
REFUSE = "permission_deny_button"
REFUSE_FOR_GOOD = "permission_deny_and_dont_ask_again_button"
ALLOW = "permission_allow_foreground_only_button"

evidence = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "build/evidence")
screenshots = evidence / "camera"


def adb(*args):
    try:
        return subprocess.run(["adb", *args], check=True, capture_output=True, timeout=ADB_TIMEOUT).stdout
    except subprocess.TimeoutExpired:
        raise SystemExit(f"FAILED: no answer in {ADB_TIMEOUT} seconds from adb {' '.join(args)}") from None


def shell(command):
    return adb("shell", command).decode()


def screen():
    """What is on screen, as (names, centre) for each node. A name is a text, description or resource id."""
    shell("uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1 || true")
    try:
        root = ET.fromstring(shell("cat /data/local/tmp/ui.xml; rm -f /data/local/tmp/ui.xml"))
    except (ET.ParseError, subprocess.CalledProcessError):
        # The dump fails while the screen is moving.
        return []
    nodes = []
    for node in root.iter("node"):
        left, top, right, bottom = map(int, re.findall(r"-?\d+", node.get("bounds")))
        names = {node.get("text"), node.get("content-desc"), node.get("resource-id").rpartition("/")[2]}
        nodes.append((names, ((left + right) // 2, (top + bottom) // 2)))
    wait = next((at for names, at in nodes if "aerr_wait" in names), None)
    if wait and PACKAGE not in shell("dumpsys window | grep mCurrentFocus || true"):
        print("note: tapped Wait, because another app is not responding", flush=True)
        shell("input tap {} {}".format(*wait))
        return []
    return nodes


def wait_until(what, condition):
    deadline = time.monotonic() + TIMEOUT
    while time.monotonic() < deadline:
        found = condition()
        if found:
            return found
        time.sleep(0.5)
    raise SystemExit(f"FAILED: {what}")


def wait_for(name):
    return wait_until(f"{name!r} is on screen", lambda: next((at for names, at in screen() if name in names), None))


def tap(name):
    x, y = wait_for(name)
    shell(f"input tap {x} {y}")


def camera_is_open():
    clients = shell("dumpsys media.camera").partition("Active Camera Clients:")[2].partition("]")[0]
    return PACKAGE in clients


def screen_is_kept_on():
    return re.search(r"SCREEN_BRIGHT_WAKE_LOCK\s+'WindowManager", shell("dumpsys power")) is not None


def close(command):
    """Close the app with a command that also removes its task."""
    shell(command)
    # Android kills what is left of a removed task about a second later. That would kill an app launched before then.
    time.sleep(3)


def launch():
    # Not -W: if the app dies while it starts, that can wait for hours.
    shell(f"am start -n {PACKAGE}/.app.MainActivity")


def passed(text):
    print(f"ok: {text}", flush=True)


def save_screenshot(name):
    (screenshots / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p"))


def check_live(name, tally=None):
    wait_for("Counting point")
    if tally is not None:
        wait_for(tally)
    wait_until("the app has the camera open", camera_is_open)
    wait_until("the screen is kept on", screen_is_kept_on)
    time.sleep(2)
    save_screenshot(name)


def refuse_then_allow():
    launch()
    wait_for(ALLOW)
    save_screenshot("1-first-launch")
    tap(REFUSE)
    wait_for("Camera access is off")
    if camera_is_open() or screen_is_kept_on():
        raise SystemExit("FAILED: the camera or the screen stays on after a refusal")
    save_screenshot("2-refused")
    passed("first launch asks for the camera, and a refusal explains the way back")
    tap("Allow camera")
    tap(ALLOW)
    check_live("3-allowed")
    passed("allowing the camera goes to the live view, with the screen kept on")


def keep_the_tally():
    for _ in range(3):
        tap("Add one")
    tap("Subtract one")
    tally = "Corrected +2"
    wait_for(tally)
    for rotation, name in (1, "4-sideways"), (3, "5-other-side"), (0, "6-upright"):
        shell(f"settings put system user_rotation {rotation}")
        time.sleep(2)
        check_live(name, tally)
    passed("rotation keeps the tally and the live view")

    shell("input keyevent KEYCODE_HOME")
    wait_until("the camera is released in the background", lambda: not camera_is_open())
    launch()
    check_live("7-back-from-home", tally)
    passed("leaving the app releases the camera, and coming back restores it and the tally")

    shell("input keyevent KEYCODE_SLEEP")
    wait_until("the camera is released behind the lock screen", lambda: not camera_is_open())
    shell("input keyevent KEYCODE_WAKEUP")
    shell("wm dismiss-keyguard")
    check_live("8-unlocked", tally)
    passed("screen lock releases the camera, and unlocking restores it and the tally")

    old = shell(f"pidof {PACKAGE}").strip()
    shell("input keyevent KEYCODE_HOME")
    wait_until("the camera is released before the app is closed", lambda: not camera_is_open())
    # Android only closes an app this way once it has saved its state.
    wait_until("Android closes the app", lambda: shell(f"am kill {PACKAGE}; pidof {PACKAGE} || true").strip() != old)
    launch()
    check_live("9-restored", tally)
    passed("the tally survives Android closing the app in the background")

    close(f"am force-stop {PACKAGE}")
    launch()
    check_live("10-second-launch", "Objects counted")
    passed("once allowed, launch goes straight to the live view")


def refuse_for_good():
    close(f"pm clear {PACKAGE}")
    launch()
    tap(REFUSE)
    tap("Allow camera")
    tap(REFUSE_FOR_GOOD)
    wait_for("Camera access is off")
    tap("Allow camera")
    wait_until("the app's settings page opens", lambda: "com.android.settings" in shell("dumpsys activity activities | grep ResumedActivity"))
    time.sleep(2)
    save_screenshot("11-settings")
    shell(f"pm grant {PACKAGE} android.permission.CAMERA")
    shell("input keyevent KEYCODE_BACK")
    check_live("12-allowed-in-settings")
    passed("after two refusals, Allow camera opens the settings, and allowing it there goes to the live view")


def main():
    screenshots.mkdir(parents=True, exist_ok=True)
    close(f"pm clear {PACKAGE}")
    shell("settings put system accelerometer_rotation 0")
    shell("settings put system user_rotation 0")
    recorder = subprocess.Popen(["adb", "shell", "screenrecord", "--time-limit", "180", RECORDING])
    try:
        refuse_then_allow()
        keep_the_tally()
        refuse_for_good()
    except BaseException:
        save_screenshot("failed")
        (screenshots / "failed.txt").write_text(adb("logcat", "-d", "-t", "1500").decode(errors="replace"))
        raise
    finally:
        shell("pkill -INT screenrecord || true")
        recorder.wait(ADB_TIMEOUT)
        adb("pull", RECORDING, str(evidence / "camera-flow.mp4"))
        shell(f"rm {RECORDING}")
        shell("settings put system user_rotation 0")
        shell("settings put system accelerometer_rotation 1")


if __name__ == "__main__":
    main()
