package io.github.yourimartin.gatewai.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import io.github.yourimartin.gatewai.domain.model.carbon.EnergySource;
import io.github.yourimartin.gatewai.domain.model.decision.CacheOutcome;
import io.github.yourimartin.gatewai.domain.model.llm.PricingBasis;
import io.github.yourimartin.gatewai.domain.model.routing.DecisionReason;
import io.github.yourimartin.gatewai.domain.model.routing.ModelTier;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowRoutingRow;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowSideRow;
import io.github.yourimartin.gatewai.domain.port.out.ShadowReportHistory;

import org.junit.jupiter.api.Test;

/** The shadow report's rows as the driver returns them (v4 D.4); SQL is in the query test. */
class JpaShadowReportHistoryTest {

  private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");
  private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

  private final SpringDataShadowCounterfactualRepository repository =
      mock(SpringDataShadowCounterfactualRepository.class);
  private final JpaShadowReportHistory history = new JpaShadowReportHistory(repository);

  @Test
  void mapsASideRowWhateverNumericTypesTheDriverReturns() {
    ShadowSideRow row = JpaShadowReportHistory.toSide(new Object[] {"gpt-5", "EUR", "SPLIT",
        "VENDOR_PUBLISHED", true, BigInteger.valueOf(3), BigDecimal.valueOf(0.5), 0.01f, 2L,
        1});

    assertThat(row).isEqualTo(new ShadowSideRow("gpt-5", "EUR", PricingBasis.SPLIT,
        EnergySource.VENDOR_PUBLISHED, true, 3, 0.5, (double) 0.01f, 2.0, 1));
  }

  @Test
  void aSideRowWithNoBasisNoSourceAndNoSumsReadsAsNothingAccounted() {
    ShadowSideRow row = JpaShadowReportHistory.toSide(
        new Object[] {null, "EUR", null, null, false, 1L, null, null, null, null});

    assertThat(row.basis()).isEqualTo(PricingBasis.NONE);
    assertThat(row.energySource()).isEqualTo(EnergySource.NOT_ACCOUNTED);
    assertThat(row.cost()).isZero();
    assertThat(row.cachedTokensUnreported()).isZero();
  }

  @Test
  void mapsARoutingRow() {
    assertThat(JpaShadowReportHistory.toRouting(
        new Object[] {"CLOUD_ENTRY", "small", "PASSTHROUGH_PINNED", 4L}))
        .isEqualTo(new ShadowRoutingRow(ModelTier.CLOUD_ENTRY, "small",
            DecisionReason.PASSTHROUGH_PINNED, 4));
    assertThat(JpaShadowReportHistory.toRouting(new Object[] {null, null, null, 1L}))
        .isEqualTo(new ShadowRoutingRow(null, null, null, 1));
  }

  @Test
  void readsTheObservedCountsAndTheCacheOutcomes() {
    when(repository.observed(FROM, TO, "c")).thenReturn(List.<Object[]>of(new Object[] {5L, 3L}));
    when(repository.cacheOutcomes(FROM, TO, "c")).thenReturn(List.of(
        new Object[] {"HIT", 2L}, new Object[] {"MISS", 3L}));

    assertThat(history.observed(FROM, TO, "c")).isEqualTo(new ShadowReportHistory.Observed(5, 3));
    assertThat(history.cacheOutcomes(FROM, TO, "c"))
        .isEqualTo(Map.of(CacheOutcome.HIT, 2L, CacheOutcome.MISS, 3L));
  }
}
