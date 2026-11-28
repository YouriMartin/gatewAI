package io.github.yourimartin.gatewai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import io.github.yourimartin.gatewai.domain.model.carbon.CarbonCalculator;
import io.github.yourimartin.gatewai.domain.model.carbon.EnergySource;
import io.github.yourimartin.gatewai.domain.model.carbon.GreenAccountant;
import io.github.yourimartin.gatewai.domain.model.decision.CacheOutcome;
import io.github.yourimartin.gatewai.domain.model.llm.PricingBasis;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowReport;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowSideRow;
import io.github.yourimartin.gatewai.domain.model.shadow.WouldHitCounts;
import io.github.yourimartin.gatewai.domain.port.out.ShadowReportHistory;
import io.github.yourimartin.gatewai.domain.port.out.WouldHitHistory;

import org.junit.jupiter.api.Test;

class ShadowReportServiceTest {

  private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");
  private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

  private final ShadowReportHistory history = mock(ShadowReportHistory.class);
  private final WouldHitHistory wouldHits = mock(WouldHitHistory.class);
  private final ShadowReportService service = new ShadowReportService(history, wouldHits,
      new GreenAccountant(new CarbonCalculator(), "USD"));

  @Test
  void assemblesTheReportFromTheStoredRowsOfTheClient() {
    when(history.observed(FROM, TO, "c")).thenReturn(new ShadowReportHistory.Observed(3, 2));
    when(history.paid(FROM, TO, "c")).thenReturn(List.of(new ShadowSideRow("gpt-5", "USD",
        PricingBasis.SPLIT, EnergySource.MODELLED, false, 2, 0.02, 0, 0, 0)));
    when(history.wouldHave(FROM, TO, "c")).thenReturn(List.of());
    when(history.cacheOutcomes(FROM, TO, "c")).thenReturn(Map.of(CacheOutcome.MISS, 2L));
    when(history.routing(FROM, TO, "c")).thenReturn(List.of());
    when(wouldHits.counts(FROM, TO)).thenReturn(List.of(
        new WouldHitCounts("c", null, null, 1, 0.9, 0, 0, 0, 0, 0),
        new WouldHitCounts("other", null, null, 4, 0.9, 0, 0, 0, 0, 0)));

    ShadowReport report = service.report(FROM, TO, "c");

    assertThat(report.observed()).isEqualTo(3);
    assertThat(report.evaluated()).isEqualTo(2);
    assertThat(report.paid().costs().totalCost()).isEqualTo(0.02);
    // An empty side is labelled in the configured currency.
    assertThat(report.wouldHave().costs().currency()).isEqualTo("USD");
    assertThat(report.wrongHits()).singleElement()
        .satisfies(e -> assertThat(e.counts().wouldHits()).isEqualTo(1));
  }

  @Test
  void refusesAPeriodThatDoesNotRunForward() {
    assertThatThrownBy(() -> service.report(TO, FROM, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.report(FROM, FROM, null))
        .isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(history, wouldHits);
  }
}
