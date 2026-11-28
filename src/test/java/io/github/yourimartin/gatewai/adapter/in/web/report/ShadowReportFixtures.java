package io.github.yourimartin.gatewai.adapter.in.web.report;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import io.github.yourimartin.gatewai.domain.model.carbon.EnergySource;
import io.github.yourimartin.gatewai.domain.model.decision.CacheOutcome;
import io.github.yourimartin.gatewai.domain.model.llm.PricingBasis;
import io.github.yourimartin.gatewai.domain.model.routing.DecisionReason;
import io.github.yourimartin.gatewai.domain.model.routing.ModelTier;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowReport;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowRoutingRow;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowSideRow;
import io.github.yourimartin.gatewai.domain.model.shadow.WouldHitCounts;

/** Shadow reports the export tests render. */
final class ShadowReportFixtures {

  static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");
  static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");
  static final Instant GENERATED = Instant.parse("2026-12-02T09:30:00Z");

  private ShadowReportFixtures() {
  }

  /**
   * Five observed, four evaluated: paid at gpt-5; would have been one would-hit and
   * three at the entry model, judged by one model.
   */
  static ShadowReport typical(String clientId) {
    return ShadowReport.of(FROM, TO, clientId, 5, 4,
        List.of(new ShadowSideRow("gpt-5", "EUR", PricingBasis.SPLIT, EnergySource.MODELLED,
            false, 4, 0.04, 0.004, 1200, 0)),
        List.of(new ShadowSideRow(null, "EUR", PricingBasis.NONE, EnergySource.NOT_ACCOUNTED,
                true, 1, 0, 0, 0, 0),
            new ShadowSideRow("small", "EUR", PricingBasis.SPLIT, EnergySource.MODELLED,
                false, 3, 0.003, 0.001, 300, 0)),
        Map.of(CacheOutcome.HIT, 1L, CacheOutcome.MISS, 3L),
        List.of(new ShadowRoutingRow(ModelTier.CLOUD_ENTRY, "small", DecisionReason.MATCH, 3)),
        List.of(new WouldHitCounts(clientId, "gpt-5-mini", "would-hit-v1", 1, 0.97, 0, 1, 0,
            0, 0)), "EUR");
  }

  /** Two observed, nothing evaluated nor decided, nothing assessed. */
  static ShadowReport nothingEvaluated() {
    return ShadowReport.of(FROM, TO, null, 2, 0, List.of(), List.of(), Map.of(), List.of(),
        List.of(), "EUR");
  }

  /** One evaluated request, served and re-routed to a local model whose energy is unaccounted. */
  static ShadowReport localOnly() {
    return ShadowReport.of(FROM, TO, "c", 1, 1,
        List.of(new ShadowSideRow("local", "EUR", PricingBasis.NONE,
            EnergySource.NOT_ACCOUNTED, false, 1, 0, 0, 0, 0)),
        List.of(new ShadowSideRow("local", "EUR", PricingBasis.NONE,
            EnergySource.NOT_ACCOUNTED, false, 1, 0, 0, 0, 0)),
        Map.of(CacheOutcome.MISS, 1L), List.of(), List.of(), "EUR");
  }
}
