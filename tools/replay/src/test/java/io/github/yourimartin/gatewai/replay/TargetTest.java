package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

class TargetTest {

  private HttpServer server;
  private final AtomicInteger calls = new AtomicInteger();
  private final AtomicInteger decisionReads = new AtomicInteger();
  private volatile String retryAfter = "3";
  private volatile int limitedCalls;
  private volatile String lastQuery;
  private final List<Duration> waits = new ArrayList<>();

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", ex -> {
      if (calls.incrementAndGet() <= limitedCalls) {
        if (retryAfter != null) {
          ex.getResponseHeaders().add("Retry-After", retryAfter);
        }
        send(ex, 429, "{}");
        return;
      }
      ex.getResponseHeaders().add("X-GatewAI-Cache", " MISS ");
      ex.getResponseHeaders().add("X-GatewAI-Model", "local-small");
      send(ex, 200, "{\"choices\":[]}");
    });
    server.createContext("/v1/reports/green", ex -> {
      lastQuery = ex.getRequestURI().getRawQuery();
      send(ex, 200, "not json");
    });
    server.createContext("/actuator/info", ex -> send(ex, 200, "{\"build\":{\"version\":\"1.2.3\"}}"));
    // Written in steps, as AsyncDecisionRecorder may leave it: nothing, the cache row, both rows.
    server.createContext("/v1/admin/decisions/late", ex -> {
      int read = decisionReads.incrementAndGet();
      if (read == 1) {
        send(ex, 404, "{}");
      } else if (read == 2) {
        send(ex, 200, "{\"cache\":{\"outcome\":\"MISS\"},\"routing\":null}");
      } else {
        send(ex, 200, "{\"cache\":{\"outcome\":\"MISS\"},\"routing\":{\"chosenTier\":\"LOCAL\"}}");
      }
    });
    server.createContext("/v1/admin/decisions/hit", ex -> {
      decisionReads.incrementAndGet();
      send(ex, 200, "{\"cache\":{\"outcome\":\"HIT\"},\"routing\":null}");
    });
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  @Test
  void retriesA429AfterItsRetryAfterAndRecordsTheWait() throws Exception {
    limitedCalls = 2;

    Target.Exchange exchange = target(300).chat("rp-1", "{}");

    assertThat(exchange.status()).isEqualTo(200);
    assertThat(exchange.attempts()).isEqualTo(3);
    assertThat(exchange.waitedMs()).isEqualTo(6000);
    assertThat(waits).containsExactly(Duration.ofSeconds(3), Duration.ofSeconds(3));
    assertThat(exchange.cache()).isEqualTo("MISS");
    assertThat(exchange.model()).isEqualTo("local-small");
  }

  @Test
  void gives429BackOnceTheWaitBudgetIsSpent() throws Exception {
    limitedCalls = 10;

    Target.Exchange exchange = target(5).chat("rp-1", "{}");

    assertThat(exchange.status()).isEqualTo(429);
    assertThat(exchange.attempts()).isEqualTo(2);
    assertThat(exchange.waitedMs()).isEqualTo(3000);
    assertThat(exchange.ok()).isFalse();
  }

  @Test
  void aZeroBudgetNeverRetries() throws Exception {
    limitedCalls = 1;

    Target.Exchange exchange = target(0).chat("rp-1", "{}");

    assertThat(exchange.status()).isEqualTo(429);
    assertThat(exchange.attempts()).isEqualTo(1);
    assertThat(waits).isEmpty();
  }

  @Test
  void waitsOneSecondWithoutRetryAfterAndSixtyAtMost() throws Exception {
    limitedCalls = 2;
    retryAfter = null;
    target(1).chat("rp-1", "{}");
    calls.set(0);
    retryAfter = "3600";
    target(60).chat("rp-2", "{}");

    assertThat(waits).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(60));
  }

  @Test
  void readsTheServerRootFromABaseUrlEndingWithV1() throws Exception {
    Target.Fetched info = target(0).info();
    Target.Fetched elsewhere = new Target("http://127.0.0.1:1/openai", null, null, Duration.ofSeconds(1),
        Duration.ZERO, waits::add).info();

    assertThat(info.ok()).isTrue();
    assertThat(info.body().path("build").path("version").asString()).isEqualTo("1.2.3");
    assertThat(elsewhere.ok()).isFalse();
    assertThat(elsewhere.problem()).contains("server root is unknown");
  }

  @Test
  void encodesTheReportWindowAndSaysWhenTheAnswerIsNotJson() throws Exception {
    Target.Fetched report = target(0).greenReport(Instant.parse("2026-12-06T10:00:00Z"),
        Instant.parse("2026-12-06T10:05:00Z"));

    assertThat(lastQuery).isEqualTo("from=2026-12-06T10%3A00%3A00Z&to=2026-12-06T10%3A05%3A00Z");
    assertThat(report.ok()).isFalse();
    assertThat(report.problem()).isEqualTo("the answer is not JSON");
  }

  @Test
  void readsADecisionAgainUntilBothRowsAreWritten() throws Exception {
    Target.Fetched decision = target(0).decision("late");

    assertThat(decisionReads.get()).isEqualTo(3);
    assertThat(waits).containsExactly(Target.DECISION_PAUSE, Target.DECISION_PAUSE);
    assertThat(decision.body().path("routing").path("chosenTier").asString()).isEqualTo("LOCAL");
  }

  @Test
  void aHitNeedsNoRouterRow() throws Exception {
    Target.Fetched decision = target(0).decision("hit");

    assertThat(decisionReads.get()).isEqualTo(1);
    assertThat(decision.ok()).isTrue();
    assertThat(waits).isEmpty();
  }

  @Test
  void aDecisionThatNeverAppearsIsReadALimitedNumberOfTimes() throws Exception {
    Target.Fetched decision = target(0).decision("never");

    assertThat(decision.status()).isEqualTo(404);
    assertThat(waits).hasSize(Target.DECISION_READS - 1);
  }

  @Test
  void aMissingEndpointIsAnHttpStatusNotAnException() throws Exception {
    Target.Fetched decision = target(0).decision("rp-1");

    assertThat(decision.status()).isEqualTo(404);
    assertThat(decision.problem()).isEqualTo("HTTP 404");
  }

  private Target target(int maxWaitSeconds) {
    return new Target("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/", null, null,
        Duration.ofSeconds(5), Duration.ofSeconds(maxWaitSeconds), waits::add);
  }

  private static void send(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream out = exchange.getResponseBody()) {
      out.write(bytes);
    }
  }
}
