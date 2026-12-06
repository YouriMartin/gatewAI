package io.github.yourimartin.gatewai.replay;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Every figure of the report, derived from the request records and nothing else,
 * so the CSV beside the report re-derives each one.
 *
 * @param items         dataset items played
 * @param requests      requests sent
 * @param ok            requests answered 2xx
 * @param retries       429 answers retried after their Retry-After
 * @param waitedMs      time spent waiting on those Retry-After
 * @param gateway       the target is a gatewAI (decided once, by {@code Main})
 * @param outcomes      {@code X-GatewAI-Cache} values over the 2xx answers ({@code none} when absent)
 * @param categories    per category, in dataset order
 * @param sameContext   requests judged YES, and how many were hits
 * @param crossContext  requests judged NO, and how many were hits
 * @param crossHits     each hit on a request judged NO
 * @param latency       overall, then per cache outcome; 2xx answers only
 * @param passThrough   requests that declared tools
 * @param decisions     what the decision pull returned; null when it did not run
 * @param failures      requests that did not get a 2xx
 * @param notSent       requests the dataset describes that were never sent
 */
record Summary(int items, int requests, int ok, int retries, long waitedMs, boolean gateway,
               Map<String, Integer> outcomes, List<CategoryStats> categories, Judged sameContext,
               Judged crossContext, List<CrossHit> crossHits, List<Latency> latency,
               PassThrough passThrough, Decisions decisions, List<RequestRecord> failures,
               List<NotSent> notSent) {

  /**
   * One category's row. {@code hitRate} is over the 2xx answers.
   *
   * @param notSent requests of the category that were never sent
   * @param steps   the same counts per step ({@code 1}, {@code 2}, {@code tool}…), turns in order
   */
  record CategoryStats(String name, int requests, int ok, int hit, int miss, int bypass, int judgedYes,
                       int yesHits, int judgedNo, int noHits, int notSent, Map<String, StepStats> steps) {

    Double hitRate() {
      return ok == 0 ? null : (double) hit / ok;
    }
  }

  /**
   * One step of a category: turn 3 of every long conversation, say.
   *
   * @param reasons {@code cache.reason} from the decision trace; empty without it
   */
  record StepStats(int requests, int ok, int hit, int miss, int bypass, Map<String, Integer> reasons) {
  }

  /**
   * Requests carrying one judgment, the hits among their 2xx answers, and how many
   * judged requests were never sent (they are in no denominator, so they are named).
   */
  record Judged(int requests, int ok, int hits, int notSent) {

    Double rate() {
      return ok == 0 ? null : (double) hits / ok;
    }
  }

  /**
   * A hit served to a request judged NO.
   *
   * @param servedFrom the item and step whose answer was served, from the decision's origin
   *                   id; null when the decision was not pulled or names a request outside
   *                   this run
   */
  record CrossHit(RequestRecord record, String servedFrom) {
  }

  /** Client-side latency, send to last byte, in milliseconds (nearest-rank percentiles). */
  record Latency(String label, int count, long p50, long p95, long max) {
  }

  /**
   * Requests that declared tools, served by pass-through on gatewAI (ADR 0016).
   *
   * @param roundTrips items with a scripted tool result
   * @param toolCalls  of those, how many got a tool call back
   * @param completed  of those, how many got a 2xx final answer to the tool result
   * @param routed     requests the decision trace marks as pass-through; null without decisions
   */
  record PassThrough(int requests, int ok, int roundTrips, int toolCalls, int completed,
                     Integer routed) {

    Double successRate() {
      return requests == 0 ? null : (double) ok / requests;
    }
  }

  /**
   * The decision pull.
   *
   * @param pulled   decisions read back
   * @param missing  requests with none, by reason
   * @param tiers    {@code chosenTier} over the decisions that have one
   * @param reasons  {@code cache.reason} over the decisions that have one
   */
  record Decisions(int pulled, Map<String, Integer> missing, Map<String, Integer> tiers,
                   Map<String, Integer> reasons) {
  }

  static Summary of(Dataset dataset, List<RequestRecord> records, List<NotSent> notSent,
                    boolean decisionsPulled, boolean gateway) {
    List<RequestRecord> ok = records.stream().filter(RequestRecord::ok).toList();
    Map<String, Integer> outcomes = new LinkedHashMap<>();
    for (String outcome : List.of("HIT", "MISS", "BYPASS")) {
      outcomes.put(outcome, 0);
    }
    for (RequestRecord record : ok) {
      outcomes.merge(record.cache() == null ? "none" : record.cache(), 1, Integer::sum);
    }
    return new Summary(dataset.size(), records.size(), ok.size(),
        records.stream().mapToInt(r -> r.exchange().attempts() - 1).sum(),
        records.stream().mapToLong(r -> r.exchange().waitedMs()).sum(),
        gateway, outcomes, categories(dataset, records, notSent),
        judged(records, notSent, DatasetItem.Judgment.YES), judged(records, notSent, DatasetItem.Judgment.NO),
        crossHits(records), latency(ok), passThrough(dataset, records, decisionsPulled),
        decisionsPulled ? decisions(records) : null,
        records.stream().filter(r -> !r.ok()).toList(), List.copyOf(notSent));
  }

  private static List<CategoryStats> categories(Dataset dataset, List<RequestRecord> records,
                                                List<NotSent> notSent) {
    Map<String, List<RequestRecord>> byCategory = new LinkedHashMap<>();
    dataset.items().forEach(item -> byCategory.computeIfAbsent(item.category(), c -> new ArrayList<>()));
    for (RequestRecord record : records) {
      byCategory.computeIfAbsent(record.category(), c -> new ArrayList<>()).add(record);
    }
    List<CategoryStats> stats = new ArrayList<>();
    byCategory.forEach((name, rows) -> {
      List<RequestRecord> ok = rows.stream().filter(RequestRecord::ok).toList();
      stats.add(new CategoryStats(name, rows.size(), ok.size(),
          count(ok, RequestRecord::hit), count(ok, r -> "MISS".equals(r.cache())),
          count(ok, r -> "BYPASS".equals(r.cache())),
          count(ok, r -> r.judgment() == DatasetItem.Judgment.YES),
          count(ok, r -> r.judgment() == DatasetItem.Judgment.YES && r.hit()),
          count(ok, r -> r.judgment() == DatasetItem.Judgment.NO),
          count(ok, r -> r.judgment() == DatasetItem.Judgment.NO && r.hit()),
          (int) notSent.stream().filter(n -> n.category().equals(name)).count(),
          steps(rows)));
    });
    return stats;
  }

  private static Map<String, StepStats> steps(List<RequestRecord> rows) {
    Map<String, List<RequestRecord>> byStep = new LinkedHashMap<>();
    rows.stream()
        .sorted((a, b) -> Integer.compare(stepOrder(a.step()), stepOrder(b.step())))
        .forEach(r -> byStep.computeIfAbsent(r.step(), s -> new ArrayList<>()).add(r));
    Map<String, StepStats> steps = new LinkedHashMap<>();
    byStep.forEach((step, stepRows) -> {
      List<RequestRecord> ok = stepRows.stream().filter(RequestRecord::ok).toList();
      Map<String, Integer> reasons = new LinkedHashMap<>();
      stepRows.stream()
          .filter(r -> r.decision() != null && r.decision().cacheReason() != null)
          .forEach(r -> reasons.merge(r.decision().cacheReason(), 1, Integer::sum));
      steps.put(step, new StepStats(stepRows.size(), ok.size(), count(ok, RequestRecord::hit),
          count(ok, r -> "MISS".equals(r.cache())), count(ok, r -> "BYPASS".equals(r.cache())), reasons));
    });
    return steps;
  }

  /** Turns in number order, the tool leg after them. */
  private static int stepOrder(String step) {
    try {
      return Integer.parseInt(step);
    } catch (NumberFormatException e) {
      return Integer.MAX_VALUE;
    }
  }

  private static Judged judged(List<RequestRecord> records, List<NotSent> notSent,
                               DatasetItem.Judgment judgment) {
    List<RequestRecord> judged = records.stream().filter(r -> r.judgment() == judgment).toList();
    List<RequestRecord> ok = judged.stream().filter(RequestRecord::ok).toList();
    return new Judged(judged.size(), ok.size(), count(ok, RequestRecord::hit),
        (int) notSent.stream().filter(n -> n.judgment() == judgment).count());
  }

  private static List<CrossHit> crossHits(List<RequestRecord> records) {
    Map<String, RequestRecord> byId = new HashMap<>();
    records.forEach(r -> byId.put(r.requestId(), r));
    List<CrossHit> hits = new ArrayList<>();
    for (RequestRecord record : records) {
      if (record.ok() && record.hit() && record.judgment() == DatasetItem.Judgment.NO) {
        String origin = record.decision() == null ? null : record.decision().originCorrelationId();
        RequestRecord source = origin == null ? null : byId.get(origin);
        hits.add(new CrossHit(record, source == null ? null : source.itemId() + " #" + source.step()));
      }
    }
    return hits;
  }

  private static List<Latency> latency(List<RequestRecord> ok) {
    List<Latency> rows = new ArrayList<>();
    rows.add(latency("all", ok));
    for (String outcome : List.of("HIT", "MISS", "BYPASS")) {
      List<RequestRecord> rowsOf = ok.stream().filter(r -> outcome.equals(r.cache())).toList();
      if (!rowsOf.isEmpty()) {
        rows.add(latency(outcome, rowsOf));
      }
    }
    return rows;
  }

  private static Latency latency(String label, List<RequestRecord> rows) {
    long[] sorted = rows.stream().mapToLong(r -> r.exchange().latencyMs()).sorted().toArray();
    if (sorted.length == 0) {
      return new Latency(label, 0, 0, 0, 0);
    }
    return new Latency(label, sorted.length, percentile(sorted, 50), percentile(sorted, 95),
        sorted[sorted.length - 1]);
  }

  /** Nearest-rank percentile of an ascending, non-empty array. */
  static long percentile(long[] sorted, int p) {
    int rank = (int) Math.ceil(p / 100.0 * sorted.length);
    return sorted[Math.max(0, rank - 1)];
  }

  private static PassThrough passThrough(Dataset dataset, List<RequestRecord> records,
                                         boolean decisionsPulled) {
    List<RequestRecord> tools = records.stream().filter(RequestRecord::hasTools).toList();
    int roundTrips = 0;
    int toolCalls = 0;
    int completed = 0;
    for (DatasetItem item : dataset.items()) {
      if (item.toolResult() == null) {
        continue;
      }
      roundTrips++;
      List<RequestRecord> legs = records.stream().filter(r -> r.itemIndex() == item.index()).toList();
      if (legs.stream().anyMatch(r -> "1".equals(r.step()) && r.ok() && r.toolCall())) {
        toolCalls++;
      }
      if (legs.stream().anyMatch(r -> "tool".equals(r.step()) && r.ok())) {
        completed++;
      }
    }
    Integer routed = decisionsPulled
        ? count(tools, r -> r.decision() != null && r.decision().passThrough()) : null;
    return new PassThrough(tools.size(), count(tools, RequestRecord::ok), roundTrips, toolCalls,
        completed, routed);
  }

  private static Decisions decisions(List<RequestRecord> records) {
    Map<String, Integer> missing = new LinkedHashMap<>();
    Map<String, Integer> tiers = new LinkedHashMap<>();
    Map<String, Integer> reasons = new LinkedHashMap<>();
    int pulled = 0;
    for (RequestRecord record : records) {
      Decision decision = record.decision();
      if (decision == null) {
        missing.merge(String.valueOf(record.decisionProblem()), 1, Integer::sum);
        continue;
      }
      pulled++;
      if (decision.chosenTier() != null) {
        tiers.merge(decision.chosenTier(), 1, Integer::sum);
      }
      if (decision.cacheReason() != null) {
        reasons.merge(decision.cacheReason(), 1, Integer::sum);
      }
    }
    return new Decisions(pulled, missing, tiers, reasons);
  }

  private static int count(List<RequestRecord> rows, Predicate<RequestRecord> predicate) {
    return (int) rows.stream().filter(predicate).count();
  }
}
