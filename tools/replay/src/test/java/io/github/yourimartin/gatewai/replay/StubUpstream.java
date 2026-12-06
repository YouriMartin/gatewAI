package io.github.yourimartin.gatewai.replay;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A scripted OpenAI-compatible server on a free port, for the tests.
 *
 * <p>As a <b>gateway</b> it behaves like gatewAI on the {@code mock} profile, in
 * the parts the replay reads: an exact cache keyed on the whole message list (so a
 * different history or system prompt misses, an identical request hits), an echo
 * answer, a scripted tool call, the {@code X-GatewAI-*} headers, the decision API
 * and the green report. As a <b>plain upstream</b> it sends none of gatewAI's
 * headers or endpoints. It can also answer {@code 429} a set number of times.
 */
final class StubUpstream implements AutoCloseable {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final HttpServer server;
  private final boolean gateway;
  private final Map<String, String> cache = Collections.synchronizedMap(new HashMap<>());
  private final Map<String, ObjectNode> decisions = Collections.synchronizedMap(new HashMap<>());
  private final List<JsonNode> received = Collections.synchronizedList(new ArrayList<>());
  private final List<String> requestIds = Collections.synchronizedList(new ArrayList<>());
  private final AtomicInteger rateLimited = new AtomicInteger();
  private volatile String authorization;

  private StubUpstream(boolean gateway) throws IOException {
    this.gateway = gateway;
    this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", this::chat);
    server.createContext("/v1/models", this::models);
    if (gateway) {
      server.createContext("/v1/admin/decisions/", this::decision);
      server.createContext("/v1/reports/green", this::green);
      server.createContext("/actuator/info",
          ex -> send(ex, 200, "{\"build\":{\"name\":\"gatewAI\",\"version\":\"9.9.9-test\"}}"));
    }
    server.start();
  }

  static StubUpstream gateway() throws IOException {
    return new StubUpstream(true);
  }

  static StubUpstream plain() throws IOException {
    return new StubUpstream(false);
  }

  String baseUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
  }

  /** The next {@code times} chat requests get a 429 with {@code Retry-After: 2}. */
  void rateLimitNext(int times) {
    rateLimited.set(times);
  }

  List<JsonNode> received() {
    return List.copyOf(received);
  }

  List<String> requestIds() {
    return List.copyOf(requestIds);
  }

  String authorization() {
    return authorization;
  }

  @Override
  public void close() {
    server.stop(0);
  }

  private void chat(HttpExchange exchange) throws IOException {
    authorization = exchange.getRequestHeaders().getFirst("Authorization");
    if (rateLimited.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
      exchange.getResponseHeaders().add("Retry-After", "2");
      send(exchange, 429, "{\"error\":{\"message\":\"Rate limit exceeded\"}}");
      return;
    }
    JsonNode request = MAPPER.readTree(exchange.getRequestBody().readAllBytes());
    received.add(request);
    String requestId = exchange.getRequestHeaders().getFirst("X-Request-Id");
    requestIds.add(requestId);
    JsonNode messages = request.path("messages");
    JsonNode last = messages.path(messages.size() - 1);
    if ("fail".equals(last.path("content").asString(""))) {
      send(exchange, 502, "{\"error\":{\"message\":\"Upstream unreachable\",\"type\":\"upstream_error\"}}");
      return;
    }
    boolean tools = request.path("tools").isArray() && !request.path("tools").isEmpty();
    ObjectNode decision = MAPPER.createObjectNode();
    ObjectNode cacheDecision = decision.putObject("cache");
    String outcome;
    String content = null;
    boolean toolCall = false;
    if (tools) {
      outcome = "BYPASS";
      toolCall = !"tool".equals(last.path("role").asString(""));
      content = toolCall ? null : "Final answer using " + last.path("content").asString("");
      decision.putObject("routing").put("decisionReason", "PASSTHROUGH_DEFAULT");
    } else {
      String key = messages.toString();
      String origin = cache.get(key);
      if (origin != null) {
        outcome = "HIT";
        cacheDecision.put("similarityScore", 1.0).put("originCorrelationId", origin);
      } else {
        outcome = "MISS";
        cache.put(key, requestId);
        decision.putObject("routing").put("decisionReason", "MATCH").put("chosenTier", "LOCAL");
      }
      content = "silent".equals(last.path("content").asString("")) ? null
          : "echo: " + last.path("content").asString("");
    }
    cacheDecision.put("outcome", outcome);
    decisions.put(requestId, decision);
    if (gateway) {
      exchange.getResponseHeaders().add("X-GatewAI-Cache", outcome);
      exchange.getResponseHeaders().add("X-GatewAI-Model", "stub-model");
    }
    send(exchange, 200, answer(content, toolCall).toString());
  }

  private static ObjectNode answer(String content, boolean toolCall) {
    ObjectNode answer = MAPPER.createObjectNode();
    answer.put("model", "stub-model");
    ObjectNode message = answer.putArray("choices").addObject()
        .put("finish_reason", toolCall ? "tool_calls" : "stop")
        .putObject("message").put("role", "assistant");
    message.put("content", content);
    if (toolCall) {
      ObjectNode call = message.putArray("tool_calls").addObject().put("id", "call_1").put("type", "function");
      call.putObject("function").put("name", "lookup").put("arguments", "{}");
    }
    answer.putObject("usage").put("prompt_tokens", 7).put("completion_tokens", 3);
    return answer;
  }

  private void models(HttpExchange exchange) throws IOException {
    send(exchange, 200, "{\"object\":\"list\",\"data\":[{\"id\":\"stub-model\"}]}");
  }

  private void decision(HttpExchange exchange) throws IOException {
    String id = exchange.getRequestURI().getPath().substring("/v1/admin/decisions/".length());
    ObjectNode decision = decisions.get(id);
    if (decision == null) {
      send(exchange, 404, "{\"error\":{\"message\":\"decision_not_found\"}}");
      return;
    }
    send(exchange, 200, decision.toString());
  }

  private void green(HttpExchange exchange) throws IOException {
    send(exchange, 200, """
        {"total_requests": %d, "total_cost": 0.0, "currency": "USD", "pricing_basis": "NONE",
         "pricing_note": "No price is declared: a zero cost means not priced.",
         "total_grams_co2": 0.0, "emissions_scope": "ALL_EXCLUDED",
         "emissions_scope_note": "Every inference was served by a model excluded from scope.",
         "scope_basis": "Location-based Scope 2 only."}
        """.formatted(received.size()));
  }

  private static void send(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream out = exchange.getResponseBody()) {
      out.write(bytes);
    }
  }
}
