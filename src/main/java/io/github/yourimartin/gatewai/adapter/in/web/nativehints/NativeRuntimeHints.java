package io.github.yourimartin.gatewai.adapter.in.web.nativehints;

import java.util.List;

import io.github.yourimartin.gatewai.adapter.in.web.admin.ApiClientView;
import io.github.yourimartin.gatewai.adapter.in.web.admin.CalibrationView;
import io.github.yourimartin.gatewai.adapter.in.web.admin.ChangeModeRequest;
import io.github.yourimartin.gatewai.adapter.in.web.admin.CreateClientRequest;
import io.github.yourimartin.gatewai.adapter.in.web.admin.CreatedClientView;
import io.github.yourimartin.gatewai.adapter.in.web.admin.DecisionView;
import io.github.yourimartin.gatewai.adapter.in.web.admin.ExplainRequest;
import io.github.yourimartin.gatewai.adapter.in.web.admin.ExplanationView;
import io.github.yourimartin.gatewai.adapter.in.web.admin.FitSummaryView;
import io.github.yourimartin.gatewai.adapter.in.web.admin.RecalibrateRequest;
import io.github.yourimartin.gatewai.adapter.in.web.admin.RoutingConfigView;
import io.github.yourimartin.gatewai.adapter.in.web.admin.WrongHitView;
import io.github.yourimartin.gatewai.adapter.in.web.chat.ChatChoice;
import io.github.yourimartin.gatewai.adapter.in.web.chat.ChatCompletionChunk;
import io.github.yourimartin.gatewai.adapter.in.web.chat.ChatCompletionRequest;
import io.github.yourimartin.gatewai.adapter.in.web.chat.ChatCompletionResponse;
import io.github.yourimartin.gatewai.adapter.in.web.chat.ChatMessage;
import io.github.yourimartin.gatewai.adapter.in.web.chat.ChatRequestMessage;
import io.github.yourimartin.gatewai.adapter.in.web.chat.ChunkChoice;
import io.github.yourimartin.gatewai.adapter.in.web.chat.DeferredJobResponse;
import io.github.yourimartin.gatewai.adapter.in.web.chat.TokenUsage;
import io.github.yourimartin.gatewai.adapter.in.web.models.ModelListView;
import io.github.yourimartin.gatewai.adapter.in.web.models.ModelView;
import io.github.yourimartin.gatewai.adapter.in.web.report.GreenReportResponse;
import io.github.yourimartin.gatewai.adapter.in.web.report.ShadowReportResponse;
import io.github.yourimartin.gatewai.domain.model.calibration.FitSummary;
import io.github.yourimartin.gatewai.domain.model.routing.ClassificationJustification;

import org.springframework.aot.hint.BindingReflectionHintsRegistrar;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;

/**
 * Registers Jackson binding reflection hints for the web DTOs so they
 * (de)serialize under GraalVM native image (Phase 6.3). Controller body types
 * are largely auto-registered by Spring MVC's AOT, but we declare them
 * explicitly so the contract is verifiable and robust.
 */
class NativeRuntimeHints implements RuntimeHintsRegistrar {

  private static final List<Class<?>> BOUND_DTOS = List.of(
      ChatCompletionRequest.class,
      ChatCompletionRequest.StreamOptions.class,
      ChatRequestMessage.class,
      ChatRequestMessage.ChatToolCall.class,
      ChatRequestMessage.ChatFunctionCall.class,
      ChatCompletionResponse.class,
      ChatCompletionChunk.class,
      ChunkChoice.class,
      ChatMessage.class,
      ChatChoice.class,
      TokenUsage.class,
      DeferredJobResponse.class,
      // Model discovery (v4 B.2).
      ModelListView.class,
      ModelView.class,
      GreenReportResponse.class,
      // Shadow report (v4 D.4).
      ShadowReportResponse.class,
      ShadowReportResponse.Side.class,
      ShadowReportResponse.Route.class,
      ShadowReportResponse.WrongHits.class,
      ApiClientView.class,
      CreatedClientView.class,
      CreateClientRequest.class,
      ChangeModeRequest.class,
      WrongHitView.class,
      RoutingConfigView.class,
      RoutingConfigView.RouteView.class,
      CalibrationView.class,
      RecalibrateRequest.class,
      // Shadow calibration (v4 D.3): the summary view carries two domain records.
      FitSummaryView.class,
      FitSummary.Exclusions.class,
      FitSummary.ClientCounts.class,
      // Decision trace and explanations (v2 batch 9). The justification is a
      // sealed interface: its implementations are serialized by their concrete
      // type, so each one is registered rather than relying on the interface.
      DecisionView.class,
      DecisionView.Cache.class,
      DecisionView.Routing.class,
      DecisionView.Confidence.class,
      ExplainRequest.class,
      ExplanationView.class,
      ExplanationView.Attribution.class,
      ExplanationView.Segment.class,
      ExplanationView.Counterfactuals.class,
      ExplanationView.Alternative.class,
      ExplanationView.CarbonRef.class,
      ExplanationView.Provenance.class,
      ClassificationJustification.Heuristic.class,
      ClassificationJustification.Embedding.class,
      ClassificationJustification.RouteCandidate.class,
      ClassificationJustification.Llm.class,
      ClassificationJustification.Fallback.class,
      ClassificationJustification.Cascade.class,
      ClassificationJustification.FailSafe.class);

  @Override
  public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
    BindingReflectionHintsRegistrar binding = new BindingReflectionHintsRegistrar();
    for (Class<?> dto : BOUND_DTOS) {
      binding.registerReflectionHints(hints.reflection(), dto);
    }
  }
}
