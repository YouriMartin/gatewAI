package io.github.yourimartin.gatewai.domain.model.shadow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Map;

import io.github.yourimartin.gatewai.domain.model.carbon.EnergySource;
import io.github.yourimartin.gatewai.domain.model.llm.PricingBasis;
import io.github.yourimartin.gatewai.domain.model.report.EmissionsScope;

import org.junit.jupiter.api.Test;

/** One side of the shadow report (v4 D.4): its sums, basis and scope. */
class ShadowSideTest {

  private static ShadowSideRow priced(String model, String currency, PricingBasis basis,
                                      EnergySource source, long requests, double cost,
                                      double co2) {
    return new ShadowSideRow(model, currency, basis, source, false, requests, cost,
        co2 / 100, co2, 0);
  }

  private static ShadowSideRow wouldHits(long requests) {
    return new ShadowSideRow(null, "EUR", PricingBasis.NONE, EnergySource.NOT_ACCOUNTED, true,
        requests, 0, 0, 0, 0);
  }

  @Test
  void anEmptySideSaysSoInTheConfiguredCurrency() {
    ShadowSide side = ShadowSide.of(List.of(), "USD");

    assertThat(side.requests()).isZero();
    assertThat(side.costs().currency()).isEqualTo("USD");
    assertThat(side.emissionsScope()).isEqualTo(EmissionsScope.NO_ACTIVITY);
    assertThat(side.pricingNote()).isEqualTo("No evaluated requests.");
  }

  @Test
  void sumsPerCurrencyAndBasisAndKeepsWouldHitsOutOfBoth() {
    ShadowSide side = ShadowSide.of(List.of(
        priced("small", "EUR", PricingBasis.SPLIT, EnergySource.MODELLED, 3, 0.003, 0.3),
        priced("gpt-5", "EUR", PricingBasis.SPLIT, EnergySource.VENDOR_PUBLISHED, 2, 0.02,
            0.5),
        wouldHits(5)), "EUR");

    assertThat(side.requests()).isEqualTo(10);
    assertThat(side.servedFromCache()).isEqualTo(5);
    assertThat(side.inferences()).isEqualTo(5);
    assertThat(side.costs().totalCost()).isCloseTo(0.023, within(1e-12));
    assertThat(side.costs().requestsByBasis()).isEqualTo(Map.of(PricingBasis.SPLIT, 5L));
    assertThat(side.costs().basis()).isEqualTo("SPLIT");
    assertThat(side.gramsCo2()).isCloseTo(0.8, within(1e-12));
    // A would-hit is no inference: not an unaccounted model, a genuine zero.
    assertThat(side.emissionsScope()).isEqualTo(EmissionsScope.ALL_ACCOUNTED);
    assertThat(side.pricingNote()).contains("split").contains("5 request(s) are served from"
        + " the cache");
  }

  @Test
  void aSideOfWouldHitsOnlyIsAGenuineZero() {
    ShadowSide side = ShadowSide.of(List.of(wouldHits(4)), "EUR");

    assertThat(side.inferences()).isZero();
    assertThat(side.emissionsScope()).isEqualTo(EmissionsScope.ALL_ACCOUNTED);
    assertThat(side.scopeNote()).contains("genuine zero");
    assertThat(side.pricingNote()).contains("no inference, no cost");
  }

  @Test
  void anUnaccountedModelIsExcludedFromScopeAndNamed() {
    ShadowSide side = ShadowSide.of(List.of(
        priced("local", "EUR", PricingBasis.NONE, EnergySource.NOT_ACCOUNTED, 2, 0, 0),
        priced("gpt-5", "EUR", PricingBasis.SPLIT, EnergySource.MODELLED, 3, 0.03, 0.9)),
        "EUR");

    assertThat(side.emissionsScope()).isEqualTo(EmissionsScope.PARTIALLY_EXCLUDED);
    assertThat(side.excludedModelMix()).isEqualTo(Map.of("local", 2L));
    assertThat(side.scopeNote()).startsWith("2 of 5 inference(s)").contains("local");

    ShadowSide allLocal = ShadowSide.of(List.of(
        priced("local", "EUR", PricingBasis.NONE, EnergySource.NOT_ACCOUNTED, 2, 0, 0)), "EUR");
    assertThat(allLocal.emissionsScope()).isEqualTo(EmissionsScope.ALL_EXCLUDED);
    assertThat(allLocal.scopeNote()).contains("not because no energy was used");
  }

  @Test
  void twoCurrenciesAreNeverAddedUp() {
    ShadowSide side = ShadowSide.of(List.of(
        priced("a", "EUR", PricingBasis.SPLIT, EnergySource.MODELLED, 1, 1.0, 0),
        priced("b", "USD", PricingBasis.SPLIT, EnergySource.MODELLED, 1, 2.0, 0)), "EUR");

    assertThat(side.costs().mixedCurrencies()).isTrue();
    assertThat(side.costs().costByCurrency()).isEqualTo(Map.of("EUR", 1.0, "USD", 2.0));
  }

  @Test
  void aRowWithNoCurrencyIsInTheConfiguredOne() {
    ShadowSide side = ShadowSide.of(List.of(
        priced("a", null, PricingBasis.BLENDED, EnergySource.MODELLED, 1, 1.0, 0)), "EUR");

    assertThat(side.costs().costByCurrency()).isEqualTo(Map.of("EUR", 1.0));
  }
}
