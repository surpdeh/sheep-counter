#!/usr/bin/env python3
"""Say whether a GitHub Actions run has to test the app on the emulator.

  needs_emulator.py BASE HEAD

BASE is the commit before the change and HEAD is the checked-out commit. Prints `needed=true` or `needed=false`, then
`reason=...`, for $GITHUB_OUTPUT. The emulator can be skipped in two cases:

1. The change touches only files that the emulator tests never read.
2. HEAD is a merge of a pull request that already held all of BASE, and the emulator passed on that pull request.
   The merged files are then exactly the tested ones.

Any doubt or error means that the emulator is needed. Case 2 needs GITHUB_REPOSITORY and GH_TOKEN.
"""

import fnmatch
import json
import os
import subprocess
import sys

# A file that matches none of these needs the emulator, so a new folder is tested until someone lists it here.
# `*` also matches `/`.
UNRELATED = [
    "*.md",
    "LICENSE",
    "backend/*",
    "docs/*",
    ".claude/agents/*",
    ".claude/pstack/*",
    ".claude/rules/*",
    ".github/ISSUE_TEMPLATE/*",
    ".github/dependabot.yml",
    ".github/workflows/benchmark-apk.yml",
    ".github/workflows/dataset.yml",
    ".github/workflows/feedback-service.yml",
    ".github/workflows/live-emulator.yml",
    ".github/workflows/prune-artifacts.yml",
    ".github/workflows/release.yml",
    "scripts/*dataset*",
    "scripts/*labels*",
    "scripts/*prune_artifacts*",
    "scripts/*review*",
    "scripts/live-emulator.sh",
    "scripts/update-pstack.py",
]
# Its Markdown files hold the commands that the emulator runs.
FEATURE_MAP = ".claude/skills/verify-sheep-counter/"
# A run on main saves the emulator snapshot that every pull request starts from.
WORKFLOW = ".github/workflows/build.yml"


def is_related(path):
    if path.startswith(FEATURE_MAP):
        return True
    return not any(fnmatch.fnmatchcase(path, pattern) for pattern in UNRELATED)


def git(*args):
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True).stdout


def api(path):
    return json.loads(subprocess.run(["gh", "api", path], check=True, capture_output=True, text=True).stdout)


def tested_pull_request_commit(base, head):
    """The pull request's commit whose files are exactly those of the merge HEAD, or None."""
    parents = git("rev-list", "--parents", "-n", "1", head).split()[1:]
    if len(parents) != 2 or parents[0] != git("rev-parse", base).strip():
        return None
    is_up_to_date = subprocess.run(["git", "merge-base", "--is-ancestor", *parents]).returncode == 0
    is_unchanged = git("rev-parse", f"{head}^{{tree}}") == git("rev-parse", f"{parents[1]}^{{tree}}")
    return parents[1] if is_up_to_date and is_unchanged else None


def emulator_passed(repo, commit):
    runs = api(f"repos/{repo}/actions/workflows/build.yml/runs?head_sha={commit}&event=pull_request")["workflow_runs"]
    return any(
        job["name"] == "emulator" and job["conclusion"] == "success"
        for run in runs
        for job in api(f"repos/{repo}/actions/runs/{run['id']}/jobs?per_page=100")["jobs"]
    )


def decide(base, head, repo):
    """Return (whether the emulator is needed, why)."""
    try:
        # Without -z, git quotes unusual names. Without --no-renames, it leaves out where a file came from.
        changed = [path for path in git("diff", "--name-only", "--no-renames", "-z", base, head).split("\0") if path]
        related = [path for path in changed if is_related(path)]
        if not related:
            return False, "the change touches nothing that the emulator tests"
        if WORKFLOW not in related:
            commit = tested_pull_request_commit(base, head)
            if commit and emulator_passed(repo, commit):
                return False, f"the emulator passed on the same files in the pull request, at {commit[:7]}"
        return True, "the change can affect the app"
    except (subprocess.CalledProcessError, OSError, ValueError, KeyError) as error:
        print(f"{error}\n{getattr(error, 'stderr', '')}", file=sys.stderr)
        return True, "it could not be worked out whether the change affects the app"


if __name__ == "__main__":
    needed, reason = decide(sys.argv[1], sys.argv[2], os.environ.get("GITHUB_REPOSITORY", ""))
    print(f"needed={str(needed).lower()}\nreason={reason}")
