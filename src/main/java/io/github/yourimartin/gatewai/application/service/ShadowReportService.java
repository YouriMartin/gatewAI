package io.github.yourimartin.gatewai.application.service;

import java.time.Instant;

import io.github.yourimartin.gatewai.domain.model.carbon.GreenAccountant;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowReport;
import io.github.yourimartin.gatewai.domain.port.in.ShadowReportUseCase;
import io.github.yourimartin.gatewai.domain.port.out.ShadowReportHistory;
import io.github.yourimartin.gatewai.domain.port.out.WouldHitHistory;

import org.springframework.stereotype.Service;

/**
 * Builds the shadow report from stored rows only (v4 D.4, ADR 0020): the sides,
 * decisions and counterfactuals from {@link ShadowReportHistory}, the wrong-hit
 * estimate from the would-hit assessments (v4 D.2). Rows are aggregated in the
 * database, so a long period never loads them.
 *
 * <p>The billing currency is read only to label an empty side, which has no row to
 * take a currency from.
 */
@Service
class ShadowReportService implements ShadowReportUseCase {

  private final ShadowReportHistory history;
  private final WouldHitHistory wouldHits;
  private final String billingCurrency;

  ShadowReportService(ShadowReportHistory history, WouldHitHistory wouldHits,
                      GreenAccountant greenAccountant) {
    this.history = history;
    this.wouldHits = wouldHits;
    this.billingCurrency = greenAccountant.currency();
  }

  @Override
  public ShadowReport report(Instant from, Instant to, String clientId) {
    if (from == null || to == null || !from.isBefore(to)) {
      throw new IllegalArgumentException("'from' must be before 'to'");
    }
    ShadowReportHistory.Observed observed = history.observed(from, to, clientId);
    return ShadowReport.of(from, to, clientId, observed.requests(), observed.evaluated(),
        history.paid(from, to, clientId), history.wouldHave(from, to, clientId),
        history.cacheOutcomes(from, to, clientId), history.routing(from, to, clientId),
        wouldHits.counts(from, to), billingCurrency);
  }
}
