package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** End to end against a stub: the three outputs, on a gatewAI and on a plain upstream. */
class MainTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** A small dataset touching every shape the tool plays. */
  private static final String DATASET = String.join("\n",
      "{\"id\":\"q1\",\"category\":\"exact-repeat\",\"language\":\"en\","
          + "\"request\":{\"messages\":[{\"role\":\"user\",\"content\":\"What is TCP?\"}]}}",
      "{\"id\":\"q1-again\",\"category\":\"exact-repeat\",\"language\":\"en\",\"judgment\":\"YES\","
          + "\"after\":\"q1\",\"request\":{\"messages\":[{\"role\":\"user\",\"content\":\"What is TCP?\"}]}}",
      "{\"id\":\"c1\",\"category\":\"follow-up-collision\",\"language\":\"en\","
          + "\"request\":{\"messages\":[{\"role\":\"system\",\"content\":\"Be brief.\"}]},"
          + "\"turns\":[\"Explain recursion\",\"Give me an example in Java\"]}",
      "{\"id\":\"c2\",\"category\":\"follow-up-collision\",\"language\":\"en\",\"judgment\":\"NO\","
          + "\"after\":\"c1\",\"request\":{\"messages\":[{\"role\":\"system\",\"content\":\"Be brief.\"}]},"
          + "\"turns\":[\"Explain HTTP caching\",\"Give me an example in Java\"]}",
      "{\"id\":\"t1\",\"category\":\"tool-calling\",\"language\":\"fr\",\"tool_result\":\"{\\\"temp\\\":21}\","
          + "\"request\":{\"messages\":[{\"role\":\"user\",\"content\":\"Quel temps fait-il ?\"}],"
          + "\"tools\":[{\"type\":\"function\",\"function\":{\"name\":\"lookup\",\"parameters\":{}}}]}}",
      "{\"id\":\"broken\",\"category\":\"errors\",\"language\":\"en\","
          + "\"request\":{\"messages\":[{\"role\":\"user\",\"content\":\"fail\"}]}}",
      "");

  @TempDir
  Path dir;

  @Test
  void replaysAGatewayAndWritesTheThreeOutputs() throws IOException {
    Path dataset = dataset();
    Path out = dir.resolve("out");
    List<Duration> waits = new ArrayList<>();
    try (StubUpstream stub = StubUpstream.gateway()) {
      stub.rateLimitNext(2);
      Result result = run(waits::add, "--base-url", stub.baseUrl(), "--dataset", dataset.toString(),
          "--out", out.toString(), "--concurrency", "3", "--commit", "abc1234", "--admin-key", "gw_admin",
          "--config", "stub, mock-like", "--hardware", "test runner", "--quiet");

      assertThat(result.code()).isZero();
      assertThat(waits).filteredOn(Duration.ofSeconds(2)::equals).as("429 Retry-After waits").hasSize(2);
      assertThat(stub.received()).allSatisfy(body -> assertThat(body.path("model").asString()).isEqualTo("auto"));
      assertThat(stub.requestIds()).allSatisfy(id -> assertThat(id).matches("rp-[0-9a-f]{8}-\\d{4}-(\\d|tool)"));
    }
    String report = Files.readString(out.resolve("report.md"));
    assertThat(report)
        .contains("| Commit | abc1234 |")
        .contains("| Target version | 9.9.9-test |")
        .contains("| Hardware | test runner |")
        .contains("| Models offered | stub-model |")
        .contains("6 items played as 9 requests; 8 answered 2xx, 1 did not.")
        .contains("2 answers were 429 and retried")
        .contains("| exact-repeat | 2 | 2 | 1 | 1 | 0 | 50.0 % | 1 / 1 | — | 0 |")
        .contains("**Cross-context hit rate: 0.0 %** (0 of 1 2xx answers judged NO")
        .contains("Same-context hit rate: 100.0 % (1 of 1 2xx answers judged YES)")
        .contains("Round trips scripted: 1; a tool call came back on 1; the tool result got a 2xx answer on 1.")
        .contains("Marked as pass-through in the decision trace: 2 of 2.")
        .contains("Decisions read back: 8.")
        .contains("Without one: not recorded (404) 1.")
        .contains("**The window is the run's**")
        .contains("| Pricing basis | NONE |")
        .contains("| `broken` #1 | 502 | Upstream unreachable |");

    JsonNode summary = MAPPER.readTree(out.resolve("summary.json").toFile());
    assertThat(summary.path("requests").asInt()).isEqualTo(9);
    assertThat(summary.path("gateway").asBoolean()).isTrue();
    assertThat(summary.path("cross_context").path("hits").asInt()).isZero();
    assertThat(summary.path("tool_calling").path("completed").asInt()).isEqualTo(1);
    assertThat(summary.path("green_report").path("pricing_basis").asString()).isEqualTo("NONE");

    List<String> csv = Files.readAllLines(out.resolve("requests.csv"));
    assertThat(csv.stream().filter(l -> l.startsWith("# ")).toList()).anyMatch(l -> l.equals("# Commit: abc1234"));
    List<String> rows = csv.stream().filter(l -> !l.startsWith("#")).toList();
    assertThat(rows.getFirst()).isEqualTo(String.join(",", RequestCsv.COLUMNS));
    assertThat(rows).hasSize(10);
    assertThat(rows.get(2)).contains(",q1-again,1,exact-repeat,en,YES,").contains(",HIT,");
  }

  @Test
  void replaysAPlainUpstreamAsABaseline() throws IOException {
    Path dataset = dataset();
    Path out = dir.resolve("baseline");
    try (StubUpstream stub = StubUpstream.plain()) {
      Result result = run(d -> { }, "--base-url", stub.baseUrl(), "--dataset", dataset.toString(),
          "--out", out.toString(), "--model", "qwen2.5:0.5b", "--admin-key", "ignored", "--quiet");

      assertThat(result.code()).isZero();
      assertThat(stub.received()).allSatisfy(body ->
          assertThat(body.path("model").asString()).isEqualTo("qwen2.5:0.5b"));
    }
    String report = Files.readString(out.resolve("report.md"));
    assertThat(report)
        .contains("the target is read as a plain OpenAI-compatible upstream (a baseline)")
        .contains("| Model sent | qwen2.5:0.5b (--model, on every request) |")
        .contains("| Decision trace | not pulled |")
        .contains("Not available: the target is not a gatewAI")
        .doesNotContain("## Cache by category")
        .doesNotContain("## Cross-context hits");
    JsonNode summary = MAPPER.readTree(out.resolve("summary.json").toFile());
    assertThat(summary.path("gateway").asBoolean()).isFalse();
    assertThat(summary.path("green_report_unavailable").asString()).isEqualTo("not a gatewAI");
  }

  @Test
  void sendsTheApiKeyFromTheEnvironment() throws IOException {
    Path dataset = dataset();
    try (StubUpstream stub = StubUpstream.plain()) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      int code = Main.run(new String[] {"--base-url", stub.baseUrl(), "--dataset", dataset.toString(),
          "--out", dir.resolve("env").toString(), "--limit", "1", "--quiet"},
          Map.of(Options.API_KEY_ENV, "gw_secret"), new PrintStream(out, true, StandardCharsets.UTF_8),
          new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8), d -> { });

      assertThat(code).isZero();
      assertThat(stub.authorization()).isEqualTo("Bearer gw_secret");
    }
  }

  @Test
  void failOnErrorExitsOneWhenARequestFailed() throws IOException {
    Path dataset = dataset();
    try (StubUpstream stub = StubUpstream.gateway()) {
      Result result = run(d -> { }, "--base-url", stub.baseUrl(), "--dataset", dataset.toString(),
          "--out", dir.resolve("fail").toString(), "--fail-on-error", "--quiet");

      assertThat(result.code()).isEqualTo(1);
    }
  }

  @Test
  void anUnreachableTargetIsRecordedNotFatal() throws IOException {
    Path dataset = dataset();
    Path out = dir.resolve("down");
    Result result = run(d -> { }, "--base-url", "http://127.0.0.1:1/v1", "--dataset", dataset.toString(),
        "--out", out.toString(), "--limit", "1", "--quiet");

    assertThat(result.code()).isZero();
    assertThat(Files.readString(out.resolve("report.md")))
        .contains("1 items played as 1 requests; 0 answered 2xx, 1 did not.")
        .contains("| `q1` #1 | none | ConnectException");
  }

  @Test
  void aGatewayThatRefusedEveryRequestIsStillReadAsAGateway() throws IOException {
    Path dataset = dir.resolve("refused.jsonl");
    Files.writeString(dataset, "{\"id\":\"x\",\"category\":\"c\","
        + "\"request\":{\"messages\":[{\"role\":\"user\",\"content\":\"fail\"}]}}\n");
    Path out = dir.resolve("refused");
    try (StubUpstream stub = StubUpstream.gateway()) {
      Result result = run(d -> { }, "--base-url", stub.baseUrl(), "--dataset", dataset.toString(),
          "--out", out.toString(), "--quiet");

      assertThat(result.code()).isZero();
    }
    assertThat(Files.readString(out.resolve("report.md")))
        .doesNotContain("plain OpenAI-compatible upstream")
        .contains("## Cache by category")
        .contains("| c | 1 | 0 | 0 | 0 | 0 | — | — | — | 0 |");
  }

  @Test
  void aConversationCutShortIsReportedAndFailsTheRunWhenAsked() throws IOException {
    Path dataset = dir.resolve("cut.jsonl");
    Files.writeString(dataset, "{\"id\":\"c\",\"category\":\"conv\",\"judgment\":\"NO\","
        + "\"request\":{},\"turns\":[\"silent\",\"never sent\"]}\n");
    Path out = dir.resolve("cut");
    try (StubUpstream stub = StubUpstream.gateway()) {
      Result result = run(d -> { }, "--base-url", stub.baseUrl(), "--dataset", dataset.toString(),
          "--out", out.toString(), "--fail-on-error", "--quiet");

      assertThat(result.code()).isEqualTo(1);
      assertThat(result.out()).contains("1 not sent (see the report)");
    }
    assertThat(Files.readString(out.resolve("report.md")))
        .contains("**1 requests the dataset describes were not sent**")
        .contains("; **1 judged requests not sent**")
        .contains("| `c` #2 | conv | NO | turn 1 was answered without text to follow |");
    JsonNode summary = MAPPER.readTree(out.resolve("summary.json").toFile());
    assertThat(summary.path("not_sent").asInt()).isEqualTo(1);
    assertThat(summary.path("cross_context").path("not_sent").asInt()).isEqualTo(1);
    assertThat(summary.path("not_sent_requests").get(0).path("step").asString()).isEqualTo("2");
  }

  @Test
  void aBaseUrlThatParsesToNoHostIsAUsageError() {
    Result result = run(d -> { }, "--base-url", "http://");

    assertThat(result.code()).isEqualTo(2);
    assertThat(result.err()).contains("--base-url");
  }

  @Test
  void anInvalidDatasetStopsBeforeAnythingIsSent() throws IOException {
    Path dataset = dir.resolve("bad.jsonl");
    Files.writeString(dataset, "{\"id\":\"x\"}\n");
    Result result = run(d -> { }, "--base-url", "http://127.0.0.1:1/v1", "--dataset", dataset.toString());

    assertThat(result.code()).isEqualTo(2);
    assertThat(result.err()).contains("line 1 (x): no `category`");
  }

  @Test
  void aBadCommandLinePrintsTheUsage() {
    Result result = run(d -> { }, "--concurrency", "0");

    assertThat(result.code()).isEqualTo(2);
    assertThat(result.err()).contains("--concurrency must be an integer of at least 1").contains("Usage:");
  }

  private Path dataset() throws IOException {
    Path file = dir.resolve("dataset.jsonl");
    Files.writeString(file, DATASET);
    return file;
  }

  private record Result(int code, String out, String err) {
  }

  private static Result run(Target.Sleeper sleeper, String... args) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();
    int code = Main.run(args, Map.of(), new PrintStream(out, true, StandardCharsets.UTF_8),
        new PrintStream(err, true, StandardCharsets.UTF_8), sleeper);
    return new Result(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
  }
}
