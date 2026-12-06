package io.github.yourimartin.gatewai.replay;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Renders {@code requests.csv}: one row per request sent, every column the report
 * is derived from. The run's header comes first as {@code #} lines (read it with
 * {@code pandas.read_csv(path, comment="#")}); any field holding a {@code #} is
 * quoted, so it is never taken for a comment.
 */
final class RequestCsv {

  static final List<String> COLUMNS = List.of("sequence", "item_id", "step", "category", "language",
      "judgment", "has_tools", "request_id", "started_at", "status", "attempts", "waited_ms",
      "latency_ms", "cache", "gatewai_model", "gatewai_mode", "model", "finish_reason", "tool_call",
      "prompt_tokens", "completion_tokens", "decision_cache", "decision_reason", "similarity",
      "threshold", "served_from_request_id", "routing_reason", "routing_tier", "routing_model",
      "conversation_routing", "decision_problem", "error");

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final int MAX_ERROR = 300;

  private RequestCsv() {
  }

  static String render(RunInfo info, List<RequestRecord> records) {
    StringBuilder csv = new StringBuilder();
    for (String[] line : info.lines()) {
      csv.append("# ").append(line[0]).append(": ").append(oneLine(line[1])).append('\n');
    }
    csv.append(String.join(",", COLUMNS)).append('\n');
    for (RequestRecord r : records) {
      Decision d = r.decision();
      Target.Exchange e = r.exchange();
      List<Object> values = new ArrayList<>(List.of(r.sequence(), r.itemId(), r.step(), r.category()));
      values.add(r.language());
      values.add(r.judgment());
      values.add(r.hasTools());
      values.add(r.requestId());
      values.add(r.startedAt());
      values.add(e.status() == 0 ? null : e.status());
      values.add(e.attempts());
      values.add(e.waitedMs());
      values.add(e.latencyMs());
      values.add(e.cache());
      values.add(e.model());
      values.add(e.mode());
      values.add(r.model());
      values.add(r.finishReason());
      values.add(r.toolCall());
      values.add(r.promptTokens());
      values.add(r.completionTokens());
      values.add(d == null ? null : d.cacheOutcome());
      values.add(d == null ? null : d.cacheReason());
      values.add(d == null ? null : d.similarity());
      values.add(d == null ? null : d.threshold());
      values.add(d == null ? null : d.originCorrelationId());
      values.add(d == null ? null : d.routingReason());
      values.add(d == null ? null : d.chosenTier());
      values.add(d == null ? null : d.chosenModel());
      values.add(d == null ? null : d.conversationRouting());
      values.add(r.decisionProblem());
      values.add(errorText(r));
      List<String> cells = new ArrayList<>(values.size());
      values.forEach(v -> cells.add(field(v)));
      csv.append(String.join(",", cells)).append('\n');
    }
    return csv.toString();
  }

  /**
   * Why a request has no 2xx answer: the transport error, else the OpenAI error
   * envelope's message, else the body's start. Null on a 2xx.
   */
  static String errorText(RequestRecord record) {
    Target.Exchange exchange = record.exchange();
    if (exchange.error() != null) {
      return exchange.error();
    }
    if (exchange.ok()) {
      return null;
    }
    String body = exchange.body() == null ? "" : exchange.body();
    try {
      JsonNode message = MAPPER.readTree(body).path("error").path("message");
      if (message.isString()) {
        return truncate(message.asString());
      }
    } catch (JacksonException e) {
      // Not JSON: fall back to the raw body.
    }
    return body.isBlank() ? "empty body" : truncate(oneLine(body));
  }

  private static String field(Object value) {
    if (value == null) {
      return "";
    }
    String text = value.toString();
    if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")
        || text.contains("#")) {
      return '"' + text.replace("\"", "\"\"") + '"';
    }
    return text;
  }

  private static String truncate(String text) {
    return text.length() <= MAX_ERROR ? text : text.substring(0, MAX_ERROR) + "…";
  }

  private static String oneLine(String text) {
    return text.replace('\r', ' ').replace('\n', ' ');
  }
}
