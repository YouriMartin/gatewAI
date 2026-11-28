package io.github.yourimartin.gatewai.adapter.in.web.report;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import io.github.yourimartin.gatewai.domain.model.report.CostSummary;
import io.github.yourimartin.gatewai.domain.model.report.GreenReport;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowReport;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowRoute;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowSide;
import io.github.yourimartin.gatewai.domain.model.shadow.WilsonInterval;
import io.github.yourimartin.gatewai.domain.model.shadow.WouldHitCounts;
import io.github.yourimartin.gatewai.domain.model.shadow.WrongHitEstimate;

import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * The shadow report as JSON (v4 D.4, ADR 0020). Every figure travels with what it
 * is: costs with their currency and pricing basis, CO2 with its emissions scope, the
 * would-have side with the note that it is modelled.
 *
 * @param clientId the shadow client; null when every shadow client is pooled
 * @param pooled   whether every shadow client is pooled
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ShadowReportResponse(
    Instant from,
    Instant to,
    String clientId,
    boolean pooled,
    long observed,
    long evaluated,
    long notEvaluated,
    String notEvaluatedNote,
    Side paid,
    Side wouldHave,
    Map<String, Double> costDifferenceByCurrency,
    long cacheDecided,
    long wouldHits,
    Double wouldHitRate,
    Map<String, Long> cacheOutcomes,
    List<Route> routingMix,
    long routingUndecided,
    List<WrongHits> wrongHits,
    String modelledBasis,
    String notNetted,
    String routingVerdict,
    String scopeBasis
) {

  public ShadowReportResponse {
    costDifferenceByCurrency = costDifferenceByCurrency == null ? Map.of()
        : Map.copyOf(costDifferenceByCurrency);
    cacheOutcomes = cacheOutcomes == null ? Map.of() : Map.copyOf(cacheOutcomes);
    routingMix = routingMix == null ? List.of() : List.copyOf(routingMix);
    wrongHits = wrongHits == null ? List.of() : List.copyOf(wrongHits);
  }

  /**
   * One side: what was paid, or what would have been.
   *
   * @param totalCost cost in {@code currency}; null when the currencies are mixed
   */
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Side(
      long requests,
      long servedFromCache,
      long inferences,
      String currency,
      Double totalCost,
      Map<String, Double> costByCurrency,
      String pricingBasis,
      Map<String, Long> requestsByPricingBasis,
      String pricingNote,
      double energyKwh,
      double gramsCo2,
      String emissionsScope,
      String emissionsScopeNote,
      Map<String, Long> excludedModelMix
  ) {

    public Side {
      costByCurrency = costByCurrency == null ? Map.of() : Map.copyOf(costByCurrency);
      requestsByPricingBasis = requestsByPricingBasis == null ? Map.of()
          : Map.copyOf(requestsByPricingBasis);
      excludedModelMix = excludedModelMix == null ? Map.of() : Map.copyOf(excludedModelMix);
    }

    static Side of(ShadowSide side) {
      CostSummary costs = side.costs();
      Map<String, Long> byBasis = new TreeMap<>();
      costs.requestsByBasis().forEach((basis, count) -> byBasis.put(basis.name(), count));
      return new Side(side.requests(), side.servedFromCache(), side.inferences(),
          costs.currency(), costs.mixedCurrencies() ? null : costs.totalCost(),
          new LinkedHashMap<>(costs.costByCurrency()), costs.basis(), byBasis,
          side.pricingNote(), side.energyKwh(), side.gramsCo2(),
          side.emissionsScope().name(), side.scopeNote(), side.excludedModelMix());
    }
  }

  /** One routing-mix bucket: a registry model id, {@code cache} or {@code pass-through}. */
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Route(String route, String tier, long requests) {

    static Route of(ShadowRoute route) {
      return new Route(route.route(), route.tier() == null ? null : route.tier().name(),
          route.requests());
    }
  }

  /**
   * The estimated wrong-hit rate under one judge model and rubric (v4 D.2): Wilson
   * 95 %, the judge label, UNSURE counted beside it.
   */
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record WrongHits(
      String judgeModel,
      String rubricVersion,
      long wouldHits,
      Double meanAnswerSimilarity,
      long judged,
      long yes,
      long no,
      long unsure,
      long failed,
      Double wrongHitRate,
      Double intervalLow,
      Double intervalHigh,
      double confidence,
      String label
  ) {

    static WrongHits of(WrongHitEstimate estimate) {
      WouldHitCounts counts = estimate.counts();
      WilsonInterval interval = estimate.interval();
      return new WrongHits(counts.judgeModel(), counts.rubricVersion(), counts.wouldHits(),
          counts.meanSimilarity(), estimate.judged(), counts.yes(), counts.no(),
          counts.unsure(), counts.failed(), estimate.rate(),
          interval == null ? null : interval.low(), interval == null ? null : interval.high(),
          0.95, estimate.label());
    }
  }

  static ShadowReportResponse of(ShadowReport report) {
    Map<String, Long> outcomes = new TreeMap<>();
    report.cacheOutcomes().forEach((outcome, count) -> outcomes.put(outcome.name(), count));
    return new ShadowReportResponse(report.from(), report.to(), report.clientId(),
        report.clientId() == null, report.observed(), report.evaluated(),
        report.notEvaluated(), report.notEvaluatedNote(), Side.of(report.paid()),
        Side.of(report.wouldHave()), report.costDifferenceByCurrency(),
        report.cacheDecided(), report.wouldHits(), report.wouldHitRate(), outcomes,
        report.routingMix().stream().map(Route::of).toList(), report.routingUndecided(),
        report.wrongHits().stream().map(WrongHits::of).toList(),
        ShadowReport.MODELLED_BASIS, ShadowReport.NOT_NETTED, ShadowReport.ROUTING_VERDICT,
        GreenReport.SCOPE_BASIS);
  }
}
