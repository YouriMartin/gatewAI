package io.github.yourimartin.gatewai.domain.model.shadow;

import io.github.yourimartin.gatewai.domain.model.carbon.EnergySource;
import io.github.yourimartin.gatewai.domain.model.llm.PricingBasis;

/**
 * One group of evaluated shadow requests on one side of the report (v4 D.4,
 * ADR 0020): what was paid, from {@code request_log}, or what would have been, from
 * {@code shadow_counterfactual}. Grouped by what the figures depend on, as stored.
 *
 * @param model                  the model that answered, or would have; null on
 *                               would-hits
 * @param currency               ISO 4217 code of {@code cost}
 * @param basis                  how {@code cost} was priced
 * @param energySource           the energy provenance stored with the rows; a row
 *                               that stored none reads {@link EnergySource#NOT_ACCOUNTED}
 * @param servedFromCache        whether these requests would have been would-hits:
 *                               no inference, a genuine zero
 * @param requests               requests in the group
 * @param cost                   summed cost
 * @param energyKwh              summed energy
 * @param gramsCo2               summed emissions
 * @param cachedTokensUnreported split-priced requests whose provider did not report
 *                               cached prompt tokens
 */
public record ShadowSideRow(
    String model,
    String currency,
    PricingBasis basis,
    EnergySource energySource,
    boolean servedFromCache,
    long requests,
    double cost,
    double energyKwh,
    double gramsCo2,
    long cachedTokensUnreported
) {

  public ShadowSideRow {
    if (basis == null) {
      basis = PricingBasis.NONE;
    }
    if (energySource == null) {
      energySource = EnergySource.NOT_ACCOUNTED;
    }
  }
}
