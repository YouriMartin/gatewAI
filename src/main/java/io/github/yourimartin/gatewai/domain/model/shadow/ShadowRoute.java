package io.github.yourimartin.gatewai.domain.model.shadow;

import io.github.yourimartin.gatewai.domain.model.routing.ModelTier;

/**
 * One bucket of the routing mix gatewAI would have applied (v4 D.4, ADR 0020).
 *
 * @param route    a registry model id, {@link #CACHE} or {@link #PASS_THROUGH}
 * @param tier     the model's tier; null on the cache and pass-through buckets
 * @param requests requests in the bucket
 */
public record ShadowRoute(String route, ModelTier tier, long requests) {

  /** The would-hits: served from the cache, no model called. */
  public static final String CACHE = "cache";

  /** The requests the chain cannot honour, passed through as they were. */
  public static final String PASS_THROUGH = "pass-through";
}
