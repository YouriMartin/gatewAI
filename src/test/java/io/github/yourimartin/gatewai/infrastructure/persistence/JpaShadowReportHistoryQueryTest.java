package io.github.yourimartin.gatewai.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.github.yourimartin.gatewai.domain.model.carbon.CarbonZoneSource;
import io.github.yourimartin.gatewai.domain.model.carbon.EnergySource;
import io.github.yourimartin.gatewai.domain.model.carbon.GreenMetrics;
import io.github.yourimartin.gatewai.domain.model.carbon.GreenProvenance;
import io.github.yourimartin.gatewai.domain.model.carbon.RegionProvenance;
import io.github.yourimartin.gatewai.domain.model.client.ClientMode;
import io.github.yourimartin.gatewai.domain.model.decision.CacheOutcome;
import io.github.yourimartin.gatewai.domain.model.llm.PricingBasis;
import io.github.yourimartin.gatewai.domain.model.llm.TokenUsage;
import io.github.yourimartin.gatewai.domain.model.report.RequestLog;
import io.github.yourimartin.gatewai.domain.model.routing.DecisionReason;
import io.github.yourimartin.gatewai.domain.model.routing.ModelTier;
import io.github.yourimartin.gatewai.domain.model.shadow.CounterfactualOutcome;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowCounterfactual;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowRoutingRow;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowSideRow;
import io.github.yourimartin.gatewai.domain.port.out.RequestLogRepository;
import io.github.yourimartin.gatewai.domain.port.out.ShadowReportHistory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The shadow report's queries on real SQL (v4 D.4, ADR 0020): which requests are
 * observed, which are evaluated, and that each side, the cache verdicts and the
 * routing mix read exactly those.
 *
 * <p>The rows sit in March 2001 under two random client ids, so no other test's
 * rows fall in the period, and are removed afterwards. Needs Postgres, so
 * {@code @Tag("integration")}: run with {@code ./mvnw -Pit test}.
 */
@Tag("integration")
@SpringBootTest(properties = "spring.profiles.active=mock")
class JpaShadowReportHistoryQueryTest {

  private static final Instant FROM = Instant.parse("2001-03-01T00:00:00Z");
  private static final Instant TO = Instant.parse("2001-03-02T00:00:00Z");
  private static final Instant AT = Instant.parse("2001-03-01T12:00:00Z");
  private static final GreenProvenance OPENAI = new GreenProvenance("openai", "US-CAL-CISO",
      250.0, CarbonZoneSource.PROVIDER_REGION, null, RegionProvenance.ASSUMED,
      EnergySource.MODELLED, 1.1);

  @Autowired
  private ShadowReportHistory history;

  @Autowired
  private RequestLogRepository requestLogs;

  @Autowired
  private SpringDataShadowCounterfactualRepository counterfactuals;

  @Autowired
  private JdbcTemplate jdbc;

  private final String clientA = "report-a-" + UUID.randomUUID();
  private final String clientB = "report-b-" + UUID.randomUUID();
  private final List<String> written = new ArrayList<>();

  @BeforeEach
  void dataset() {
    // A would-hit: paid 0.05 at gpt-5, would have cost nothing.
    String hit = served(clientA, AT, ClientMode.SHADOW, 0.05);
    wouldHave(hit, clientA, CounterfactualOutcome.WOULD_HIT, null, 0);
    cacheDecision(hit, "HIT", "SHADOW");
    cacheDecision(hit, "MISS", "ENFORCE");
    // A miss routed to the entry model: paid 0.04, would have paid 0.004.
    String routed = served(clientA, AT, ClientMode.SHADOW, 0.04);
    wouldHave(routed, clientA, CounterfactualOutcome.ROUTED, "small", 0.004);
    cacheDecision(routed, "MISS", "SHADOW");
    routingDecision(routed, "CLOUD_ENTRY", "small", "MATCH");
    // A tool call: passed through, its counterfactual is what it paid.
    String tools = served(clientA, AT, ClientMode.SHADOW, 0.03);
    wouldHave(tools, clientA, CounterfactualOutcome.PASSED_THROUGH, "gpt-5", 0.03);
    cacheDecision(tools, "BYPASS", "SHADOW");
    routingDecision(tools, "CLOUD_PREMIUM", "gpt-5", "PASSTHROUGH_DEFAULT");
    // Decided but not evaluated: no counterfactual, so on neither side.
    String unpriced = served(clientA, AT, ClientMode.SHADOW, 0.02);
    cacheDecision(unpriced, "MISS", "SHADOW");
    routingDecision(unpriced, "CLOUD_ENTRY", "small", "MATCH");
    // Not observed: enforced, or outside [from, to).
    served(clientA, AT, ClientMode.ENFORCE, 0.5);
    String late = served(clientA, TO, ClientMode.SHADOW, 0.5);
    wouldHave(late, clientA, CounterfactualOutcome.ROUTED, "small", 0.05);
    // Another shadow client.
    String other = served(clientB, AT, ClientMode.SHADOW, 0.01);
    wouldHave(other, clientB, CounterfactualOutcome.ROUTED, "small", 0.001);
    cacheDecision(other, "MISS", "SHADOW");
    routingDecision(other, "CLOUD_ENTRY", "small", "MATCH");
  }

  @AfterEach
  void cleanUp() {
    for (String id : written) {
      jdbc.update("DELETE FROM shadow_counterfactual WHERE correlation_id = ?", id);
      jdbc.update("DELETE FROM cache_decision WHERE correlation_id = ?", id);
      jdbc.update("DELETE FROM routing_decision WHERE correlation_id = ?", id);
      jdbc.update("DELETE FROM request_log WHERE correlation_id = ?", id);
    }
  }

  @Test
  void observesTheClientsShadowRowsOfThePeriodAndCountsTheEvaluatedOnes() {
    assertThat(history.observed(FROM, TO, clientA))
        .isEqualTo(new ShadowReportHistory.Observed(4, 3));
    assertThat(history.observed(FROM, TO, clientB))
        .isEqualTo(new ShadowReportHistory.Observed(1, 1));
    assertThat(history.observed(FROM, TO, null))
        .isEqualTo(new ShadowReportHistory.Observed(5, 4));
  }

  @Test
  void thePaidSideIsTheEvaluatedRequestsRequestLogRows() {
    List<ShadowSideRow> paid = history.paid(FROM, TO, clientA);

    assertThat(paid).singleElement().satisfies(row -> {
      assertThat(row.model()).isEqualTo("gpt-5");
      assertThat(row.currency()).isEqualTo("EUR");
      assertThat(row.basis()).isEqualTo(PricingBasis.SPLIT);
      assertThat(row.energySource()).isEqualTo(EnergySource.MODELLED);
      assertThat(row.servedFromCache()).isFalse();
      assertThat(row.requests()).isEqualTo(3);
      assertThat(row.cost()).isCloseTo(0.12, within(1e-12));
      assertThat(row.cachedTokensUnreported()).isZero();
    });
  }

  @Test
  void theWouldHaveSideIsTheirCounterfactualsWithTheWouldHitsApart() {
    List<ShadowSideRow> wouldHave = history.wouldHave(FROM, TO, clientA);

    assertThat(wouldHave).hasSize(3);
    assertThat(wouldHave).filteredOn(ShadowSideRow::servedFromCache).singleElement()
        .satisfies(row -> {
          assertThat(row.model()).isNull();
          assertThat(row.requests()).isEqualTo(1);
          assertThat(row.cost()).isZero();
          assertThat(row.basis()).isEqualTo(PricingBasis.NONE);
        });
    assertThat(wouldHave).filteredOn(row -> "small".equals(row.model())).singleElement()
        .satisfies(row -> assertThat(row.cost()).isCloseTo(0.004, within(1e-12)));
    assertThat(wouldHave).filteredOn(row -> "gpt-5".equals(row.model())).singleElement()
        .satisfies(row -> assertThat(row.cost()).isCloseTo(0.03, within(1e-12)));
  }

  @Test
  void theCacheVerdictsAreTheShadowDecisionsOfTheObservedRequests() {
    assertThat(history.cacheOutcomes(FROM, TO, clientA)).isEqualTo(Map.of(
        CacheOutcome.HIT, 1L, CacheOutcome.MISS, 2L, CacheOutcome.BYPASS, 1L));
  }

  @Test
  void theRoutingVerdictsAreTheShadowDecisionsOfTheObservedRequests() {
    assertThat(history.routing(FROM, TO, clientA)).containsExactlyInAnyOrder(
        new ShadowRoutingRow(ModelTier.CLOUD_ENTRY, "small", DecisionReason.MATCH, 2),
        new ShadowRoutingRow(ModelTier.CLOUD_PREMIUM, "gpt-5",
            DecisionReason.PASSTHROUGH_DEFAULT, 1));
  }

  private String served(String clientId, Instant at, ClientMode mode, double cost) {
    String correlationId = "report-" + UUID.randomUUID();
    written.add(correlationId);
    requestLogs.save(new RequestLog(UUID.randomUUID(), correlationId, at, "gpt-5", "h", 100,
        20, 120, 300, clientId,
        new GreenMetrics(cost, 0.001, 0.25, 0, 0, PricingBasis.SPLIT, "EUR"), OPENAI, false,
        10, mode));
    return correlationId;
  }

  private void wouldHave(String correlationId, String clientId, CounterfactualOutcome outcome,
                         String model, double cost) {
    boolean hit = outcome == CounterfactualOutcome.WOULD_HIT;
    counterfactuals.save(new ShadowCounterfactualEntity(new ShadowCounterfactual(
        UUID.randomUUID(), correlationId, clientId, AT, outcome, model,
        new TokenUsage(100, 20, 120, 10),
        hit ? GreenMetrics.none("EUR")
            : new GreenMetrics(cost, 0.0005, 0.1, 0, 0, PricingBasis.SPLIT, "EUR"),
        hit ? GreenProvenance.UNKNOWN : OPENAI)));
  }

  private void cacheDecision(String correlationId, String outcome, String mode) {
    jdbc.update("""
        INSERT INTO cache_decision (id, correlation_id, created_at, prompt_hash, outcome,
            similarity_score, threshold, mode)
        VALUES (?, ?, ?, 'h', ?, 0.5, 0.92, ?)""",
        UUID.randomUUID(), correlationId, java.sql.Timestamp.from(AT), outcome, mode);
  }

  private void routingDecision(String correlationId, String tier, String model,
                               String reason) {
    jdbc.update("""
        INSERT INTO routing_decision (id, correlation_id, created_at, prompt_hash,
            prompt_length, chosen_tier, chosen_model_id, decision_reason, routing_latency_ms,
            mode)
        VALUES (?, ?, ?, 'h', 2, ?, ?, ?, 3, 'SHADOW')""",
        UUID.randomUUID(), correlationId, java.sql.Timestamp.from(AT), tier, model, reason);
  }
}
