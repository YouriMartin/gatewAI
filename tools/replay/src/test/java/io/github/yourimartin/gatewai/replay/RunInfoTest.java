package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class RunInfoTest {

  @Test
  void saysWhatWasNotStatedOrCouldNotBeRead() {
    Map<String, String> lines = lines(info(null, List.of(), "HTTP 404"));

    assertThat(lines.get("Commit")).isEqualTo("not stated");
    assertThat(lines.get("Configuration")).isEqualTo("not stated");
    assertThat(lines.get("Hardware")).isEqualTo("not stated");
    assertThat(lines.get("Models offered")).isEqualTo("unknown (GET /models: HTTP 404)");
    assertThat(lines.get("Decision trace")).isEqualTo("not pulled");
  }

  @Test
  void printsWhatWasStatedAndRead() {
    Map<String, String> lines = lines(info("abc1234", List.of("a", "b"), null));

    assertThat(lines.keySet()).first().isEqualTo("Run");
    assertThat(lines.get("Commit")).isEqualTo("abc1234");
    assertThat(lines.get("Models offered")).isEqualTo("a, b");
    assertThat(lines.get("Date")).isEqualTo("1970-01-01T00:00:00Z to 1970-01-01T00:01:05Z (65 s)");
    assertThat(lines.get("Concurrency"))
        .isEqualTo("4 items in flight, timeout 120 s, a 429 retried after its Retry-After for up to 300 s");
  }

  @Test
  void anEmptyModelListIsNotAFailure() {
    assertThat(lines(info(null, List.of(), null)).get("Models offered")).isEqualTo("none listed by GET /models");
  }

  private static Map<String, String> lines(RunInfo info) {
    Map<String, String> lines = new LinkedHashMap<>();
    info.lines().forEach(line -> lines.put(line[0], line[1]));
    return lines;
  }

  private static RunInfo info(String commit, List<String> models, String modelsProblem) {
    return new RunInfo("run1", Instant.EPOCH, Instant.EPOCH.plusSeconds(65), "http://x/v1", "auto", 4,
        Duration.ofSeconds(120), Duration.ofSeconds(300), "d.jsonl", "abc", 1, commit, " ", null, "host", "dev",
        "1.0", models, modelsProblem, false);
  }
}
