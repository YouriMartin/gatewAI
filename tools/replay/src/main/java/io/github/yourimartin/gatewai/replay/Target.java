package io.github.yourimartin.gatewai.replay;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The endpoint under test, spoken to over plain HTTP with the JDK client.
 *
 * <p>{@code baseUrl} is what an OpenAI SDK calls its base URL: it ends with
 * {@code /v1} on gatewAI, Ollama, vLLM or the OpenAI API, and
 * {@code /chat/completions} is appended to it. gatewAI's own endpoints
 * (decisions, reports) sit under the same {@code /v1}, and {@code /actuator/info}
 * at the server root, found by dropping a trailing {@code /v1}.
 *
 * <p>Only a {@code 429} is retried, after the {@code Retry-After} the target sent
 * (one second when it sent none, sixty at most), for as long as one request's
 * waits fit in {@code maxWait}: the gateway rate-limits per client, and a replay
 * that recorded 429s would measure the limit, not the gateway. The budget is in
 * time rather than in attempts because concurrent requests share one bucket: with
 * four in flight and one token a second, each waits about four seconds, and a
 * fixed attempt count gives up on some of them. Nothing else is retried — a
 * failure is a result.
 */
final class Target {

  /** What one chat completion call produced, after any 429 retry. */
  record Exchange(int status, String cache, String model, String mode, String body,
                  long latencyMs, int attempts, long waitedMs, String error) {

    boolean ok() {
      return status >= 200 && status < 300;
    }
  }

  /** The result of a GET on a gatewAI endpoint: a body, or why there is none. */
  record Fetched(int status, JsonNode body, String error) {

    boolean ok() {
      return status == 200 && body != null;
    }

    /** What went wrong, for a report line. */
    String problem() {
      return error != null ? error : "HTTP " + status;
    }
  }

  /** Waits; replaced in tests so a Retry-After does not slow the suite down. */
  @FunctionalInterface
  interface Sleeper {
    void sleep(Duration duration) throws InterruptedException;
  }

  static final String REQUEST_ID = "X-Request-Id";
  /** How often, and how far apart, a decision is read again while its rows are not all written. */
  static final int DECISION_READS = 15;
  static final Duration DECISION_PAUSE = Duration.ofMillis(200);
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final Duration MAX_WAIT = Duration.ofSeconds(60);

  private final String baseUrl;
  private final String apiKey;
  private final String adminKey;
  private final Duration timeout;
  private final Duration maxWait;
  private final Sleeper sleeper;
  private final HttpClient http;

  Target(String baseUrl, String apiKey, String adminKey, Duration timeout, Duration maxWait,
         Sleeper sleeper) {
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    this.apiKey = apiKey;
    this.adminKey = adminKey;
    this.timeout = timeout;
    this.maxWait = maxWait;
    this.sleeper = sleeper;
    this.http = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(10))
        .build();
  }

  String baseUrl() {
    return baseUrl;
  }

  boolean hasAdminKey() {
    return adminKey != null;
  }

  /** POSTs one chat completion under {@code requestId}; never throws for an HTTP outcome. */
  Exchange chat(String requestId, String body) throws InterruptedException {
    HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
        .timeout(timeout)
        .header("Content-Type", "application/json")
        .header(REQUEST_ID, requestId)
        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
    if (apiKey != null) {
      builder.header("Authorization", "Bearer " + apiKey);
    }
    HttpRequest request = builder.build();
    long waited = 0;
    for (int attempt = 1; ; attempt++) {
      long start = System.nanoTime();
      HttpResponse<String> response;
      try {
        response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      } catch (IOException e) {
        long latency = (System.nanoTime() - start) / 1_000_000;
        return new Exchange(0, null, null, null, null, latency, attempt, waited, describe(e));
      }
      long latency = (System.nanoTime() - start) / 1_000_000;
      Duration wait = retryAfter(response);
      if (response.statusCode() == 429 && waited + wait.toMillis() <= maxWait.toMillis()) {
        sleeper.sleep(wait);
        waited += wait.toMillis();
        continue;
      }
      return new Exchange(response.statusCode(), header(response, "X-GatewAI-Cache"),
          header(response, "X-GatewAI-Model"), header(response, "X-GatewAI-Mode"),
          response.body(), latency, attempt, waited, null);
    }
  }

  /** {@code GET /models}: what the target offers, on any OpenAI-compatible server. */
  Fetched models() throws InterruptedException {
    return get(baseUrl + "/models", apiKey);
  }

  /** {@code GET /actuator/info} at the server root; only gatewAI (or Spring) answers it. */
  Fetched info() throws InterruptedException {
    if (!baseUrl.endsWith("/v1")) {
      return new Fetched(0, null, "the base URL does not end with /v1, so the server root is unknown");
    }
    return get(baseUrl.substring(0, baseUrl.length() - 3) + "/actuator/info", null);
  }

  /**
   * gatewAI's {@code GET /v1/admin/decisions/{id}}, with the admin key, read again
   * until it is complete. The gateway writes the cache and routing rows off the
   * request path ({@code AsyncDecisionRecorder}), so the answer can arrive before
   * they do: a {@code 404}, or a decision whose router part is not written yet,
   * is read again {@link #DECISION_READS} times, {@link #DECISION_PAUSE} apart. A
   * decision that stays partial is returned as it is.
   */
  Fetched decision(String requestId) throws InterruptedException {
    String url = baseUrl + "/admin/decisions/" + encode(requestId);
    Fetched fetched = get(url, adminKey);
    for (int read = 1; read < DECISION_READS && unsettled(fetched); read++) {
      sleeper.sleep(DECISION_PAUSE);
      fetched = get(url, adminKey);
    }
    return fetched;
  }

  /**
   * Not written yet, or partly: no row at all, no cache row, or no router row
   * where one is due. Only a cache hit skips the router.
   */
  static boolean unsettled(Fetched fetched) {
    if (fetched.status() == 404) {
      return true;
    }
    if (!fetched.ok()) {
      return false;
    }
    JsonNode cache = fetched.body().path("cache");
    if (!cache.isObject()) {
      return true;
    }
    return !"HIT".equals(Json.text(cache.path("outcome"))) && !fetched.body().path("routing").isObject();
  }

  /** gatewAI's {@code GET /v1/reports/green} over {@code [from, to)}. */
  Fetched greenReport(Instant from, Instant to) throws InterruptedException {
    return get(baseUrl + "/reports/green?from=" + encode(from.toString()) + "&to="
        + encode(to.toString()), adminKey != null ? adminKey : apiKey);
  }

  private Fetched get(String url, String key) throws InterruptedException {
    HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
        .timeout(Duration.ofSeconds(30))
        .header("Accept", "application/json")
        .GET();
    if (key != null) {
      builder.header("Authorization", "Bearer " + key);
    }
    try {
      HttpResponse<String> response =
          http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      if (response.statusCode() != 200) {
        return new Fetched(response.statusCode(), null, null);
      }
      return new Fetched(200, MAPPER.readTree(response.body()), null);
    } catch (IOException e) {
      return new Fetched(0, null, describe(e));
    } catch (JacksonException e) {
      return new Fetched(200, null, "the answer is not JSON");
    }
  }

  private static Duration retryAfter(HttpResponse<?> response) {
    String value = response.headers().firstValue("Retry-After").orElse("").strip();
    long seconds;
    try {
      seconds = Long.parseLong(value);
    } catch (NumberFormatException e) {
      seconds = 1;
    }
    Duration wait = Duration.ofSeconds(Math.max(1, seconds));
    return wait.compareTo(MAX_WAIT) > 0 ? MAX_WAIT : wait;
  }

  private static String header(HttpResponse<?> response, String name) {
    return response.headers().firstValue(name).map(String::strip).orElse(null);
  }

  private static String describe(IOException e) {
    String message = e.getMessage();
    return e.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }
}
