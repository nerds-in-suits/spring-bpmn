#!/usr/bin/env bash
# Lists the open agent-implement issues, one line per issue: "#N<TAB>verdict<TAB>title".
# Verdicts, checked in this order:
#   "skip: being refined"     it is listed in --refining: it gets a refining agent in the same run,
#                             and is implemented in a later run from its refined description.
#   "skip: blocked by #A,#B"  an open issue blocks it (GitHub "Blocked by").
#   "merge PR #P"             its open PR conflicts with main.
#   "follow-up PR #P"         its open PR has unresolved review threads, or the user commented on the issue after the PR's last commit,
#                             or on the PR itself (conversation, review comment, review body) after its last commit and Claude's last PR reply.
#   "skip: open PR #P"        its open PR waits for review.
#   "close: merged PR #P"     a merged PR references it, but the issue is still open (housekeeping).
#   "skip: branch <name>"     a branch feature/issue-N-* or bugfix/issue-N-* exists on origin without a PR.
#   "skip: waiting for user"  the last comment is Claude's, and the agent-implement label was not added after it;
#                             the user adding the label after Claude's last comment (e.g. relabelling a refined issue
#                             from agent-refine to agent-implement) counts as the user's reply.
#   "work"                    start an implementing agent.
# Then dumps the prompt data (title, URL, body, comments) of every issue with verdict "work" or "follow-up",
# and the PR data (URL, branch, and for "follow-up" the PR's comments) of every "merge" and "follow-up" verdict.
# Read-only: it only queries GitHub.
# Needs bash, git and gh only (JSON is processed with gh's built-in --jq).
# Run from the repository root: bash .claude/skills/agent-implement/candidates.sh [--refining N,M]
# --refining takes the comma-separated issue numbers ("#" optional) with verdict "work" in the agent-refine script.
set -euo pipefail

refining=","
if [ "${1:-}" = --refining ]; then
  refining=",$(printf '%s' "${2:-}" | tr -d '# '),"
elif [ $# -gt 0 ]; then
  echo "usage: $0 [--refining N,M]" >&2
  exit 2
fi

# Comma-separated "#N" of the open issues that block issue $1; empty if none.
blockers() {
  gh api "repos/{owner}/{repo}/issues/$1/dependencies/blocked_by" \
    --jq '[.[] | select(.state == "open") | "#\(.number)"] | join(",")'
}

# PRs of issue $1, newest first: PRs whose body closes it ("Closes #N", "Fixes #N", "Resolves #N")
# or whose branch is named "issue-N-"; a mere mention of "#N" does not count.
# One line per PR: number, state, mergeable, branch, URL.
prs() {
  gh pr list --state all --search "$1 in:body" --limit 20 \
    --json number,state,mergeable,body,headRefName,url --jq "
    .[] | select((.body | test(\"(?i)(^|[^a-z])(close[sd]?|fix(e[sd])?|resolve[sd]?):? #$1([^0-9]|\$)\"))
        or (.headRefName | test(\"/issue-$1-\")))
      | [.number, .state, .mergeable, .headRefName, .url]
      | map(tostring) | join(\"\t\")"
}

# Number of unresolved review threads of PR $1.
unresolved() {
  gh api graphql -F owner='{owner}' -F repo='{repo}' -F n="$1" -f query='
    query($owner: String!, $repo: String!, $n: Int!) {
      repository(owner: $owner, name: $repo) {
        pullRequest(number: $n) { reviewThreads(first: 100) { nodes { isResolved } } }
      }
    }' --jq '[.data.repository.pullRequest.reviewThreads.nodes[] | select(.isResolved | not)] | length'
}

# Comments on PR $1 (conversation comments, review comments, non-empty review bodies), oldest first,
# piped through the jq filter $2; each comment is {date, claude, kind, body}.
prcomments() {
  gh api graphql -F owner='{owner}' -F repo='{repo}' -F n="$1" -f query='
    query($owner: String!, $repo: String!, $n: Int!) {
      repository(owner: $owner, name: $repo) {
        pullRequest(number: $n) {
          comments(last: 100) { nodes { createdAt body } }
          reviews(last: 100) {
            nodes { submittedAt state body comments(first: 100) { nodes { createdAt body path line originalLine } } }
          }
        }
      }
    }' --jq '.data.repository.pullRequest
    | [(.comments.nodes[] | {date: .createdAt, kind: "conversation", body}),
       (.reviews.nodes[] | select(.body != "") | {date: .submittedAt, kind: "review \(.state)", body}),
       (.reviews.nodes[].comments.nodes[]
         | {date: .createdAt, kind: "review comment \(.path):\(.line // .originalLine)", body})]
    | map(. + {claude: (.body | startswith("🤖 Claude:"))}) | sort_by(.date) | '"$2"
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

# One line per issue: number, last comment is Claude's, date of the last comment ("-" if none),
# date of the last comment that is not Claude's ("-" if none), title.
# No field may be empty: read collapses consecutive tabs.
issues=$(gh issue list --label agent-implement --state open --limit 100 \
  --json number,title,comments --jq '
  .[] | [
    .number,
    ((.comments | last | .body // "") | startswith("🤖 Claude:")),
    (.comments | last | .createdAt // "-"),
    ([.comments[] | select(.body | startswith("🤖 Claude:") | not)] | last | .createdAt // "-"),
    .title
  ] | map(tostring) | join("\t")')

if [ -z "$issues" ]; then
  echo "no open agent-implement issues"
  exit 0
fi

branches=$(git ls-remote --heads origin 'refs/heads/feature/issue-*' 'refs/heads/bugfix/issue-*' | sed 's#.*refs/heads/##')

work=()
prInfo=()
while IFS=$'\t' read -r number lastClaude lastComment lastHuman title; do
  verdict=""
  blocked=""
  if [[ "$refining" == *",$number,"* ]]; then
    verdict="skip: being refined"
  else
    blocked=$(blockers "$number")
  fi
  if [ -n "$blocked" ]; then
    verdict="skip: blocked by $blocked"
  fi

  references=""
  if [ -z "$verdict" ]; then
    references=$(prs "$number")
  fi

  open=$(printf '%s\n' "$references" | awk -F'\t' '$2 == "OPEN"' | head -n 1)
  if [ -z "$verdict" ] && [ -n "$open" ]; then
    IFS=$'\t' read -r pr _ mergeable branch url <<< "$open"
    lastCommit=$(gh pr view "$pr" --json commits --jq '.commits | last | .committedDate // ""')
    if [ "$mergeable" = UNKNOWN ]; then
      sleep 5
      mergeable=$(gh pr view "$pr" --json mergeable --jq .mergeable)
    fi
    if [ "$mergeable" = CONFLICTING ]; then
      verdict="merge PR #$pr"
    else
      # Date of the user's last PR comment after Claude's last PR comment; "-" if none.
      prHuman=$(prcomments "$pr" '(map(select(.claude)) | last | .date // "") as $c
        | map(select((.claude | not) and .date > $c)) | last | .date // "-"')
      if [ "$(unresolved "$pr")" != 0 ] || [[ "$prHuman" > "$lastCommit" ]] \
          || { [ "$lastClaude" = false ] && [[ "$lastHuman" > "$lastCommit" ]]; }; then
        verdict="follow-up PR #$pr"
        work+=("$number")
      else
        verdict="skip: open PR #$pr"
      fi
    fi
    if [ "$mergeable" = CONFLICTING ]; then
      prInfo+=("$(printf '===== PR #%s of issue #%s\nURL: %s\nBranch: %s\nMergeable: %s' "$pr" "$number" "$url" "$branch" "$mergeable")")
    elif [ "${verdict#follow-up}" != "$verdict" ]; then
      prInfo+=("$(printf '===== PR #%s of issue #%s\nURL: %s\nBranch: %s\nMergeable: %s\n%s' "$pr" "$number" "$url" "$branch" "$mergeable" \
        "$(prcomments "$pr" 'map("----- PR comment \(.date) \(.kind)\n\(.body | gsub("\r"; ""))\n") | join("")')")")
    fi
  fi

  merged=$(printf '%s\n' "$references" | awk -F'\t' '$2 == "MERGED" { print $1 }' | head -n 1)
  if [ -z "$verdict" ] && [ -n "$merged" ]; then
    verdict="close: merged PR #$merged"
  fi

  branch=$(printf '%s\n' "$branches" | grep -E "^(feature|bugfix)/issue-$number-" | head -n 1 || true)
  if [ -z "$verdict" ] && [ -n "$branch" ]; then
    verdict="skip: branch $branch"
  fi

  if [ -z "$verdict" ] && [ "$lastClaude" = true ] \
      && ! [[ "$(labelled "$number" agent-implement)" > "$lastComment" ]]; then
    verdict="skip: waiting for user"
  fi

  if [ -z "$verdict" ]; then
    verdict="work"
    work+=("$number")
  fi
  printf '#%s\t%s\t%s\n' "$number" "$verdict" "$title"
done <<< "$issues"

for info in "${prInfo[@]}"; do
  echo
  echo "$info"
done
for number in "${work[@]}"; do
  echo
  details "$number"
done
