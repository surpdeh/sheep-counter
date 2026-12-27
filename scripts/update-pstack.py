#!/usr/bin/env python3
"""Copy pstack's Claude Code build into .claude/.

    python3 scripts/update-pstack.py            # rebuild from the pinned commit
    python3 scripts/update-pstack.py <commit>   # move to another upstream commit

It only removes files that it wrote before (listed in .claude/pstack/files.txt), so
other skills in .claude/skills are left alone. Do not edit the copied files by hand:
add the change to this script.
"""

import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

UPSTREAM = "https://github.com/cursor/plugins"
SUBPATH = "harness/pstack/claude-code"
ROOT = Path(__file__).resolve().parent.parent
CLAUDE = ROOT / ".claude"
MANIFEST = CLAUDE / "pstack" / "files.txt"
PINNED = CLAUDE / "pstack" / "COMMIT"

# Left out: test files for one script (4 MB) and the guide's pictures.
EXCLUDED = ("skills/statechart/scripts/test/", "docs/guide/images/")

# Applied to skills and agents. The adapter is left out because its tables name the
# Cursor paths on purpose.
EVERYWHERE = [
    ("~/.cursor/rules/pstack-models.mdc", ".claude/rules/pstack-models.md"),
    ("~/.cursor/skills/", "~/.claude/skills/"),
    (".cursor/skills/", ".claude/skills/"),
]

# (file, old, new). Each must match, so that an upstream rewording is noticed.
EDITS = [
    ("docs/harness/claude-code.md",
     "`<pstack>` means the folder that holds `skills/` and `docs/`.",
     "pstack is copied into this repository: skills are in `.claude/skills/`, agents in "
     "`.claude/agents/`, and the docs in `.claude/pstack/`. So `<pstack>/skills/` means "
     "`.claude/skills/`, and `<pstack>/docs/` means `.claude/pstack/docs/`."),
    ("docs/harness/claude-code.md", "write `/pstack:<name>`", "write `/<name>`"),
    ("docs/harness/claude-code.md", "`pstack:poteto-agent`, `pstack:comment-sicko`",
     "`poteto-agent`, `comment-sicko`"),
    ("docs/harness/claude-code.md", "`pstack:poteto-agent`", "`poteto-agent`"),
    ("docs/harness/claude-code.md",
     "It holds a Cursor slug. Pass `model` and `effort` on every `Agent` call that spawns "
     "`poteto-agent`, mapped with the Models table, so that slug never reaches the API.",
     "It is `inherit`. Pass `model` and `effort` when the role's line in "
     "`.claude/rules/pstack-models.md` names them."),
    ("docs/harness/claude-code.md", "~/.claude/rules/", ".claude/rules/"),
    ("skills/poteto-help/SKILL.md",
     "There, each command takes a `pstack:` prefix, such as `/pstack:poteto-mode`.",
     "In this repository it is copied into `.claude/`, so commands have no prefix, such "
     "as `/poteto-mode`."),
    ("agents/poteto-agent.md", "is_background: true\nmodel: claude-opus-5-5-xhigh-fast\n",
     "model: inherit\n"),
    ("agents/poteto-agent.md",
     "search `~/.cursor/plugins/` for a file whose path ends in "
     "`skills/poteto-mode/SKILL.md`. If more than one file matches, use the copy whose "
     "`.cursor-plugin/plugin.json` has the highest `version`.",
     "read `.claude/skills/poteto-mode/SKILL.md` at the repository root."),
    ("skills/poteto-mode/scripts/worktree-audit.sh",
     "slug=$(printf '%s' \"$main_wt\" | sed 's#^/##; s#/#-#g')\n"
     'transcripts="$HOME/.cursor/projects/$slug/agent-transcripts"',
     "slug=$(printf '%s' \"$main_wt\" | sed 's#[/.]#-#g')\n"
     'transcripts="$HOME/.claude/projects/$slug"'),
    ("skills/poteto-mode/scripts/worktree-audit.sh",
     "~/.cursor/projects/<slugified-repo-path>/agent-transcripts.",
     "~/.claude/projects/<slugified-repo-path>."),
]

ADAPTER_NOTE = """
## In this repository

- `cursor-team-kit` (`/deslop`, `control-ui`, `control-cli`) is not installed. Skip those steps with the one-line note.
- The model rule is `.claude/rules/pstack-models.md`. `/setup-pstack` rewrites that file.
"""


def target(rel: str) -> str:
    """Where an upstream file or folder goes, relative to .claude/."""
    if rel.split("/")[0] in ("skills", "agents"):
        return rel
    return os.path.normpath(f"pstack/{rel}")


def rewrite_links(text: str, rel: str, source: Path, commit: str) -> str:
    def fix(match: re.Match) -> str:
        link, hash_, anchor = match.group(1).partition("#")
        if not link or "://" in link:
            return match.group(0)
        linked = os.path.normpath(os.path.join(os.path.dirname(rel), link))
        if linked.startswith("..") or not (source / linked).exists():
            return match.group(0)
        if f"{linked}/".startswith(EXCLUDED):
            new = f"{UPSTREAM}/raw/{commit}/{SUBPATH}/{linked}"
        else:
            new = os.path.relpath(target(linked), os.path.dirname(target(rel)) or ".")
            if link.startswith("./") and not new.startswith("."):
                new = f"./{new}"
            if link.endswith("/"):
                new += "/"
        return f"]({new}{hash_}{anchor})"

    return re.sub(r"\]\(([^)\s]+)\)", fix, text)


def convert(text: str, rel: str) -> str:
    for name, old, new in EDITS:
        if name == rel:
            if old not in text:
                sys.exit(f"{rel}: upstream no longer contains {old!r}; update EDITS")
            text = text.replace(old, new)
    if rel.startswith(("skills/", "agents/")):
        for old, new in EVERYWHERE:
            text = text.replace(old, new)
    if rel == "docs/harness/claude-code.md":
        text += ADAPTER_NOTE
    return text


def build(source: Path, commit: str, out: Path) -> list[str]:
    written = []
    for path in sorted(p for p in source.rglob("*") if p.is_file()):
        rel = path.relative_to(source).as_posix()
        if rel.startswith(EXCLUDED):
            continue
        dest = out / target(rel)
        dest.parent.mkdir(parents=True, exist_ok=True)
        data = path.read_bytes()
        try:
            text = data.decode("utf-8")
        except UnicodeDecodeError:
            dest.write_bytes(data)
        else:
            text = convert(text, rel)
            if rel.endswith(".md"):
                text = rewrite_links(text, rel, source, commit)
            dest.write_bytes(text.encode("utf-8"))
        shutil.copymode(path, dest)
        written.append(target(rel))
    missing = {name for name, _, _ in EDITS} - {p.relative_to(source).as_posix() for p in source.rglob("*")}
    if missing:
        sys.exit(f"upstream no longer has {sorted(missing)}; update EDITS")
    (out / "pstack" / "COMMIT").write_text(commit + "\n")
    return sorted(written + ["pstack/COMMIT"])


def fetch(commit: str, into: Path) -> str:
    def git(*args: str) -> str:
        return subprocess.run(["git", "-C", str(into), *args], check=True,
                              capture_output=True, text=True).stdout.strip()

    git("init", "-q")
    git("fetch", "-q", "--depth", "1", UPSTREAM, commit)
    git("checkout", "-q", "FETCH_HEAD")
    return git("rev-parse", "HEAD")


def main() -> None:
    wanted = sys.argv[1] if len(sys.argv) > 1 else PINNED.read_text().strip()
    with tempfile.TemporaryDirectory() as tmp:
        checkout, out = Path(tmp, "upstream"), Path(tmp, "out")
        checkout.mkdir()
        commit = fetch(wanted, checkout)
        # Build everything before touching .claude, so a failure changes nothing.
        written = build(checkout / SUBPATH, commit, out)
        old = MANIFEST.read_text().split("\n") if MANIFEST.exists() else []
        clashes = [f for f in written if f not in old and (CLAUDE / f).exists() and f != "pstack/COMMIT"]
        if clashes:
            sys.exit(f"these files exist and were not written by this script: {clashes}")
        for name in filter(None, old):
            (CLAUDE / name).unlink(missing_ok=True)
        for name in written:
            (CLAUDE / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(out / name, CLAUDE / name)
        MANIFEST.write_text("".join(f"{name}\n" for name in written))
        for folder in sorted((p for p in CLAUDE.rglob("*") if p.is_dir()), reverse=True):
            if not any(folder.iterdir()):
                folder.rmdir()
    print(f"pstack {commit}: {len(written)} files in {CLAUDE.relative_to(ROOT)}/")


if __name__ == "__main__":
    main()
