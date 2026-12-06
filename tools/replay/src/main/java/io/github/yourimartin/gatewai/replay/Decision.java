package io.github.yourimartin.gatewai.replay;

import tools.jackson.databind.JsonNode;

/**
 * What gatewAI recorded about one request, pulled from
 * {@code GET /v1/admin/decisions/{id}} after the run. Only the fields the report
 * uses; the full trace stays one call away, under the request's id.
 *
 * @param cacheOutcome          {@code HIT}, {@code MISS} or {@code BYPASS}, as persisted
 * @param cacheReason           why a lookup was not plain ({@code HISTORY_TOO_LONG}…); null if plain
 * @param similarity            best candidate's similarity; null when no lookup ran or it found
 *                              no candidate
 * @param threshold             the threshold in force; null when no lookup ran
 * @param originCorrelationId   on a hit, the request whose answer was served
 * @param routingReason         {@code MATCH}, {@code PASSTHROUGH_DEFAULT}…; null on a hit
 * @param chosenTier            the tier the router chose; null on a hit
 * @param chosenModel           the registry id the router chose; null on a hit
 * @param conversationRouting   {@code STICKY}, {@code UPGRADED}, {@code FIRST_TURN_FLOOR}; null otherwise
 */
record Decision(String cacheOutcome, String cacheReason, Double similarity, Double threshold,
                String originCorrelationId, String routingReason, String chosenTier,
                String chosenModel, String conversationRouting) {

  /**
   * Reads the decision as served. gatewAI records a {@code 0} similarity and
   * threshold on a {@code BYPASS}, and a {@code 0} similarity on a miss that found
   * no candidate ({@code CacheDecisionTracer}). Both mean "nothing", so both become
   * null here. Copied as {@code 0.0}, they would read as measured zero similarity.
   */
  static Decision from(JsonNode body) {
    JsonNode cache = body.path("cache");
    JsonNode routing = body.path("routing");
    String outcome = Json.text(cache.path("outcome"));
    boolean lookedUp = !"BYPASS".equals(outcome);
    Double similarity = Json.number(cache.path("similarityScore"));
    boolean noCandidate = similarity != null && Double.compare(similarity, 0.0) == 0
        && Json.number(cache.path("runnerUpScore")) == null && Json.text(cache.path("matchedEntryId")) == null;
    return new Decision(
        outcome,
        Json.text(cache.path("reason")),
        lookedUp && !noCandidate ? similarity : null,
        lookedUp ? Json.number(cache.path("threshold")) : null,
        Json.text(cache.path("originCorrelationId")),
        Json.text(routing.path("decisionReason")),
        Json.text(routing.path("chosenTier")),
        Json.text(routing.path("chosenModelId")),
        Json.text(routing.path("conversationRouting")));
  }

  /** True when the router sent the request down the pass-through path (ADR 0016). */
  boolean passThrough() {
    return routingReason != null && routingReason.startsWith("PASSTHROUGH");
  }
}
