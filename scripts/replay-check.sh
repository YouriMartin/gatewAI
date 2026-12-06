#!/usr/bin/env bash
# Replays datasets/replay-v1.jsonl against the quickstart on the mock preset and
# checks what the architecture guarantees (v4 E.1).
#
#   GATEWAI_IMAGE=gatewai:ci scripts/replay-check.sh
#
# Starts docker-compose.quickstart.yml from a scratch directory (so no local
# .env leaks in) with the per-client rate limit raised, builds gatewai-replay,
# runs it with the demo admin key, then asserts, from summary.json:
#   - every request the dataset describes was sent, and answered 2xx;
#   - every exact repeat (exact-repeat, rag-repeat) was a HIT;
#   - no request judged NO in the four categories conversation scoping covers
#     (ADR 0014) was a HIT: a different history, system prompt, per-user data or
#     long-prompt tail is a different cache scope or an exact-match miss;
#   - in a long conversation, every turn from the third on BYPASSed with
#     HISTORY_TOO_LONG, and the first two did not (counted per step);
#   - every scripted tool round trip completed through pass-through.
# Paraphrase and cross-lingual hit rates depend on the embedding model and the
# threshold, not on the architecture: they are reported, never asserted.
#
# The report lands in $REPLAY_OUT (default target/replay/check) and is kept.
# Everything the script starts is removed on exit.
set -uo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export GATEWAI_IMAGE="${GATEWAI_IMAGE:?set GATEWAI_IMAGE to the image under test}"
export GATEWAI_PORT="${GATEWAI_PORT:-18080}"
export GATEWAI_RATELIMIT_REQUESTSPERMINUTE=6000
OUT="${REPLAY_OUT:-$REPO_ROOT/target/replay/check}"
DEMO_KEY=gw_quickstart-demo-key
# The checked stack must not inherit a preset or a key from the caller's shell.
unset GATEWAI_PRESET GATEWAI_ADMIN_API_KEY GATEWAI_MODEL_SMALL GATEWAI_MODEL_MEDIUM GATEWAI_MODEL_LARGE

command -v jq > /dev/null || { echo "replay-check.sh needs jq"; exit 1; }

failures=0
pass() { printf '  \033[32mPASS\033[0m %s\n' "$1"; }
fail() { printf '  \033[31mFAIL\033[0m %s\n' "$1"; failures=$((failures + 1)); }

WORK="$(mktemp -d)"
cp "$REPO_ROOT/docker-compose.quickstart.yml" "$WORK/"
compose() { (cd "$WORK" && docker compose -p gatewai-replay-check -f docker-compose.quickstart.yml "$@"); }
cleanup() {
  if [ "$failures" -gt 0 ]; then
    printf '\n--- gateway log (last 100 lines) ---\n'
    compose logs --tail 100 gateway 2>&1
  fi
  compose down -v > /dev/null 2>&1
  rm -rf "$WORK"
}
trap cleanup EXIT

printf '\n\033[1m%s\033[0m\n' "Replay of datasets/replay-v1.jsonl on $GATEWAI_IMAGE (mock preset)"

(cd "$REPO_ROOT" && ./mvnw -q -B -f tools/replay/pom.xml -DskipTests package) \
  || { fail "gatewai-replay does not build"; exit 1; }
compose up -d --wait > /dev/null 2>&1 || { fail "the quickstart did not start"; exit 1; }
pass "quickstart up on port $GATEWAI_PORT"

rm -rf "$OUT"
(cd "$REPO_ROOT" && java -jar tools/replay/target/gatewai-replay.jar \
  --base-url "http://127.0.0.1:$GATEWAI_PORT/v1" --api-key "$DEMO_KEY" --admin-key "$DEMO_KEY" \
  --commit "$(git -C "$REPO_ROOT" rev-parse --short HEAD 2> /dev/null || echo unknown)" \
  --config "quickstart, mock preset, rate limit $GATEWAI_RATELIMIT_REQUESTSPERMINUTE/min, fresh volume" \
  --out "$OUT" --quiet) || { fail "the replay did not complete"; exit 1; }
SUMMARY="$OUT/summary.json"

check() { # $1 = label, $2 = jq expression that must be true
  if jq -e "$2" "$SUMMARY" > /dev/null; then pass "$1"; else fail "$1"; fi
}
category() { jq -c ".categories[\"$1\"]" "$SUMMARY"; }

check "every request answered 2xx ($(jq .ok "$SUMMARY")/$(jq .requests "$SUMMARY"))" '.failed == 0'
check "every request the dataset describes was sent ($(jq .not_sent "$SUMMARY") not sent)" '.not_sent == 0'
for c in exact-repeat rag-repeat; do
  check "$c: every repeat is a HIT $(category "$c")" \
    ".categories[\"$c\"] | .judged_yes_hits == .judged_yes and .judged_yes > 0"
done
for c in follow-up-collision system-prompt-collision end-user-collision template-prefix; do
  check "$c: no cross-context hit $(category "$c")" \
    ".categories[\"$c\"] | .judged_no_hits == 0 and .judged_no > 0"
done
check "long-conversation: turns 3+ BYPASS (HISTORY_TOO_LONG), turns 1-2 do not $(jq -c '.categories["long-conversation"].steps' "$SUMMARY")" \
  '.categories["long-conversation"].steps | has("3") and (to_entries | all(.[];
     if (.key | tonumber) >= 3
     then .value.bypass == .value.requests and .value.cache_reasons.HISTORY_TOO_LONG == .value.requests
     else .value.bypass == 0 end))'
check "tool calling: every round trip completed $(jq -c .tool_calling "$SUMMARY")" \
  '.tool_calling | .round_trips > 0 and .completed == .round_trips and .ok == .requests'

printf '\nReported, not asserted: cross-context %s, same-context %s\n' \
  "$(jq -c .cross_context "$SUMMARY")" "$(jq -c .same_context "$SUMMARY")"
printf 'Report: %s\n' "$OUT/report.md"

if [ "$failures" -gt 0 ]; then
  printf '\n%d check(s) failed\n' "$failures"
  exit 1
fi
printf '\nAll checks passed\n'
