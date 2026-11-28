package io.github.yourimartin.gatewai.domain.model.shadow;

import io.github.yourimartin.gatewai.domain.model.routing.DecisionReason;
import io.github.yourimartin.gatewai.domain.model.routing.ModelTier;

/**
 * One group of {@code SHADOW} routing decisions (v4 D.4): where the router would
 * have sent these requests, and why.
 *
 * @param tier     the chosen tier
 * @param model    the chosen registry model id
 * @param reason   the decision reason; {@code PASSTHROUGH_*} for a request the chain
 *                 cannot honour
 * @param requests decisions in the group
 */
public record ShadowRoutingRow(ModelTier tier, String model, DecisionReason reason,
                               long requests) {

  /** Whether the chain would have passed these requests through (ADR 0016). */
  public boolean passThrough() {
    return reason == DecisionReason.PASSTHROUGH_PINNED
        || reason == DecisionReason.PASSTHROUGH_DEFAULT;
  }
}
