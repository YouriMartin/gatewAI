package io.github.yourimartin.gatewai.replay;

import java.time.Instant;

import tools.jackson.databind.JsonNode;

/**
 * Cost and CO2 for the run, as gatewAI's {@code GET /v1/reports/green} gives them
 * over the run's window — read from the gateway, never computed here, so the
 * figures carry the gateway's own basis and scope notes.
 *
 * <p>The window is the run's, not the run's requests: anything else the gateway
 * served between {@code from} and {@code to} is in the figures too. The report
 * says so, and {@code total_requests} beside this run's own count shows it.
 *
 * @param from    window start (the first request)
 * @param to      window end (just after the last answer)
 * @param body    the report as JSON; null when there is none
 * @param problem why there is none; null when there is one
 */
record GreenFigures(Instant from, Instant to, JsonNode body, String problem) {

  GreenFigures {
    body = body == null ? null : body.deepCopy();
  }

  @Override
  public JsonNode body() {
    return body == null ? null : body.deepCopy();
  }

  static GreenFigures unavailable(Instant from, Instant to, String problem) {
    return new GreenFigures(from, to, null, problem);
  }

  String text(String field) {
    return body == null ? null : Json.text(body.path(field));
  }

  Double number(String field) {
    return body == null ? null : Json.number(body.path(field));
  }
}
