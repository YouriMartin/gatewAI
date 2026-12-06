package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

class DecisionTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void readsAHitWhoseRoutingIsNull() {
    Decision decision = Decision.from(MAPPER.readTree("""
        {"correlationId": "rp-1", "cache": {"outcome": "HIT", "similarityScore": 0.97, "threshold": 0.92,
         "originCorrelationId": "rp-0", "reason": null}, "routing": null}
        """));

    assertThat(decision).isEqualTo(new Decision("HIT", null, 0.97, 0.92, "rp-0", null, null, null, null));
    assertThat(decision.passThrough()).isFalse();
  }

  @Test
  void readsARoutedMissAndAPassThrough() {
    Decision routed = Decision.from(MAPPER.readTree("""
        {"cache": {"outcome": "MISS", "similarityScore": 0.4, "threshold": 0.92},
         "routing": {"chosenTier": "LOCAL", "chosenModelId": "qwen2.5:0.5b", "decisionReason": "MATCH",
                     "conversationRouting": "STICKY"}}
        """));
    Decision passThrough = Decision.from(MAPPER.readTree("""
        {"cache": {"outcome": "BYPASS"}, "routing": {"decisionReason": "PASSTHROUGH_DEFAULT"}}
        """));

    assertThat(routed.chosenTier()).isEqualTo("LOCAL");
    assertThat(routed.chosenModel()).isEqualTo("qwen2.5:0.5b");
    assertThat(routed.conversationRouting()).isEqualTo("STICKY");
    assertThat(routed.passThrough()).isFalse();
    assertThat(passThrough.passThrough()).isTrue();
    assertThat(passThrough.similarity()).isNull();
  }
}
