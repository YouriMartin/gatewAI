package io.github.yourimartin.gatewai.domain.model.llm;

/**
 * Result of an LLM call.
 *
 * @param cacheHit {@code true} when the response was served from the semantic
 *     cache instead of a real inference. On a hit the token counts are the
 *     original (replayed) values, but no model was actually invoked.
 * @param cacheOutcome what the cache did — {@code HIT}, {@code MISS} or
 *     {@code BYPASS} — for the {@code X-GatewAI-Cache} header (ADR 0014); null
 *     when no cache decision reached the response
 * @param cachedPromptTokens prompt tokens the provider served from its prompt
 *     cache, counted in {@code promptTokens} (v4 B.6); {@code null} when it did not
 *     report them
 * @param routedModel the <b>registry</b> model id the router sent the request to
 *     ({@link #ROUTED_MODEL_METADATA_KEY}); {@code null} when the router chose none —
 *     a cache hit, a pinned request, a prompt it does not classify. A shadow
 *     replay prices its counterfactual at this model (v4 D.4, ADR 0020).
 */
public record LlmResponse(
    String model,
    String content,
    String finishReason,
    int promptTokens,
    int completionTokens,
    int totalTokens,
    boolean cacheHit,
    String cacheOutcome,
    Integer cachedPromptTokens,
    String routedModel
) {

  /**
   * Key under which the semantic-cache advisor flags a cache hit in the
   * {@code ChatResponseMetadata}, so the LLM adapter can propagate it here.
   * Defined in the domain to keep the cache and llm adapters decoupled.
   */
  public static final String CACHE_HIT_METADATA_KEY = "gatewai.cache.hit";

  /** Key under which the cache advisor records its outcome in the response metadata. */
  public static final String CACHE_OUTCOME_METADATA_KEY = "gatewai.cache.outcome";

  /**
   * Key under which the router records the <b>registry</b> model id it sent the
   * request to (v4 A.3) — the provider reports its own name, often a dated
   * variant. The cache stores it, so a cached first turn starts a conversation
   * on a model the registry knows.
   */
  public static final String ROUTED_MODEL_METADATA_KEY = "gatewai.routing.model";

  /** A response that says nothing of where the router sent it. */
  public LlmResponse(String model, String content, String finishReason, int promptTokens,
                     int completionTokens, int totalTokens, boolean cacheHit,
                     String cacheOutcome, Integer cachedPromptTokens) {
    this(model, content, finishReason, promptTokens, completionTokens, totalTokens, cacheHit,
        cacheOutcome, cachedPromptTokens, null);
  }

  /** A response whose provider reported no cached prompt tokens. */
  public LlmResponse(String model, String content, String finishReason, int promptTokens,
                     int completionTokens, int totalTokens, boolean cacheHit,
                     String cacheOutcome) {
    this(model, content, finishReason, promptTokens, completionTokens, totalTokens, cacheHit,
        cacheOutcome, null);
  }

  /** A response whose cache outcome is only known as hit or not. */
  public LlmResponse(String model, String content, String finishReason, int promptTokens,
                     int completionTokens, int totalTokens, boolean cacheHit) {
    this(model, content, finishReason, promptTokens, completionTokens, totalTokens, cacheHit,
        cacheHit ? "HIT" : null);
  }
}
