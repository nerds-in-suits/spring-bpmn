#!/usr/bin/env bash
# Lists the open agent-refine issues, one line per issue: "#N<TAB>verdict<TAB>title".
# Verdicts: "work", "skip: blocked by #A,#B", "skip: waiting for user".
# "skip: waiting for user": the last comment is Claude's and the agent-refine label was not added after it,
# or Claude created the issue already refined and nobody commented yet.
# The user adding the label after Claude's last comment (e.g. relabelling from agent-implement to agent-refine)
# counts as the user's reply.
# Then dumps the prompt data (title, URL, body, comments) of every issue with verdict "work".
# Read-only: it only queries GitHub.
# Needs bash and gh only (JSON is processed with gh's built-in --jq).
# Run from the repository root: bash .claude/skills/agent-refine/candidates.sh
set -euo pipefail

# Comma-separated "#N" of the open issues that block issue $1; empty if none.
blockers() {
  gh api "repos/{owner}/{repo}/issues/$1/dependencies/blocked_by" \
    --jq '[.[] | select(.state == "open") | "#\(.number)"] | join(",")'
}

# Date of the last time label $2 was added to issue $1 (GitHub timeline "labeled" event); empty if never.
# Claude never adds the agent-* labels, so every such event is the user's.
labelled() {
  gh api --paginate "repos/{owner}/{repo}/issues/$1/timeline" \
    --jq ".[] | select(.event == \"labeled\" and .label.name == \"$2\") | .created_at" | sort | tail -n 1
}

# Title, URL, body and comments of issue $1, ready to paste into the agent prompt.
details() {
  gh issue view "$1" --json number,title,url,body,comments --jq '
    "===== #\(.number) \(.title)\nURL: \(.url)\n----- body\n\(.body)\n"
    + ([.comments[] | "----- comment \(.createdAt)\n\(.body)\n"] | join(""))'
}

# One line per issue: number, last comment is Claude's, date of the last comment ("-" if none), created refined by Claude without comments, title.
issues=$(gh issue list --label agent-refine --state open --limit 100 \
  --json number,title,body,comments --jq '
  .[] | [
    .number,
    ((.comments | last | .body // "") | startswith("🤖 Claude:")),
    (.comments | last | .createdAt // "-"),
    ((.comments | length) == 0
      and (.body | startswith("🤖 Claude:"))
      and (.body | test("(?m)^## (Open questions|Implementation plan)"))),
    .title
  ] | map(tostring) | join("\t")')

if [ -z "$issues" ]; then
  echo "no open agent-refine issues"
  exit 0
fi

work=()
while IFS=$'\t' read -r number lastClaude lastComment createdRefined title; do
  blocked=$(blockers "$number")
  if [ -n "$blocked" ]; then
    verdict="skip: blocked by $blocked"
  elif { [ "$lastClaude" = true ] && ! [[ "$(labelled "$number" agent-refine)" > "$lastComment" ]]; } \
      || [ "$createdRefined" = true ]; then
    verdict="skip: waiting for user"
  else
    verdict="work"
    work+=("$number")
  fi
  printf '#%s\t%s\t%s\n' "$number" "$verdict" "$title"
done <<< "$issues"

for number in "${work[@]}"; do
  echo
  details "$number"
done
