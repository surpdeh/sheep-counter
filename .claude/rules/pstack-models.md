# pstack model configuration. One line per role. Delete a line to fall back to the skill default.
# `inherit-parent` or `auto` as a value: the role runs on the thread's own model. Alias entries in a panel list still count toward its fan-out.
# Agents doing simple tasks run on Sonnet.
# defaults: 3
# budget: large (xhigh)
feature, refactoring: inherit-parent
bug-fix: inherit-parent
perf-issue: inherit-parent
hillclimb: inherit-parent
judgment and prose: inherit-parent
swarm workers: sonnet high
arena runners: inherit-parent, sonnet high
arena cross-judge pool: sonnet high
interrogate reviewers: inherit-parent, sonnet high
