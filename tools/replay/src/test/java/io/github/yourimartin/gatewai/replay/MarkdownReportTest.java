package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class MarkdownReportTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final Instant FROM = Instant.parse("2026-12-06T10:00:00Z");
  private static final Instant TO = Instant.parse("2026-12-06T10:01:00Z");

  @Test
  void aCrossContextHitSaysWhereItCameFromOrWhyThatIsUnknown() {
    Decision outside = new Decision("HIT", null, 0.95, 0.92, "someone-else", null, null, null, null);
    List<RequestRecord> records = List.of(
        SummaryTest.record(0, "a", "1", "collision", null, 200, "MISS", 5, null),
        SummaryTest.record(1, "b", "1", "collision", DatasetItem.Judgment.NO, 200, "HIT", 2,
            new Decision("HIT", null, 0.9312, 0.92, "rp-0", null, null, null, null)),
        SummaryTest.record(2, "c", "1", "collision", DatasetItem.Judgment.NO, 200, "HIT", 2, outside),
        SummaryTest.record(3, "d", "1", "collision", DatasetItem.Judgment.NO, 200, "HIT", 2, null));

    String report = MarkdownReport.render(info(), Summary.of(dataset(4), records, List.of(), true, true),
        GreenFigures.unavailable(FROM, TO, "HTTP 500"));

    assertThat(report)
        .contains("**Cross-context hit rate: 100.0 %** (3 of 3 2xx answers judged NO")
        .contains("| `b` #1 | collision | `a #1` | 0.9312 |")
        .contains("| `c` #1 | collision | outside this run | 0.9500 |")
        .contains("| `d` #1 | collision | unknown (no decision trace) | — |")
        .contains("Not available: `GET /v1/reports/green` failed (HTTP 500).");
  }

  @Test
  void aWindowWithoutOneCurrencyIsNotPrintedAsAnAmount() {
    ObjectNode body = MAPPER.createObjectNode();
    body.put("total_requests", 3);
    body.putNull("currency");
    body.putNull("total_cost");
    body.put("pricing_basis", "SPLIT");
    List<RequestRecord> records =
        List.of(SummaryTest.record(0, "a", "1", "c", null, 200, "MISS", 5, null));

    String report = MarkdownReport.render(info(), Summary.of(dataset(1), records, List.of(), false, true),
        new GreenFigures(FROM, TO, body, null));

    assertThat(report)
        .contains("| Requests in the window | 3 (this run: 1) |")
        .contains("| Cost | no single currency in the window (see the gateway's report) |")
        .contains("| CO2 (g) | — |")
        .doesNotContain("null");
  }

  @Test
  void datasetTextCannotShiftATableColumn() {
    List<RequestRecord> records = List.of(
        SummaryTest.record(0, "a|b`c", "1", "rag|repeat", null, 502, null, 5, null));

    String report = MarkdownReport.render(info(), Summary.of(dataset(1), records, List.of(), false, true),
        GreenFigures.unavailable(FROM, TO, "HTTP 500"));

    assertThat(report)
        .contains("| rag\\|repeat | 1 | 0 | 0 | 0 | 0 | — | — | — | 0 |")
        .contains("| `a\\|b'c` #1 | 502 |");
  }

  private static RunInfo info() {
    return new RunInfo("run1", FROM, TO, "http://x/v1", "auto", 4, Duration.ofSeconds(120),
        Duration.ofSeconds(300), "d.jsonl", "abc", 1, "abc1234", "test", null, "host", "dev", "1.0",
        List.of("m"), null, true);
  }

  private static Dataset dataset(int size) {
    List<DatasetItem> items = new ArrayList<>();
    for (int i = 0; i < size; i++) {
      ObjectNode request = MAPPER.createObjectNode();
      request.putArray("messages").addObject().put("role", "user").put("content", "q");
      items.add(new DatasetItem(i, i + 1, "item" + i, "c", "en", null, null, request, List.of(), null));
    }
    return new Dataset(Path.of("x"), "0", items);
  }
}
