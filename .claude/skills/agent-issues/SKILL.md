---
name: agent-issues
description: Run the agent-refine and the agent-implement skill in parallel, and aggregate both reports into one. Use when the user runs /agent-issues or asks to work through both the agent-refine- and the agent-implement-labelled issues.
model: claude-sonnet-5-5
---

# Work through `agent-refine`- and `agent-implement`-labelled GitHub issues

This skill adds no rules of its own; it only runs the two skills below side by side and combines their reports.

## 0. Collect the work of both skills

Run the two collection scripts from the repository root, one after the other; they only read from GitHub:

```text
bash .claude/skills/agent-refine/candidates.sh
bash .claude/skills/agent-implement/candidates.sh --refining N,M
```

Pass `--refining` the numbers of all issues with verdict `work` in the output of the first script (leave the option out if there are none).
Those issues get a refining agent in this run, so the second script gives them the verdict `skip: being refined` even if they also carry the `agent-implement` label; they are implemented in a later run, from their refined description.
The output format and verdicts are described in section 1 of the respective skill.
If neither script reports an issue with a verdict other than `skip: ...`, report the two verdict lists in one combined report (section 2) and stop.

## 1. Start all agents at once

Read the `agent-refine` and the `agent-implement` skill, and follow both, with these changes:

- Use the script output from section 0 instead of running the scripts again.
- Spawn the refining agents (`agent-refine` section 2), the implementing agents (`agent-implement` section 2) and the merge agents (`agent-implement` section 2b) together in a single message, so they all run in parallel.
- Do the housekeeping of `agent-implement` section 4 while they run.

Wait until all agents have finished; keep each skill's report and do not show them to the user yet.

## 2. Report

Give the user one combined report with two sections, `Refined` and `Implemented`, each holding the lines of the corresponding skill's report (one line per issue or merged PR: number, title, outcome).
If a skill found nothing to do, say so in one line in its section.
End with a short list of the issues that now wait for the user (questions asked, PRs to review).
