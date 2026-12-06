package io.github.yourimartin.gatewai.replay;

import java.util.Map;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Renders {@code summary.json}: the report's figures for a script to read (a CI
 * check, a comparison of two runs). Rates are fractions, null when their
 * denominator is zero; the gateway's green report is embedded as it came.
 *
 * <p>{@code scripts/replay-check.sh} reads these keys, and {@code SummaryJsonTest}
 * pins them: renaming one is a change to that check too.
 */
final class SummaryJson {

  private static final ObjectMapper MAPPER = JsonMapper.builder()
      .enable(SerializationFeature.INDENT_OUTPUT)
      .build();

  private SummaryJson() {
  }

  static String render(RunInfo info, Summary s, GreenFigures green) {
    ObjectNode root = MAPPER.createObjectNode();
    ObjectNode run = root.putObject("run");
    for (String[] line : info.lines()) {
      run.put(line[0], line[1]);
    }
    root.put("items", s.items());
    root.put("requests", s.requests());
    root.put("ok", s.ok());
    root.put("failed", s.requests() - s.ok());
    root.put("retried_429", s.retries());
    root.put("not_sent", s.notSent().size());
    root.put("gateway", s.gateway());
    putCounts(root.putObject("cache"), s.outcomes());
    ObjectNode categories = root.putObject("categories");
    for (Summary.CategoryStats c : s.categories()) {
      ObjectNode node = categories.putObject(c.name());
      node.put("requests", c.requests());
      node.put("ok", c.ok());
      node.put("hit", c.hit());
      node.put("miss", c.miss());
      node.put("bypass", c.bypass());
      node.put("hit_rate", c.hitRate());
      node.put("judged_yes", c.judgedYes());
      node.put("judged_yes_hits", c.yesHits());
      node.put("judged_no", c.judgedNo());
      node.put("judged_no_hits", c.noHits());
      node.put("not_sent", c.notSent());
      ObjectNode steps = node.putObject("steps");
      c.steps().forEach((step, stats) -> {
        ObjectNode stepNode = steps.putObject(step);
        stepNode.put("requests", stats.requests());
        stepNode.put("ok", stats.ok());
        stepNode.put("hit", stats.hit());
        stepNode.put("miss", stats.miss());
        stepNode.put("bypass", stats.bypass());
        putCounts(stepNode.putObject("cache_reasons"), stats.reasons());
      });
    }
    judged(root.putObject("cross_context"), s.crossContext());
    judged(root.putObject("same_context"), s.sameContext());
    ObjectNode latency = root.putObject("latency_ms");
    for (Summary.Latency row : s.latency()) {
      ObjectNode node = latency.putObject(row.label());
      node.put("count", row.count());
      node.put("p50", row.p50());
      node.put("p95", row.p95());
      node.put("max", row.max());
    }
    Summary.PassThrough p = s.passThrough();
    ObjectNode passThrough = root.putObject("tool_calling");
    passThrough.put("requests", p.requests());
    passThrough.put("ok", p.ok());
    passThrough.put("success_rate", p.successRate());
    passThrough.put("round_trips", p.roundTrips());
    passThrough.put("tool_calls", p.toolCalls());
    passThrough.put("completed", p.completed());
    passThrough.put("traced_as_pass_through", p.routed());
    if (s.decisions() != null) {
      ObjectNode decisions = root.putObject("decisions");
      decisions.put("pulled", s.decisions().pulled());
      putCounts(decisions.putObject("missing"), s.decisions().missing());
      putCounts(decisions.putObject("tiers"), s.decisions().tiers());
      putCounts(decisions.putObject("cache_reasons"), s.decisions().reasons());
    }
    ArrayNode notSent = root.putArray("not_sent_requests");
    for (NotSent n : s.notSent()) {
      notSent.addObject().put("item_id", n.itemId()).put("step", n.step()).put("category", n.category())
          .put("judgment", n.judgment() == null ? null : n.judgment().name()).put("reason", n.reason());
    }
    if (green.body() != null) {
      root.set("green_report", green.body());
    } else {
      root.put("green_report_unavailable", s.gateway() ? green.problem() : "not a gatewAI");
    }
    return MAPPER.writeValueAsString(root) + "\n";
  }

  private static void judged(ObjectNode node, Summary.Judged judged) {
    node.put("requests", judged.requests());
    node.put("ok", judged.ok());
    node.put("hits", judged.hits());
    node.put("rate", judged.rate());
    node.put("not_sent", judged.notSent());
  }

  private static void putCounts(ObjectNode node, Map<String, Integer> counts) {
    counts.forEach(node::put);
  }
}
