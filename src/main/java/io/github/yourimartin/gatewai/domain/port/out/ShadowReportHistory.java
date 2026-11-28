package io.github.yourimartin.gatewai.domain.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import io.github.yourimartin.gatewai.domain.model.decision.CacheOutcome;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowRoutingRow;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowSideRow;

/**
 * The stored rows the shadow report aggregates (v4 D.4, ADR 0020), and nothing
 * else: no registry, no pricing configuration, no calibration in force.
 *
 * <p>Every method reads the same requests: the {@code request_log} rows stamped
 * {@code SHADOW} in {@code [from, to)}, of {@code clientId} — or of every client when
 * it is null. Their decisions and counterfactual join on {@code correlation_id},
 * whenever they were written.
 */
public interface ShadowReportHistory {

  /** How many requests were observed, and how many of them evaluated. */
  Observed observed(Instant from, Instant to, String clientId);

  /** What the evaluated requests paid, grouped from their {@code request_log} rows. */
  List<ShadowSideRow> paid(Instant from, Instant to, String clientId);

  /** What they would have paid, grouped from their {@code shadow_counterfactual} rows. */
  List<ShadowSideRow> wouldHave(Instant from, Instant to, String clientId);

  /** Their {@code SHADOW} cache decisions, per outcome. */
  Map<CacheOutcome, Long> cacheOutcomes(Instant from, Instant to, String clientId);

  /** Their {@code SHADOW} routing decisions, grouped. */
  List<ShadowRoutingRow> routing(Instant from, Instant to, String clientId);

  /**
   * The observed requests and, of them, the evaluated ones.
   *
   * @param requests  {@code request_log} rows stamped {@code SHADOW}
   * @param evaluated of which with a counterfactual
   */
  record Observed(long requests, long evaluated) {
  }
}
