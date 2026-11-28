package io.github.yourimartin.gatewai.application.service;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import io.github.yourimartin.gatewai.domain.model.carbon.GreenAccountant;
import io.github.yourimartin.gatewai.domain.model.carbon.GreenMetrics;
import io.github.yourimartin.gatewai.domain.model.carbon.GreenProvenance;
import io.github.yourimartin.gatewai.domain.model.context.RequestContext;
import io.github.yourimartin.gatewai.domain.model.decision.CacheOutcome;
import io.github.yourimartin.gatewai.domain.model.llm.LlmRequest;
import io.github.yourimartin.gatewai.domain.model.llm.LlmResponse;
import io.github.yourimartin.gatewai.domain.model.llm.ModelDefinition;
import io.github.yourimartin.gatewai.domain.model.llm.RelayedAnswer;
import io.github.yourimartin.gatewai.domain.model.llm.TokenUsage;
import io.github.yourimartin.gatewai.domain.model.report.RequestLog;
import io.github.yourimartin.gatewai.domain.model.shadow.CounterfactualOutcome;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowCounterfactual;
import io.github.yourimartin.gatewai.domain.port.out.CarbonIntensityProvider;
import io.github.yourimartin.gatewai.domain.port.out.CloudRegionZones;
import io.github.yourimartin.gatewai.domain.port.out.DecisionRecorder;
import io.github.yourimartin.gatewai.domain.port.out.ModelRegistry;
import io.github.yourimartin.gatewai.domain.port.out.ProviderRegions;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Prices what a shadow request would have cost had gatewAI enforced its decision,
 * and stores it (v4 D.4, ADR 0020): one {@code shadow_counterfactual} row per
 * evaluated request, priced by {@link GreenPricing} — the code that priced its
 * {@code request_log} row — at the moment the replay decides.
 *
 * <p>The counterfactual follows the chain's own verdict, never a guess:
 * <ul>
 *   <li>a would-hit was served from the cache: nothing ran, nothing is priced;</li>
 *   <li>a miss went to the registry model the router chose, or to the one the request
 *       pins, which the chain honours; it is priced at that model with the usage of
 *       the answer the client received, since that model never ran;</li>
 *   <li>a request the chain cannot honour would have been passed through anyway: its
 *       counterfactual is what it paid.</li>
 * </ul>
 *
 * <p>A request whose counterfactual cannot be stated this way gets no row, and the
 * report counts it as not evaluated, never as zero: no usage reported (there is
 * nothing to price), or a miss for which the chain named no registry model. Never
 * throws: a counterfactual explains a request, it must not fail its evaluation.
 */
@Service
final class ShadowCounterfactuals {

  private static final Logger LOG = LoggerFactory.getLogger(ShadowCounterfactuals.class);

  private final ModelRegistry modelRegistry;
  private final GreenPricing pricing;
  private final DecisionRecorder recorder;

  ShadowCounterfactuals(ModelRegistry modelRegistry,
                        CarbonIntensityProvider carbonIntensityProvider,
                        GreenAccountant greenAccountant,
                        ProviderRegions providerRegions,
                        CloudRegionZones cloudRegionZones,
                        DecisionRecorder recorder) {
    this.modelRegistry = modelRegistry;
    this.pricing = new GreenPricing(modelRegistry, carbonIntensityProvider, greenAccountant,
        providerRegions, cloudRegionZones);
    this.recorder = recorder;
  }

  /**
   * Prices and records the counterfactual of a request the chain replayed.
   *
   * @param context  the shadow request's context
   * @param request  the request as the chain received it
   * @param replayed what the chain did with it
   * @param answer   what the client received, whose usage prices it
   */
  void replayed(RequestContext context, LlmRequest request, LlmResponse replayed,
                RelayedAnswer answer) {
    try {
      if (answer.usage() == null) {
        LOG.debug("Shadow request {}: no usage reported, so no counterfactual to price",
            context.traceId());
        return;
      }
      if (CacheOutcome.HIT.name().equals(replayed.cacheOutcome())) {
        record(context.traceId(), context.clientId(), CounterfactualOutcome.WOULD_HIT, null,
            answer.usage(), GreenMetrics.none(pricing.currency()), GreenProvenance.UNKNOWN);
        return;
      }
      Optional<String> model = chosenModel(request, replayed);
      if (model.isEmpty()) {
        LOG.debug("Shadow request {}: the chain named no registry model, so no"
            + " counterfactual to price", context.traceId());
        return;
      }
      GreenPricing.Priced priced = pricing.price(model.get(), answer.usage(), false);
      record(context.traceId(), context.clientId(), CounterfactualOutcome.ROUTED, model.get(),
          answer.usage(), priced.metrics(), priced.provenance());
    } catch (RuntimeException e) {
      LOG.warn("Could not record the counterfactual of shadow request {}: {}",
          context.traceId(), e.toString());
    }
  }

  /**
   * Records the counterfactual of a request the chain cannot honour: it would have
   * been passed through anyway (ADR 0018, point 4), so it is what {@code served}
   * paid — same model, same usage, same figures.
   *
   * @param served its {@code request_log} row, priced from usage the upstream reported
   */
  void passedThrough(RequestLog served) {
    try {
      record(served.correlationId(), served.clientId(), CounterfactualOutcome.PASSED_THROUGH,
          served.model(),
          new TokenUsage(served.promptTokens(), served.completionTokens(),
              served.totalTokens(), served.cachedPromptTokens()),
          served.green(), served.provenance());
    } catch (RuntimeException e) {
      LOG.warn("Could not record the counterfactual of shadow request {}: {}",
          served.correlationId(), e.toString());
    }
  }

  /**
   * The registry model the chain sent a miss to: the router's choice, else the
   * registered model the request pins — the router honours a pin and stamps
   * nothing. Empty when neither names a registry model.
   */
  private Optional<String> chosenModel(LlmRequest request, LlmResponse replayed) {
    if (replayed.routedModel() != null) {
      return Optional.of(replayed.routedModel());
    }
    return request.model() == null ? Optional.empty()
        : modelRegistry.findByModelId(request.model()).map(ModelDefinition::modelId);
  }

  private void record(String correlationId, String clientId, CounterfactualOutcome outcome,
                      String model, TokenUsage usage, GreenMetrics metrics,
                      GreenProvenance provenance) {
    recorder.record(new ShadowCounterfactual(UUID.randomUUID(), correlationId, clientId,
        Instant.now(), outcome, model, usage, metrics, provenance));
  }
}
