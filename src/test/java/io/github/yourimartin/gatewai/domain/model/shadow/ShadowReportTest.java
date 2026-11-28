package io.github.yourimartin.gatewai.domain.model.shadow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import io.github.yourimartin.gatewai.domain.model.carbon.EnergySource;
import io.github.yourimartin.gatewai.domain.model.decision.CacheOutcome;
import io.github.yourimartin.gatewai.domain.model.llm.PricingBasis;
import io.github.yourimartin.gatewai.domain.model.routing.DecisionReason;
import io.github.yourimartin.gatewai.domain.model.routing.ModelTier;

import org.junit.jupiter.api.Test;

/** The shadow report's figures (v4 D.4, ADR 0020). */
class ShadowReportTest {

  private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");
  private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

  private static ShadowSideRow row(String model, String currency, double cost) {
    return new ShadowSideRow(model, currency, PricingBasis.SPLIT, EnergySource.MODELLED, false,
        1, cost, 0, 0, 0);
  }

  private static ShadowReport report(long observed, long evaluated, List<ShadowSideRow> paid,
                                     List<ShadowSideRow> wouldHave,
                                     Map<CacheOutcome, Long> cache,
                                     List<ShadowRoutingRow> routing,
                                     List<WouldHitCounts> wouldHits, String clientId) {
    return ShadowReport.of(FROM, TO, clientId, observed, evaluated, paid, wouldHave, cache,
        routing, wouldHits, "EUR");
  }

  @Test
  void theRequestsNotEvaluatedAreCountedAndSaidNeverZeroed() {
    ShadowReport report = report(10, 7, List.of(), List.of(), Map.of(), List.of(), List.of(),
        "c");

    assertThat(report.notEvaluated()).isEqualTo(3);
    assertThat(report.notEvaluatedNote()).startsWith("3 of 10").contains("not counted as zero");
    assertThat(report(4, 4, List.of(), List.of(), Map.of(), List.of(), List.of(), "c")
        .notEvaluatedNote()).isEmpty();
  }

  @Test
  void theDifferenceIsPaidMinusWouldHavePerCurrency() {
    ShadowReport report = report(3, 3,
        List.of(row("gpt-5", "EUR", 0.05), row("gpt-5", "USD", 0.2)),
        List.of(row("small", "EUR", 0.01)), Map.of(), List.of(), List.of(), "c");

    assertThat(report.costDifferenceByCurrency()).containsOnlyKeys("EUR", "USD");
    assertThat(report.costDifferenceByCurrency().get("EUR")).isCloseTo(0.04, within(1e-12));
    assertThat(report.costDifferenceByCurrency().get("USD")).isCloseTo(0.2, within(1e-12));
  }

  @Test
  void theWouldHitRateIsOverTheCachesDecisions() {
    ShadowReport report = report(6, 6, List.of(), List.of(),
        Map.of(CacheOutcome.HIT, 2L, CacheOutcome.MISS, 3L, CacheOutcome.BYPASS, 1L),
        List.of(), List.of(), "c");

    assertThat(report.cacheDecided()).isEqualTo(6);
    assertThat(report.wouldHits()).isEqualTo(2);
    assertThat(report.wouldHitRate()).isCloseTo(1.0 / 3, within(1e-12));
    assertThat(report(1, 0, List.of(), List.of(), Map.of(), List.of(), List.of(), "c")
        .wouldHitRate()).isNull();
  }

  @Test
  void theRoutingMixHasACacheBucketAPassThroughBucketAndOnePerModel() {
    ShadowReport report = report(10, 10, List.of(), List.of(), Map.of(CacheOutcome.HIT, 3L),
        List.of(
            new ShadowRoutingRow(ModelTier.CLOUD_ENTRY, "small", DecisionReason.MATCH, 4),
            new ShadowRoutingRow(ModelTier.CLOUD_ENTRY, "small",
                DecisionReason.BELOW_THRESHOLD_FALLBACK, 1),
            new ShadowRoutingRow(ModelTier.CLOUD_PREMIUM, "gpt-5",
                DecisionReason.PASSTHROUGH_DEFAULT, 1),
            new ShadowRoutingRow(ModelTier.CLOUD_PREMIUM, "gpt-5",
                DecisionReason.PASSTHROUGH_PINNED, 1)),
        List.of(), "c");

    assertThat(report.routingMix()).containsExactly(
        new ShadowRoute("small", ModelTier.CLOUD_ENTRY, 5),
        new ShadowRoute(ShadowRoute.CACHE, null, 3),
        new ShadowRoute(ShadowRoute.PASS_THROUGH, null, 2));
    assertThat(report.routingUndecided()).isZero();
  }

  @Test
  void oneClientReadsItsOwnEstimatesOnly() {
    List<WouldHitCounts> counts = List.of(
        new WouldHitCounts("a", "judge", "v1", 10, 0.9, 0, 6, 2, 1, 1),
        new WouldHitCounts("b", "judge", "v1", 30, 0.8, 0, 20, 8, 2, 0));

    List<WrongHitEstimate> estimates =
        report(0, 0, List.of(), List.of(), Map.of(), List.of(), counts, "a").wrongHits();

    assertThat(estimates).singleElement()
        .satisfies(e -> assertThat(e.counts().clientId()).isEqualTo("a"));
  }

  @Test
  void pooledEstimatesAreOneIntervalOverAllVerdictsPerJudge() {
    List<WouldHitCounts> counts = List.of(
        new WouldHitCounts("a", "judge", "v1", 10, 0.9, 1, 6, 2, 1, 1),
        new WouldHitCounts("b", "judge", "v1", 30, 0.8, 2, 20, 8, 2, 0),
        new WouldHitCounts("b", null, null, 5, null, 0, 0, 0, 0, 0));

    List<WrongHitEstimate> estimates =
        report(0, 0, List.of(), List.of(), Map.of(), List.of(), counts, null).wrongHits();

    assertThat(estimates).hasSize(2);
    WrongHitEstimate judged = estimates.getFirst();
    assertThat(judged.counts().clientId()).isNull();
    assertThat(judged.counts().wouldHits()).isEqualTo(40);
    assertThat(judged.counts().beyondWindow()).isEqualTo(3);
    assertThat(judged.counts().meanSimilarity()).isCloseTo((0.9 * 10 + 0.8 * 30) / 40,
        within(1e-12));
    assertThat(judged.judged()).isEqualTo(36);
    assertThat(judged.rate()).isCloseTo(10.0 / 36, within(1e-12));
    assertThat(judged.interval()).isEqualTo(WilsonInterval.of(10, 36));
    assertThat(estimates.get(1).label()).contains("not judged");
  }
}
