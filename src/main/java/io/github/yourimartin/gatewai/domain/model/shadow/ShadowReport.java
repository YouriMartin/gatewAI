package io.github.yourimartin.gatewai.domain.model.shadow;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

import io.github.yourimartin.gatewai.domain.model.decision.CacheOutcome;
import io.github.yourimartin.gatewai.domain.model.routing.ModelTier;

/**
 * The shadow report (v4 D.4, ADR 0020): for a shadow client — or all of them,
 * pooled — over a period, what it paid against what it would have paid, the CO2
 * on both sides, the would-hit rate, the estimated wrong-hit rate and the routing
 * mix gatewAI would have applied. Every figure re-derives from stored rows.
 *
 * <p>The two sides cover the same requests: the <b>evaluated</b> ones, those with a
 * counterfactual. The others — dropped under load, failed, no usage reported — are
 * counted as not evaluated and left out of both sides, never counted as zero cost.
 *
 * <p>A would-have saving is not netted against the wrong-hit estimate: they are two
 * figures, side by side, each with its own uncertainty.
 *
 * @param from          inclusive start of the period
 * @param to            exclusive end of the period
 * @param clientId      the shadow client; null when all are pooled
 * @param observed      requests served in shadow in the period ({@code request_log})
 * @param evaluated     of which with a counterfactual
 * @param paid          what the evaluated requests cost
 * @param wouldHave     what they would have cost had gatewAI enforced its decisions
 * @param cacheOutcomes the {@code SHADOW} cache decisions of the observed requests,
 *                      per outcome
 * @param routingMix    where gatewAI would have sent the observed requests
 * @param wrongHits     the estimated wrong-hit rate, per judge model and rubric
 */
public record ShadowReport(
    Instant from,
    Instant to,
    String clientId,
    long observed,
    long evaluated,
    ShadowSide paid,
    ShadowSide wouldHave,
    Map<CacheOutcome, Long> cacheOutcomes,
    List<ShadowRoute> routingMix,
    List<WrongHitEstimate> wrongHits
) {

  /** What the would-have figures are, stated by every view. */
  public static final String MODELLED_BASIS =
      "Would-have figures are modelled, not measured: each is priced with the token"
          + " counts of the answer the client received, since the model gatewAI would"
          + " have chosen never ran, and it would have answered differently.";

  /** Why the saving and the wrong-hit estimate stand side by side. */
  public static final String NOT_NETTED =
      "A would-hit's saving assumes the cached answer was acceptable. The estimated"
          + " wrong-hit rate questions that; the two are not netted.";

  /** What the routing mix is. */
  public static final String ROUTING_VERDICT =
      "The routing mix is the router's verdict on this traffic, not what a team would"
          + " have sent had it known.";

  public ShadowReport {
    Objects.requireNonNull(from, "from");
    Objects.requireNonNull(to, "to");
    Objects.requireNonNull(paid, "paid");
    Objects.requireNonNull(wouldHave, "wouldHave");
    cacheOutcomes = cacheOutcomes == null || cacheOutcomes.isEmpty() ? Map.of()
        : Map.copyOf(new EnumMap<>(cacheOutcomes));
    routingMix = routingMix == null ? List.of() : List.copyOf(routingMix);
    wrongHits = wrongHits == null ? List.of() : List.copyOf(wrongHits);
  }

  /**
   * Assembles the report from the stored rows of the period.
   *
   * @param billingCurrency the configured currency, which an empty side reports in
   */
  public static ShadowReport of(Instant from, Instant to, String clientId, long observed,
                                long evaluated, List<ShadowSideRow> paid,
                                List<ShadowSideRow> wouldHave,
                                Map<CacheOutcome, Long> cacheOutcomes,
                                List<ShadowRoutingRow> routing,
                                List<WouldHitCounts> wouldHits, String billingCurrency) {
    long cacheHits = cacheOutcomes.getOrDefault(CacheOutcome.HIT, 0L);
    return new ShadowReport(from, to, clientId, observed, evaluated,
        ShadowSide.of(paid, billingCurrency), ShadowSide.of(wouldHave, billingCurrency),
        cacheOutcomes, routingMix(cacheHits, routing),
        wrongHits(wouldHits, clientId));
  }

  /** Requests served in shadow but not evaluated: left out of both sides. */
  public long notEvaluated() {
    return Math.max(0, observed - evaluated);
  }

  /** Observed requests the cache decided on, would-hits included. */
  public long cacheDecided() {
    return cacheOutcomes.values().stream().mapToLong(Long::longValue).sum();
  }

  /** Would-hits among them. */
  public long wouldHits() {
    return cacheOutcomes.getOrDefault(CacheOutcome.HIT, 0L);
  }

  /** Share of the cache's decisions that would have been hits; null when none. */
  public Double wouldHitRate() {
    long decided = cacheDecided();
    return decided == 0 ? null : (double) wouldHits() / decided;
  }

  /** Observed requests with no routing verdict recorded: dropped, failed, or unrouted. */
  public long routingUndecided() {
    long routed = routingMix.stream().mapToLong(ShadowRoute::requests).sum();
    return Math.max(0, observed - routed);
  }

  /**
   * Paid minus would have paid, per currency: positive is what enforcing would have
   * saved. A currency that only one side holds is compared with zero.
   */
  public Map<String, Double> costDifferenceByCurrency() {
    Map<String, Double> difference = new LinkedHashMap<>();
    for (String currency : new TreeSet<>(currencies())) {
      difference.put(currency,
          paid.costs().costByCurrency().getOrDefault(currency, 0.0)
              - wouldHave.costs().costByCurrency().getOrDefault(currency, 0.0));
    }
    return difference;
  }

  /** One sentence on the requests left out of both sides; empty when there are none. */
  public String notEvaluatedNote() {
    if (notEvaluated() == 0) {
      return "";
    }
    return notEvaluated() + " of " + observed + " observed request(s) were not evaluated"
        + " (dropped under load, failed, or no usage reported): they are left out of"
        + " both sides, not counted as zero cost.";
  }

  private List<String> currencies() {
    List<String> currencies = new ArrayList<>(paid.costs().costByCurrency().keySet());
    currencies.addAll(wouldHave.costs().costByCurrency().keySet());
    return currencies;
  }

  /**
   * The would-hits as a {@code cache} bucket, the requests the chain cannot honour
   * as {@code pass-through}, the rest per chosen model — largest first.
   */
  static List<ShadowRoute> routingMix(long cacheHits, List<ShadowRoutingRow> routing) {
    long passThrough = 0;
    Map<String, Long> perModel = new TreeMap<>();
    Map<String, ModelTier> tiers = new TreeMap<>();
    for (ShadowRoutingRow row : routing) {
      if (row.passThrough()) {
        passThrough += row.requests();
      } else if (row.model() != null) {
        perModel.merge(row.model(), row.requests(), Long::sum);
        tiers.putIfAbsent(row.model(), row.tier());
      }
    }
    List<ShadowRoute> mix = new ArrayList<>();
    if (cacheHits > 0) {
      mix.add(new ShadowRoute(ShadowRoute.CACHE, null, cacheHits));
    }
    perModel.forEach((model, count) -> mix.add(new ShadowRoute(model, tiers.get(model), count)));
    if (passThrough > 0) {
      mix.add(new ShadowRoute(ShadowRoute.PASS_THROUGH, null, passThrough));
    }
    mix.sort(Comparator.comparingLong(ShadowRoute::requests).reversed());
    return mix;
  }

  /**
   * The wrong-hit estimates of one client, or of all clients pooled per judge model
   * and rubric: a pooled estimate is one interval over all the verdicts, not an
   * average of per-client rates.
   */
  static List<WrongHitEstimate> wrongHits(List<WouldHitCounts> counts, String clientId) {
    if (clientId != null) {
      return counts.stream().filter(c -> clientId.equals(c.clientId()))
          .map(WrongHitEstimate::of).toList();
    }
    Map<List<String>, List<WouldHitCounts>> byJudge = new LinkedHashMap<>();
    for (WouldHitCounts c : counts) {
      byJudge.computeIfAbsent(Arrays.asList(c.judgeModel(), c.rubricVersion()),
          key -> new ArrayList<>()).add(c);
    }
    return byJudge.values().stream().map(ShadowReport::pooled).map(WrongHitEstimate::of)
        .toList();
  }

  private static WouldHitCounts pooled(List<WouldHitCounts> group) {
    long wouldHits = 0;
    long beyondWindow = 0;
    long yes = 0;
    long no = 0;
    long unsure = 0;
    long failed = 0;
    double similaritySum = 0;
    long similarityWeight = 0;
    for (WouldHitCounts c : group) {
      wouldHits += c.wouldHits();
      beyondWindow += c.beyondWindow();
      yes += c.yes();
      no += c.no();
      unsure += c.unsure();
      failed += c.failed();
      if (c.meanSimilarity() != null) {
        similaritySum += c.meanSimilarity() * c.wouldHits();
        similarityWeight += c.wouldHits();
      }
    }
    WouldHitCounts first = group.getFirst();
    return new WouldHitCounts(null, first.judgeModel(), first.rubricVersion(), wouldHits,
        similarityWeight == 0 ? null : similaritySum / similarityWeight, beyondWindow, yes,
        no, unsure, failed);
  }
}
