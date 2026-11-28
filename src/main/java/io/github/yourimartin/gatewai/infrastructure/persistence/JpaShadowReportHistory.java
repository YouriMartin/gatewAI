package io.github.yourimartin.gatewai.infrastructure.persistence;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import io.github.yourimartin.gatewai.domain.model.carbon.EnergySource;
import io.github.yourimartin.gatewai.domain.model.decision.CacheOutcome;
import io.github.yourimartin.gatewai.domain.model.llm.PricingBasis;
import io.github.yourimartin.gatewai.domain.model.routing.DecisionReason;
import io.github.yourimartin.gatewai.domain.model.routing.ModelTier;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowRoutingRow;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowSideRow;
import io.github.yourimartin.gatewai.domain.port.out.ShadowReportHistory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The shadow report's stored rows (v4 D.4), aggregated by native queries. */
@Component
class JpaShadowReportHistory implements ShadowReportHistory {

  private final SpringDataShadowCounterfactualRepository repository;

  JpaShadowReportHistory(SpringDataShadowCounterfactualRepository repository) {
    this.repository = repository;
  }

  @Override
  @Transactional(readOnly = true)
  public Observed observed(Instant from, Instant to, String clientId) {
    List<Object[]> rows = repository.observed(from, to, clientId);
    if (rows.isEmpty()) {
      return new Observed(0, 0);
    }
    return new Observed(count(rows.getFirst()[0]), count(rows.getFirst()[1]));
  }

  @Override
  @Transactional(readOnly = true)
  public List<ShadowSideRow> paid(Instant from, Instant to, String clientId) {
    return repository.paid(from, to, clientId).stream().map(JpaShadowReportHistory::toSide)
        .toList();
  }

  @Override
  @Transactional(readOnly = true)
  public List<ShadowSideRow> wouldHave(Instant from, Instant to, String clientId) {
    return repository.wouldHave(from, to, clientId).stream()
        .map(JpaShadowReportHistory::toSide).toList();
  }

  @Override
  @Transactional(readOnly = true)
  public Map<CacheOutcome, Long> cacheOutcomes(Instant from, Instant to, String clientId) {
    Map<CacheOutcome, Long> outcomes = new EnumMap<>(CacheOutcome.class);
    for (Object[] row : repository.cacheOutcomes(from, to, clientId)) {
      outcomes.merge(CacheOutcome.valueOf((String) row[0]), count(row[1]), Long::sum);
    }
    return outcomes;
  }

  @Override
  @Transactional(readOnly = true)
  public List<ShadowRoutingRow> routing(Instant from, Instant to, String clientId) {
    return repository.routing(from, to, clientId).stream()
        .map(JpaShadowReportHistory::toRouting).toList();
  }

  /** One row of {@code paid} or {@code wouldHave}, whatever types the driver returns. */
  static ShadowSideRow toSide(Object[] row) {
    return new ShadowSideRow((String) row[0], (String) row[1],
        row[2] == null ? null : PricingBasis.valueOf((String) row[2]),
        row[3] == null ? null : EnergySource.valueOf((String) row[3]),
        Boolean.TRUE.equals(row[4]), count(row[5]), number(row[6]), number(row[7]),
        number(row[8]), count(row[9]));
  }

  /** One row of {@code routing}. */
  static ShadowRoutingRow toRouting(Object[] row) {
    return new ShadowRoutingRow(
        row[0] == null ? null : ModelTier.valueOf((String) row[0]), (String) row[1],
        row[2] == null ? null : DecisionReason.valueOf((String) row[2]), count(row[3]));
  }

  private static long count(Object value) {
    return value == null ? 0 : ((Number) value).longValue();
  }

  private static double number(Object value) {
    return value == null ? 0.0 : ((Number) value).doubleValue();
  }
}
