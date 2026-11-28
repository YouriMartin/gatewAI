package io.github.yourimartin.gatewai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.github.yourimartin.gatewai.domain.model.carbon.CarbonCalculator;
import io.github.yourimartin.gatewai.domain.model.carbon.GreenAccountant;
import io.github.yourimartin.gatewai.domain.model.carbon.GreenMetrics;
import io.github.yourimartin.gatewai.domain.model.carbon.GreenProvenance;
import io.github.yourimartin.gatewai.domain.model.client.ClientMode;
import io.github.yourimartin.gatewai.domain.model.context.RequestContext;
import io.github.yourimartin.gatewai.domain.model.llm.LlmMessage;
import io.github.yourimartin.gatewai.domain.model.llm.LlmRequest;
import io.github.yourimartin.gatewai.domain.model.llm.LlmResponse;
import io.github.yourimartin.gatewai.domain.model.llm.ModelDefinition;
import io.github.yourimartin.gatewai.domain.model.llm.ModelPricing;
import io.github.yourimartin.gatewai.domain.model.llm.PricingBasis;
import io.github.yourimartin.gatewai.domain.model.llm.RelayedAnswer;
import io.github.yourimartin.gatewai.domain.model.llm.TokenUsage;
import io.github.yourimartin.gatewai.domain.model.report.RequestLog;
import io.github.yourimartin.gatewai.domain.model.routing.ModelTier;
import io.github.yourimartin.gatewai.domain.model.shadow.CounterfactualOutcome;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowCounterfactual;
import io.github.yourimartin.gatewai.domain.port.out.CarbonIntensityProvider;
import io.github.yourimartin.gatewai.domain.port.out.CloudRegionZones;
import io.github.yourimartin.gatewai.domain.port.out.DecisionRecorder;
import io.github.yourimartin.gatewai.domain.port.out.ModelRegistry;
import io.github.yourimartin.gatewai.domain.port.out.ProviderRegions;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** What a shadow request would have cost, priced at replay (v4 D.4, ADR 0020). */
@ExtendWith(MockitoExtension.class)
class ShadowCounterfactualsTest {

  private static final ModelDefinition ENTRY =
      new ModelDefinition("entry", "mistral", "small", ModelPricing.blended(0.001), null,
          ModelTier.CLOUD_ENTRY);
  private static final ModelDefinition PREMIUM =
      new ModelDefinition("premium", "openai", "gpt-5", ModelPricing.blended(0.01), null,
          ModelTier.CLOUD_PREMIUM);
  private static final RequestContext SHADOW =
      new RequestContext("client-7", "trace-42", ClientMode.SHADOW);
  private static final TokenUsage USAGE = new TokenUsage(30, 10, 40, 5);
  /** The client was served by the premium model, which it pinned or got by default. */
  private static final RelayedAnswer ANSWER = new RelayedAnswer("gpt-5", "Hello.", "stop", USAGE);

  @Mock
  private ModelRegistry modelRegistry;
  @Mock
  private CarbonIntensityProvider carbonIntensityProvider;
  @Mock
  private ProviderRegions providerRegions;
  @Mock
  private CloudRegionZones cloudRegionZones;
  @Mock
  private DecisionRecorder recorder;

  @BeforeEach
  void registry() {
    lenient().when(modelRegistry.findByModelId(anyString())).thenReturn(Optional.empty());
    lenient().when(modelRegistry.findByModelId("small")).thenReturn(Optional.of(ENTRY));
    lenient().when(modelRegistry.findByModelId("gpt-5")).thenReturn(Optional.of(PREMIUM));
    lenient().when(modelRegistry.findByTier(ModelTier.CLOUD_PREMIUM)).thenReturn(List.of(PREMIUM));
    lenient().when(carbonIntensityProvider.gramsCo2PerKwh()).thenReturn(100.0);
  }

  @Test
  void aWouldHitRanNothingAndCostsNothing() {
    service().replayed(SHADOW, request("auto"), replayed("HIT", null), ANSWER);

    ShadowCounterfactual row = recorded();
    assertThat(row.outcome()).isEqualTo(CounterfactualOutcome.WOULD_HIT);
    assertThat(row.model()).isNull();
    assertThat(row.correlationId()).isEqualTo("trace-42");
    assertThat(row.clientId()).isEqualTo("client-7");
    assertThat(row.usage()).isEqualTo(USAGE);
    assertThat(row.metrics()).isEqualTo(GreenMetrics.none("EUR"));
    assertThat(row.provenance()).isEqualTo(GreenProvenance.UNKNOWN);
  }

  @Test
  void aMissIsPricedAtTheModelTheRouterChoseWithTheUsageReceived() {
    service().replayed(SHADOW, request("auto"), replayed("MISS", "small"), ANSWER);

    ShadowCounterfactual row = recorded();
    assertThat(row.outcome()).isEqualTo(CounterfactualOutcome.ROUTED);
    assertThat(row.model()).isEqualTo("small");
    assertThat(row.usage()).isEqualTo(USAGE);
    // 40 tokens at 0.001 per thousand: the routed model's price, not the premium's.
    assertThat(row.metrics().cost()).isCloseTo(0.00004, within(1e-12));
    assertThat(row.metrics().pricingBasis()).isEqualTo(PricingBasis.BLENDED);
    assertThat(row.metrics().currency()).isEqualTo("EUR");
    assertThat(row.metrics().costAvoided()).isZero();
    assertThat(row.metrics().gramsCo2Avoided()).isZero();
    assertThat(row.provenance().provider()).isEqualTo("mistral");
    assertThat(row.provenance().gridIntensityGramsPerKwh()).isEqualTo(100.0);
  }

  @Test
  void aMissIsPricedLikeTheRequestLogPricesTheSameCall() {
    service().replayed(SHADOW, request("auto"), replayed("MISS", "small"), ANSWER);

    GreenPricing.Priced expected = new GreenPricing(modelRegistry, carbonIntensityProvider,
        accountant(), providerRegions, cloudRegionZones).price("small", USAGE, false);
    ShadowCounterfactual row = recorded();
    assertThat(row.metrics().cost()).isEqualTo(expected.metrics().cost());
    assertThat(row.metrics().energyKwh()).isEqualTo(expected.metrics().energyKwh());
    assertThat(row.metrics().gramsCo2()).isEqualTo(expected.metrics().gramsCo2());
    assertThat(row.provenance()).isEqualTo(expected.provenance());
  }

  @Test
  void aCacheBypassIsStillRoutedAndPricedAsSuch() {
    service().replayed(SHADOW, request("auto"), replayed("BYPASS", "small"), ANSWER);

    assertThat(recorded().outcome()).isEqualTo(CounterfactualOutcome.ROUTED);
  }

  @Test
  void aPinnedMissIsPricedAtThePinnedModelTheRouterHonoured() {
    service().replayed(SHADOW, request("gpt-5"), replayed("MISS", null), ANSWER);

    ShadowCounterfactual row = recorded();
    assertThat(row.outcome()).isEqualTo(CounterfactualOutcome.ROUTED);
    assertThat(row.model()).isEqualTo("gpt-5");
    assertThat(row.metrics().cost()).isCloseTo(0.0004, within(1e-12));
  }

  @Test
  void aMissForWhichTheChainNamedNoRegistryModelIsNotEvaluated() {
    service().replayed(SHADOW, request("auto"), replayed("MISS", null), ANSWER);

    verify(recorder, never()).record(any(ShadowCounterfactual.class));
  }

  @Test
  void anAnswerWithNoUsageHasNothingToPriceAndIsNotEvaluated() {
    RelayedAnswer unmetered = new RelayedAnswer("gpt-5", "Hello.", "stop", null);

    service().replayed(SHADOW, request("auto"), replayed("MISS", "small"), unmetered);
    service().replayed(SHADOW, request("auto"), replayed("HIT", null), unmetered);

    verify(recorder, never()).record(any(ShadowCounterfactual.class));
  }

  @Test
  void aPassedThroughRequestsCounterfactualIsWhatItPaid() {
    GreenMetrics paid = new GreenMetrics(0.0004, 0.002, 0.2, 0.0, 0.0, PricingBasis.BLENDED,
        "EUR");
    GreenProvenance where = new GreenProvenance("openai", "FR", 50.0, null, null, null, null,
        null);
    RequestLog served = new RequestLog(UUID.randomUUID(), "trace-42", Instant.now(), "gpt-5",
        "hash", 30, 10, 40, 120, "client-7", paid, where, false, 5, ClientMode.SHADOW);

    service().passedThrough(served);

    ShadowCounterfactual row = recorded();
    assertThat(row.outcome()).isEqualTo(CounterfactualOutcome.PASSED_THROUGH);
    assertThat(row.correlationId()).isEqualTo("trace-42");
    assertThat(row.clientId()).isEqualTo("client-7");
    assertThat(row.model()).isEqualTo("gpt-5");
    assertThat(row.usage()).isEqualTo(USAGE);
    assertThat(row.metrics()).isEqualTo(paid);
    assertThat(row.provenance()).isEqualTo(where);
  }

  @Test
  void aFailureToRecordNeverReachesTheEvaluation() {
    doThrow(new IllegalStateException("queue full")).when(recorder)
        .record(any(ShadowCounterfactual.class));

    assertThatCode(() -> service().replayed(SHADOW, request("auto"), replayed("HIT", null),
        ANSWER)).doesNotThrowAnyException();
  }

  private ShadowCounterfactual recorded() {
    ArgumentCaptor<ShadowCounterfactual> row = ArgumentCaptor.forClass(ShadowCounterfactual.class);
    verify(recorder).record(row.capture());
    return row.getValue();
  }

  private static LlmRequest request(String model) {
    return new LlmRequest(model, List.of(new LlmMessage("user", "Hi")), null, null);
  }

  private static LlmResponse replayed(String cacheOutcome, String routedModel) {
    return new LlmResponse("gpt-5", "Hello.", "stop", 30, 10, 40, "HIT".equals(cacheOutcome),
        cacheOutcome, 5, routedModel);
  }

  private static GreenAccountant accountant() {
    return new GreenAccountant(new CarbonCalculator(), "EUR");
  }

  private ShadowCounterfactuals service() {
    return new ShadowCounterfactuals(modelRegistry, carbonIntensityProvider, accountant(),
        providerRegions, cloudRegionZones, recorder);
  }
}
