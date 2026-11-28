package io.github.yourimartin.gatewai.adapter.in.web.report;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.github.yourimartin.gatewai.domain.model.carbon.EnergySource;
import io.github.yourimartin.gatewai.domain.model.decision.CacheOutcome;
import io.github.yourimartin.gatewai.domain.model.report.CostSummary;
import io.github.yourimartin.gatewai.domain.model.report.GreenReport;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowReport;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowRoute;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowSide;
import io.github.yourimartin.gatewai.domain.model.shadow.WouldHitCounts;
import io.github.yourimartin.gatewai.domain.model.shadow.WrongHitEstimate;

/**
 * Renders a {@link ShadowReport} as CSV (v4 D.4, ADR 0020), in the green report's
 * layout: {@code section,metric,value,unit,reference}, one figure per row.
 *
 * <p>Every figure states its basis on its face. The header says the would-have side is
 * modelled, that the saving is not netted against the wrong-hit estimate, and what the
 * CO2 scope is. Each cost row names its currency and pricing basis, and each emission
 * row the inferences it leaves out. A rate with nothing to divide is {@code n/a}, never
 * a zero.
 */
final class ShadowReportCsvWriter {

  private ShadowReportCsvWriter() {
  }

  /**
   * @param generatedAt when the export was made, stated in its header; passed in so
   *                    one dataset always renders to the same bytes
   */
  static String toCsv(ShadowReport report, Instant generatedAt) {
    StringBuilder csv = new StringBuilder("section,metric,value,unit,reference\n");

    row(csv, "Report", "Reporting period start", report.from().toString(), "", "");
    row(csv, "Report", "Reporting period end (exclusive)", report.to().toString(), "", "");
    row(csv, "Report", "Shadow client", ShadowReportLabels.client(report), "", "");
    row(csv, "Report", "Report generated", ShadowReportLabels.STAMP.format(generatedAt), "",
        "");
    row(csv, "Report", "Would-have basis", ShadowReport.MODELLED_BASIS, "", "ADR 0020");
    row(csv, "Report", "Saving and wrong hits", ShadowReport.NOT_NETTED, "", "");
    row(csv, "Report", "Routing mix basis", ShadowReport.ROUTING_VERDICT, "", "");
    row(csv, "Report", "GHG accounting basis", GreenReport.SCOPE_BASIS, "", "");

    row(csv, "Coverage", "Requests observed", count(report.observed()), "count",
        "request_log rows served in shadow");
    row(csv, "Coverage", "Requests evaluated", count(report.evaluated()), "count",
        "with a counterfactual; both sides cover these only");
    row(csv, "Coverage", "Requests not evaluated", count(report.notEvaluated()), "count",
        report.notEvaluatedNote());

    side(csv, "Paid", report.paid());
    side(csv, "Would have paid (modelled)", report.wouldHave());
    for (Map.Entry<String, Double> entry : report.costDifferenceByCurrency().entrySet()) {
      row(csv, "Comparison", "Paid minus would have paid", num(entry.getValue(), 6),
          entry.getKey(), "modelled; not netted against the wrong-hit estimate");
    }

    row(csv, "Cache verdicts", "Cache decisions", count(report.cacheDecided()), "count",
        "SHADOW cache decisions of the observed requests");
    row(csv, "Cache verdicts", "Would-hits", count(report.wouldHits()), "count", "");
    row(csv, "Cache verdicts", "Would-hit rate", percent(report.wouldHitRate()), "%",
        report.wouldHitRate() == null ? "no cache decision recorded" : "");
    for (CacheOutcome outcome : CacheOutcome.values()) {
      Long decided = report.cacheOutcomes().get(outcome);
      if (decided != null) {
        row(csv, "Cache verdicts", outcome.name(), count(decided), "count", "");
      }
    }

    wrongHits(csv, report.wrongHits());

    for (ShadowRoute route : report.routingMix()) {
      row(csv, "Routing mix", route.route(), count(route.requests()), "requests",
          ShadowReportLabels.routeNote(route));
    }
    row(csv, "Routing mix", "No routing verdict", count(report.routingUndecided()),
        "requests", "observed requests with no SHADOW routing decision");
    return csv.toString();
  }

  private static void side(StringBuilder csv, String section, ShadowSide side) {
    row(csv, section, "Requests", count(side.requests()), "count", "");
    row(csv, section, "Served from the cache", count(side.servedFromCache()), "count",
        "no inference, no cost");
    CostSummary costs = side.costs();
    String basis = "pricing basis: " + costs.basis();
    for (String currency : currencies(costs)) {
      row(csv, section, "Cost", num(costs.costByCurrency().getOrDefault(currency, 0.0), 6),
          currency, basis);
    }
    row(csv, section, "Pricing basis", costs.basis(), "", side.pricingNote());
    String scope = ShadowReportLabels.scopeSuffix(side);
    row(csv, section, "Energy" + scope, num(side.energyKwh(), 6), "kWh", "");
    row(csv, section, "GHG emissions (location-based)" + scope,
        num(side.gramsCo2() / 1000.0, 6), "kg CO2e", "");
    row(csv, section, "Emissions scope", side.emissionsScope().name(), "", side.scopeNote());
    for (Map.Entry<String, Long> entry : side.excludedModelMix().entrySet()) {
      row(csv, section, "Excluded from scope: " + entry.getKey(), count(entry.getValue()),
          "inferences", EnergySource.NOT_ACCOUNTED.label());
    }
  }

  private static void wrongHits(StringBuilder csv, List<WrongHitEstimate> estimates) {
    if (estimates.isEmpty()) {
      row(csv, "Wrong-hit estimate", "Estimate", "n/a", "",
          "no would-hit assessed in this period");
      return;
    }
    for (WrongHitEstimate estimate : estimates) {
      WouldHitCounts counts = estimate.counts();
      String judge = counts.judgeModel() == null ? "not judged" : counts.judgeModel();
      String section = "Wrong-hit estimate (" + judge + ")";
      row(csv, section, "Label", estimate.label(), "", "");
      row(csv, section, "Would-hits assessed", count(counts.wouldHits()), "count", "");
      row(csv, section, "Judged (YES + NO)", count(estimate.judged()), "count",
          "the sample size");
      row(csv, section, "Judged NO", count(counts.no()), "count", "");
      row(csv, section, "UNSURE", count(counts.unsure()), "count", "excluded from the rate");
      row(csv, section, "Wrong-hit rate", percent(estimate.rate()), "%",
          estimate.rate() == null ? "no YES/NO verdict" : "");
      row(csv, section, "Interval low", percent(estimate.interval() == null ? null
          : estimate.interval().low()), "%", "Wilson 95 %");
      row(csv, section, "Interval high", percent(estimate.interval() == null ? null
          : estimate.interval().high()), "%", "Wilson 95 %");
    }
  }

  /** The side's currencies, sorted; its own currency alone when it has no rows. */
  private static List<String> currencies(CostSummary costs) {
    if (costs.costByCurrency().isEmpty()) {
      return costs.currency() == null ? List.of() : List.of(costs.currency());
    }
    return costs.costByCurrency().keySet().stream().sorted().toList();
  }

  private static String count(long value) {
    return String.valueOf(value);
  }

  /** A share as a percentage, or {@code n/a} when there was nothing to divide. */
  private static String percent(Double share) {
    return share == null ? "n/a" : num(share * 100.0, 2);
  }

  private static void row(StringBuilder csv, String section, String metric,
                          String value, String unit, String reference) {
    csv.append(esc(section)).append(',')
        .append(esc(metric)).append(',')
        .append(esc(value)).append(',')
        .append(esc(unit)).append(',')
        .append(esc(reference)).append('\n');
  }

  private static String num(double value, int decimals) {
    return String.format(Locale.US, "%." + decimals + "f", value);
  }

  /** Minimal RFC 4180 escaping: quote fields containing comma, quote or newline. */
  private static String esc(String field) {
    if (field.indexOf(',') < 0 && field.indexOf('"') < 0
        && field.indexOf('\n') < 0) {
      return field;
    }
    return '"' + field.replace("\"", "\"\"") + '"';
  }
}
