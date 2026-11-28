package io.github.yourimartin.gatewai.domain.model.shadow;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import io.github.yourimartin.gatewai.domain.model.llm.PricingBasis;
import io.github.yourimartin.gatewai.domain.model.report.CostSummary;
import io.github.yourimartin.gatewai.domain.model.report.EmissionsScope;

/**
 * One side of the shadow report (v4 D.4, ADR 0020): what the evaluated requests
 * cost, or would have cost, with what each figure is on its face — the pricing
 * basis and currency of the cost (v4 B.6), the emissions scope of the CO2 (v3 C.1).
 *
 * <p>Would-hits are counted apart: they would have been served from the cache, so
 * their zero is genuine, not a missing price nor an unaccounted model. They are
 * left out of the pricing basis and out of the emissions scope, as an enforced cache
 * hit is out of the green report's scope.
 *
 * @param requests         evaluated requests on this side
 * @param servedFromCache  of which would-hits
 * @param costs            cost per currency and requests per basis, would-hits excluded
 * @param energyKwh        summed energy
 * @param gramsCo2         summed emissions
 * @param excludedModelMix inferences per model whose energy is not accounted
 */
public record ShadowSide(
    long requests,
    long servedFromCache,
    CostSummary costs,
    double energyKwh,
    double gramsCo2,
    Map<String, Long> excludedModelMix
) {

  public ShadowSide {
    if (costs == null) {
      throw new IllegalArgumentException("A side needs its cost summary");
    }
    excludedModelMix = excludedModelMix == null ? Map.of() : Map.copyOf(excludedModelMix);
  }

  /**
   * Sums {@code rows}. Costs stay per currency, never added across currencies.
   *
   * @param billingCurrency the configured currency, which an empty side reports in
   */
  public static ShadowSide of(List<ShadowSideRow> rows, String billingCurrency) {
    long requests = 0;
    long servedFromCache = 0;
    long cachedTokensUnreported = 0;
    double energyKwh = 0;
    double gramsCo2 = 0;
    Map<String, Double> costByCurrency = new TreeMap<>();
    Map<PricingBasis, Long> requestsByBasis = new EnumMap<>(PricingBasis.class);
    Map<String, Long> excluded = new TreeMap<>();
    for (ShadowSideRow row : rows) {
      requests += row.requests();
      energyKwh += row.energyKwh();
      gramsCo2 += row.gramsCo2();
      if (row.servedFromCache()) {
        servedFromCache += row.requests();
        continue;
      }
      String rowCurrency = row.currency() == null ? billingCurrency : row.currency();
      costByCurrency.merge(rowCurrency, row.cost(), Double::sum);
      requestsByBasis.merge(row.basis(), row.requests(), Long::sum);
      cachedTokensUnreported += row.cachedTokensUnreported();
      if (!row.energySource().accounted() && row.model() != null) {
        excluded.merge(row.model(), row.requests(), Long::sum);
      }
    }
    String currency = switch (costByCurrency.size()) {
      case 0 -> billingCurrency;
      case 1 -> costByCurrency.keySet().iterator().next();
      default -> null;
    };
    return new ShadowSide(requests, servedFromCache,
        new CostSummary(currency, new LinkedHashMap<>(costByCurrency), Map.of(),
            requestsByBasis, cachedTokensUnreported),
        energyKwh, gramsCo2, excluded);
  }

  /** Requests that call, or would have called, a model. */
  public long inferences() {
    return requests - servedFromCache;
  }

  /** Inferences served by models whose energy is not accounted. */
  public long excludedInferences() {
    return excludedModelMix.values().stream().mapToLong(Long::longValue).sum();
  }

  /** How much of this side's inference the emission total covers. */
  public EmissionsScope emissionsScope() {
    if (requests == 0) {
      return EmissionsScope.NO_ACTIVITY;
    }
    long excluded = excludedInferences();
    if (excluded == 0) {
      return EmissionsScope.ALL_ACCOUNTED;
    }
    return excluded == inferences() ? EmissionsScope.ALL_EXCLUDED
        : EmissionsScope.PARTIALLY_EXCLUDED;
  }

  /** One sentence stating what the CO2 total covers, rendered verbatim by every view. */
  public String scopeNote() {
    String models = String.join(", ", excludedModelMix.keySet());
    return switch (emissionsScope()) {
      case NO_ACTIVITY -> "No evaluated requests.";
      case ALL_ACCOUNTED -> inferences() == 0
          ? "No inference: every request is served from the cache, a genuine zero."
          : "All inference is by energy-accounted models (location-based Scope 2).";
      case ALL_EXCLUDED -> "No emissions accounted: all " + excludedInferences()
          + " inference(s) are by models excluded from scope (" + models + "). The CO2"
          + " total is zero because their energy is not accounted, not because no energy"
          + " was used.";
      case PARTIALLY_EXCLUDED -> excludedInferences() + " of " + inferences()
          + " inference(s) are by models excluded from scope (" + models + "); their"
          + " energy and emissions are not in the totals.";
    };
  }

  /**
   * One sentence stating what the cost is priced on, rendered verbatim by every view:
   * the basis of the priced requests, then the would-hits, which cost nothing.
   */
  public String pricingNote() {
    if (requests == 0) {
      return "No evaluated requests.";
    }
    if (inferences() == 0) {
      return "Every request is served from the cache: no inference, no cost.";
    }
    String note = costs.pricingNote();
    return servedFromCache == 0 ? note : note + " " + servedFromCache
        + " request(s) are served from the cache: no inference, no cost.";
  }
}
