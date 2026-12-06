package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class ReplayTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void anItemStartsOnlyOnceTheItemItNamesIsDoneWhateverTheConcurrency() throws Exception {
    List<DatasetItem> items = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      // Pairs: the second of each pair repeats the first and must find it cached.
      String text = "question " + (i / 2);
      items.add(item(i, "i" + i, i % 2 == 1 ? "i" + (i - 1) : null, text));
    }
    try (StubUpstream stub = StubUpstream.gateway()) {
      Target target = new Target(stub.baseUrl(), null, "gw_admin", Duration.ofSeconds(5), Duration.ZERO, d -> { });
      Replay replay = new Replay(new ItemPlayer(target, "r", null, new AtomicInteger(), r -> { }), target, 8);

      List<RequestRecord> records =
          replay.withDecisions(replay.run(new Dataset(Path.of("x"), "0", items)).records());

      assertThat(records).extracting(RequestRecord::itemIndex)
          .containsExactlyElementsOf(items.stream().map(DatasetItem::index).toList());
      for (RequestRecord record : records) {
        assertThat(record.cache()).isEqualTo(record.itemIndex() % 2 == 1 ? "HIT" : "MISS");
        assertThat(record.decision()).isNotNull();
        assertThat(record.decision().cacheOutcome()).isEqualTo(record.cache());
      }
      RequestRecord hit = records.get(1);
      assertThat(hit.decision().originCorrelationId()).isEqualTo(records.get(0).requestId());
    }
  }

  @Test
  void aRequestThatNeverReachedTheTargetHasNoDecisionToPull() throws Exception {
    Target target = new Target("http://127.0.0.1:1/v1", null, "gw_admin", Duration.ofSeconds(2), Duration.ZERO,
        d -> { });
    Replay replay = new Replay(new ItemPlayer(target, "r", null, new AtomicInteger(), r -> { }), target, 1);

    List<RequestRecord> records = replay.withDecisions(
        replay.run(new Dataset(Path.of("x"), "0", List.of(item(0, "a", null, "q")))).records());

    assertThat(records.getFirst().decision()).isNull();
    assertThat(records.getFirst().decisionProblem()).isEqualTo("no request reached the gateway");
  }

  @Test
  void anItemThatBreaksIsRecordedAsNotSentAndTheRunGoesOn() throws Exception {
    try (StubUpstream stub = StubUpstream.gateway()) {
      Target target = new Target(stub.baseUrl(), null, null, Duration.ofSeconds(5), Duration.ZERO, d -> { });
      // Break a named item, not the first one heard: two independent items take the
      // one slot in whichever order their threads reach it.
      ItemPlayer player = new ItemPlayer(target, "r", null, new AtomicInteger(), r -> {
        if (r.itemId().equals("a")) {
          throw new IllegalStateException("listener bug");
        }
      });
      Replay replay = new Replay(player, target, 1);

      Replay.Outcome outcome = replay.run(new Dataset(Path.of("x"), "0",
          List.of(item(0, "a", null, "q1"), item(1, "b", null, "q2"))));

      assertThat(outcome.records()).extracting(RequestRecord::itemId).containsExactly("b");
      assertThat(outcome.notSent()).singleElement().satisfies(n -> {
        assertThat(n.itemId()).isEqualTo("a");
        assertThat(n.reason()).contains("the replay broke on this item").contains("listener bug");
      });
    }
  }

  private static DatasetItem item(int index, String id, String after, String text) {
    ObjectNode request = MAPPER.createObjectNode();
    request.putArray("messages").addObject().put("role", "user").put("content", text);
    return new DatasetItem(index, index + 1, id, "c", "en", null, after, request, List.of(), null);
  }
}
