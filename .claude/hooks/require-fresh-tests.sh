#!/usr/bin/env bash
# PreToolUse(Bash): block `git commit` when Java/Maven sources changed but the test
# reports do not prove a full, green test run happened after those changes.
# Two Maven projects are covered, each against its own reports:
#   - the gateway: src/, pom.xml, checkstyle.xml, spotbugs-exclude.xml
#     → target/surefire-reports, from `./mvnw -DskipFrontend test`;
#   - gatewai-replay (v4 E.1): tools/replay/src/, tools/replay/pom.xml, the
#     datasets/ its ReplayDatasetTest checks, and checkstyle.xml, which it shares
#     → tools/replay/target/surefire-reports, from `./mvnw -f tools/replay/pom.xml test`.
# Exit 2 = block; stderr is shown to the agent.
set -euo pipefail

cmd=$(jq -r '.tool_input.command // ""')
grep -qE '(^|[;&|[:space:]])git[[:space:]]+commit([[:space:]]|$)' <<<"$cmd" || exit 0

cd "${CLAUDE_PROJECT_DIR:-.}"

changed=$(git diff --cached --name-only --diff-filter=ACMR)
# `git add … && git commit` or `git commit -a`: the files are not staged yet when
# this hook runs, so look at the working tree too.
if grep -qE '(^|[;&|[:space:]])git[[:space:]]+add([[:space:]]|$)|(^|[[:space:]])-[a-zA-Z]*a[a-zA-Z]*([[:space:]]|$)|--all' <<<"$cmd"; then
  changed+=$'\n'$(git diff --name-only --diff-filter=ACMR)
  changed+=$'\n'$(git ls-files --others --exclude-standard)
fi

shopt -s nullglob

# $1 = paths that need this project's tests (regex), $2 = its surefire reports,
# $3 = its test sources, $4 = the command that proves them.
require_fresh() {
  local relevant=$1 reports=$2 tests=$3 command=$4
  local newest_src=0 f m r cls

  while IFS= read -r f; do
    [[ -n $f && -f $f ]] || continue
    grep -qE "$relevant" <<<"$f" || continue
    m=$(stat -c %Y "$f")
    (( m > newest_src )) && newest_src=$m
  done <<<"$changed"
  (( newest_src == 0 )) && return 0 # nothing of this project in the commit

  block() {
    echo "Commit blocked: $1" >&2
    echo "Run \`$command\` (full suite, no -Dtest) and commit once it is green." >&2
    exit 2
  }

  local files=("$reports"/TEST-*.xml)
  (( ${#files[@]} > 0 )) || block "no test reports in $reports."

  for r in "${files[@]}"; do
    # Ignore reports left behind by test classes that no longer exist.
    cls=$(basename "$r" .xml); cls=${cls#TEST-}; cls=${cls%%\$*}
    [[ -f $tests/${cls//.//}.java ]] || continue
    (( $(stat -c %Y "$r") >= newest_src )) \
      || block "$reports/$(basename "$r") is older than your changes (tests not re-run, or only a -Dtest subset)."
    grep -qE '(failures|errors)="[1-9]' "$r" && block "$reports/$(basename "$r") reports failures or errors."
  done
  return 0
}

require_fresh '^(src/(main|test)/(java|resources)/|pom\.xml$|checkstyle\.xml$|spotbugs-exclude\.xml$)' \
  target/surefire-reports src/test/java './mvnw -DskipFrontend test'
require_fresh '^(tools/replay/(src/(main|test)/|pom\.xml$)|datasets/|checkstyle\.xml$)' \
  tools/replay/target/surefire-reports tools/replay/src/test/java './mvnw -f tools/replay/pom.xml test'
exit 0
