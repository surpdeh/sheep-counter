#!/usr/bin/env python3
"""Delete GitHub Actions files that nobody needs any more, to save storage.

  prune_artifacts.py BRANCH RUN_ID    what build run RUN_ID replaces
  prune_artifacts.py BRANCH           everything from the branch's pull request, which has closed

With RUN_ID, it looks at earlier runs of the build workflow on the same branch. An artifact goes only when RUN_ID
uploaded one of the same kind, so a run that skipped the emulator keeps the last emulator proof.
Needs GITHUB_REPOSITORY and GH_TOKEN.
"""

import json
import os
import re
import subprocess
import sys
import urllib.parse


def kind(name):
    """The name without the commit, so that APKs of two commits are the same kind."""
    return re.sub(r"^(sheep-counter-)[0-9a-f]{7}-", r"\1", name)


def replaced(artifacts, new_names):
    new_kinds = {kind(name) for name in new_names}
    return [artifact for artifact in artifacts if kind(artifact["name"]) in new_kinds]


def runs_to_prune(runs, repo, before=None):
    """A fork can have a branch of the same name, and a newer run can finish first. Neither is touched."""
    return [
        run["id"]
        for run in runs
        if (run["head_repository"] or {}).get("full_name") == repo and (before is None or run["id"] < before)
    ]


def gh(*args):
    return subprocess.run(["gh", "api", *args], check=True, capture_output=True, text=True).stdout


def main(branch, run_id=None):
    repo = os.environ["GITHUB_REPOSITORY"]
    root = f"repos/{repo}/actions"

    def runs_of(path, **query):
        query = urllib.parse.urlencode({"branch": branch, "per_page": 100, **query})
        return json.loads(gh(f"{root}/{path}?{query}"))["workflow_runs"]

    def artifacts_of(run):
        return json.loads(gh(f"{root}/runs/{run}/artifacts?per_page=100"))["artifacts"]

    if run_id is None:
        # A benchmark APK comes from a run that someone started by hand, so it stays.
        old = [(run, artifacts_of(run)) for run in runs_to_prune(runs_of("runs", event="pull_request"), repo)]
    else:
        new_names = [artifact["name"] for artifact in artifacts_of(run_id)]
        runs = runs_to_prune(runs_of("workflows/build.yml/runs"), repo, before=run_id)
        old = [(run, replaced(artifacts_of(run), new_names)) for run in runs]
    for run, artifacts in old:
        for artifact in artifacts:
            gh("-X", "DELETE", f"{root}/artifacts/{artifact['id']}")
            print(f"Deleted {artifact['name']} of run {run}, {artifact['size_in_bytes'] / 1e6:.1f} MB")


if __name__ == "__main__":
    main(sys.argv[1], *map(int, sys.argv[2:3]))
