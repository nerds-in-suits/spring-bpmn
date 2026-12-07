---
name: agent-implement
description: Fetch all open GitHub issues labelled "agent-implement" and start one agent per issue to solve it, ask questions in the issue, and open a PR that closes it; also start one agent per conflicting PR of those issues to merge origin/main into it. Use when the user runs /agent-implement or asks to work through the agent-implement-labelled issues.
model: claude-sonnet-5-5
---

# Work through `agent-implement`-labelled GitHub issues

Follow the GitHub workflow in `AGENTS.md` (own branch and PR per task, never commit or push to `main`, never merge).

## 1. Collect candidate issues

Run the collection script from the repository root; it only reads from GitHub and needs nothing but bash, git and `gh`:

```text
bash .claude/skills/agent-implement/candidates.sh
```

It prints one line per open `agent-implement` issue, `#N<TAB>verdict<TAB>title`.
After that come a block (`===== PR #P of issue #N`, `URL:`, `Branch:`, `Mergeable:`, and for `follow-up` the PR's comments as `----- PR comment <date> <kind>`) for every `merge` and `follow-up` verdict, and a block (`===== #N title`, `URL:`, `----- body`, `----- comment <date>`) with the prompt data of every issue whose verdict is `work` or `follow-up`.
A PR belongs to an issue when its body closes the issue (`Closes #N`, `Fixes #N`, `Resolves #N`) or its branch is named `.../issue-N-...`.
The verdicts encode these rules, checked in this order; say why an issue was skipped in the final summary:

- `skip: being refined`: only with `--refining N,M`, which the `agent-issues` skill passes for the issues that get a refining agent in the same run; they are implemented in a later run, from their refined description.
- `skip: blocked by #A,#B`: the issue is **blocked by** another issue that is still open (GitHub "Blocked by" relationship). This also applies to follow-ups and merges. Name the blocking issues in the summary.
- `merge PR #P`: the issue's open PR is reported by GitHub as `CONFLICTING` (the script queries `UNKNOWN` once more). Such a PR gets a **merge agent** (section 2b) instead of a follow-up agent for the same issue; do not start both for one branch in the same run.
- `follow-up PR #P`: an open PR exists, but it has unresolved review threads, or the user commented on the issue after the PR's last commit, or on the PR itself (conversation comment, review comment or review body) after its last commit and after Claude's last `🤖 Claude:` reply on the PR. Hand the issue to an agent as a **follow-up** (push to the existing branch, do not open a second PR).
- `skip: open PR #P`: an open PR exists and waits for the user's review.
- `close: merged PR #P`: housekeeping, see section 4.
- `skip: branch <name>`: a branch `feature/issue-<number>-*` / `bugfix/issue-<number>-*` exists on `origin` without a PR.
- `skip: waiting for user`: the last comment on the issue is from Claude (a question was asked) and the user has not replied since. Claude posts as the user's account, so Claude comments start with the prefix `🤖 Claude:`; treat comments starting with it as Claude's.
  Adding the `agent-implement` label after Claude's last comment (GitHub timeline `labeled` event), e.g. relabelling a refined issue from `agent-refine` to `agent-implement`, counts as the user's reply; Claude never adds or removes the `agent-*` labels.
- `work`: start an implementing agent (section 2).

If no issue has the verdict `work`, `follow-up`, `merge` or `close`, report that and stop.

## 2. Start one agent per issue

Spawn one Agent per remaining issue, all in a single message so they run in parallel. Use `subagent_type: "general-purpose"`, `model: "opus"` (Opus 5.5) and `isolation: "worktree"` so each issue gets its own checkout. Do not do the issue work in this session.

The agent's name (the Agent `description`) must start with the issue id: `#N <short title>`, e.g. `#124 REST security`; a follow-up agent is named `#N follow-up PR #P`.

Prompt for each agent (fill in the issue number, title, body, comments, URL from the script's block of the issue; for a follow-up also the PR comments from the script's PR block):

> You are solving GitHub issue #N (<url>) in this repository. Read `CLAUDE.md` / `AGENTS.md` first and follow them, including the GitHub workflow.
>
> Issue title: ...
> Issue body: ...
> Comments so far: ...
> Follow-up only: PR #P (<url>, branch `<branch>`), PR comments so far: ...
>
> 1. `git fetch origin`, then branch from `origin/main` as `bugfix/issue-N-<slug>` (bug) or `feature/issue-N-<slug>` (feature). If this is a follow-up, check out the existing branch instead, and work on or answer each user comment on the PR and the issue that came after Claude's last reply: push fixes to the existing branch (no second PR) and answer with `gh pr comment P --body "🤖 Claude: ..."`.
> 2. Solve the task or bug. Keep the change scoped to the issue. Run `mvn clean install` and make sure it passes; add or update tests where it makes sense.
>    Follow the "Documentation rules" in `AGENTS.md`: behaviour goes in Javadoc; touch only the doc lines of your change (your element's row and details bullet in `docs/bpmn-support.md`, your type's or property's line in `ARCHITECTURE.md`); one sentence per line; insert new bullets and rows alphabetically; never reflow lines you do not change; gaps are issues, not doc text.
>    Before pushing, `git fetch origin` and merge `origin/main` into the branch, resolve conflicts and run `mvn clean install` again.
> 3. If the issue is ambiguous, or you need a decision or feedback, **do not guess**: post a comment with `gh issue comment N --body "🤖 Claude: <question>"`, make no PR for the unclear part, and stop. The user answers in the issue.
> 4. Otherwise commit (commit message ends with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`), `git push -u origin HEAD`, and open a PR with `gh pr create`. The PR body must contain `Closes #N` so GitHub closes the issue when the user merges it, and end with `🤖 Generated with [Claude Code](https://claude.com/claude-code)`.
> 5. Comment on the issue with the PR link, prefixed `🤖 Claude:`.
> 6. Never merge the PR and never close the issue yourself; the user reviews and merges in the GitHub web UI.
> 7. Never add or remove labels on any existing issue; only the user labels issues. Only when you create an issue, label it `claude` (always), `bug` if it is a bug and `UI` if it is UI related, and no other label.
>
> Report back in a few lines: PR URL, or the question you asked, or why you stopped.

## 2b. Start one merge agent per conflicting PR

In the same message as the issue agents, spawn one Agent per conflicting PR (`subagent_type: "general-purpose"`, `model: "opus"`, `isolation: "worktree"`).
Name it after the issue as well: `#N merge PR #P`.

Prompt for each merge agent (fill in the PR number, URL, branch and issue number from the script's PR block):

> PR #P (<url>, branch `<branch>`, issue #N) conflicts with `main`. Read `CLAUDE.md` / `AGENTS.md` first and follow them.
>
> 1. `git fetch origin`, check out `<branch>` and make sure it equals `origin/<branch>` (reset a stale local branch only if it has no commits that are missing on `origin/<branch>`).
> 2. `git merge origin/main`. Resolve every conflict so that both sides' intent survives: keep what `main` added and re-apply the PR's change on top. For docs, follow the "Documentation rules" in `AGENTS.md`; usually take `main`'s lines and re-add the PR's own lines. Do not change behaviour beyond what the merge needs.
> 3. Run `mvn clean install` and make sure it passes (quality checks included); fix what the merge broke.
> 4. Commit the merge (message `Merge origin/main into <branch>`, ending with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`) and `git push`. Never force-push, never merge the PR.
> 5. If a conflict needs a design decision, do not guess: comment on the PR with `gh pr comment P --body "🤖 Claude: <question>"`, push nothing, and stop.
>
> Report back in a few lines: what conflicted, how you resolved it, and the result of `gh pr view P --json mergeable`.

## 3. Report

When the agents finish, give the user one line per issue and per merged PR: number, title, outcome (PR link, conflicts resolved, question asked, skipped, or failed).

## 4. Housekeeping on each run

Issues close automatically via `Closes #N` when the user merges the PR. If an open `agent-implement` issue has a **merged** PR that did not close it (verdict `close: merged PR #P`), close it with `gh issue close N --comment "🤖 Claude: closed, fixed by <PR url>"`. Only do this for PRs that are actually merged (`gh pr view <n> --json mergedAt`).
