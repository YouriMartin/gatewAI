package io.github.yourimartin.gatewai.infrastructure.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code shadow_counterfactual} (v4 D.4), purged with the decision tables, and the
 * shadow report's queries (ADR 0020).
 *
 * <p>Every report query reads the same requests: the {@code request_log} rows stamped
 * {@code SHADOW} in {@code [from, to)}, of {@code client} or of every client when it
 * is null. The other tables join them on {@code correlation_id}, through
 * {@code EXISTS} so a request is never counted twice. Aggregated in the database, so
 * a long period never loads its rows.
 */
interface SpringDataShadowCounterfactualRepository
    extends JpaRepository<ShadowCounterfactualEntity, UUID> {

  @Modifying
  @Query("delete from ShadowCounterfactualEntity e where e.createdAt < :cutoff")
  int deleteByCreatedAtBefore(@Param("cutoff") Instant cutoff);

  /**
   * The observed-requests filter on {@code request_log r}, shared by every query. A
   * plain string, spaces at both ends: a text block would strip the space it is
   * glued to.
   */
  String OBSERVED = " r.mode = 'SHADOW'"
      + " AND r.timestamp >= :from AND r.timestamp < :to"
      + " AND (CAST(:client AS varchar) IS NULL OR r.client_id = :client) ";

  /** Observed requests, then of them the evaluated ones. */
  @Query(nativeQuery = true, value = """
      SELECT count(*),
             count(*) FILTER (WHERE EXISTS (
                 SELECT 1 FROM shadow_counterfactual c
                  WHERE c.correlation_id = r.correlation_id))
        FROM request_log r
       WHERE """ + OBSERVED)
  List<Object[]> observed(@Param("from") Instant from, @Param("to") Instant to,
                          @Param("client") String clientId);

  /**
   * What the evaluated requests paid: model, currency, basis, energy source, from
   * cache (always false), requests, cost, energy, CO2, split rows with no cached
   * tokens reported.
   */
  @Query(nativeQuery = true, value = """
      SELECT r.model, r.currency, r.pricing_basis, r.energy_source, false,
             count(*), sum(r.cost), sum(r.energy_kwh), sum(r.grams_co2),
             count(*) FILTER (WHERE r.pricing_basis = 'SPLIT'
                 AND r.cached_prompt_tokens IS NULL AND r.prompt_tokens > 0)
        FROM request_log r
       WHERE """ + OBSERVED + """

         AND EXISTS (SELECT 1 FROM shadow_counterfactual c
                      WHERE c.correlation_id = r.correlation_id)
       GROUP BY r.model, r.currency, r.pricing_basis, r.energy_source""")
  List<Object[]> paid(@Param("from") Instant from, @Param("to") Instant to,
                      @Param("client") String clientId);

  /** What they would have paid: the same columns, from their counterfactuals. */
  @Query(nativeQuery = true, value = """
      SELECT c.model, c.currency, c.pricing_basis, c.energy_source,
             c.outcome = 'WOULD_HIT',
             count(*), sum(c.cost), sum(c.energy_kwh), sum(c.grams_co2),
             count(*) FILTER (WHERE c.pricing_basis = 'SPLIT'
                 AND c.cached_prompt_tokens IS NULL AND c.prompt_tokens > 0)
        FROM shadow_counterfactual c
       WHERE EXISTS (SELECT 1 FROM request_log r
                      WHERE r.correlation_id = c.correlation_id
                        AND """ + OBSERVED + """
      )
       GROUP BY c.model, c.currency, c.pricing_basis, c.energy_source,
                c.outcome = 'WOULD_HIT'""")
  List<Object[]> wouldHave(@Param("from") Instant from, @Param("to") Instant to,
                           @Param("client") String clientId);

  /** Their {@code SHADOW} cache decisions: outcome, count. */
  @Query(nativeQuery = true, value = """
      SELECT d.outcome, count(*)
        FROM cache_decision d
       WHERE d.mode = 'SHADOW'
         AND EXISTS (SELECT 1 FROM request_log r
                      WHERE r.correlation_id = d.correlation_id
                        AND """ + OBSERVED + """
      )
       GROUP BY d.outcome""")
  List<Object[]> cacheOutcomes(@Param("from") Instant from, @Param("to") Instant to,
                               @Param("client") String clientId);

  /** Their {@code SHADOW} routing decisions: tier, model, reason, count. */
  @Query(nativeQuery = true, value = """
      SELECT d.chosen_tier, d.chosen_model_id, d.decision_reason, count(*)
        FROM routing_decision d
       WHERE d.mode = 'SHADOW'
         AND EXISTS (SELECT 1 FROM request_log r
                      WHERE r.correlation_id = d.correlation_id
                        AND """ + OBSERVED + """
      )
       GROUP BY d.chosen_tier, d.chosen_model_id, d.decision_reason""")
  List<Object[]> routing(@Param("from") Instant from, @Param("to") Instant to,
                         @Param("client") String clientId);
}
