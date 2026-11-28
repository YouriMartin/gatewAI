package io.github.yourimartin.gatewai.application.service;

import io.github.yourimartin.gatewai.domain.model.carbon.CarbonZoneContext;
import io.github.yourimartin.gatewai.domain.model.carbon.CarbonZoneResolver;
import io.github.yourimartin.gatewai.domain.model.carbon.GreenAccountant;
import io.github.yourimartin.gatewai.domain.model.carbon.GreenMetrics;
import io.github.yourimartin.gatewai.domain.model.carbon.GreenProvenance;
import io.github.yourimartin.gatewai.domain.model.carbon.ModelSite;
import io.github.yourimartin.gatewai.domain.model.carbon.ProviderRegion;
import io.github.yourimartin.gatewai.domain.model.carbon.ResolvedCarbonZone;
import io.github.yourimartin.gatewai.domain.model.llm.ModelDefinition;
import io.github.yourimartin.gatewai.domain.model.llm.TokenUsage;
import io.github.yourimartin.gatewai.domain.model.routing.ModelTier;
import io.github.yourimartin.gatewai.domain.port.out.CarbonIntensityProvider;
import io.github.yourimartin.gatewai.domain.port.out.CloudRegionZones;
import io.github.yourimartin.gatewai.domain.port.out.ModelRegistry;
import io.github.yourimartin.gatewai.domain.port.out.ProviderRegions;

/**
 * Prices one call to one model, at the grid and datacenter it runs in: cost, energy,
 * CO2 and the provenance that explains them (v3 lots C.2–C.5, v4 B.6).
 *
 * <p>The one place a request is priced, whether it ran — a {@code request_log} row —
 * or only would have — a shadow counterfactual (v4 D.4, ADR 0020). Both sides of a
 * shadow report are then the same computation, and differ only by their inputs.
 *
 * <p>Not a bean, like {@link RequestAccounting}: each service builds its own from the
 * same collaborators.
 */
final class GreenPricing {

  private final ModelRegistry modelRegistry;
  private final CarbonIntensityProvider carbonIntensityProvider;
  private final GreenAccountant greenAccountant;
  private final ProviderRegions providerRegions;
  private final CloudRegionZones cloudRegionZones;
  private final CarbonZoneResolver carbonZoneResolver = new CarbonZoneResolver();

  GreenPricing(ModelRegistry modelRegistry,
               CarbonIntensityProvider carbonIntensityProvider,
               GreenAccountant greenAccountant,
               ProviderRegions providerRegions,
               CloudRegionZones cloudRegionZones) {
    this.modelRegistry = modelRegistry;
    this.carbonIntensityProvider = carbonIntensityProvider;
    this.greenAccountant = greenAccountant;
    this.providerRegions = providerRegions;
    this.cloudRegionZones = cloudRegionZones;
  }

  /** The metrics of one call and the provenance that explains them (lot C.5). */
  record Priced(GreenMetrics metrics, GreenProvenance provenance) {
  }

  /** The billing currency of every figure priced here. */
  String currency() {
    return greenAccountant.currency();
  }

  /**
   * Green accounting for one call, at the grid that served it (v3 lot C.3). The
   * model and the premium baseline are priced <b>separately</b>: they may sit behind
   * providers in different regions, and the baseline is a counterfactual about the
   * baseline's datacenter, not about this one.
   *
   * <p>The model's provenance travels back with the metrics so the row can be stored
   * self-describing (lot C.5).
   */
  Priced price(String model, TokenUsage usage, boolean cacheHit) {
    ModelDefinition used = modelRegistry.findByModelId(model).orElse(null);
    ModelDefinition premiumBaseline =
        modelRegistry.findByTier(ModelTier.CLOUD_PREMIUM).stream()
            .findFirst()
            .orElse(null);

    GreenProvenance usedProvenance = provenanceOf(used);
    GreenMetrics metrics = greenAccountant.account(
        siteOf(used, usedProvenance),
        siteOf(premiumBaseline, provenanceOf(premiumBaseline)),
        usage, cacheHit);
    return new Priced(metrics, usedProvenance);
  }

  /**
   * Where {@code model} ran and how that was decided (v3 lots C.2–C.5): the grid, the
   * datacenter efficiency, the labels and the assumptions. A {@code null} zone means
   * the gateway's own default — the intensity provider owns that value, and naming a
   * zone here would change what it returns.
   */
  private GreenProvenance provenanceOf(ModelDefinition model) {
    if (model == null) {
      return GreenProvenance.UNKNOWN;
    }
    ProviderRegion provider =
        providerRegions.findByProvider(model.provider()).orElse(null);
    ResolvedCarbonZone resolved = resolveZone(provider);
    double intensity = resolved.zone() == null
        ? carbonIntensityProvider.gramsCo2PerKwh()
        : carbonIntensityProvider.gramsCo2PerKwh(resolved.zone());
    return new GreenProvenance(
        model.provider(),
        resolved.zone(),
        intensity,
        resolved.source(),
        resolved.dispatchZone(),
        provider == null || !provider.isDeclared() ? null : provider.provenance(),
        model.energySource(),
        provider == null ? null : provider.pue());
  }

  /** The site view of a provenance: what the carbon model needs to price a call. */
  private static ModelSite siteOf(ModelDefinition model, GreenProvenance provenance) {
    return model == null ? null : new ModelSite(
        model, provenance.gridIntensityGramsPerKwh(), provenance.pue());
  }

  /** Runs the resolution chain for one model. */
  ResolvedCarbonZone resolveZone(ModelDefinition model) {
    return resolveZone(model == null ? null
        : providerRegions.findByProvider(model.provider()).orElse(null));
  }

  private ResolvedCarbonZone resolveZone(ProviderRegion provider) {
    String dispatchZone = CarbonZoneContext.CURRENT.isBound()
        ? CarbonZoneContext.CURRENT.get() : null;
    String providerZone = provider == null || !provider.isDeclared()
        ? null : cloudRegionZones.zoneFor(provider.region()).orElse(null);
    return carbonZoneResolver.resolve(provider, providerZone, dispatchZone);
  }
}
