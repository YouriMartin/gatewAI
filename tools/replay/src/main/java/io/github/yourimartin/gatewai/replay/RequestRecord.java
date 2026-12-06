package io.github.yourimartin.gatewai.replay;

import java.time.Instant;

/**
 * One request the replay sent, and what came back: one row of {@code requests.csv}.
 *
 * @param sequence         send order across the run, from 1: the order the first attempts left
 * @param itemIndex        the item's position in the dataset, from 0
 * @param itemId           the item's id
 * @param step             {@code 1}, {@code 2}… for a conversation's turns, {@code tool} for
 *                         the second leg of a tool round trip, {@code 1} otherwise
 * @param category         the item's category
 * @param language         the item's language; null when not stated
 * @param judgment         the item's judgment, on its <b>last</b> request only; null elsewhere
 * @param hasTools         the request declared tools
 * @param requestId        the {@code X-Request-Id} sent, which gatewAI keeps as its correlation id
 * @param startedAt        when the first attempt left
 * @param exchange         what the target answered
 * @param model            the {@code model} of the answer's body; null when there is none
 * @param finishReason     the first choice's finish reason; null when there is none
 * @param toolCall         the first choice is a tool call
 * @param promptTokens     {@code usage.prompt_tokens}; null when not reported
 * @param completionTokens {@code usage.completion_tokens}; null when not reported
 * @param decision         what gatewAI recorded; null until pulled, or when it cannot be
 * @param decisionProblem  why there is no decision when one was asked for; null otherwise
 */
record RequestRecord(int sequence, int itemIndex, String itemId, String step, String category,
                     String language, DatasetItem.Judgment judgment, boolean hasTools,
                     String requestId, Instant startedAt, Target.Exchange exchange, String model,
                     String finishReason, boolean toolCall, Long promptTokens,
                     Long completionTokens, Decision decision, String decisionProblem) {

  RequestRecord withDecision(Decision pulled, String problem) {
    return new RequestRecord(sequence, itemIndex, itemId, step, category, language, judgment,
        hasTools, requestId, startedAt, exchange, model, finishReason, toolCall, promptTokens,
        completionTokens, pulled, problem);
  }

  boolean ok() {
    return exchange.ok();
  }

  /** The cache outcome the response header carried; null on a target that sends none. */
  String cache() {
    return exchange.cache();
  }

  boolean hit() {
    return "HIT".equals(exchange.cache());
  }
}
