#!/usr/bin/env python3
"""Write the CI results as Markdown, for the PR comment and the job summary.

  pr_report.py RESULTS_DIR

RESULTS_DIR holds JUnit XML files at any depth. Everything else comes from the
environment: BUILD_RESULT, EMULATOR_RESULT, COMMIT, RUN_URL, APK_URL,
SCREENSHOT_URL, RECORDING_URL, REPLAY_URL, DETECTION_URL, CAMERA_URL and
BENCHMARK_URL.
"""

import os
import pathlib
import sys
import xml.etree.ElementTree as ET

# Finds this comment again, so that it is updated instead of repeated.
MARKER = "<!-- ci-report -->"
MAX_FAILURES = 20


def read_tests(results_dir):
    """Return (number of tests run, names of the failed ones)."""
    run, failed = 0, set()
    for file in pathlib.Path(results_dir).rglob("*.xml"):
        try:
            root = ET.parse(file).getroot()
        except ET.ParseError:
            # A killed test run can leave a partial file. The job result still fails.
            continue
        for case in root.iter("testcase"):
            if case.find("skipped") is not None:
                continue
            run += 1
            if case.find("failure") is not None or case.find("error") is not None:
                failed.add(f"{case.get('classname')}.{case.get('name')}")
    return run, sorted(failed)


def code(text):
    return "`" + " ".join(text.replace("`", "'").split()) + "`"


def report(results_dir, env):
    run, failed = read_tests(results_dir)
    jobs = [
        ("Lint, unit tests and APK", env.get("BUILD_RESULT")),
        ("Emulator tests and launch", env.get("EMULATOR_RESULT")),
    ]
    passed = not failed and all(result == "success" for _, result in jobs)
    lines = [MARKER, f"### CI {'passed' if passed else 'failed'} for {env.get('COMMIT', '')[:7]}", ""]
    lines += ["| Job | Result |", "| --- | --- |"]
    lines += [f"| {name} | {result or 'unknown'} |" for name, result in jobs]
    lines += ["", f"{run} tests ran, {len(failed)} failed."]
    if failed:
        lines += [""] + [f"- {code(name)}" for name in failed[:MAX_FAILURES]]
        if len(failed) > MAX_FAILURES:
            lines.append(f"- and {len(failed) - MAX_FAILURES} more")
    elif not passed:
        lines.append("No test failed, so look at the run log for a build, lint or launch error.")
    links = [
        (env.get("SCREENSHOT_URL"), "Screenshot"),
        (env.get("RECORDING_URL"), "Launch recording"),
        (env.get("REPLAY_URL"), "Replay recording"),
        (env.get("DETECTION_URL"), "Detection recording"),
        (env.get("CAMERA_URL"), "Camera recording"),
        (env.get("APK_URL"), "Debug APK"),
        (env.get("BENCHMARK_URL"), "Benchmark APK"),
        (env.get("RUN_URL"), "Run log and reports"),
    ]
    lines += ["", " · ".join(f"[{label}]({url})" for url, label in links if url)]
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    sys.stdout.write(report(sys.argv[1], os.environ))
