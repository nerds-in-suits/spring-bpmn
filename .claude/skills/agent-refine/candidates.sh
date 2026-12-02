#!/usr/bin/env bash
# Lists the open agent-refine issues, one line per issue: "#N<TAB>verdict<TAB>title".
# Verdicts: "work", "skip: blocked by #A,#B", "skip: waiting for user".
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

# Title, URL, body and comments of issue $1, ready to paste into the agent prompt.
details() {
  gh issue view "$1" --json number,title,url,body,comments --jq '
    "===== #\(.number) \(.title)\nURL: \(.url)\n----- body\n\(.body)\n"
    + ([.comments[] | "----- comment \(.createdAt)\n\(.body)\n"] | join(""))'
}

# One line per issue: number, last comment is Claude's, created refined by Claude without comments, title.
issues=$(gh issue list --label agent-refine --state open --limit 100 \
  --json number,title,body,comments --jq '
  .[] | [
    .number,
    ((.comments | last | .body // "") | startswith("🤖 Claude:")),
    ((.comments | length) == 0
      and (.body | startswith("🤖 Claude:"))
      and (.body | test("(?m)^## (Open questions|Acceptance criteria|Implementation plan)"))),
    .title
  ] | map(tostring) | join("\t")')

if [ -z "$issues" ]; then
  echo "no open agent-refine issues"
  exit 0
fi

work=()
while IFS=$'\t' read -r number lastClaude createdRefined title; do
  blocked=$(blockers "$number")
  if [ -n "$blocked" ]; then
    verdict="skip: blocked by $blocked"
  elif [ "$lastClaude" = true ] || [ "$createdRefined" = true ]; then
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
