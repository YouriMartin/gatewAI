package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class SummaryTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void nearestRankPercentiles() {
    long[] values = {10, 20, 30, 40, 50, 60, 70, 80, 90, 100};

    assertThat(Summary.percentile(values, 50)).isEqualTo(50);
    assertThat(Summary.percentile(values, 95)).isEqualTo(100);
    assertThat(Summary.percentile(new long[] {7}, 95)).isEqualTo(7);
  }

  @Test
  void countsPerCategoryOverTheAnswersThatCameBack() {
    List<RequestRecord> records = List.of(
        record(0, "a", "1", "repeat", null, 200, "MISS", 10, null),
        record(1, "b", "1", "repeat", DatasetItem.Judgment.YES, 200, "HIT", 2, decision("rp-0", null)),
        record(2, "c", "1", "collision", null, 200, "MISS", 12, null),
        record(3, "d", "1", "collision", DatasetItem.Judgment.NO, 200, "HIT", 3, decision("rp-2", null)),
        record(4, "e", "1", "collision", DatasetItem.Judgment.NO, 200, "HIT", 3, decision("rp-elsewhere", null)),
        record(5, "f", "1", "collision", DatasetItem.Judgment.NO, 502, null, 1, null),
        record(6, "g", "3", "long", null, 200, "BYPASS", 20, decision(null, "HISTORY_TOO_LONG")));

    Summary summary = Summary.of(dataset(7), records, true);

    assertThat(summary.requests()).isEqualTo(7);
    assertThat(summary.ok()).isEqualTo(6);
    assertThat(summary.gateway()).isTrue();
    assertThat(summary.outcomes()).containsEntry("HIT", 3).containsEntry("MISS", 2).containsEntry("BYPASS", 1);
    Summary.CategoryStats collision = summary.categories().get(1);
    assertThat(collision.name()).isEqualTo("collision");
    assertThat(collision.requests()).isEqualTo(4);
    assertThat(collision.ok()).isEqualTo(3);
    assertThat(collision.hitRate()).isEqualTo(2.0 / 3);
    assertThat(collision.judgedNo()).isEqualTo(2);
    assertThat(collision.noHits()).isEqualTo(2);
    assertThat(summary.crossContext()).isEqualTo(new Summary.Judged(3, 2, 2));
    assertThat(summary.sameContext()).isEqualTo(new Summary.Judged(1, 1, 1));
    assertThat(summary.crossHits()).extracting(Summary.CrossHit::servedFrom).containsExactly("c #1", null);
    assertThat(summary.failures()).extracting(RequestRecord::itemId).containsExactly("f");
    assertThat(summary.latency().getFirst()).isEqualTo(new Summary.Latency("all", 6, 3, 20, 20));
    assertThat(summary.latency()).extracting(Summary.Latency::label).containsExactly("all", "HIT", "MISS", "BYPASS");
    assertThat(summary.decisions().pulled()).isEqualTo(4);
    assertThat(summary.decisions().missing()).containsEntry("null", 3);
    assertThat(summary.decisions().reasons()).containsEntry("HISTORY_TOO_LONG", 1);
  }

  @Test
  void aTargetWithoutTheCacheHeaderIsNotAGateway() {
    Summary summary = Summary.of(dataset(1),
        List.of(record(0, "a", "1", "repeat", DatasetItem.Judgment.NO, 200, null, 5, null)), false);

    assertThat(summary.gateway()).isFalse();
    assertThat(summary.outcomes()).containsEntry("none", 1);
    assertThat(summary.crossContext().rate()).isZero();
    assertThat(summary.decisions()).isNull();
    assertThat(summary.passThrough().routed()).isNull();
  }

  @Test
  void ratesWithNothingUnderThemAreNullNotZero() {
    Summary summary = Summary.of(dataset(1),
        List.of(record(0, "a", "1", "repeat", null, 500, null, 5, null)), false);

    assertThat(summary.categories().getFirst().hitRate()).isNull();
    assertThat(summary.crossContext().rate()).isNull();
    assertThat(summary.passThrough().successRate()).isNull();
    assertThat(summary.latency().getFirst().count()).isZero();
  }

  private static Dataset dataset(int size) {
    List<DatasetItem> items = new java.util.ArrayList<>();
    for (int i = 0; i < size; i++) {
      ObjectNode request = MAPPER.createObjectNode();
      request.putArray("messages").addObject().put("role", "user").put("content", "q");
      items.add(new DatasetItem(i, i + 1, "item" + i, "c", "en", null, null, request, List.of(), null));
    }
    return new Dataset(Path.of("x"), "0", items);
  }

  private static Decision decision(String origin, String reason) {
    return new Decision(null, reason, null, null, origin, null, null, null, null);
  }

  static RequestRecord record(int index, String id, String step, String category, DatasetItem.Judgment judgment,
                              int status, String cache, long latency, Decision decision) {
    Target.Exchange exchange = new Target.Exchange(status, cache, null, null, "{}", latency, 1, 0, null);
    return new RequestRecord(index + 1, index, id, step, category, "en", judgment, false, "rp-" + index,
        Instant.EPOCH, exchange, null, null, false, null, null, decision, null);
  }
}
