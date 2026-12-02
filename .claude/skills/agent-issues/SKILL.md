---
name: agent-issues
description: Run the agent-refine skill and then the agent-implement skill, and aggregate both reports into one. Use when the user runs /agent-issues or asks to work through both the agent-refine- and the agent-implement-labelled issues.
---

# Work through `agent-refine`- and `agent-implement`-labelled GitHub issues

This skill adds no rules of its own; it only runs the two skills below and combines their reports.

## 0. Collect the work of both skills

Run both collection scripts up front, as two parallel tool calls from the repository root; they only read from GitHub:

```text
bash .claude/skills/agent-refine/candidates.sh
bash .claude/skills/agent-implement/candidates.sh
```

Their output format and verdicts are described in section 1 of the respective skill.
If neither script reports an issue with a verdict other than `skip: ...`, report the two verdict lists in one combined report (section 3) and stop.

## 1. Run `agent-refine`

Invoke the `agent-refine` skill and follow it completely, including waiting for all of its agents to finish.
Use the output of its script from section 0 instead of running the script again.
Keep its report; do not show it to the user yet.

## 2. Run `agent-implement`

Then invoke the `agent-implement` skill and follow it completely, including its housekeeping and waiting for all of its agents to finish.
Run it after `agent-refine` so that an issue carrying both labels is implemented from its refined description.
If section 1 started agents, run its script again, because the refined descriptions change the prompt data; otherwise use the output from section 0.
Keep its report as well.

## 3. Report

Give the user one combined report with two sections, `Refined` and `Implemented`, each holding the lines of the corresponding skill's report (one line per issue or merged PR: number, title, outcome).
If a skill found nothing to do, say so in one line in its section.
End with a short list of the issues that now wait for the user (questions asked, PRs to review).
