package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

class RequestCsvTest {

  @Test
  void headsTheRowsWithTheRunAndQuotesWhatWouldBreakAField() {
    RequestRecord record = new RequestRecord(1, 0, "a,b", "1", "cat#1", "en", null, false, "rp-1",
        Instant.EPOCH, new Target.Exchange(400, null, null, null,
            "{\"error\":{\"message\":\"bad \\\"input\\\"\\nhere\"}}", 5, 1, 0, null),
        null, null, false, null, null, null, null);

    String csv = RequestCsv.render(info(), List.of(record));

    List<String> lines = csv.lines().toList();
    assertThat(lines.getFirst()).isEqualTo("# Run: run1");
    assertThat(lines).contains("# Commit: not stated");
    assertThat(lines).contains(String.join(",", RequestCsv.COLUMNS));
    assertThat(csv).contains("1,\"a,b\",1,\"cat#1\",en,,false,rp-1,1970-01-01T00:00:00Z,400,1,0,5,");
    assertThat(csv).contains("\"bad \"\"input\"\"\nhere\"");
  }

  @Test
  void errorTextPrefersTheTransportErrorThenTheEnvelopeThenTheBody() {
    assertThat(RequestCsv.errorText(record(0, null, "ConnectException: refused")))
        .isEqualTo("ConnectException: refused");
    assertThat(RequestCsv.errorText(record(200, "{}", null))).isNull();
    assertThat(RequestCsv.errorText(record(502, "{\"error\":{\"message\":\"down\"}}", null))).isEqualTo("down");
    assertThat(RequestCsv.errorText(record(500, "<html>\noops</html>", null))).isEqualTo("<html> oops</html>");
    assertThat(RequestCsv.errorText(record(500, "", null))).isEqualTo("empty body");
    assertThat(RequestCsv.errorText(record(500, "x".repeat(400), null))).hasSize(301).endsWith("…");
  }

  private static RequestRecord record(int status, String body, String error) {
    return new RequestRecord(1, 0, "a", "1", "c", null, null, false, "rp-1", Instant.EPOCH,
        new Target.Exchange(status, null, null, null, body, 1, 1, 0, error),
        null, null, false, null, null, null, null);
  }

  private static RunInfo info() {
    return new RunInfo("run1", Instant.EPOCH, Instant.EPOCH.plusSeconds(3), "http://x/v1", "auto", 4,
        Duration.ofSeconds(120), Duration.ofSeconds(300), "d.jsonl", "abc", 1, null, null, null, "host", "dev", "1.0",
        List.of(), "HTTP 404", false);
  }
}
